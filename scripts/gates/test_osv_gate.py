"""Tests for the OSV gate (D-149): only the release runtime is taken; a known-vulnerable dependency is found."""
import pathlib
import tempfile
import os
import subprocess
import sys
import unittest

import osv_gate as gate


class OsvGateTest(unittest.TestCase):
    def test_only_the_release_runtime_is_shipped(self):
        entries = gate.shipped_entries()
        self.assertTrue(entries)
        self.assertFalse(any(e.startswith("org.robolectric:") for e in entries), "a test library is not shipped")
        self.assertFalse(any(e.startswith("com.android.tools.lint:") for e in entries), "lint is not shipped")

    def test_a_planted_vulnerable_dependency_is_found(self):
        tool = gate.scanner()
        if tool is None:
            self.skipTest("OSV-Scanner not installed here")
        with tempfile.TemporaryDirectory() as d:
            lock = pathlib.Path(d) / "gradle.lockfile"
            lock.write_text("io.netty:netty-handler:4.1.93.Final=releaseRuntimeClasspath\nempty=\n", encoding="utf-8")
            found, why = gate.scan(tool, [lock])
            if found < 0:
                self.skipTest(f"offline database not available: {why}")
            self.assertGreater(found, 0)

    def run_gate(self, env_extra: dict, *args) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as home:
            env = {"PATH": "/usr/bin:/bin", "HOME": home, "OSV_SCANNER": "/nonexistent", "PYTHONDONTWRITEBYTECODE": "1", **env_extra}
            return subprocess.run([sys.executable, "osv_gate.py", *args], cwd=pathlib.Path(__file__).parent,
                                  env=env, capture_output=True, text=True)

    def test_without_a_scanner_the_gate_says_skipped_and_passes(self):
        r = self.run_gate({})
        self.assertEqual(0, r.returncode)
        self.assertIn("SKIPPED", r.stdout)

    def test_strict_mode_turns_a_missing_scanner_into_a_failure(self):
        self.assertNotEqual(0, self.run_gate({"OSV_STRICT": "1"}).returncode)
        self.assertNotEqual(0, self.run_gate({}, "--strict").returncode)

    def test_strict_mode_turns_a_database_that_does_not_load_into_a_failure(self):
        with tempfile.TemporaryDirectory() as d:
            fake = pathlib.Path(d) / "osv-scanner"
            fake.write_text("#!/bin/sh\necho 'database download failed' >&2\nexit 127\n", encoding="utf-8")
            fake.chmod(0o755)
            self.assertNotEqual(0, self.run_gate({"OSV_SCANNER": str(fake), "OSV_STRICT": "1"}).returncode)
            relaxed = self.run_gate({"OSV_SCANNER": str(fake)})
            self.assertEqual(0, relaxed.returncode)
            self.assertIn("SKIPPED", relaxed.stdout)


if __name__ == "__main__":
    unittest.main()
