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

    def test_a_value_in_an_exception_message_fails(self):
        for line in ('throw IllegalStateException("no slip for ${child.name}")', 'error("bad note $note")',
                     'require(ok) { "refused $reason" }', 'throw JsonShapeException("unknown pupil ${pupil.name}")'):
            self.assertTrue(gate.exception_message_problems(line), line)

    def test_a_json_reader_may_name_its_field(self):
        self.assertEqual([], gate.exception_message_problems('throw JsonShapeException("missing string \'$name\'")'))

    def test_a_data_class_with_a_name_needs_its_own_to_string(self):
        self.assertTrue(gate.data_class_problems("data class Pupil(val id: String, val note: String?)\n"))
        multi = "data class Pupil(\n    val id: String,\n    val childName: String,\n) : Thing\n"
        self.assertEqual(1, gate.data_class_problems(multi)[0][0])
        fixed = 'data class Pupil(val id: String, val name: String) {\n    override fun toString() = "Pupil($id)"\n}\n'
        self.assertEqual([], gate.data_class_problems(fixed))
        self.assertEqual([], gate.data_class_problems("data class Range(val from: Int, val to: Int)\n"))


if __name__ == "__main__":
    unittest.main()
