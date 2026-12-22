"""Tests for the child-safety gate (G1): planted violations in a Kotlin source fail; safe code and comments pass."""
import pathlib
import tempfile
import unittest

import child_safety_gate as gate

PLANTED_SOURCE = '''
package com.starucation.app

// println(child) in a comment is not code
/* Log.d("x", pupil.name) inside a block comment
   is not code either */
class Leaky(private val context: Context) {
    fun send(child: Child) {
        Log.d("tag", child.name)
        val file = File(context.cacheDir, "report-${child.name}.pdf")
        builder.setContentTitle(child.name)
        api.call(ROUTE, token, query = "q=${child.name}")
        openInBrowser(context, origin + "/pupil/" + child.name)
    }
}
'''

SAFE_SOURCE = '''
package com.starucation.app

class Fine(private val context: Context) {
    fun keep() {
        val file = File(context.noBackupFilesDir, "secure")
        builder.setContentTitle(context.getString(R.string.new_notifications))
        api.call(ROUTE, token, query = "classId=${MobileApi.encodeQuery(classId)}")
        openInBrowser(context, "$origin/privacy")
    }
}
'''


class ChildSafetyGateTest(unittest.TestCase):
    def test_every_planted_violation_fails(self):
        problems = [p for _, _, p in gate.check_source(PLANTED_SOURCE)]
        for kind in ("logging", "file name", "notification", "URL query", "browser"):
            self.assertTrue(any(kind in p for p in problems), f"{kind} not caught: {problems}")

    def test_comments_are_not_code(self):
        lines = [n for n, _, _ in gate.check_source(PLANTED_SOURCE)]
        self.assertNotIn(4, lines)
        self.assertNotIn(5, lines)

    def test_safe_code_passes(self):
        self.assertEqual([], gate.check_source(SAFE_SOURCE))

    def test_the_self_test_passes(self):
        self.assertEqual([], gate.self_test())

    def test_an_allowance_needs_a_reason(self):
        with tempfile.TemporaryDirectory() as d:
            allow = pathlib.Path(d) / "allow.txt"
            allow.write_text("a.kt|File(dir, name)|\n", encoding="utf-8")
            saved = gate.ALLOW_FILE
            gate.ALLOW_FILE = allow
            try:
                _, problems = gate.allowances()
            finally:
                gate.ALLOW_FILE = saved
            self.assertTrue(problems)


if __name__ == "__main__":
    unittest.main()
