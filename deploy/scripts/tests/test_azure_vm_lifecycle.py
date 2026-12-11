#!/usr/bin/env python3
"""Unit tests for the Azure VM lifecycle controller; no cloud calls are made."""

from __future__ import annotations

import importlib.util
import pathlib
import unittest
from datetime import datetime
from unittest.mock import patch
from zoneinfo import ZoneInfo


SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "azure-vm-lifecycle.py"
SPEC = importlib.util.spec_from_file_location("azure_vm_lifecycle", SCRIPT)
LIFECYCLE = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(LIFECYCLE)

RESOURCE_ID = "/subscriptions/synthetic/resourceGroups/test/providers/Microsoft.Compute/virtualMachines/test-vm"
LOCAL = ZoneInfo("America/Campo_Grande")


def response(payload: object, status: int = 200, headers: dict | None = None):
    import json

    return status, headers or {}, json.dumps(payload).encode()


def instance():
    return response({"compute": {"resourceId": RESOURCE_ID}})


def token(value: str = "synthetic-token"):
    return response({"access_token": value})


def state(power_state: str):
    return response({"statuses": [{"code": f"PowerState/{power_state}"}]})


class QueueTransport:
    def __init__(self, outcomes):
        self.outcomes = list(outcomes)
        self.calls = []

    def __call__(self, method, url, headers, timeout):
        self.calls.append((method, url, headers, timeout))
        if not self.outcomes:
            raise AssertionError("Unexpected HTTP request in mocked test")
        expected, outcome = self.outcomes.pop(0)
        if expected and expected != method:
            raise AssertionError(f"Expected HTTP {expected}, got {method}")
        if isinstance(outcome, BaseException):
            raise outcome
        return outcome


def initial_state_requests(power_state: str = "running", token_value: str = "synthetic-token"):
    return [
        ("GET", instance()),
        ("GET", token(token_value)),
        ("GET", state(power_state)),
    ]


