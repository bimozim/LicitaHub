#!/usr/bin/env python3
"""Fail-closed guest controller for the LicitaHub Azure VM lifecycle."""

from __future__ import annotations

import json
import logging
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, time as local_time
from typing import Callable
from zoneinfo import ZoneInfo


IMDS = "http://169.254.169.254/metadata"
ARM = "https://management.azure.com"
API_VERSION = "2024-07-01"
TIMEZONE = ZoneInfo("America/Campo_Grande")
START_ALLOWED = local_time(5, 45)
STOP_AT = local_time(20, 0)
BACKUP_SHUTDOWN_DEADLINE = local_time(20, 15)
HTTP_TIMEOUT_SECONDS = 8
MAX_ATTEMPTS = 3
MAX_RETRY_AFTER_SECONDS = 10
STATE_POLL_SECONDS = 5
STATE_POLL_ATTEMPTS = 6
VM_RESOURCE_ID = re.compile(
    r"^/subscriptions/[^/]+/resourceGroups/[^/]+/providers/"
    r"Microsoft\.Compute/virtualMachines/[^/]+$",
    re.IGNORECASE,
)

LOGGER = logging.getLogger("licitahub.azure_vm_lifecycle")


class _RejectRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, new_url):
        return None


DIRECT_OPENER = urllib.request.build_opener(
    urllib.request.ProxyHandler({}), _RejectRedirects()
)


class HttpStatusError(Exception):
    def __init__(self, status: int, headers: object | None = None):
        super().__init__(f"HTTP {status}")
        self.status = status
        self.headers = headers


class LifecycleError(Exception):
    pass


def _default_transport(method: str, url: str, headers: dict[str, str], timeout: int):
    request = urllib.request.Request(url, headers=headers, method=method)
    try:
        with DIRECT_OPENER.open(request, timeout=timeout) as response:
            return response.status, response.headers, response.read()
    except urllib.error.HTTPError as error:
        status, headers = error.code, error.headers
        error.close()
        raise HttpStatusError(status, headers) from None


def _retry_delay(headers: object | None) -> int:
    value = headers.get("Retry-After", "") if headers is not None else ""
    try:
        seconds = int(value)
    except (TypeError, ValueError):
        return 1
    return min(max(seconds, 0), MAX_RETRY_AFTER_SECONDS)


