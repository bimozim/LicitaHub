#!/usr/bin/env python3
"""Local tests for ingress and IMDS filtering; no host firewall is changed."""

from __future__ import annotations

import importlib.util
import pathlib
import subprocess
import unittest
from datetime import datetime
from zoneinfo import ZoneInfo


SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "azure-vm-network-guard.py"
SPEC = importlib.util.spec_from_file_location("azure_vm_network_guard", SCRIPT)
GUARD = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(GUARD)

LOCAL = ZoneInfo("America/Campo_Grande")


class FakeFirewall:
    def __init__(self):
        self.rules = set()
        self.raw_rules = set()
        self.operations = []

    def verify_chain(self):
        self.operations.append("verify-docker-user")
        return None

    def ensure_drop(self, rule):
        self.operations.append(("docker-drop", rule))
        self.rules.add(rule)

    def remove_drop(self, rule):
        self.operations.append(("docker-remove", rule))
        self.rules.discard(rule)

    def ensure_raw_drop(self, rule):
        self.operations.append(("raw-drop", rule))
        self.raw_rules.add(rule)

    def remove_raw_drop(self, rule):
        self.operations.append(("raw-remove", rule))
        self.raw_rules.discard(rule)

    def early_lockdown(self):
        self.raw_rules.update({GUARD.RAW_IMDS_RULE, GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE})


class AzureVmNetworkGuardTests(unittest.TestCase):
    def make_guard(self, *, hour=12, minute=0, enabled=True, synchronized=True, healthy=True):
        firewall = FakeFirewall()
        health_calls = []

        def health():
            health_calls.append(True)
            return healthy

        guard = GUARD.AzureVmNetworkGuard(
            enabled,
            firewall=firewall,
            clock=lambda: datetime(2026, 12, 10, hour, minute, tzinfo=LOCAL),
            clock_sync=lambda: synchronized,
            compose_healthy=health,
        )
        return guard, firewall, health_calls

    def test_opens_only_during_window_after_all_health_checks(self):
        guard, firewall, health_calls = self.make_guard(hour=6, minute=1)
        self.assertEqual(guard.reconcile(), "open")
        self.assertEqual(len(health_calls), 1)
        self.assertIn(GUARD.IMDS_RULE, firewall.rules)
        self.assertIn(GUARD.RAW_IMDS_RULE, firewall.raw_rules)
        self.assertNotIn(GUARD.RAW_HTTP_RULE, firewall.raw_rules)
        self.assertNotIn(GUARD.RAW_HTTPS_RULE, firewall.raw_rules)
        self.assertIn("--dst-type", GUARD.RAW_HTTP_RULE)
        self.assertIn("LOCAL", GUARD.RAW_HTTP_RULE)

    def test_bootstrap_before_six_keeps_http_and_https_closed(self):
        guard, firewall, health_calls = self.make_guard(hour=5, minute=45)
        self.assertEqual(guard.reconcile(), "closed-window")
        self.assertEqual(health_calls, [])
        self.assertEqual(firewall.rules, {GUARD.IMDS_RULE})
        self.assertTrue({GUARD.RAW_IMDS_RULE, GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE} <= firewall.raw_rules)

    def test_close_at_twenty_and_later(self):
        for hour, minute in ((20, 0), (20, 1)):
            with self.subTest(hour=hour, minute=minute):
                guard, firewall, _ = self.make_guard(hour=hour, minute=minute)
                self.assertEqual(guard.reconcile(), "closed-window")
                self.assertIn(GUARD.RAW_HTTP_RULE, firewall.raw_rules)
                self.assertIn(GUARD.RAW_HTTPS_RULE, firewall.raw_rules)

    def test_unsynchronized_clock_keeps_ingress_closed(self):
        guard, firewall, health_calls = self.make_guard(synchronized=False)
        self.assertEqual(guard.reconcile(), "closed-clock")
        self.assertEqual(health_calls, [])
        self.assertEqual(firewall.rules, {GUARD.IMDS_RULE})
        self.assertTrue({GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE} <= firewall.raw_rules)

    def test_unhealthy_compose_keeps_ingress_closed(self):
        guard, firewall, _ = self.make_guard(healthy=False)
        self.assertEqual(guard.reconcile(), "closed-unhealthy")
        self.assertEqual(firewall.rules, {GUARD.IMDS_RULE})
        self.assertTrue({GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE} <= firewall.raw_rules)

    def test_disabled_public_ingress_never_opens(self):
        guard, firewall, health_calls = self.make_guard(enabled=False)
        self.assertEqual(guard.reconcile(), "closed-disabled")
        self.assertEqual(health_calls, [])
        self.assertEqual(firewall.rules, {GUARD.IMDS_RULE})

    def test_imds_is_blocked_even_while_public_ingress_is_open(self):
        guard, firewall, _ = self.make_guard()
        self.assertEqual(guard.reconcile(), "open")
        self.assertIn(GUARD.IMDS_RULE, firewall.rules)
        self.assertIn(GUARD.RAW_IMDS_RULE, firewall.raw_rules)

    def test_early_lockdown_installs_raw_rules_without_docker_chain(self):
        firewall = FakeFirewall()
        firewall.early_lockdown()
        self.assertEqual(
            firewall.raw_rules,
            {GUARD.RAW_IMDS_RULE, GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE},
        )
        self.assertEqual(firewall.rules, set())

    def test_real_firewall_adapter_places_early_drop_rules_in_raw_prerouting(self):
        calls = []

        def runner(command, **kwargs):
            calls.append(command)
            return subprocess.CompletedProcess(command, 1 if "-C" in command else 0)

        firewall = GUARD.IptablesFirewall(runner=runner)
        firewall.early_lockdown()
        self.assertEqual(len(calls), 6)
        self.assertTrue(all(command[3:6] == ["-t", "raw", "-C"] or command[3:6] == ["-t", "raw", "-I"] for command in calls))
        self.assertTrue(all("PREROUTING" in command for command in calls))
        self.assertTrue(any("169.254.169.254/32" in command for command in calls))

    def test_firewall_exception_keeps_early_ingress_drops_installed(self):
        class FailingHealthGuard(GUARD.AzureVmNetworkGuard):
            def __init__(self, firewall):
                super().__init__(
                    True,
                    firewall=firewall,
                    clock=lambda: datetime(2026, 12, 10, 12, 0, tzinfo=LOCAL),
                    clock_sync=lambda: True,
                    compose_healthy=self.fail_health,
                )

            @staticmethod
            def fail_health():
                raise OSError("synthetic health check failure")

        firewall = FakeFirewall()
        with self.assertRaises(OSError):
            FailingHealthGuard(firewall).reconcile()
        self.assertTrue({GUARD.RAW_IMDS_RULE, GUARD.RAW_HTTP_RULE, GUARD.RAW_HTTPS_RULE} <= firewall.raw_rules)
        self.assertEqual(firewall.rules, {GUARD.IMDS_RULE})


if __name__ == "__main__":
    unittest.main(verbosity=2)
