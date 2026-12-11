#!/usr/bin/env python3
"""Keep IMDS inaccessible to containers and gate published web ports."""

from __future__ import annotations

import logging
import re
import subprocess
import sys
from datetime import datetime, time as local_time
from pathlib import Path
from typing import Callable
from zoneinfo import ZoneInfo


LOGGER = logging.getLogger("licitahub.azure_vm_network_guard")
TIMEZONE = ZoneInfo("America/Campo_Grande")
OPEN_AT = local_time(6, 0)
CLOSE_AT = local_time(20, 0)
IMDS_RULE = ("-d", "169.254.169.254/32", "-j", "DROP")
RAW_IMDS_RULE = ("-d", "169.254.169.254/32", "-j", "DROP")
RAW_HTTP_RULE = ("-m", "addrtype", "--dst-type", "LOCAL", "-p", "tcp", "--dport", "80", "-j", "DROP")
RAW_HTTPS_RULE = ("-m", "addrtype", "--dst-type", "LOCAL", "-p", "tcp", "--dport", "443", "-j", "DROP")
EXPECTED_SERVICES = ("database", "rabbitmq", "clamav", "backend", "edge")
CONTAINER_ID = re.compile(r"^[0-9a-f]{12,64}$")


class GuardError(Exception):
    pass


class IptablesFirewall:
    def __init__(self, runner: Callable = subprocess.run):
        self.runner = runner

    def _run(self, *args: str, check: bool = True):
        return self.runner(
            ["/usr/sbin/iptables", "--wait", "5", "-t", "filter", *args],
            check=check,
            timeout=10,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    def _run_raw(self, *args: str, check: bool = True):
        return self.runner(
            ["/usr/sbin/iptables", "--wait", "5", "-t", "raw", *args],
            check=check,
            timeout=10,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    def early_lockdown(self) -> None:
        # PREROUTING exists before Docker creates DOCKER-USER. Host IMDS calls
        # are locally generated and do not traverse this chain.
        for rule in (RAW_IMDS_RULE, RAW_HTTP_RULE, RAW_HTTPS_RULE):
            if self._run_raw("-C", "PREROUTING", *rule, check=False).returncode != 0:
                self._run_raw("-I", "PREROUTING", "1", *rule)

    def ensure_raw_drop(self, rule: tuple[str, ...]) -> None:
        if self._run_raw("-C", "PREROUTING", *rule, check=False).returncode != 0:
            self._run_raw("-I", "PREROUTING", "1", *rule)

    def remove_raw_drop(self, rule: tuple[str, ...]) -> None:
        for _ in range(16):
            if self._run_raw("-C", "PREROUTING", *rule, check=False).returncode != 0:
                return
            self._run_raw("-D", "PREROUTING", *rule)
        raise GuardError("Too many duplicate raw firewall rules; refusing to open ingress")

    def verify_chain(self) -> None:
        self._run("-S", "DOCKER-USER")

    def ensure_drop(self, rule: tuple[str, ...]) -> None:
        if self._run("-C", "DOCKER-USER", *rule, check=False).returncode != 0:
            self._run("-I", "DOCKER-USER", "1", *rule)

    def remove_drop(self, rule: tuple[str, ...]) -> None:
        for _ in range(16):
            if self._run("-C", "DOCKER-USER", *rule, check=False).returncode != 0:
                return
            self._run("-D", "DOCKER-USER", *rule)
        raise GuardError("Too many duplicate firewall rules; refusing to open ingress")


class AzureVmNetworkGuard:
    def __init__(
        self,
        public_ingress_enabled: bool,
        firewall: IptablesFirewall | None = None,
        clock: Callable[[], datetime] | None = None,
        clock_sync: Callable[[], bool] | None = None,
        compose_healthy: Callable[[], bool] | None = None,
    ):
        self.public_ingress_enabled = public_ingress_enabled
        self.firewall = firewall or IptablesFirewall()
        self.clock = clock or (lambda: datetime.now(TIMEZONE))
        self.clock_sync = clock_sync or self._system_clock_synchronized
        self.compose_healthy = compose_healthy or self._production_compose_healthy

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
    def _production_compose_healthy() -> bool:
        if subprocess.run(
            ["/usr/bin/systemctl", "is-active", "--quiet", "licitahub-compose.service"],
            check=False,
            timeout=5,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        ).returncode != 0:
            return False

        compose = [
            "/usr/bin/docker",
            "compose",
            "--env-file",
            "/etc/licitahub/production.env",
            "-f",
            "/opt/licitahub/compose.production.yml",
        ]
        listed = subprocess.run(
            [*compose, "ps", "-q", *EXPECTED_SERVICES],
            check=False,
            timeout=15,
            capture_output=True,
            text=True,
        )
        if listed.returncode != 0:
            return False
        identifiers = listed.stdout.split()
        if len(identifiers) != len(EXPECTED_SERVICES) or not all(
            CONTAINER_ID.fullmatch(identifier) for identifier in identifiers
        ):
            return False

        inspected = subprocess.run(
            [
                "/usr/bin/docker",
                "inspect",
                "--format={{if .State.Health}}{{.State.Health.Status}}{{else}}missing-health{{end}}",
                *identifiers,
            ],
            check=False,
            timeout=15,
            capture_output=True,
            text=True,
        )
        statuses = inspected.stdout.splitlines()
        return (
            inspected.returncode == 0
            and len(statuses) == len(EXPECTED_SERVICES)
            and all(status == "healthy" for status in statuses)
        )

    def ingress_is_open(self) -> bool:
        current = self.clock().astimezone(TIMEZONE).time().replace(tzinfo=None)
        return OPEN_AT <= current < CLOSE_AT

    def reconcile(self) -> str:
        # Install pre-DNAT rules first; if a later check fails, ingress stays closed.
        for rule in (RAW_IMDS_RULE, RAW_HTTP_RULE, RAW_HTTPS_RULE):
            self.firewall.ensure_raw_drop(rule)
        self.firewall.verify_chain()
        self.firewall.ensure_drop(IMDS_RULE)

        # Always close first. Any clock, health or command failure therefore leaves ingress closed.
        if not self.public_ingress_enabled:
            LOGGER.info("Public ingress is disabled by configuration")
            return "closed-disabled"
        if not self.clock_sync():
            LOGGER.warning("Clock is not synchronized; public ingress remains closed")
            return "closed-clock"
        if not self.ingress_is_open():
            LOGGER.info("Outside the public service window; ingress remains closed")
            return "closed-window"
        if not self.compose_healthy():
            LOGGER.warning("Required Compose services are not healthy; ingress remains closed")
            return "closed-unhealthy"

        self.firewall.remove_raw_drop(RAW_HTTPS_RULE)
        self.firewall.remove_raw_drop(RAW_HTTP_RULE)
        LOGGER.info("Public ingress opened after the local window and Compose health checks passed")
        return "open"


def main() -> int:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
    try:
        if sys.argv[1:] == ["lockdown"]:
            IptablesFirewall().early_lockdown()
            return 0
        if sys.argv[1:]:
            LOGGER.error("Invalid network guard command")
            return 2
        enabled_file = Path("/etc/licitahub/public-ingress-enabled")
        enabled = enabled_file.read_text(encoding="ascii").strip().lower() == "true"
        AzureVmNetworkGuard(enabled).reconcile()
        return 0
    except (OSError, GuardError, subprocess.SubprocessError) as error:
        LOGGER.error("Network guard failed (%s); no ingress-open action was authorized", error.__class__.__name__)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