class AzureVmLifecycle:
    def __init__(
        self,
        transport: Callable = _default_transport,
        sleeper: Callable[[float], None] = time.sleep,
        service_command: Callable[[str], None] | None = None,
        clock: Callable[[], datetime] | None = None,
        clock_sync: Callable[[], bool] | None = None,
        network_guard_command: Callable[[], None] | None = None,
        container_check: Callable[[], bool] | None = None,
    ):
        self.transport = transport
        self.sleeper = sleeper
        self.service_command = service_command or self._systemctl
        self.clock = clock or (lambda: datetime.now(TIMEZONE))
        self.clock_sync = clock_sync or self._system_clock_synchronized
        self.network_guard_command = network_guard_command or self._apply_network_guard
        self.container_check = container_check or self._compose_containers_stopped
        self._token: str | None = None
        self._resource_id: str | None = None

    @staticmethod
    def _systemctl(unit: str) -> None:
        subprocess.run(
            ["/usr/bin/systemctl", "stop", unit],
            check=True,
            timeout=150,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    @staticmethod
    def _system_clock_synchronized() -> bool:
        result = subprocess.run(
            ["/usr/bin/timedatectl", "show", "--property=NTPSynchronized", "--value"],
            check=False,
            timeout=5,
            capture_output=True,
            text=True,
        )
        return result.returncode == 0 and result.stdout.strip().lower() == "yes"

    @staticmethod
    def _apply_network_guard() -> None:
        subprocess.run(
            ["/usr/bin/systemctl", "start", "licitahub-network-guard.service"],
            check=True,
            timeout=30,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    @staticmethod
    def _compose_containers_stopped() -> bool:
        result = subprocess.run(
            [
                "/usr/bin/docker",
                "ps",
                "--quiet",
                "--filter",
                "label=com.docker.compose.service",
                "--no-trunc",
            ],
            check=False,
            timeout=15,
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            raise LifecycleError("Could not verify that Compose containers stopped")
        return not result.stdout.strip()

    def in_service_window(self) -> bool:
        current = self.clock().astimezone(TIMEZONE).time().replace(tzinfo=None)
        return START_ALLOWED <= current < STOP_AT

    def check_start_window(self) -> None:
        for _ in range(30):
            if self.clock_sync():
                break
            self.sleeper(2)
        else:
            raise LifecycleError("System clock is not synchronized; refusing application startup")
        if not self.in_service_window():
            raise LifecycleError("VM service start denied outside the approved local-time window")

    def _request(
        self,
        method: str,
        url: str,
        headers: dict[str, str],
        *,
        retryable: bool = True,
    ) -> tuple[int, object, bytes]:
        for attempt in range(1, MAX_ATTEMPTS + 1):
            try:
                return self.transport(method, url, headers, HTTP_TIMEOUT_SECONDS)
            except HttpStatusError as error:
                if error.status == 401:
                    raise
                should_retry = error.status == 429 or 500 <= error.status <= 599
                if not retryable or not should_retry or attempt == MAX_ATTEMPTS:
                    raise
                self.sleeper(_retry_delay(error.headers))
            except (TimeoutError, OSError, urllib.error.URLError):
                if not retryable or attempt == MAX_ATTEMPTS:
                    raise
                self.sleeper(min(attempt, MAX_RETRY_AFTER_SECONDS))
        raise LifecycleError("Azure request retry limit reached")

    def _get_resource_id(self) -> str:
        if self._resource_id:
            return self._resource_id
        status, _, body = self._request(
            "GET",
            f"{IMDS}/instance?api-version=2021-02-01",
            {"Metadata": "true"},
        )
        if status != 200:
            raise LifecycleError("Azure IMDS did not return the VM identity")
        try:
            resource_id = json.loads(body).get("compute", {}).get("resourceId", "")
        except (json.JSONDecodeError, AttributeError):
            resource_id = ""
        if not isinstance(resource_id, str) or not VM_RESOURCE_ID.fullmatch(resource_id):
            raise LifecycleError("Azure IMDS returned an invalid VM resource identity")
        self._resource_id = resource_id
        return resource_id

    def _get_token(self, *, refresh: bool = False) -> str:
        if self._token and not refresh:
            return self._token
        query = urllib.parse.urlencode(
            {"api-version": "2018-02-01", "resource": "https://management.azure.com/"}
        )
        status, _, body = self._request(
            "GET", f"{IMDS}/identity/oauth2/token?{query}", {"Metadata": "true"}
        )
        try:
            token = json.loads(body).get("access_token", "")
        except (json.JSONDecodeError, AttributeError):
            token = ""
        if status != 200 or not isinstance(token, str) or not token:
            raise LifecycleError("Azure IMDS did not issue a managed-identity token")
        self._token = token
        return token

    def _arm(self, method: str, url: str) -> tuple[int, object, bytes]:
        for token_attempt in range(2):
            token = self._get_token(refresh=token_attempt == 1)
            try:
                result = self._request(
                    method,
                    url,
                    {"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
                )
                accepted = {200} if method == "GET" else {200, 202, 204}
                if result[0] not in accepted:
                    raise LifecycleError(f"Azure returned unexpected HTTP status {result[0]}")
                return result
            except HttpStatusError as error:
                if error.status != 401 or token_attempt == 1:
                    raise
                LOGGER.warning("Azure rejected the managed-identity token; refreshing once")
        raise LifecycleError("Azure authentication retry limit reached")

    def _instance_view_state(self) -> str:
        resource_id = urllib.parse.quote(self._get_resource_id(), safe="/:")
        url = f"{ARM}{resource_id}/instanceView?api-version={API_VERSION}"
        _, _, body = self._arm("GET", url)
        try:
            statuses = json.loads(body).get("statuses", [])
        except (json.JSONDecodeError, AttributeError):
            raise LifecycleError("Azure returned an invalid instance state") from None
        for item in statuses:
            code = item.get("code", "") if isinstance(item, dict) else ""
            if isinstance(code, str) and code.lower().startswith("powerstate/"):
                return code.lower()
        raise LifecycleError("Azure did not return a VM power state")

    def deallocate(self) -> str:
        state = self._instance_view_state()
        if state == "powerstate/deallocated":
            LOGGER.info("Azure instanceView reports PowerState/deallocated")
            return "deallocated"
        if state == "powerstate/deallocating":
            LOGGER.info("Azure reports deallocation in progress; external confirmation is required")
            return "pending"

        resource_id = urllib.parse.quote(self._get_resource_id(), safe="/:")
        url = f"{ARM}{resource_id}/deallocate?api-version={API_VERSION}"
        self._arm("POST", url)
        LOGGER.info("Azure accepted deallocation; external confirmation is required")

        for attempt in range(STATE_POLL_ATTEMPTS):
            self.sleeper(STATE_POLL_SECONDS)
            state = self._instance_view_state()
            if state == "powerstate/deallocated":
                LOGGER.info("Azure instanceView reports PowerState/deallocated")
                return "deallocated"
            if state == "powerstate/deallocating":
                continue
        LOGGER.warning("Deallocation remains unconfirmed; the independent observer must check Azure state")
        return "pending"

    def run_outside_window(self) -> str:
        if not self.clock_sync():
            # The guard adds drops before checking time/health. Close ingress
            # even when the host clock is too uncertain to decide the window.
            self.network_guard_command()
            raise LifecycleError("System clock is not synchronized; refusing a time-based shutdown")

        if self.in_service_window():
            LOGGER.info("VM is inside the approved service window")
            return "inside-window"

        # Close the host ingress gate before stopping Compose or touching backup state.
        self.network_guard_command()

        backup_active = self._backup_is_active()
        if backup_active:
            current = self.clock().astimezone(TIMEZONE).time().replace(tzinfo=None)
            if BACKUP_SHUTDOWN_DEADLINE <= current or current < START_ALLOWED:
                LOGGER.warning("Maximum backup deferral reached; requesting a graceful backup stop")
                self.service_command("licitahub-backup.service")
                if self._backup_is_active():
                    raise LifecycleError("Backup service remained active after its shutdown grace period")
            else:
                LOGGER.warning("VM deallocation deferred while the protected backup is active")
                return "backup-deferred"

        for unit in ("licitahub-compose.service", "licitahub-private-homologation.service"):
            self.service_command(unit)
        if not self.container_check():
            raise LifecycleError("Compose containers remain active; refusing Azure deallocation")
        return self.deallocate()

    @staticmethod
    def _show_backup_state() -> tuple[str, str]:
        result = subprocess.run(
            [
                "/usr/bin/systemctl",
                "show",
                "licitahub-backup.service",
                "--property=LoadState",
                "--property=ActiveState",
                "--no-pager",
            ],
            check=False,
            timeout=10,
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            raise LifecycleError("Could not verify the backup service state")
        properties = dict(
            line.split("=", 1) for line in result.stdout.splitlines() if "=" in line
        )
        load_state, active_state = properties.get("LoadState"), properties.get("ActiveState")
        if load_state == "not-found":
            return load_state, "inactive"
        if load_state != "loaded" or active_state not in {
            "active", "activating", "deactivating", "reloading", "inactive", "dead", "failed"
        }:
            raise LifecycleError("Backup service state is inconclusive")
        return load_state, active_state

    @classmethod
    def _backup_is_active(cls) -> bool:
        load_state, active_state = cls._show_backup_state()
        if load_state == "not-found" or active_state in {"inactive", "dead", "failed"}:
            return False
        return True


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
    arguments = argv if argv is not None else sys.argv[1:]
    if len(arguments) != 1 or arguments[0] not in {"check-start-window", "deallocate-if-outside-window"}:
        LOGGER.error("Invalid lifecycle command")
        return 2
    controller = AzureVmLifecycle()
    try:
        if arguments[0] == "check-start-window":
            controller.check_start_window()
            return 0
        result = controller.run_outside_window()
        if result in {"pending", "backup-deferred", "inside-window"}:
            if result in {"inside-window", "backup-deferred"}:
                return 0
            return 1
        return 0
    except HttpStatusError as error:
        if error.status == 403:
            LOGGER.error("Azure denied the VM lifecycle operation (HTTP 403); check VM-scoped RBAC")
        else:
            LOGGER.error("Azure VM lifecycle request failed with HTTP %s", error.status)
        return 1
    except (LifecycleError, OSError, TimeoutError, urllib.error.URLError, subprocess.SubprocessError) as error:
        LOGGER.error("Azure VM lifecycle operation failed: %s", error.__class__.__name__)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