class AzureVmLifecycleTests(unittest.TestCase):
    def make_controller(
        self,
        outcomes,
        *,
        hour=20,
        minute=1,
        service_command=None,
        synchronized=True,
        network_guard=None,
        containers_stopped=True,
    ):
        transport = QueueTransport(outcomes)
        controller = LIFECYCLE.AzureVmLifecycle(
            transport=transport,
            sleeper=lambda _: None,
            service_command=service_command,
            clock=lambda: datetime(2026, 12, 10, hour, minute, tzinfo=LOCAL),
            clock_sync=lambda: synchronized,
            network_guard_command=network_guard or (lambda: None),
            container_check=lambda: containers_stopped,
        )
        return controller, transport

    def test_deallocate_success_and_external_state_confirmation(self):
        outcomes = initial_state_requests() + [
            ("POST", response({}, 202)),
            ("GET", state("deallocated")),
        ]
        controller, transport = self.make_controller(outcomes)
        with self.assertLogs(LIFECYCLE.LOGGER, level="INFO") as captured:
            self.assertEqual(controller.deallocate(), "deallocated")
        self.assertEqual([call[0] for call in transport.calls].count("POST"), 1)
        self.assertIn("/deallocate?api-version=2024-07-01", transport.calls[3][1])
        self.assertNotIn("synthetic-token", "\n".join(captured.output))

    def test_imds_and_arm_transport_bypasses_proxies_and_rejects_redirects(self):
        handlers = LIFECYCLE.DIRECT_OPENER.handlers
        self.assertFalse(any(isinstance(handler, LIFECYCLE.urllib.request.ProxyHandler) for handler in handlers))
        self.assertTrue(any(isinstance(handler, LIFECYCLE._RejectRedirects) for handler in handlers))

    def test_429_retries_with_bounded_retry_after(self):
        outcomes = [
            ("GET", instance()),
            ("GET", token()),
            ("GET", LIFECYCLE.HttpStatusError(429, {"Retry-After": "120"})),
            ("GET", state("deallocated")),
        ]
        delays = []
        transport = QueueTransport(outcomes)
        controller = LIFECYCLE.AzureVmLifecycle(transport, delays.append)
        self.assertEqual(controller.deallocate(), "deallocated")
        self.assertEqual(delays, [LIFECYCLE.MAX_RETRY_AFTER_SECONDS])

    def test_401_refreshes_managed_identity_token_once(self):
        outcomes = [
            ("GET", instance()),
            ("GET", token("old-token")),
            ("GET", LIFECYCLE.HttpStatusError(401)),
            ("GET", token("new-token")),
            ("GET", state("deallocated")),
        ]
        controller, transport = self.make_controller(outcomes)
        self.assertEqual(controller.deallocate(), "deallocated")
        token_requests = [call for call in transport.calls if "/identity/oauth2/token?" in call[1]]
        self.assertEqual(len(token_requests), 2)

    def test_403_is_terminal_and_does_not_retry(self):
        outcomes = initial_state_requests()[:2] + [("GET", LIFECYCLE.HttpStatusError(403))]
        controller, transport = self.make_controller(outcomes)
        with self.assertRaises(LIFECYCLE.HttpStatusError) as error:
            controller.deallocate()
        self.assertEqual(error.exception.status, 403)
        self.assertEqual(len(transport.calls), 3)

    def test_5xx_retries_only_to_the_configured_limit(self):
        outcomes = initial_state_requests()[:2] + [
            ("GET", LIFECYCLE.HttpStatusError(503)),
            ("GET", LIFECYCLE.HttpStatusError(503)),
            ("GET", LIFECYCLE.HttpStatusError(503)),
        ]
        controller, transport = self.make_controller(outcomes)
        with self.assertRaises(LIFECYCLE.HttpStatusError):
            controller.deallocate()
        self.assertEqual(len(transport.calls), 5)

    def test_network_timeout_retries_only_to_the_configured_limit(self):
        outcomes = initial_state_requests()[:2] + [
            ("GET", TimeoutError()),
            ("GET", TimeoutError()),
            ("GET", TimeoutError()),
        ]
        controller, transport = self.make_controller(outcomes)
        with self.assertRaises(TimeoutError):
            controller.deallocate()
        self.assertEqual(len(transport.calls), 5)

    def test_already_deallocated_is_idempotent(self):
        outcomes = initial_state_requests("deallocated")
        controller, transport = self.make_controller(outcomes)
        self.assertEqual(controller.deallocate(), "deallocated")
        self.assertFalse(any(call[0] == "POST" for call in transport.calls))

    def test_existing_deallocation_is_not_submitted_twice(self):
        outcomes = initial_state_requests("deallocating")
        controller, transport = self.make_controller(outcomes)
        self.assertEqual(controller.deallocate(), "pending")
        self.assertFalse(any(call[0] == "POST" for call in transport.calls))

    def test_pending_transition_requires_external_confirmation(self):
        outcomes = initial_state_requests() + [("POST", response({}, 202))]
        outcomes.extend(("GET", state("deallocating")) for _ in range(LIFECYCLE.STATE_POLL_ATTEMPTS))
        controller, _ = self.make_controller(outcomes)
        self.assertEqual(controller.deallocate(), "pending")

    def test_start_guard_denies_service_outside_window(self):
        controller, _ = self.make_controller([], hour=20, minute=0)
        with self.assertRaises(LIFECYCLE.LifecycleError):
            controller.check_start_window()

    def test_start_guard_allows_bootstrap_window(self):
        controller, _ = self.make_controller([], hour=5, minute=45)
        controller.check_start_window()

    def test_start_guard_waits_boundedly_for_clock_synchronization(self):
        waits = []
        controller = LIFECYCLE.AzureVmLifecycle(
            clock=lambda: datetime(2026, 12, 10, 6, 0, tzinfo=LOCAL),
            clock_sync=lambda: False,
            sleeper=waits.append,
        )
        with self.assertRaises(LIFECYCLE.LifecycleError):
            controller.check_start_window()
        self.assertEqual(len(waits), 30)
        self.assertTrue(all(delay == 2 for delay in waits))

    def test_outside_window_stops_stack_before_requesting_deallocation(self):
        outcomes = initial_state_requests("deallocated")
        stopped = []
        controller, _ = self.make_controller(outcomes, service_command=stopped.append)
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "LoadState=not-found\nActiveState=inactive\n"
            self.assertEqual(controller.run_outside_window(), "deallocated")
        self.assertEqual(stopped, ["licitahub-compose.service", "licitahub-private-homologation.service"])

    def test_active_backup_is_deferred_before_the_hard_deadline(self):
        controller, transport = self.make_controller([], service_command=lambda _: None)
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "LoadState=loaded\nActiveState=active\n"
            self.assertEqual(controller.run_outside_window(), "backup-deferred")
        self.assertEqual(transport.calls, [])

    def test_unknown_backup_state_fails_closed(self):
        controller, transport = self.make_controller([], service_command=lambda _: None)
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "LoadState=loaded\nActiveState=unknown\n"
            with self.assertRaises(LIFECYCLE.LifecycleError):
                controller.run_outside_window()
        self.assertEqual(transport.calls, [])

    def test_backup_is_gracefully_stopped_at_the_maximum_deferral_deadline(self):
        outcomes = initial_state_requests() + [("POST", response({}, 202)), ("GET", state("deallocated"))]
        stopped = []
        controller, transport = self.make_controller(
            outcomes,
            hour=20,
            minute=15,
            service_command=stopped.append,
        )
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.side_effect = [
                type("Result", (), {"returncode": 0, "stdout": "LoadState=loaded\nActiveState=active\n"})(),
                type("Result", (), {"returncode": 0, "stdout": "LoadState=loaded\nActiveState=inactive\n"})(),
            ]
            self.assertEqual(controller.run_outside_window(), "deallocated")
        self.assertEqual(
            stopped,
            ["licitahub-backup.service", "licitahub-compose.service", "licitahub-private-homologation.service"],
        )
        self.assertEqual([call[0] for call in transport.calls].count("POST"), 1)

    def test_backup_stop_must_be_confirmed_before_stack_shutdown(self):
        stopped = []
        controller, transport = self.make_controller([], hour=20, minute=15, service_command=stopped.append)
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.side_effect = [
                type("Result", (), {"returncode": 0, "stdout": "LoadState=loaded\nActiveState=active\n"})(),
                type("Result", (), {"returncode": 0, "stdout": "LoadState=loaded\nActiveState=active\n"})(),
            ]
            with self.assertRaises(LIFECYCLE.LifecycleError):
                controller.run_outside_window()
        self.assertEqual(stopped, ["licitahub-backup.service"])
        self.assertEqual(transport.calls, [])

    def test_unsynchronized_clock_fails_before_network_or_backup_actions(self):
        actions = []
        controller, transport = self.make_controller(
            [], synchronized=False, network_guard=lambda: actions.append("guard")
        )
        with self.assertRaises(LIFECYCLE.LifecycleError):
            controller.run_outside_window()
        self.assertEqual(actions, ["guard"])
        self.assertEqual(transport.calls, [])

    def test_network_guard_failure_prevents_backup_and_deallocation(self):
        controller, transport = self.make_controller(
            [], network_guard=lambda: (_ for _ in ()).throw(OSError("synthetic firewall failure"))
        )
        with self.assertRaises(OSError):
            controller.run_outside_window()
        self.assertEqual(transport.calls, [])

    def test_compose_stop_failure_prevents_azure_deallocation(self):
        controller, transport = self.make_controller(
            [], service_command=lambda _: (_ for _ in ()).throw(LIFECYCLE.subprocess.CalledProcessError(1, "systemctl"))
        )
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "LoadState=not-found\nActiveState=inactive\n"
            with self.assertRaises(LIFECYCLE.subprocess.CalledProcessError):
                controller.run_outside_window()
        self.assertEqual(transport.calls, [])

    def test_compose_containers_still_running_prevents_azure_deallocation(self):
        stopped = []
        controller, transport = self.make_controller(
            [], service_command=stopped.append, containers_stopped=False
        )
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "LoadState=not-found\nActiveState=inactive\n"
            with self.assertRaises(LIFECYCLE.LifecycleError):
                controller.run_outside_window()
        self.assertEqual(stopped, ["licitahub-compose.service", "licitahub-private-homologation.service"])
        self.assertEqual(transport.calls, [])

    def test_docker_verification_failure_is_not_interpreted_as_empty_stack(self):
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 1
            run.return_value.stdout = ""
            with self.assertRaises(LIFECYCLE.LifecycleError):
                LIFECYCLE.AzureVmLifecycle._compose_containers_stopped()

    def test_docker_reports_running_compose_container(self):
        with patch.object(LIFECYCLE.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = "synthetic-container-id\n"
            self.assertFalse(LIFECYCLE.AzureVmLifecycle._compose_containers_stopped())

    def test_inside_window_does_not_call_azure_or_stop_services(self):
        stopped = []
        controller, transport = self.make_controller([], hour=12, minute=0, service_command=stopped.append)
        self.assertEqual(controller.run_outside_window(), "inside-window")
        self.assertEqual(stopped, [])
        self.assertEqual(transport.calls, [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
