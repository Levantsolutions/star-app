"""Tests for the OSV gate (D-149): only the release runtime is taken; a known-vulnerable dependency is found."""
import pathlib
import tempfile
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


if __name__ == "__main__":
    unittest.main()
