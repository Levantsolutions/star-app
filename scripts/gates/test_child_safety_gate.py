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
        for source in ('throw IllegalStateException("no slip for ${child.name}")', 'error("bad note $note")',
                       'require(ok) { "refused $reason" }', 'throw JsonShapeException("unknown pupil ${pupil.name}")',
                       'error("bad note " + note)', "throw IllegalStateException(child.name)",
                       'throw IllegalStateException("x" + child.name)', "require(ok) { child.name }",
                       'require(ok) { "a" + reason }', 'check(ok) { "bad ${a}" + b }', 'TODO("x $note")',
                       'Result.failure(IllegalStateException("$note"))',
                       'throw IllegalStateException(\n    "no slip for $note"\n)',
                       'child.name.let { throw JsonShapeException("bad $it") }',
                       'private fun bad(n: String): Nothing = error("x $n")',
                       'catch (e: X) { throw IllegalStateException("x $note") }',
                       'if (e::class == X::class) error("x $note")',
                       "throw IllegalArgumentException(message = note)", 'throw Error("x $note")',
                       'throw Throwable("x $note")',
                       'wire?.let { x }; child.name.let { throw JsonShapeException("bad $it") }',
                       'require(ok, { "x $note" })', 'require (ok) { "x $note" }',
                       'check(ok, lazyMessage = { "x $note" })',
                       "class Oops(message: String) : RuntimeException(message)",
                       'class Foo { fun f() = a ?: error("x $note") }',
                       'object Foo : Bar() { val x = a ?: IllegalStateException("$note") }',
                       'class ApiException(code: String, detail: String) : Exception("$code $detail")',
                       'throw ApiException("fixed", "x $note")',
                       'wire?.let { notes.forEach { throw JsonShapeException("bad $it") } }',
                       "class Oops(m: String = foo()) : RuntimeException(m)",
                       'wire?.let { notes.forEach { val s = "}"; throw JsonShapeException("bad $it") } }',
                       'x?.let { val s = "wire?.let {"; throw JsonShapeException("bad $it") }',
                       "throw object : RuntimeException(note) {}",
                       'constructor(m: String) : super("x $m")',
                       "constructor(m: String) : super(m + note)", "constructor(m: String) : super(m.toString())",
                       'x?.let { val s = "${"wire?.let {"}"; throw JsonShapeException("bad $it") }',
                       "x?.let { val c = '\"'; val d = \"wire?.let {\"; throw JsonShapeException(\"bad $it\") }",
                       'x?.let { val r = """a"wire?.let {"""; throw JsonShapeException("bad $it") }'):
            self.assertTrue(gate.exception_problems(source), source)

    def test_a_backtick_name_with_a_quote_keeps_the_same_finding_and_key(self):
        # D-203: a quote in a test's backtick name never opens a string, so the finding and its allow-list key are the
        # same as without the name.
        plain = 'fun f() { throw IllegalStateException("id=$id") }'
        named = 'fun `a"b`() { throw IllegalStateException("id=$id") }'
        self.assertEqual(gate.exception_problems(plain), gate.exception_problems(named))
        self.assertTrue(gate.exception_problems(named))
        # A bracket inside a backtick name does not end the message early: the whole message and its value are reported.
        cut = gate.exception_problems('throw IllegalStateException("a" + `n)x` + "$id")')
        self.assertEqual('IllegalStateException("a" + `n)x` + "$id")', cut[0][1])

    def test_the_line_checks_read_backtick_names_char_literals_and_strings_rightly(self):
        # D-210: each of these hid the call from the old quote counting or cut the line short; all are caught now.
        for line in (
            'fun `a"b`() { val f = File(dir, child.name) }',  # a quote in a backtick name
            "if (c == '\"') File(dir, child.name)",  # a quote char literal
            'val u = "see //here"; val f = File(dir, child.name)',  # a // inside a string
            'val u = "a /* b"; val f = File(dir, child.name)',  # a /* inside a string
            'val f = File(dir, "`${child.name}`")',  # backticks inside a string stay as written
        ):
            with self.subTest(line=line):
                self.assertTrue(any("file name" in p for _, _, p in gate.check_source(line + "\n")), line)

    def test_the_quote_count_follows_the_reading_of_strings(self):
        # D-210, from the cold review: an escaped backslash, a raw string's own quotes, and a line that starts inside a
        # raw string each hid a call from the quote counting, before and after the first version of this change.
        for line in (
            'val s = "\\\\"; val f = File(dir, child.name)',
            '"\\\\" \'"\' "a" File(dir, child.name)',
            'val s = """a"b"""; File(dir, child.name)',
            'val s = """a\n""".trim(); File(dir, child.name)',
            'val s = """a\nb""" \'"\' File(dir, child.name)',
        ):
            with self.subTest(line=line):
                self.assertTrue(any("file name" in p for _, _, p in gate.check_source(line)), line)

    def test_a_line_inside_a_template_counts_every_open_string(self):
        # D-210, from the re-verifier: a template's code spanning lines, with or without a raw string in it.
        for src in (
            'val s = "${\n a } \\\\" ; File(dir, child.name)',
            'val s = "${ """a\nb""" }" ; File(dir, child.name)',
            'val s = """${\n a }""" ; File(dir, child.name)',
        ):
            with self.subTest(src=src):
                self.assertTrue(any("file name" in p for _, _, p in gate.check_source(src)), src)

    def test_code_on_a_line_that_starts_inside_a_template_is_read_as_code(self):
        # D-210, from the third re-verifier: such a line is read both ways, and every finding kept.
        for src in ('val s = "${\n  File(dir, child.name)\n}"', 'val s = """${\n  openInBrowser(c, url)\n}"""',
                    'val s = "${ f(\n  File(dir, child.name)) }"'):
            with self.subTest(src=src):
                self.assertTrue(gate.check_source(src), src)

    def test_a_comment_spanning_lines_inside_a_template_keeps_the_count(self):
        src = 'val s = """${ /* a\n b */ x }\nmore\n""" ; File(dir, child.name)'
        self.assertTrue(any("file name" in p for _, _, p in gate.check_source(src)))

    def test_a_raw_string_ending_in_extra_quotes_closes_once(self):
        for src in ('val s = """a"""" ; File(dir, child.name)', 'val s = """a""""" ; File(dir, child.name)'):
            with self.subTest(src=src):
                self.assertTrue(gate.check_source(src), src)

    def test_lines_after_a_newline_in_a_char_literal_or_comment_keep_their_count(self):
        for src in ("val c = \'\n\'\nval s = \"\"\"x\ny\"\"\" ; File(dir, child.name)",
                    'val a = /* x\n */ 1\nval s = """x\ny""" ; File(dir, child.name)'):
            with self.subTest(src=src):
                self.assertTrue(any("file name" in p for _, _, p in gate.check_source(src)), src)

    def test_the_second_reading_takes_text_inside_a_raw_string_for_text(self):
        src = 'val s = """a\nFile(dir, child.name)\n"""\n'
        self.assertEqual([], gate.view_line_checks(src))
        self.assertEqual(gate.main_line_checks(src), gate.check_source(src))

    def test_the_reading_before_is_kept_exactly(self):
        # D-210 (fresh cold review): the never-weaker rule rests on `main_line_checks` being the reading before, as it
        # was on main before D-210 (96fa61d7, `check_source`). Its body is pinned; a change to it fails here first.
        import hashlib
        import inspect
        src = inspect.getsource(gate.main_line_checks)
        body = src[src.index("    out = []"):]
        self.assertEqual("7625b81e92ff50b6197eb845d8efe621e1d67519378fce1a6818de1a5c46b864",
                         hashlib.sha256(body.encode()).hexdigest())

    def test_the_reader_splits_a_calls_arguments_on_code_only(self):
        # D-216: a comma or bracket inside a string in a template no longer splits or ends a call's arguments.
        src = 'val f = File(dir, "${f("a,b")}" + child.name)'
        two = set(gate.main_line_checks(src)) | set(gate.view_line_checks(src))
        self.assertFalse(any("file name" in p for _, _, p in two), "the two readings miss it (the comma in the string)")
        self.assertTrue(any("file name" in p for _, _, p in gate.check_source(src)))
        for src in ('openInBrowser(c, "${f("a, b")}" + url)', 'n.setContentText("${f(")")}" + name)'):
            with self.subTest(src=src):
                found = [p for _, _, p in gate.reader_line_checks(src)]
                self.assertEqual(1, len(found), found)
                self.assertTrue(found[0].endswith('"${f("a, b")}" + url') or found[0].endswith('"${f(")")}" + name'), found)

    def test_the_reader_never_takes_text_for_a_call(self):
        self.assertEqual([], gate.reader_line_checks('val s = "File(dir, child.name)"\nval t = """\nopenInBrowser(c, url)\n"""\n'))

    def test_the_reader_adds_nothing_when_it_loses_a_line(self):
        real = gate.code_only
        gate.code_only = lambda text: real(text).replace("\n", "", 1)
        try:
            self.assertEqual([], gate.reader_line_checks("val a = 1\nval f = File(dir, child.name)\n"))
        finally:
            gate.code_only = real

    def test_never_weaker_than_the_reading_before(self):
        # D-210 (the liaison): whatever the reading before flags is still flagged, line, key and finding alike. A line
        # that only the reading before catches (a call in a template's code on the line that opens it):
        src = '`a"b` if (a) b else c "\\\\$x$${ n.setContentText(name)\n}"'
        self.assertTrue(gate.main_line_checks(src))
        self.assertFalse(gate.view_line_checks(src))
        self.assertTrue(set(gate.main_line_checks(src)) <= set(gate.check_source(src)))
        # And over generated sources: strings, raw strings, templates over lines, comments, char literals, names.
        import random
        rnd = random.Random(210)
        parts = ['"a"', '"${', '}"', '"""', '"\\\\"', "'\"'", '`a"b`', "/* c */", "// c\n", "\n", "${ x }", '"//"',
                 "File(dir, child.name)", "n.setContentText(name)", "openInBrowser(c, url)", "Log.d(TAG, x)"]
        for _ in range(3000):
            text = " ".join(rnd.choice(parts) for _ in range(rnd.randint(1, 8)))
            with self.subTest(text=text):
                self.assertTrue(set(gate.main_line_checks(text)) <= set(gate.check_source(text)))

    def test_the_second_reading_skips_a_call_in_a_comment_after_code(self):
        # The gate keeps the first reading's findings too, so main's false positive here stays (the liaison, D-210).
        src = "foo() /* File(dir, child.name) */\nbar() // File(dir, child.name)\n"
        self.assertEqual([], gate.view_line_checks(src))
        self.assertEqual(gate.main_line_checks(src), gate.check_source(src))

    def test_line_numbers_and_keys_are_the_lines_as_written(self):
        src = "/* a\n   b */\nfun `x\"`() {\n    val f = File(dir, child.name)\n}\n"
        self.assertEqual([(4, "val f = File(dir, child.name)")], [(n, line) for n, line, _ in gate.check_source(src)])

    def test_the_line_checks_fail_closed_when_the_reading_loses_a_line(self):
        real = gate.line_views
        gate.line_views = lambda text: tuple(v[1:] for v in real(text))
        try:
            found = gate.check_source("// File(dir, child.name)\nval x = 1\n")
        finally:
            gate.line_views = real
        self.assertTrue(found, "every line is checked as written, the comment too")

    def test_url_text_on_a_line_inside_a_string_is_still_read(self):
        # D-222's review (parked): the URL checks read the line's text and need the string's opening quote, which only
        # the line views put on a line that starts inside a string. Pinned here, so main's union can never lose it.
        cases = [
            'val q = """\n    |search=${child.name}&x=1\n""".trimMargin()',
            'val u = """\n    https://x/y?name=${child.name}\n"""',
            'val u = "https://x?id=${\n    id}&name=${child.name}"',
            'val u = """\n  /pupils?search=$typed\n"""',
        ]
        for src in cases:
            with self.subTest(src=src):
                found = [p for _, _, p in gate.check_source(src)]
                self.assertTrue(any(p.startswith("URL query value") for p in found), found)

    def run_main(self, module, root, files):
        """[module]'s main over [files] alone, read from [root] (a tree outside the repository) with an empty allow
        list: its exit code (None when it returns) and its output."""
        import contextlib
        import io
        import sys
        import common
        empty = root / "empty-allow.txt"
        empty.write_text("", encoding="utf-8")
        saved = module.tracked_files, sys.argv, common.ROOT, gate.ALLOW_FILE
        module.tracked_files, sys.argv, common.ROOT, gate.ALLOW_FILE = (lambda: [root / f for f in files]), ["gate"], root, empty
        if hasattr(module, "TOML"):  # the privacy gate's own files: minimal copies in the tree, not the repository's (round 5)
            (root / "min").mkdir(exist_ok=True)
            for name, text in (("libs.versions.toml", "[libraries]\n"), ("approved.txt", ""), ("permissions.txt", "")):
                (root / "min" / name).write_text(text, encoding="utf-8")
            paths = module.TOML, module.APPROVED, module.PERMISSIONS
            module.TOML, module.APPROVED, module.PERMISSIONS = root / "min/libs.versions.toml", root / "min/approved.txt", root / "min/permissions.txt"
        out, code = io.StringIO(), None
        try:
            with contextlib.redirect_stdout(out):
                try:
                    module.main()
                except SystemExit as e:
                    code = e.code
        finally:
            module.tracked_files, sys.argv, common.ROOT, gate.ALLOW_FILE = saved
            if hasattr(module, "TOML"):
                module.TOML, module.APPROVED, module.PERMISSIONS = paths
        return code, out.getvalue()

    def test_a_file_that_is_not_utf8_fails_both_gates(self):
        # Review R3: kotlinc can compile a file that is not UTF-8; read as empty, its leak passed both gates. Each case
        # tracks one file alone, in a tree outside the repository (the demo folder is packaged), with an empty allow
        # list, so the gate fails on that file's finding and nothing else (D-246 review).
        import privacy_gate
        leak = 'fun f() { Log.d("t", child.name) } // caf\xe9'
        cases = (  # (file, bytes, the gates that read it)
            ("androidApp/src/main/Leak.kt", leak.encode("latin-1"), (gate, privacy_gate)),
            ("build.gradle.kts", 'implementation("com.mixpanel.android:mixpanel-android:7.0") // caf\xe9'.encode("latin-1"), (privacy_gate,)),
            ("shared/demo/cards.json", '{"card": "4242 4242 4242 4242", "note": "caf\xe9"}'.encode("latin-1"), (privacy_gate,)),
            ("androidApp/app.gradle.kts", "val a = 1 // caf\xe9".encode("latin-1"), (privacy_gate,)),  # two loops read it
        )
        for name, data, readers in cases:
            for module in (gate, privacy_gate):
                with self.subTest(file=name, gate=module.__name__), tempfile.TemporaryDirectory() as d:
                    root = pathlib.Path(d)
                    (root / name).parent.mkdir(parents=True, exist_ok=True)
                    (root / name).write_bytes(data)
                    code, out = self.run_main(module, root, [name])
                    if module in readers:
                        self.assertEqual(1, code, out)
                        self.assertEqual(1, out.count(f"{name}: the gate cannot read it as UTF-8 text"), out)
                        self.assertEqual(1, out.count("\n  - "), out)  # that finding alone
                    else:
                        self.assertIsNone(code, out)
        for module, finding in ((gate, "Leak.kt:1: logging"), (privacy_gate, "Leak.kt: logging in app code")):
            with self.subTest(control=module.__name__), tempfile.TemporaryDirectory() as d:
                root = pathlib.Path(d)
                self.assertEqual((None, f"{module.__name__.replace('_gate', '').replace('_', '-').capitalize()} gate: passed\n"),
                                 self.run_main(module, root, []))  # nothing tracked: the gate passes
                (root / "androidApp/src/main").mkdir(parents=True)
                (root / "androidApp/src/main/Leak.kt").write_text(leak, encoding="utf-8")  # the same leak, as UTF-8
                code, out = self.run_main(module, root, ["androidApp/src/main/Leak.kt"])
                self.assertEqual(1, code, out)
                self.assertIn(finding, out)
                self.assertNotIn("UTF-8 text", out)

    def test_an_unreadable_path_is_a_finding_and_a_missing_one_is_not(self):
        # D-246 review: a tracked file deleted in the worktree, or a dangling link, has nothing to read (no finding); a
        # folder in a file's place cannot be read as text (a finding); the same card twice is two findings.
        import privacy_gate
        for module in (gate, privacy_gate):
            with self.subTest(gate=module.__name__), tempfile.TemporaryDirectory() as d:
                root = pathlib.Path(d)
                (root / "androidApp/src/main/Dir.kt").mkdir(parents=True)
                (root / "androidApp/src/main/Link.kt").symlink_to(root / "nowhere.kt")
                self.assertEqual((None, f"{'Child-safety' if module is gate else 'Privacy'} gate: passed\n"),
                                 self.run_main(module, root, ["androidApp/src/main/Gone.kt", "androidApp/src/main/Link.kt"]))
                code, out = self.run_main(module, root, ["androidApp/src/main/Dir.kt"])
                self.assertEqual(1, code, out)
                self.assertIn("Dir.kt: the gate cannot read it as UTF-8 text", out)
        for name in ("two.json", "the gate cannot read it as UTF-8 text.json"):  # its name holding the finding's words too
            with self.subTest(name=name), tempfile.TemporaryDirectory() as d:
                root = pathlib.Path(d)
                (root / "shared/demo").mkdir(parents=True)
                (root / "shared/demo" / name).write_text('{"a": "4242 4242 4242 4242", "b": "4242 4242 4242 4242"}', encoding="utf-8")
                code, out = self.run_main(privacy_gate, root, ["shared/demo/" + name])
                self.assertEqual(1, code, out)
                self.assertEqual(2, out.count(f"{name}: looks like a card number"), out)

    def test_the_allow_list_not_utf8_is_a_finding_and_missing_is_empty(self):
        with tempfile.TemporaryDirectory() as d:
            saved = gate.ALLOW_FILE
            try:
                gate.ALLOW_FILE = pathlib.Path(d) / "missing.txt"
                self.assertEqual(({}, []), gate.allowances())
                gate.ALLOW_FILE = pathlib.Path(d) / "allow.txt"
                gate.ALLOW_FILE.write_bytes("a.kt|x|caf\xe9".encode("latin-1"))
                self.assertEqual(({}, ["config/child-safety-allow.txt: the gate cannot read it as UTF-8 text; save it as UTF-8 "
                                       "(fail closed)"]), gate.allowances())
            finally:
                gate.ALLOW_FILE = saved

    def test_a_json_reader_may_name_its_field(self):
        for source in ('throw JsonShapeException("missing string \'$name\'")',
                       'wire?.let { EventResponse.of(it) ?: throw JsonShapeException("unknown response \'$it\'") }',
                       'error("no store")', 'Modifier.semantics {\n    if (bad) error(tooShort)\n}',
                       "class JsonShapeException(message: String) : IllegalArgumentException(message)",
                       "} catch (e: IllegalStateException) {",
                       "data class Error(val error: ApiError) : ApiResult<Nothing>",
                       "class JsonShapeException(message: String) : IllegalArgumentException(message)",
                       'class Gone : GeneralSecurityException("the app lock key can no longer be used")',
                       'class NetworkUnavailable(cause: Throwable? = null) : Exception("network unavailable", cause)',
                       "catch (ignored: IllegalArgumentException) { throw JsonShapeException(name) }",
                       "class FooException(m: String?) : RuntimeException(m)",
                       'class FooException(m: String = "x") : RuntimeException(m)',
                       "constructor(m: String) : super(m)", "constructor(a: Int) : this(a, 0)",
                       "val c = '}'; throw IllegalStateException(\"fixed\")",
                       'val s = "${"}"}"; throw IllegalStateException("fixed")',
                       'class FooException(m: String = "{") : RuntimeException(m)'):
            self.assertEqual([], gate.exception_problems(source), source)

    def test_a_data_class_with_a_name_needs_its_own_to_string(self):
        for source in ("data class Pupil(val id: String, val note: String?)\n",
                       "data class Pupil(var name: String)\n",
                       "data class Pupil internal constructor(val name: String)\n",
                       "data class Lesson(val teacher: String?)\n",
                       "data class Class(val teachers: List<String>)\n",
                       "data class Pupil(val id: String) // { not a body\ndata class Other(val name: String)\n"):
            self.assertTrue(gate.data_class_problems(source), source)
        multi = "data class Pupil(\n    val id: String,\n    val childName: String,\n) : Thing\n"
        self.assertEqual(1, gate.data_class_problems(multi)[0][0])
        for source in ('data class Pupil(val id: String, val name: String) {\n    override fun toString() = "Pupil($id)"\n}\n',
                       'data class Pupil(val name: String) : A,\n    B {\n    override fun toString() = "Pupil"\n}\n',
                       "data class Range(val from: Int, val to: Int)\n"):
            self.assertEqual([], gate.data_class_problems(source), source)

    def test_an_allowance_ends_when_the_declaration_changes(self):
        before = gate.data_class_problems("data class Timetable(\n    val name: String?,\n)\n")[0][1]
        after = gate.data_class_problems("data class Timetable(\n    val name: String?,\n    val note: String?,\n)\n")[0][1]
        self.assertNotEqual(before, after)

if __name__ == "__main__":
    unittest.main()
