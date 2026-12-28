"""Tests for the child-safety gate (G1): planted violations in a Kotlin source fail; safe code and comments pass."""
import itertools
import os
import pathlib
import random
import sys
import tempfile
import time
import unittest

import child_safety_gate as gate


def least_time(run, bound: float = 1.5, tries: int = 5) -> float:
    """The least of up to [tries] wall-clock timings of [run], stopping at the first under [bound]: the same verdict as
    the best of them, as a busy machine can slow one timing (D-274, item 5); the inputs and bounds are unchanged.
    D-275: five tries, as a slow spell of the host once outlasted three (main's code took as long)."""
    best = float("inf")
    for _ in range(tries):
        began = time.monotonic()
        run()
        best = min(best, time.monotonic() - began)
        if best < bound:
            break
    return best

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

    def test_text_inside_a_raw_string_is_text(self):
        # D-222: the reader is the only reading, so a call written in a string's text is never taken for code (main's
        # pinned reading, retired here, flagged this line).
        self.assertEqual([], gate.check_source('val s = """a\nFile(dir, child.name)\n"""\n'))

    def test_the_reader_splits_a_calls_arguments_on_code_only(self):
        # D-216: a comma or bracket inside a string in a template no longer splits or ends a call's arguments (the two
        # readings retired by D-222 missed this file name, as the comma in the string split the call).
        src = 'val f = File(dir, "${f("a,b")}" + child.name)'
        self.assertTrue(any("file name" in p for _, _, p in gate.check_source(src)))
        for src in ('openInBrowser(c, "${f("a, b")}" + url)', 'n.setContentText("${f(")")}" + name)'):
            with self.subTest(src=src):
                found = [p for _, _, p in gate.check_source(src)]
                self.assertEqual(1, len(found), found)
                self.assertTrue(found[0].endswith('"${f("a, b")}" + url') or found[0].endswith('"${f(")")}" + name'), found)

    def test_the_reader_never_takes_text_for_a_call(self):
        self.assertEqual([], gate.check_source('val s = "File(dir, child.name)"\nval t = """\nopenInBrowser(c, url)\n"""\n'))

    def test_a_source_the_reader_cannot_read_as_kotlin_fails_where_it_began(self):
        # D-240 review: states compiling Kotlin never reaches fail the file (fail closed), at the line where they began;
        # before, a guard compared line counts, which no real fault could change.
        for src, line, what in (
            ('val a = 1\nval s = "abc\nFile(dir, child.name)"\n', 2, "a line break inside a one-quote string"),
            ('val a = 1\n/* x\nFile(dir, child.name)\n', 2, "the file ends inside a block comment"),
            ('val s = """abc\nFile(dir, child.name)\n', 1, "the file ends inside a raw string"),
            ('val s = "${ f(\n  a\n', 1, "the file ends inside a string"),
        ):
            with self.subTest(src=src):
                faults = [(n, p) for n, _, p in gate.check_source(src) if p.startswith("the reader cannot read")]
                self.assertEqual(1, len(faults), faults)
                self.assertEqual(line, faults[0][0])
                self.assertIn(what, faults[0][1])
        for src in ('val s = "${\n a }"', 'val s = """a\nb"""', '/* a /* b */\n c */', "val c = '\"'", 'val s = "$`a"b` x"'):
            with self.subTest(src=src):
                self.assertEqual([], gate.reading_faults(src))

    def test_a_short_template_with_a_backtick_name_is_one_token(self):
        # D-240 review, W1/R1: `$` and a backtick name holding `"`, `${` or `"""` read as one template, so the reader
        # stays in step; the leaks on that line and after it are found (main's line readings found them).
        cases = [
            ('fun f(): String {\n    var out = ""\n    for (`pupil"` in items) {\n        out += "Roll $`pupil"`"\n    }\n'
             '    builder.setContentTitle(child.name)\n    return out\n}\n', [(6, "notification")]),
            ('fun f() {\n    val `a"b` = 1\n    val s = "x$`a"b`y"\n    builder.setContentTitle(child.name)\n'
             '    val f = File(dir, child.name)\n    openInBrowser(ctx, origin + "/p/" + child.name)\n'
             '    val u = "https://x/y?name=${child.name}"\n    val glob = "/*"\n    Log.d(TAG, child.name)\n}\n',
             [(4, "notification"), (5, "file name"), (6, "browser"), (7, "URL query"), (9, "logging")]),
            ('val `a${` = 1\nval tag = "$`a${`"\nbuilder.setContentTitle(pupilName)\nval f = File(context.cacheDir, pupilName + ".pdf")\n',
             [(3, "notification"), (4, "file name")]),
            ('val t = """raw $`a"""b` text"""; File(dir, child.name)\nn.setContentText(name)\n', [(1, "file name"), (2, "notification")]),
            ("val t = \"$`it's`\"; File(dir, child.name)\n", [(1, "file name")]),
            ('val t = "$`a}b`"; File(dir, child.name)\n', [(1, "file name")]),
            ('val t = "$`a//b`"; File(dir, child.name)\n', [(1, "file name")]),
            ('val t = "$`a/*b`"; File(dir, child.name)\nn.setContentText(name)\n', [(1, "file name"), (2, "notification")]),
        ]
        for src, expected in cases:
            with self.subTest(src=src):
                found = gate.check_source(src)
                self.assertEqual([], [f for f in found if f[2].startswith("the reader cannot read")])
                for line, check in expected:
                    self.assertTrue(any(n == line and p.lower().startswith(check.lower()) for n, _, p in found), (line, check, found))

    def test_a_shebang_first_line_is_a_comment(self):
        # D-240 review, R2: Kotlin accepts `#!` at the very start of a file; `#!.../*` or `#!"` must open nothing.
        for first in ("#!/usr/bin/env -S kotlin -cp lib/*", "#!/*", '#!"'):
            with self.subTest(first=first):
                src = first + "\nbuilder.setContentTitle(child.name)\nval f = File(dir, child.name)\n"
                found = gate.check_source(src)
                self.assertEqual([(2, "notification"), (3, "file name")],
                                 [(n, p.split()[0].replace("file", "file name")) for n, _, p in found if not p.startswith("the reader")])
                self.assertEqual([], gate.reading_faults(src))
        self.assertTrue(gate.reading_faults('val a = 1\n#!/*\nx'), "only the first line can be a shebang")

    def test_a_byte_order_mark_before_a_shebang_keeps_it_a_comment(self):
        # D-240 re-verification, high: Kotlin strips a byte-order mark, then reads the shebang; read as code, `#!/*`,
        # `#!"` or `#!"""` hid every leak after it (and a later `*/` closed the false comment, with no fault).
        body = ('package a\nimport java.io.File\nfun f(dir: File, pupilName: String): File {\n    Log.d("probe", pupilName)\n'
                '    return File(dir, pupilName)\n}\n// end of the probe */\n')
        for first in ("#!/usr/bin/env -S kotlin -cp lib/*", "#!/*", '#!"', '#!"""'):
            with self.subTest(first=first):
                src = "\ufeff" + first + "\n" + body
                self.assertEqual([], gate.reading_faults(src))
                self.assertEqual([(5, "logging"), (6, "file name")],
                                 [(n, "file name" if p.startswith("file name") else p.split()[0]) for n, _, p in gate.check_source(src)])
        # Every later line ends in `// \`: read as code, the shebang's `"\` would open a string that runs to the end.
        src = ('\ufeff#!/usr/bin/env kotlin "\\\nfun f(dir: java.io.File, pupil: P): String { // \\\n'
               '    builder.setContentTitle(pupil.name) // \\\n    val f = java.io.File(dir, pupil.name) // \\\n    return f.path // "\n}\n')
        self.assertEqual([], gate.reading_faults(src))
        self.assertEqual([3, 4], [n for n, _, _ in gate.check_source(src)])
        # A clean file with a mark and a shebang: no fault (a `-cp lib/*` read as code once gave "ends inside a comment").
        for src in ("\ufeff#!/usr/bin/env -S kotlin -cp lib/*\nfun f() = 1\n", "\ufefffun f() = 1\n"):
            with self.subTest(src=src):
                self.assertEqual([], gate.reading_faults(src))
                self.assertEqual([], gate.check_source(src))
                self.assertEqual(len(src), len(gate.code_only(src)))
                self.assertEqual(len(src), len(gate.strings_blanked(src)))
        self.assertEqual(" " * 8 + "\nx", gate.strings_blanked('\ufeff#!/a/*"\nx'), "strings_blanked reads the same lead")

    def test_an_escaped_line_break_in_a_one_quote_string_is_a_fault(self):
        # D-240 re-verification, medium: `\` then a line break was taken as one escape, so the fault never fired.
        self.assertEqual([(1, "a line break inside a one-quote string")],
                         gate.reading_faults('val s = "abc\\\nFile(dir, child.name)"\n'))
        self.assertEqual([], gate.reading_faults('val s = """abc\\\nx"""\n'), "a raw string may hold one")

    def test_the_reader_keeps_step_where_mutants_lost_it(self):
        # D-240 re-verification: each case kills a mutant of the reader that survived (N06 to N34).
        found = lambda src: [(n, p.split(" not ")[0]) for n, _, p in gate.check_source(src)]
        self.assertEqual([(3, "file name")], found('val t = """$`a\n""" + "`"\nFile(dir, child.name) // """\n'))  # N06
        for name in ("a,", "a)"):  # N12: a backtick name in a short template never ends or splits a call
            with self.subTest(name=name):
                src = 'val f = File(dir, "$`%s`" + child.name)\n' % name
                problems = [p for _, _, p in gate.check_source(src)]
                self.assertTrue(any(p.startswith("file name") and "child.name" in p for p in problems), problems)
        for src, lines in (('val s = "${ "a\nFile(dir, child.name)\n" }"\n', [1]),  # N29
                           ('val s = "a${\n    1\n}b\n', [1]),  # N21
                           ('val a = "x\n"\nval b = 1\n/* y\n', [1, 4])):  # N31
            with self.subTest(src=src):
                self.assertEqual(lines, sorted({n for n, _ in gate.reading_faults(src)}))
                self.assertEqual(lines, sorted({n for n, _, p in gate.check_source(src) if p.startswith(gate.FAULT)}))
        faults = gate.check_source('val a = """x\nval b = 1\n')  # N34: a fault's key is its own line's text
        self.assertEqual([(1, 'val a = """x')], [(n, key) for n, key, _ in faults])

    def test_round_4_backtick_text_unicode_names_and_pins(self):
        flagged = lambda src: [p for _, _, p in gate.check_source(src) + gate.exception_problems(src)]
        # A1: backtick text that is no plain name stays as written, so no safe pattern takes it for code; an escaped
        # dollar before it is plain text in Kotlin, and the template inside is real (each compiles with kotlinc 2.0.21).
        for src in ('val f = File(dir, "$`stableHash($p)`.pdf")', 'val f = File(dir, "\\$`stableHash($p)`.pdf")',
                    'val f = File(dir, "\\$`file(${pupil.name}).name`.pdf")',
                    'val f = File.createTempFile("\\$`stableHash($p)`", ".pdf", dir)',
                    'val f = java.io.File(dir, "\\$`target($pupil).name`")',
                    'val part = Multipart.singleFile("file", "\\$`stableHash($p)`.pdf", bytes, mime)',
                    'val part = FilePart("\\$`stableHash($p)`.pdf", mime, bytes)',
                    # A1b: padded or expression forms, each a value that can hold a name
                    'val u = "https://x/y?c=$` classId `"', 'val u = "https://x/y?c=$`classId)`"',
                    'val u = "https://x/y?c=$`encodeQuery(classId)`"', 'throw JsonShapeException("missing $` name `")',
                    'wire?.let { throw JsonShapeException("bad $` it `") }', 'val f = File(dir, "$` PREFIX `.pdf")',
                    'val f = File(dir, "$`stableHash(x)`.pdf")',
                    # A2: a name with a letter Kotlin 2.0.21 does not know: Kotlin puts `pupil` or `child` in the URL
                    'fun rosterUrl(pupil: String): String = "https://x/y?who=$pupil\uA7C1Id"',
                    'api.call(X, t, query = "who=$child\u31BBId")',
                    'val f = File(dir, "${pupil\uA7C1File.name}.pdf")'):  # a mutant witness (does not compile: kotlinc stops at U+A7C1)
            with self.subTest(src=src):
                self.assertTrue(flagged(src), src)
        self.assertEqual(["pupil", "pupil"], gate.templates("$pupil\U00010107Id $pupil\U00012400Id"))  # No, Nl past U+FFFF
        # B4: what is no template, and a plain backtick name read as the name
        self.assertEqual([], gate.templates("$`a\nb`"))
        self.assertEqual([], gate.templates("a$``b"))
        self.assertEqual([], gate.check_source('const val MAX = "m"\nval f = File(dir, "$`MAX`.pdf")\n'))
        # B1: an escaped break's fault is at the line where the string began, also with two; and the file's end
        self.assertEqual([1], sorted({n for n, _ in gate.reading_faults('val s = "a\\\nb\\\nc"\n')}))
        self.assertEqual([(1, "the file ends inside a string")],
                         [f for f in gate.reading_faults('val s = "a ${\n f("b\n') if "ends" in f[1]])  # outermost
        # B3: an ordinary escape is no fault
        self.assertEqual([], gate.reading_faults('val s = "a\\nb"\n'))
        # B2: the lead is blanked, so check text in a shebang is no finding
        self.assertTrue(gate.code_only("\ufeff#!/usr/bin/env kotlin ?q=$typed\nfun f() = 1\n").startswith(" " * 32 + "\n"))
        self.assertEqual([], gate.check_source("\ufeff#!/usr/bin/env kotlin File(dir, child.name) ?q=$typed\nfun f() = 1\n"))
        # B8: a mark before an import line: still skipped as an import
        self.assertEqual([], gate.check_source("\ufeffimport android.util.Log\nfun f() = 1\n"))
        # B9 (exact, round 5): a char literal's \u escape around a quote keeps the reading in step; '\u00C9' holds a hex
        # letter, so a `{3}` or digits-only escape branch fails too
        exact = lambda src: [(n, p) for n, _, p in gate.check_source(src)]
        self.assertEqual([(1, "file name not from a fixed pattern: kid.name")],
                         exact("val marks = listOf('\\u00C9','\"'); val f = File(dir, kid.name); val q = '\"'\n"))
        self.assertEqual([(1, "file name not from a fixed pattern: kid.name")],
                         exact("val xs = listOf('\\u0041','\"', File(dir, kid.name), '\"')\n"))  # compiles; the mutant missed it

    def test_round_5_headers_ascii_files_plurals_and_pins(self):
        exact = lambda src: [(n, p.split(":")[0]) for n, _, p in gate.check_source(src) + gate.exception_problems(src)]
        # A1: only headers and nothing else are skipped, judged on the blanked view; the mark on line 1 only. The raw
        # string's line below carries a mark; round 6's B3 twin is unmarked, and round 7's raw-string `import
        # android.util.Log` line is what fails if the skip is judged on the raw line instead of the blanked view.
        for src, line in (("\ufeffpackage probe5; import java.io.File; fun save(dir: File, child: Kid) = File(dir, child.name)\n", 1),
                          ("package probe5; import java.io.File; fun save(dir: File, child: Kid) = File(dir, child.name)\n", 1),
                          ('val u = """\n\ufeffimport ?name=${child.name}\n"""\n', 2)):
            with self.subTest(src=src):
                self.assertEqual([line], [n for n, _ in exact(src)], exact(src))
        self.assertEqual([], gate.check_source("import android.util.Log // used by the debug build\nfun f() = 1\n"))
        # A2: FIXED_WEB judges ASCII only too
        self.assertEqual([(1, "browser opened at a URL that is not a fixed path on the school's origin")],
                         exact('openInBrowser(c, "$pupil\u00b2origin/privacy")\n'))
        # A5: only a file or target is a file already built
        for src in ("val f = File(dir, childProfile.name)\n", 'val f = File(dir, "report-${childProfile.name}.pdf")\n',
                    'val f = File.createTempFile(childProfile.name, ".pdf")\n', 'val f = java.io.File(dir, profile.name + ".pdf")\n',
                    'val p = Multipart.singleFile("file", "${profile.name}.pdf", b, m)\n', "val f = File(dir, targetPupil.name)\n"):
            with self.subTest(src=src):
                self.assertEqual(1, len(exact(src)), src)
        self.assertEqual([], gate.check_source("val f = File(dir, pdfFile.name)\n"))
        # A6: a plural's format argument must be its count
        for src in ("b.setContentText(resources.getQuantityString(R.plurals.new_marks, count, childName))\n",
                    "b.setContentTitle(resources.getQuantityString(R.plurals.new_marks, count, pupil))\n",
                    'val ch = NotificationChannel("marks", resources.getQuantityString(R.plurals.new_marks, n, childName), 3)\n'):
            with self.subTest(src=src):
                self.assertEqual(1, len(exact(src)), src)
        self.assertEqual([], gate.check_source("b.setContentText(resources.getQuantityString(R.plurals.new_marks, count, count))\n"))
        # B1: a backtick name inside ${...} read as the name only when plain
        self.assertEqual(["childId", "x"], gate.templates("${`childId`} ${ `x` }"))
        for src in ('val u = "https://x/y?who=${`childId`}"\n', 'val u = "https://x/y?who=${ `childId` }"\n'):
            self.assertEqual([], gate.check_source(src))
        for src in ('val f = File(dir, "\\${`stableHash($p)`}.pdf")\n', 'val f = File(dir, "${`stableHash($p)`}.pdf")\n'):
            self.assertEqual(1, len(exact(src)), src)
        # B5: an escaped break in an inner string is reported at the inner string's line
        self.assertEqual([2], [n for n, _ in gate.reading_faults('val s = "${\n "a\\\n" }"\n')])
        # B7: a caller's change to the list does not change the cached reading
        before = list(gate.reading_faults('val s = "a\n'))  # a copy: the cached list itself would change too (round 6, B1)
        gate.reading_faults('val s = "a\n').append((9, "x"))
        self.assertEqual(before, gate.reading_faults('val s = "a\n'))
        self.assertEqual([1, 1], [n for n, _ in gate.reading_faults('val s = "a\n')])  # the literal faults

    def test_round_6_cut_calls_headers_spaced_calls_and_names(self):
        lines = lambda src: sorted({n for n, _, _ in gate.check_source(src) + gate.exception_problems(src)})
        # A1: a piece cut at the line's end is never a complete argument (a raw string's opening, an operator or template
        # code on the next line).
        cut = ['val f = File(dir, """\n${child.name}-report.pdf\n""".trimIndent())\n',
               'val f = java.io.File(dir, """\n${child.name}-report.pdf\n""".trimIndent())\n',
               'val f = File.createTempFile("""\n${child.name}-report\n""".trimIndent(), ".pdf")\n',
               'val p = Multipart.singleFile("file", """\n${child.name}-report.pdf\n""".trimIndent(), m, b)\n',
               'val p = FilePart("""\n${child.name}-report.pdf\n""".trimIndent(), mime, b)\n',
               'val f = File(dir, "r-" + """\n${child.name}-report.pdf\n""".trimIndent())\n',
               'val f = File(dir, "report-"\n    + child.name)\n',
               'val f = File(dir, "report-"\n    .plus(child.name))\n',
               'val f = File.createTempFile("report-"\n    + child.name, ".pdf")\n',
               'val p = Multipart.singleFile("file", "report-"\n    + child.name, m, b)\n',
               'val p = FilePart("report-"\n    + child.name, mime, b)\n',
               'b.setContentText("New mark for "\n    + child.name)\n',
               'val ch = NotificationChannel("marks", "Marks of "\n    + child.name, 3)\n',
               'openInBrowser(ctx, "https://school.example/"\n    + child.name)\n',
               'val f = File(dir, "${if (anon) "pupil"\n    else child.name}.pdf")\n',
               'val f = File(dir, "${child.name.ifBlank { "pupil"\n}}.pdf")\n',
               'val f = File.createTempFile("${child.name.ifBlank { "pupil"\n}}", ".pdf")\n']
        for src in cut:
            with self.subTest(src=src):
                self.assertIn(1, lines(src), gate.check_source(src))
        # Round 6's cost, a safe call cut before its `)` read as an allowable finding, is gone: a cut call is read whole
        # (D-247, item 1).
        self.assertEqual([], lines('val f = File(dir, "report.pdf"\n)\n'))
        self.assertEqual([], lines('val f = File(dir, "report.pdf")\n'))
        # A2: a header is names only; `import` is a soft keyword, so code after it on its line is checked.
        for src, line in (("/* save */ import (File(dir,child.name))\n", 1), ("import\t(File(dir,child.name))\n", 1),
                          ("import\f(File(dir,child.name))\n", 1), ("import/* the sheet */(File(dir,child.name))\n", 1),
                          ("/* trace */ import (println(child.name))\n", 1), ("import =File(dir,child.name)\n", 1),
                          ("import .file=File(dir,child.name)\n", 1), ("import =Log.d(TAG,child.name)\n", 1),
                          ("import (File(dir, child.name))\n", 1),
                          ("import java.io.File fun save(dir: File, child: Kid2) = File(dir, child.name)\n", 1),
                          ("import java.io.File;fun<T>f(dir:File,child:Kid,t:T)=File(dir,child.name)\n", 1),
                          ("fun out(): java.io.PrintStream {\n    return System.out\n}\n", 2),
                          ("importer.save(File(dir,child.name))\n", 1),
                          ("import java.io.File as F; fun save(dir: F, child: Kid) = java.io.File(dir, child.name)\n", 1),
                          ("importer.save(java.io.File(dir,kid.name))\n", 1),
                          ('package p\nfun q(child: Kid): String {\n    val u = """\nimport ?name=${child.name}\n"""\n    return u\n}\n', 4)):
            with self.subTest(src=src):
                self.assertEqual([line], lines(src), gate.check_source(src))
        for src in ("import android.util.Log // used by the debug build\n", "package p\nimport android.util.Log // used by the debug build\n",
                    "\ufeffpackage p\nimport a.b.C\nimport a.b.D as E\n", "import android.util.Log; import x.Y\n",
                    "import a.b.*\n", "import a.`fun`.B as `C`\n"):
            with self.subTest(src=src):
                self.assertEqual([], gate.check_source(src))
        start = time.monotonic()
        gate.HEADER_LINE.fullmatch("import a" + " " * 64000 + "x")
        self.assertLess(time.monotonic() - start, 1.0)
        # B4: a space between a sink's name and its parenthesis hides no call.
        for src in ('Log.d ("roster", child.name)\n', 'print (child.name + "\\n")\n', "println (child.name)\n",
                    "val f = File (dir, child.name)\n", "val f = java.io.File (dir, child.name)\n",
                    'val f = File.createTempFile (child.name, ".pdf")\n', "b.setContentText (child.name)\n",
                    'val p = Multipart.singleFile ("file", child.name, mime, b)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], lines(src), src)
        # C2: only a name ending in File (with a prefix), or file or target, is a file already built.
        for name in ("File(child.name).name", "exportTarget.name", "pupilFileOwner.name", "pupilFileRecord.name",
                     "shareTargetPupil.name", "fileOwner.name", "childtarget.name"):
            with self.subTest(name=name):
                self.assertEqual([1], lines(f"val f = File(dir, {name})\n"))
        for name in ("pdfFile.name", "target.name", "file.name"):
            with self.subTest(name=name):
                self.assertEqual([], lines(f"val f = File(dir, {name})\n"))
        # C3: a throwable named with a letter outside ASCII is checked; its ASCII twin too.
        for src in ('class ÉtatException(m: String) : Exception(m)\nfun f(p: P) { throw ÉtatException("bad ${p.name}") }\n',
                    'class EtatException(m: String) : Exception(m)\nfun f(p: P) { throw EtatException("bad ${p.name}") }\n'):
            with self.subTest(src=src):
                self.assertIn(2, lines(src))
        # C5: a lower-case hex char literal; C6: the plural's count, not a name that holds or extends it.
        self.assertEqual([1], lines("    val xs = listOf('\\u00e9','\"', File(dir, kid.name), '\"')\n"))
        for src in ("b.setContentText(resources.getQuantityString(R.plurals.new_marks, n, nickname))\n",
                    "b.setContentText(resources.getQuantityString(R.plurals.new_marks, n, kidn))\n"):
            with self.subTest(src=src):
                self.assertEqual([1], lines(src))
        # D2: FIXED_TEXT judges ASCII only; D3: an inner string's unescaped break is reported at its line.
        self.assertEqual([1], lines("b.setContentText(ctx\u00e9.getString(R.string.new_mark))\n"))
        self.assertEqual([2], [n for n, _ in gate.reading_faults('val s = "${\n "a\n" }"\n')])

    def test_round_7_qualified_throwables_header_edges_and_pins(self):
        lines = lambda src: sorted({n for n, _, _ in gate.check_source(src) + gate.exception_problems(src)})
        # 1 (R6R-1): any qualifier before a name ending in Exception; a name starting upper-case or `_`.
        for src in ('fun f(child: P) { throw java.io.IOException("upload failed for ${child.name}") }\n',
                    'fun f(p: P) { throw _BadException("bad ${p.name}") }\n', 'fun f(p: P) { throw ÉtatException("bad ${p.name}") }\n',
                    'fun f(p: P) { throw Outer.InnerException("bad ${p.name}") }\n', 'fun f(p: P) { throw java.lang.Error("x ${p.name}") }\n'):
            with self.subTest(src=src):
                self.assertEqual([1], lines(src))
        for src in ("fun f(e: E) = handleException(e)\n", 'val x = onException("a $y")\n', "val r = Problem.Error(r.error)\n",
                    'fun f(p: P) = log.error("x ${p.name}")\n'):
            with self.subTest(src=src):
                self.assertEqual([], lines(src))
        # 2 (R6R-2): `\s+` after the keyword, not `\s*`: `importer.System.out` is code, not a header.
        self.assertEqual([2], lines("fun stream(importer: Holder): java.io.PrintStream =\n    importer.System.out\n"))
        # 3 (tests-M2): judged on the blanked view: a raw string's `import android.util.Log` line is text, not a header.
        self.assertEqual([2], lines('val u = """\nimport android.util.Log\n"""\n'))
        # 5, L2: Log.wtf and printStackTrace with a space; L3: whitespace around and between headers; L4: an alias with
        # no blank after `;`, code before the keyword; L5: an alias and a star import as headers.
        for src in ('Log.wtf (TAG, child.name)\n', "e.printStackTrace ()\n",
                    "import a.B as C;fun f(dir: java.io.File, child: P) = java.io.File(dir, child.name)\n",
                    "x import File(dir,child.name)\n",
                    "import a.B as C fun f(dir: java.io.File, child: P) = java.io.File(dir, child.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], lines(src))
        for src in ("  import android.util.Log\n", "import a.B ; import android.util.Log\n", "import android.util.Log  ;  \n",
                    "import android.util.Log\t\n", "import a.b.C as D\n", "import timber.log.*\n"):
            with self.subTest(src=src):
                self.assertEqual([], lines(src))
        # Still read as headers, but since D-247 (items 3, 15) an alias of a log class and a star import of Timber's
        # members are findings of their own: `AndroidLog.d(` and a bare `d(` are calls no line check sees.
        for src in ("import android.util.Log as AndroidLog\n", "import timber.log.Timber.*\n"):
            with self.subTest(src=src):
                found = gate.check_source(src)
                self.assertEqual([1], [n for n, _, _ in found])
                self.assertTrue(all("import" in p for _, _, p in found), found)

    def test_round_8_kotlin_error_call_widths_header_leads_and_names(self):
        lines = lambda src: sorted({n for n, _, _ in gate.check_source(src) + gate.exception_problems(src)})
        for src in ('fun f(p: P): Nothing = kotlin.error("x ${p.name}")\n', 'fun f(p: P): Nothing = kotlin.TODO("x ${p.name}")\n',  # R7R-1
                    'Log.d\t("roster", child.name)\n', "val f = File  (dir, child.name)\n", "val f = File\t(dir, child.name)\n",  # R7R-2
                    "b.setContentText\t(child.name)\n", 'Log.d  ("roster", child.name)\n', "b.setContentText  (child.name)\n",
                    "import java.io.File as F;fun<T>f(child:Kid,t:T)=println(child.name)\n", "val leak = kid.name import System.out\n",  # R7R-3
                    'fun f(p: P) { throw Exception("x ${p.name}") }\n', 'fun f(p: P) { throw java.lang.Exception("x ${p.name}") }\n',  # R7R-4
                    'fun f(p: P) { throw kotlin.Exception("x ${p.name}") }\n',
                    'fun f(p: P) { throw 例外Exception("x ${p.name}") }\n', 'fun f(p: P) { throw ǅException("x ${p.name}") }\n',  # R7R-5
                    'fun f(p: P) { throw com.acme.Error("x ${p.name}") }\n',  # R7R-6
                    'val m = Modifier.semantics { kotlin.error("bad ${p.name}") }\n'):  # the semantics skip is for a bare error( only
            with self.subTest(src=src):
                self.assertEqual([1], lines(src), gate.check_source(src) + gate.exception_problems(src))
        self.assertEqual([], lines("fun f(e: E) = handleException(e)\n"))

    def test_a_templates_braces_are_counted_in_strings_blanked(self):
        # D-240 re-verification: braces in a template's code (a lambda's) keep it open; mutants of the count survived.
        src = ('val s = "${ items.map { it.id } + \'"\' }"\nbuilder.setContentTitle(child.name)\n'
               'return File(dir, child.name + s + "x")\n')
        self.assertEqual([2, 3], [n for n, _, _ in gate.check_source(src)])
        self.assertEqual([1], [n for n, _, _ in gate.check_source('val s = "${ items.map { it.id } }"; builder.setContentTitle(child.name)\n')])
        self.assertEqual('val s = "${ items.map { it.id } }"; b("    ")', gate.strings_blanked('val s = "${ items.map { it.id } }"; b("text")'))

    def test_a_short_template_of_any_name_is_a_value(self):
        # D-240 re-verification (on main too): `$`a name`` and `$élève` were not read as values by the rules.
        for src, check, value in (('fun f(dir: java.io.File) = java.io.File(dir, "$`pupil name`.pdf")\n', "file name", "`pupil name`"),
                                  ('val u = "https://x/y?who=$élève"\n', "URL query", "élève"),
                                  ('fun f(): Nothing = error("no pupil $`pupil name`")\n', "exception message", "pupil name")):
            with self.subTest(src=src):
                problems = [p for _, _, p in gate.check_source(src) + gate.exception_problems(src)]
                self.assertTrue(any(p.lower().startswith(check.lower()) and value in p for p in problems), problems)
        self.assertEqual(["`a b`", "élève", "x"], gate.templates("$`a b` $élève ${x} $1"))  # not a plain name: as written
        # A name ends where Kotlin 2.0.21's lexer ends it: `²` and `Ⅻ` (No, Nl) are not a name's; a modifier letter (Lm)
        # and an Arabic-Indic digit (Nd) are (cold review).
        self.assertEqual(["pupil", "élève٣x", "ʰx", "x", "childId"], gate.templates("$pupil²Id $Ⅻx $² $élève٣x $ʰx $x·y $`childId`"))
        problems = lambda src: [p for _, _, p in gate.check_source(src) + gate.exception_problems(src)]
        self.assertTrue(any(p.startswith("URL query") and p.endswith(": pupil") for p in problems('val u = "https://x/y?who=$pupil²Id"\n')))
        for src in ('val f = File(dir, "a$².txt")\n', 'val u = "https://x/y?q=$Ⅻx"\n', 'val u = "https://x/y?who=$`childId`"\n',
                    'fun f(): Nothing = throw JsonShapeException("missing $`name`")\n'):
            with self.subTest(src=src):
                self.assertEqual([], problems(src))

    def test_main_fails_a_file_with_a_fault_and_never_allows_one(self):
        # D-240 re-verification: main reports a fault, end to end in a repository of its own; an allow entry on the
        # fault's line silences nothing and is reported stale.
        import shutil
        import subprocess
        here = pathlib.Path(__file__).resolve().parent
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "scripts/gates").mkdir(parents=True)
            for f in ("common.py", "child_safety_gate.py"):
                shutil.copy(here / f, root / "scripts/gates" / f)
            (root / "config").mkdir()
            src = root / "androidApp/src/main/kotlin/A.kt"
            src.parent.mkdir(parents=True)
            src.write_text('fun f(dir: java.io.File) {\n    val s = "abc\n    File(dir, child.name)"\n}\n', encoding="utf-8")
            # Hermetic: no GIT_* variable from outside, no user or system git config (round 4: GIT_DIR once pointed here
            # rewrote an outer repository's index); the child runs on this interpreter.
            env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
            home = tempfile.mkdtemp()  # a home of its own, outside the tree (round 5)
            self.addCleanup(shutil.rmtree, home, True)
            env.update(HOME=home, GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, PYTHONDONTWRITEBYTECODE="1")
            git = lambda *a: subprocess.run(["git", *a], cwd=root, check=True, capture_output=True, env=env, timeout=120)
            git("init", "-q")
            gate_run = lambda: subprocess.run([sys.executable, "-B", str(root / "scripts/gates/child_safety_gate.py")],
                                              capture_output=True, text=True, env=env, timeout=120)
            for allow in ("", "androidApp/src/main/kotlin/A.kt|val s = \"abc|the fault's line\n"):
                with self.subTest(allow=allow):
                    (root / "config/child-safety-allow.txt").write_text(allow, encoding="utf-8")
                    git("add", "-A")
                    run = gate_run()
                    self.assertNotEqual(0, run.returncode, run.stdout)
                    self.assertIn("A.kt:2: the reader cannot read this as Kotlin that compiles (a line break inside a "
                                  "one-quote string)", run.stdout)
                    self.assertEqual(bool(allow), "stale entry, no such finding any more" in run.stdout, run.stdout)
            # An ordinary finding with its allow entry: allowed, so main passes (round 4: the allow path's mutants).
            src.write_text('fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n}\n', encoding="utf-8")
            (root / "config/child-safety-allow.txt").write_text(
                "androidApp/src/main/kotlin/A.kt|val f = File(dir, child.name)|a fixed test name\n", encoding="utf-8")
            git("add", "-A")
            run = gate_run()
            self.assertEqual(0, run.returncode, run.stdout)
            self.assertEqual("Child-safety gate: passed\n", run.stdout)
            (root / "config/child-safety-allow.txt").write_text("", encoding="utf-8")
            git("add", "-A")
            run = gate_run()
            self.assertEqual(1, run.returncode, run.stdout)
            self.assertIn("A.kt:2: file name not from a fixed pattern: child.name", run.stdout)
            allow = root / "config/child-safety-allow.txt"

            def scene(files: dict, entries: str):
                for name, text in files.items():
                    (root / name).parent.mkdir(parents=True, exist_ok=True)
                    (root / name).write_text(text, encoding="utf-8")
                allow.write_text(entries, encoding="utf-8")
                git("add", "-A")
                return gate_run()
            # Round 5 (A3): an entry allows its own line in its own file only, and every other finding is reported.
            b = root / "androidApp/src/main/kotlin/B.kt"
            run = scene({"androidApp/src/main/kotlin/A.kt": 'fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n'
                                                            '    Log.d("t", child.name)\n}\n',
                         "androidApp/src/main/kotlin/B.kt": 'fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n}\n'},
                        "androidApp/src/main/kotlin/A.kt|val f = File(dir, child.name)|a fixed test name\n")
            self.assertEqual(1, run.returncode, run.stdout)
            self.assertIn("A.kt:3: logging", run.stdout)
            self.assertIn("B.kt:2: file name not from a fixed pattern: child.name", run.stdout)
            self.assertNotIn("A.kt:2:", run.stdout)
            b.unlink()
            # A finding whose text quotes the fault sentence is still an ordinary finding, and can be allowed.
            line = 'val f = File(dir, "the reader cannot read this as Kotlin that compiles" + child.name)'
            run = scene({"androidApp/src/main/kotlin/A.kt": f"fun f(dir: java.io.File, child: P) {{\n    {line}\n}}\n"},
                        f"androidApp/src/main/kotlin/A.kt|{line}|a fixed test name\n")
            self.assertEqual(0, run.returncode, run.stdout)
            self.assertEqual("Child-safety gate: passed\n", run.stdout)
            # Two unallowed findings in one file: both reported; and the other rules and scopes (B2): shared code's
            # exception message and data class.
            run = scene({"androidApp/src/main/kotlin/A.kt": 'fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n'
                                                            '    Log.d("t", child.name)\n}\n',
                         "shared/src/commonMain/kotlin/S.kt": 'fun g(p: Pupil) {\n    throw IllegalStateException("bad ${p.name}")\n}\n'
                                                              'data class Pupil(val name: String)\n'}, "")
            self.assertEqual(1, run.returncode, run.stdout)
            for found in ("A.kt:2: file name", "A.kt:3: logging", "S.kt:2: exception message", "S.kt:4: data class"):
                self.assertIn(found, run.stdout)
            # Round 6 (C7): an entry allows its exact line only, in its own path only; and the two other scopes.
            for f in ("shared/src/commonMain/kotlin/S.kt",):
                (root / f).unlink()
            entry = "androidApp/src/main/kotlin/A.kt|val f = File(dir, child.name)|a fixed test name\n"
            run = scene({"androidApp/src/main/kotlin/A.kt": 'fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n'
                                                            '    run { val f = File(dir, child.name) }\n}\n',
                         "shared/src/commonMain/kotlin/A.kt": 'fun f(dir: java.io.File, child: P) {\n    val f = File(dir, child.name)\n}\n',
                         "shared/src/androidMain/kotlin/D.kt": 'fun d(child: P) = println(child.name)\n',
                         "shared/src/iosMain/kotlin/I.kt": 'fun i(child: P) = println(child.name)\n'}, entry)
            self.assertEqual(1, run.returncode, run.stdout)
            for found in ("androidApp/src/main/kotlin/A.kt:3: file name", "shared/src/commonMain/kotlin/A.kt:2: file name",
                          "shared/src/androidMain/kotlin/D.kt:1: logging", "shared/src/iosMain/kotlin/I.kt:1: logging"):
                self.assertIn(found, run.stdout)
            self.assertNotIn("androidApp/src/main/kotlin/A.kt:2:", run.stdout)

    def test_the_reader_counts_a_templates_braces_and_reads_its_comments(self):
        # Mutants M29 (a template's brace depth not counted) and M30 (`//` and `/*` in a template's code not comments).
        for src, comment in (('val s = "${ if (a) { "x" } else "y" }"\nval t = "ok"\n', None),
                             ('val s = "${ m { 1 } /* c */ }"\nval t = "ok"\n', "/* c */"),
                             ('val s = "${ a /* " */ }"\nval t = "ok"\n', '/* " */'),
                             ('val s = "${ a // " }\n }"\nval t = "ok"\n', '// " }')):
            with self.subTest(src=src):
                self.assertEqual([], gate.reading_faults(src))
                expected = src.replace(comment, " " * len(comment)) if comment else src
                self.assertEqual(expected, gate.code_only(src))

    def test_url_text_takes_its_start_from_the_reader(self):
        # Mutant M15: the last quote before the URL text is the reader's, not an escaped quote in the text.
        self.assertTrue(any(p.startswith("URL query") for _, _, p in gate.check_source('val u = "$typed\\"?name=x"')))
        # A second pair with no quote before it on its own stretch keeps the first's start, read in one pass (D-240
        # re-verification: each start is found in one pass and cut once).
        self.assertEqual(["URL query value that is not an id, a code, a date or a number: typed"],
                         [p for _, _, p in gate.check_source('val u = "${ "x" }https://x/y?id=$id&who=$typed"')])

    def test_what_each_retired_reading_caught_still_fails(self):
        # D-222's negative controls: lines that only one of the retired readings caught on main (before D-222 the gate
        # kept all three readings' findings) each still fail, line and key alike.
        main_only = '`a"b` if (a) b else c "\\\\$x$${ n.setContentText(name)\n}"'  # a call in a template's code
        view_only = [  # D-210's view: quotes that main counted wrongly, and URL text on a line inside a string
            'fun `a"b`() { val f = File(dir, child.name) }',
            "if (c == '\"') File(dir, child.name)",
            'val u = "see //here"; val f = File(dir, child.name)',
            'val s = """a"b"""; File(dir, child.name)',
            'val u = """\n    https://x/y?name=${child.name}\n"""',
            'val u = "https://x?id=${\n    id}&name=${child.name}"',
        ]
        checks = ["notification", "file name", "file name", "file name", "file name", "URL query", "URL query"]
        for (src, line), check in zip([(main_only, 1)] + [(v, v.count("\n") and 2 or 1) for v in view_only], checks):
            with self.subTest(src=src):
                found = gate.check_source(src)
                self.assertTrue(any(n == line and p.startswith(check) for n, _, p in found), (check, found))
                self.assertTrue(all(key == src.split("\n")[n - 1].strip() for n, key, _ in found), found)

    def test_a_call_in_a_comment_after_code_is_not_code(self):
        # The false positive of main's retired reading (a call in a comment after code) is gone with it.
        self.assertEqual([], gate.check_source("foo() /* File(dir, child.name) */\nbar() //File(dir, child.name)\n"))

    def test_line_numbers_and_keys_are_the_lines_as_written(self):
        src = "/* a\n   b */\nfun `x\"`() {\n    val f = File(dir, child.name)\n}\n"
        self.assertEqual([(4, "val f = File(dir, child.name)")], [(n, line) for n, line, _ in gate.check_source(src)])

    def test_url_text_on_a_line_inside_a_string_is_still_read(self):
        # D-222's review (parked): the URL checks read the line's text and need the string's opening quote, which only
        # the line views put on a line that starts inside a string. The reader now finds the URL text itself.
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

    def test_url_text_is_read_from_its_own_string(self):
        # D-222: a value appended to URL text, URL text after a template's string, and a pair in code (not a URL).
        for src in ('val u = """\n  &name=""" + typed', 'val u = """&name=""" + typed', 'val u = """https://x?name="""" + child.name', 'val u = "${f("a")}?name=" + typed',
                    'val u = "a${x}?name=${child.name}"', 'val u = "?q=\\${x}&name=$typed"'):
            with self.subTest(src=src):
                self.assertTrue(any(p.startswith("URL query value") for _, _, p in gate.check_source(src)), src)
        for src in ('val b = a&&b==c; val s = "${child.name}"', 'val s = "${child.name}" + "?id=$id"',
                    'val s = "\\?name=" + id'):
            with self.subTest(src=src):
                self.assertEqual([], gate.check_source(src), src)

    def test_every_planted_finding_is_caught_in_generated_sources(self):
        # D-222's reference: well-formed generated sources (strings, raw strings, templates nested and over lines,
        # comments, char literals, backtick names, escapes) with each finding planted at a known line, in code or as
        # URL text in a string; every one must be reported there, with its value.
        import random
        rnd = random.Random(222)
        code_hits = [("File(dir, child.name)", "file name", "child.name"), ("n.setContentText(name)", "notification", "name"),
                     ("openInBrowser(c, url)", "browser", "url"), ("Log.d(TAG, x)", "logging", ""),
                     ('NotificationChannel("c", name, i)', "notification channel", "name"),
                     ("File.createTempFile(name, x)", "temporary", "name"), ("FilePart(name, m, b)", "upload", "name"),
                     ("api.call(X, t, pathId = note)", "URL path", "note"),
                     ('api.call(X, t, query = "q=" + typed)', "URL query", "typed")]
        noise = ["a", " ", "//", "/*", "*/", "'", "`", "(", ")", ",", "{", "}", "File(dir, child.name)", "x=", "?", "&"]

        def source():
            out, truth = [], []
            line = lambda: "".join(out).count("\n") + 1

            def string(depth):
                raw = rnd.random() < 0.45
                out.append(' """' if raw else ' "')
                for _ in range(rnd.randint(0, 6)):
                    r = rnd.random()
                    if r < 0.18:
                        pair, value = rnd.choice([("?name=", "child"), ("&search=", "typed"), ("?q=", "note")])
                        out.append("https://x/y" + pair)
                        truth.append((line(), "URL query", value))
                        out.append(rnd.choice(["${%s}" % value, "$" + value]))
                    elif r < 0.3 and depth < 2:
                        out.append("${")
                        for _ in range(rnd.randint(0, 3)):
                            code(depth + 1, True)
                        out.append("}")
                    elif r < 0.34:
                        # A short template with a backtick name holding what would end or open a string or comment
                        # (D-240 re-verification); Kotlin reads it as one token, in a string or a raw string.
                        out.append("$`a%sb`" % rnd.choice(['"', "${", '"""', "'", "}", "//", "/*"]))
                    elif r < 0.38:
                        out.append("\n" if raw else rnd.choice(["\\n", '\\"', "\\\\", "\\$"]))
                    elif raw and r < 0.44 and not "".join(out[-2:]).endswith('"'):
                        out.append(rnd.choice(['"a', '""a']))
                    else:
                        out.append(rnd.choice(noise))
                out.append('"""' if raw else '"')

            def code(depth, in_template=False):
                r = rnd.random()
                if r < 0.3:
                    string(depth)
                    if rnd.random() < 0.3:  # a leak on the same line as the string, after it
                        hit, check, value = rnd.choice(code_hits)
                        truth.append((line(), check, value))
                        out.append("; " + hit + " ")
                elif r < 0.45:
                    hit, check, value = rnd.choice(code_hits)
                    truth.append((line(), check, value))
                    out.append(" " + hit + " ")
                elif r < 0.52:
                    out.append(rnd.choice(["/* c */", "/* a /* b */ c */", "/* x\ny */", "/* File(dir, child.name) */"]))
                elif r < 0.56 and not in_template:
                    out.append(rnd.choice(["// c\n", "// File(dir, child.name)\n", '// "\n']))
                elif r < 0.62:
                    out.append(rnd.choice(["'\"'", "'\\''", "'\\\\'", '`a"b`', "`n)x`"]))
                elif r < 0.7:
                    out.append("\n")
                else:
                    out.append(rnd.choice([" + ", "; ", "val s = ", "f(", ")", ".trimMargin()"]))

            # A byte-order mark and a first-line shebang that would open a string or a comment if read as code
            # (D-240 re-verification).
            out.append(rnd.choice(["", "", "\ufeff"]) + rnd.choice(["", "", "#!/usr/bin/env -S kotlin -cp lib/*\n", "#!/*\n",
                                                                     '#!"\n', '#!"""\n', '#!/usr/bin/env kotlin "\\\n']))
            for _ in range(rnd.randint(1, 10)):
                code(0)
            return "".join(out), truth

        planted = 0
        for _ in range(1500):
            text, truth = source()
            self.assertEqual([], gate.reading_faults(text), text)  # well-formed: an ordinary escape is no fault
            found = gate.check_source(text)
            for n, check, value in truth:
                planted += 1
                caught = any(a == n and p.lower().startswith(check.lower()) and value in p for a, _, p in found)
                self.assertTrue(caught, (n, check, value, text))
        self.assertGreater(planted, 2000)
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

    def test_the_helper_points_the_privacy_gate_at_the_trees_files_and_back(self):
        # D-247 (R11-10, TS6): run_main gives privacy_gate minimal files of the tree's own. A library the repository
        # approves is not approved by the tree's empty list, so it fails here; read against the repository's list it
        # would pass. After the run the gate's own files are the repository's again.
        import privacy_gate
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "gradle").mkdir()
            (root / "gradle/extra.toml").write_text('[libraries]\nc = "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.0"\n')
            code, out = self.run_main(privacy_gate, root, ["gradle/extra.toml"])
        self.assertEqual(1, code, out)
        self.assertIn("kotlinx-coroutines-core", out)
        self.assertEqual(gate.ROOT / "config/approved-dependencies.txt", privacy_gate.APPROVED)
        self.assertEqual(gate.ROOT / "gradle/libs.versions.toml", privacy_gate.TOML)

    def test_a_file_that_is_not_utf8_fails_both_gates(self):
        # Review R3: kotlinc can compile a file that is not UTF-8; read as empty, its leak passed both gates. Each case
        # tracks one file alone, in a tree outside the repository (the demo folder is packaged), with an empty allow
        # list, so the gate fails on that file's finding and nothing else (D-246 review).
        import privacy_gate
        leak = 'fun f() { Log.d("t", child.name) } // caf\xe9'
        cases = (  # (file, bytes, the gates that read it)
            ("androidApp/src/main/Leak.kt", leak.encode("latin-1"), (gate, privacy_gate)),
            ("build.gradle.kts", 'implementation("com.mixpanel.android:mixpanel-android:7.0") // caf\xe9'.encode("latin-1"), (privacy_gate,)),
            ("shared/demo/cards.json", '{"card": "4242 4242 ' '4242 4242", "note": "caf\xe9"}'.encode("latin-1"), (privacy_gate,)),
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
                (root / "shared/demo" / name).write_text('{"a": "4242 4242 ' '4242 4242", "b": "4242 4242 ' '4242 4242"}', encoding="utf-8")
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


class D247Test(unittest.TestCase):
    """D-247: the D-240 row's items 1 to 17, each planted beside a safe twin; each fails without its fix. Items 2, 3,
    10, 15 and 16 hold only in part: the forms listed under the D-247 row's Known gaps (URL text joined in other
    shapes, imports and typealiases over lines, qualifiers cut before a sink) are D-270's."""

    @staticmethod
    def found(src: str) -> list:
        return sorted({(n, p) for n, _, p in gate.check_source(src) + gate.exception_problems(src)})

    def lines(self, src: str) -> list:
        return sorted({n for n, _ in self.found(src)})

    def test_1_14_a_call_cut_over_lines_is_read_whole(self):
        for src in ("val f = File(\n    dir,\n    child.name,\n)\n", "val f = File(\n    dir, child.name)\n",
                    "val f = java.io.File(\n    dir, child.name)\n", "val f = File(dir\n    , child.name)\n",
                    "val t = File.createTempFile(\n    child.name, \".pdf\")\n",
                    "val ch = NotificationChannel(\n    \"c\",\n    child.name,\n    3)\n",
                    "val ch = NotificationChannelCompat.Builder(\n    \"c\", 3)\n", "b.setContentText(\n    child.name)\n",
                    "b\n    .setContentTitle(\n        child.name)\n", "val p = Multipart.singleFile(\n    \"file\", child.name, m, b)\n",
                    "val p = FilePart(\n    child.name, m, b)\n", "openInBrowser(\n    ctx,\n    origin + \"/p/\" + child.name)\n"):
            with self.subTest(src=src):
                want = [2] if src.startswith("b\n") else [1]
                self.assertEqual(want, self.lines(src), self.found(src))
        for src in ("val f = File(\n    dir,\n    \"report.pdf\",\n)\n", "val f = File(\n    dir, UUID.randomUUID().toString())\n",
                    "b.setContentText(\n    getString(R.string.new_mark))\n", "openInBrowser(\n    ctx, \"$origin/privacy\")\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src))
        # A trailing comma adds no argument, on one line too (missed on main: three arguments, so no check).
        self.assertEqual([1], self.lines("val f = File(dir, child.name,)\n"))
        # The finding is at the call's first line, and a later finding in it is not reported twice.
        self.assertEqual([(2, "file name not from a fixed pattern: child.name")],
                         self.found("fun f() {\n    File(\n        dir, child.name)\n}\n"))

    def test_17_a_cut_calls_key_is_the_whole_call(self):
        a = gate.check_source('val f = File(dir, "r-"\n    + child.name)\n')
        b = gate.check_source('val f = File(dir, "r-"\n    + child.className)\n')
        self.assertEqual(1, len(a))
        self.assertEqual('val f = File(dir, "r-" + child.name)'.replace("val f = ", ""), a[0][1])
        self.assertNotEqual(a[0][1], b[0][1])  # one key no longer allows both calls cut on the same line

    def test_17_an_entry_for_a_cut_call_ends_when_a_later_line_changes(self):
        src = 'fun f() {\n    File(dir, "r-"\n        + child.name)\n}\n'
        key = 'File(dir, "r-" + child.name)'
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "config").mkdir()
            (root / "config" / "child-safety-allow.txt").write_text(f"androidApp/src/main/A.kt|{key}|test\n")
            saved = gate.tracked_files, gate.ALLOW_FILE
            try:
                for body, want in ((src, 0), (src.replace("child.name", "child.nickname"), 1)):
                    path = root / "androidApp/src/main/A.kt"
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text(body)
                    gate.tracked_files, gate.ALLOW_FILE = (lambda: [path]), root / "config" / "child-safety-allow.txt"
                    import common
                    saved_root, common.ROOT = common.ROOT, root
                    try:
                        with self.subTest(body=body):
                            code = None
                            import contextlib, io
                            with contextlib.redirect_stdout(io.StringIO()):
                                try:
                                    gate.main()
                                except SystemExit as e:
                                    code = e.code
                            self.assertEqual(want, code or 0)
                    finally:
                        common.ROOT = saved_root
            finally:
                gate.tracked_files, gate.ALLOW_FILE = saved

    def test_2_url_text_over_lines(self):
        for src in ('val u = "https://x?who=${\n    child.name}"\n', 'val u = "https://x?name="\n    + child.name\n',
                    'val u = "https://x?name="\n    .plus(child.name)\n', 'val u = """\n?name=\n${child.name}"""\n',
                    'val u = "https://x?name=%s".format(child.name)\n', 'val u = String.format("https://x?name=%s", child.name)\n',
                    'val u = "https://x?$KEY=${child.name}"\n', 'val u = "https://x?${KEY}=${child.name}"\n',
                    'api.call(X, t, query = "q="\n    + child.name)\n'):
            with self.subTest(src=src):
                self.assertTrue(any("URL query" in p for _, p in self.found(src)), self.found(src))
        for src in ('val u = "https://x?id=${\n    pupil.id}"\n', 'val u = "https://x?id="\n    + pupil.id\n',
                    'val u = "https://x?id=%s".format(pupil.id)\n', 'val u = String.format(Locale.ROOT, "https://x?id=%s", id)\n',
                    'val u = "https://x?$KEY=$id"\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.found(src))

    def test_3_15_16_aliases_references_and_static_imports(self):
        for src in ("import kotlin.io.println as say\n", "import java.io.File as Doc\n", "import android.util.Log as L\n",
                    "import java.lang.IllegalStateException as Oops\n", "import java.lang.System.out\n",
                    "import java.lang.System.*\n", "import android.util.Log.d\n", "import timber.log.Timber.Forest.d\n",
                    "val say = ::println\n", "val l = Log::d\n", "val w = System.out::println\n", "val f = ::File\n",
                    "val e = ::IllegalStateException\n", "typealias Oops = IllegalStateException\n",
                    "typealias Doc = java.io.File\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("import androidx.compose.ui.semantics.Role as SemanticsRole\n", "import kotlin.io.println\n",
                    "import android.util.Log\n", "val now = System::currentTimeMillis\n", "val t = ::told\n",
                    "typealias PageOpener = suspend (ByteArray) -> Unit\n", "val c = a.b::c\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_4_a_header_after_code_is_code(self):
        self.assertEqual([2], self.lines("fun f() = 1\nimport java.lang.System.out\n"))
        self.assertEqual([1], self.lines("import java.lang.System.out\n"))  # a header now, with its own finding
        # `import android.util.Log` is a finding only when read as code: after code it is, after a file annotation not.
        self.assertEqual([2], self.lines("val x = 1\nimport android.util.Log\n"))
        self.assertEqual([], self.lines('@file:JvmName("X")\npackage p\nimport android.util.Log\n'))
        self.assertEqual([], self.lines('@file:Suppress("A", "B")\n\n// note\npackage p\nimport android.util.Log\n'))
        self.assertFalse(gate.HEADER_LINE.fullmatch("import .x"))

    def test_5_rule_reach(self):
        for src in ('val t = java.io.File.createTempFile(child.name, ".pdf")\n', 'val f = File("${dir.path}/$x.pdf")\n',
                    'val f = File("${dir.path}/${child.name}")\n', "val f = File(pupil.name)\n",
                    "val f = dir.resolve(child.name)\n", "val f = dir.resolveSibling(child.name)\n",
                    'val f = java.nio.file.Files.createTempFile(dir, child.name, ".pdf")\n',
                    'val f = Files.createTempFile(child.name, ".pdf")\n', "val f = File(dir, pupilFile.name)\n",
                    "val f = File(dir, childTarget.name)\n", "val f = File(dir, pupilFile(child).name)\n",
                    "val f = File(dir, file(child).name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val f = File("${dir.path}/report.pdf")\n', 'val f = Files.createTempFile("cap-", ".jpg")\n',
                    'val f = Files.createTempFile(dir, "cap-", ".jpg")\n', 'val f = dir.resolve("config.json")\n',
                    "val f = File(dir, file(name).name)\n", "val f = File(dir, pdfFile.name)\n", 'val f = File("/tmp/x")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_6_an_escaped_dollar_with_braces(self):
        self.assertEqual([1], self.lines('val f = File(dir, "\\${stableHash($p)}.pdf")\n'))
        self.assertEqual([1], self.lines('val f = File(dir, """\\${child.name}.pdf""")\n'))
        self.assertEqual(["stableHash($p)", "p"], gate.templates('"\\${stableHash($p)}"'))
        self.assertEqual(["stableHash(p)"], gate.templates('"\\\\${stableHash(p)}"'))  # `\\` then a real template
        self.assertEqual([], self.lines('val f = File(dir, "${stableHash(p)}.pdf")\n'))

    def test_7_many_values_on_one_line_cost_about_one_pass(self):
        appended = "val u = " + " + ".join(f'"&k{i}=" + v{i}Id' for i in range(500)) + "\n"
        separate = "val u = " + " + ".join(f'"&k{i}=$v{i}Id"' for i in range(5000)) + "\n"
        for src, bound in ((appended, 1.0), (separate, 3.0)):  # main took about 21 s for the first
            start = time.monotonic()
            self.assertEqual([], gate.check_source(src))
            self.assertLess(time.monotonic() - start, bound)
        start = time.monotonic()
        found = gate.check_source(appended.replace("v499Id", "child.name"))
        self.assertLess(time.monotonic() - start, 1.0)
        self.assertEqual(1, len(found))

    def test_10_a_plus_with_no_blanks_splits_text(self):
        for src in ('val f = File(dir, "r-"+pupil.name+".pdf")\n', 'val t = File.createTempFile("r-"+child.name, ".pdf")\n',
                    'throw IllegalStateException("bad "+note)\n', 'throw IllegalStateException("bad"+ note)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        self.assertEqual(['"r-"', "pupil.name", '".pdf"'], gate.plus_parts('"r-"+pupil.name+".pdf"'))
        self.assertEqual(['"a+b"', "x"], gate.plus_parts('"a+b"+x'))
        self.assertEqual(['f(a+b)', '"${a+b}"'], gate.plus_parts('f(a+b)+"${a+b}"'))
        self.assertEqual([], self.lines('val f = File(dir, "r-"+UUID.randomUUID().toString()+".pdf")\n'))

    def test_11_every_url_key_is_judged(self):
        for key in ("filter[name]", "who-is", "w.ho", "a%5Bb%5D"):
            with self.subTest(key=key):
                self.assertEqual([1], self.lines(f'val u = "https://x?{key}=${{child.name}}"\n'))
                self.assertEqual([1], self.lines(f'val u = "https://x?{key}=" + child.name\n'))
                self.assertEqual([], self.lines(f'val u = "https://x?{key}=$id"\n'))

    def test_12_notification_text_outside_the_five_setters(self):
        for src in ("b.setStyle(NotificationCompat.BigTextStyle().bigText(child.name))\n",
                    "s.addLine(child.name)\n", "s.setBigContentTitle(child.name)\n", "s.setSummaryText(child.name)\n",
                    "s.setConversationTitle(child.name)\n", "b.addAction(R.drawable.x, child.name, pi)\n",
                    "val a = NotificationCompat.Action.Builder(icon, child.name, pi)\n",
                    "val a = Action.Builder(icon, child.name, pi)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("s.bigText(getString(R.string.mark))\n", "b.addAction(action)\n",
                    "b.addAction(R.drawable.x, getString(R.string.open), pi)\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src))

    def test_13_kid_is_no_id(self):
        for value in ("kid", "kids", "child.kid", "paid", "void"):
            with self.subTest(value=value):
                self.assertTrue(gate.bad_url_value(value))
        for value in ("id", "ids", "Id", "ID", "classId", "pupilIds", "kidId", "pupil_id", "a.b.childId"):
            with self.subTest(value=value):
                self.assertFalse(gate.bad_url_value(value))

    def test_16_throwables_rule_5_did_not_read(self):
        for src in ('throw java.io\n    .IOException("x ${child.name}")\n', 'throw java\n    .io.IOException("x ${child.name}")\n',
                    'throw `java`.io.IOException("x ${child.name}")\n', 'throw `Bad Exception`("x ${child.name}")\n',
                    'throw java.lang.InternalError("x ${child.name}")\n', 'throw OutOfMemoryError("x ${child.name}")\n',
                    'throw kotlin.`Error`("x ${child.name}")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('fun f() = onError("x $p")\n', "val r = Problem.Error(r.error)\n", 'val e = showError("x $p")\n',
                    'throw java.lang.InternalError("fixed")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))


class D247ReviewTest(unittest.TestCase):
    """D-247's cold review: H1, M1 to M4, L1 and L3, each planted beside a safe twin; each fails without its fix."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_h1_a_bare_setter_cut_over_lines_is_judged(self):
        for src in ("b.apply {\n  setContentText(\n    child.name)\n}\n", "with(b) { addAction(0,\n child.name, pi) }\n",
                    "with(style) { bigText(\n child.name) }\n", "with(dir) { resolve(\n child.name) }\n"):
            with self.subTest(src=src):
                self.assertTrue(self.lines(src), src)
        self.assertEqual([], self.lines("b.apply {\n  setContentText(\n    getString(R.string.mark))\n}\n"))
        # A declaration of a sink's name over lines is no call (L3: the skip had no test).
        self.assertEqual([], self.lines("data class File(\n    val place: Int,\n    val error: ApiError)\n"))
        self.assertEqual([], self.lines("fun setContentText(\n    text: String) = Unit\n"))

    def test_m1_every_import_is_read(self):
        for src in ("import kotlin.io.println as `say`\n", "import kotlin.io.`println` as say\n", "import java.io.`File` as Doc\n",
                    "package a\nimport x.`y`\nimport kotlin.io.println as say\n",
                    '@file:Suppress("x") @file:JvmName("A")\npackage a\nimport kotlin.io.println as say\n',
                    "val x = 1\nimport kotlin.io.println as say\n"):
            with self.subTest(src=src):
                self.assertTrue(any("import alias" in p for _, p in self.found(src)), self.found(src))
        for src in ('@file:Suppress(names = arrayOf("x"))\npackage a\nimport android.util.Log\n',
                    "package a\nimport x.`y`\nimport android.util.Log\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m2_bound_references_and_nested_builder_aliases(self):
        for src in ("val set = builder::setContentText\n", "val r = dir::resolve\n",
                    "typealias AB = NotificationCompat.Action.Builder\n", "import androidx.core.app.NotificationCompat.Action.Builder as AB\n",
                    "typealias CB = NotificationChannelCompat.Builder\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("val now = System::currentTimeMillis\n", "val c = items::size\n", "val k = Foo::class\n",
                    "typealias B = StringBuilder\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m3_stdlib_temp_files_paths_and_actions(self):
        for src in ("val x = createTempFile(child.name)\n", "val x = kotlin.io.path.createTempFile(child.name)\n",
                    "val x = kotlin.io.createTempFile(child.name, null)\n", "import java.io.File.createTempFile\n",
                    "import java.nio.file.Files.*\n", "import kotlin.io.path.*\n",
                    "val a = NotificationCompat.Action(0, child.name, pi)\n", "val p = Paths.get(dir, child.name)\n",
                    "val p = Path.of(dir, child.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val x = createTempFile("cap-", ".jpg")\n', 'val p = Paths.get(dir, "config.json")\n',
                    "val a = NotificationCompat.Action(0, getString(R.string.open), pi)\n", "import java.io.File\n",
                    "val a = NotificationCompat.Action.Builder(0, getString(R.string.open), pi)\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m4_a_log_call_cut_at_its_dot(self):
        for src in ('Log\n    .d("t", child.name)\n', "Timber\n    .d(child.name)\n", 'Log.\n    d("t", x)\n',
                    "e\n  .printStackTrace()\n", "System\n    .out.println(x)\n"):
            with self.subTest(src=src):
                self.assertTrue(any("logging" in p for _, p in self.found(src)), src)
        for src in ("val b = Log\n", 'val s = """Log\n.d(x)"""\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_l1_long_chains_and_unclosed_calls_read_in_time(self):
        for src in ("val x = " + "a . " * 8000 + "\n", "val f = File(dir,\n" * 2000, 'val x = "' + "\\${" * 8000 + '"\n'):
            start = time.monotonic()
            gate.check_source(src)
            gate.exception_problems(src)
            self.assertLess(time.monotonic() - start, 2.0)
        # A long qualifier is still read whole.
        self.assertEqual([1], self.lines("throw " + "a . " * 50 + 'IOException("x ${child.name}")\n'))
        self.assertEqual([], self.lines("throw " + "a . " * 50 + 'Problem . Error("x ${child.name}")\n'.replace("Problem . ", "Problem.")))

    def test_l3_star_import_of_system_and_ids(self):
        self.assertEqual([1], self.lines("import java.lang.System.*\n"))
        for value in ("uuid", "guid", "deviceUuid", "x.UUID"):
            with self.subTest(value=value):
                self.assertFalse(gate.bad_url_value(value))

    def test_an_unclosed_call_and_a_method_on_a_value(self):
        # A sink call that never closes is judged by its first line, never complete (fail closed); `x().Error(` and
        # `a?.Error(` are methods on a value, no throwable, as on main.
        self.assertEqual([1], self.lines("val f = File(dir,\n"))
        self.assertEqual([1], self.lines("val f = File(dir, child.name +\n"))
        for src in ('val e = x().Error("x ${child.name}")\n', 'val e = a?.Error("x ${child.name}")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))


class D247ReVerifyTest(unittest.TestCase):
    """D-247's re-verifier: the backtick-name medium and lows 1 to 3, each beside a safe twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_a_sink_called_by_its_backtick_name(self):
        for src in ('`Log`.d("t", x)\n', 'Log.`d`("t", x)\n', "b.`setContentText`(child.name)\n", "val f = ::`println`\n",
                    "`Log`\n    .d(x)\n", "val f = `File`(dir, child.name)\n", "val f = File(\n    dir, `child`.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("val `child name` = 1\n", "fun `my test`() {\n    val u = 1\n}\n", "val f = `File`(dir, UUID.randomUUID().toString())\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_low_1_a_qualifier_part_longer_than_its_window(self):
        self.assertEqual([1], self.lines("throw " + "a" * 300 + '.IllegalStateException("x $note")\n'))
        self.assertEqual([], self.lines("throw " + "A" * 300 + '.Error("x $note")\n'))  # still not a package

    def test_low_2_temp_file_suffixes_and_path_parts(self):
        for src in ("val p = java.nio.file.Path.of(dir, child.name)\n", 'val p = Paths.get(dir, child.name, "a")\n',
                    'val t = File.createTempFile("x", child.name)\n', 'val t = Files.createTempFile(dir, ".y", child.name)\n',
                    'val t = createTempFile(child.name, ".x")\n', 'val t = kotlin.io.path.createTempFile(cacheDir, child.name)\n',
                    'val t = File.createTempFile(prefix = child.name, suffix = ".x")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val t = createTempFile(dir, "x")\n', 'val t = File.createTempFile("capture-", ".jpg", dir.apply { mkdirs() })\n',
                    'val t = Files.createTempFile("cap-", null)\n', 'val p = Paths.get(dir, "a", "b.json")\n',
                    'val t = File.createTempFile(prefix = "cap-", suffix = ".jpg")\n',
                    'val t = Files.createTempFile(cacheDir, "cap-", ".jpg")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_low_3_a_cut_resource_and_extension_declarations(self):
        self.assertEqual([], self.lines("b.setContentText(getString(\n    R.string.x))\n"))
        self.assertEqual([], self.lines("b.setContentText(\n    resources.getQuantityString(R.plurals.x, n, n))\n"))
        for src in ("fun Builder.setContentText(x: String) = Unit\n", "fun File.resolve(\n    x: String) = Unit\n",
                    "fun <T> Builder.setContentText(\n    x: T) = Unit\n", "class A { fun File.resolve(x: String) = 1 }\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        self.assertEqual([1], self.lines("fun f() = x.resolve(child.name)\n"))
        self.assertEqual([1], self.lines("fun f(x: File) = x.resolve(\n    child.name)\n"))

    def test_round_2_person_named_folders_keywords_and_long_backticks(self):
        # A person's name shaped like a folder is a prefix, never a folder; `File.createTempFile` and kotlin.io's never
        # take a folder first.
        for src in ('val t = File.createTempFile(p.parentName, ".tmp")\n', 'val t = File.createTempFile(parentName, ".tmp")\n',
                    'val t = File.createTempFile(prefix = guardian.parentFirstName, suffix = ".x")\n',
                    'val t = Files.createTempFile(p.parentName, ".tmp")\n', "val t = kotlin.io.createTempFile(childDir, null)\n",
                    'val t = createTempFile(pupilRoot, ".x")\n', 'val t = File.createTempFile(p.guardianFolder, ".tmp", dir)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        self.assertIn("p.guardianFolder", self.found('val t = File.createTempFile(p.guardianFolder, ".tmp", dir)\n')[0][1])
        for src in ('val t = createTempFile(dir, "x")\n', 'val t = Files.createTempFile(cacheDir, "cap-", ".jpg")\n',
                    'val t = File.createTempFile("cap-", ".jpg", tmpDir)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        # A backtick keyword stays a name: an infix call, not a declaration.
        for src in ("x `fun` File(dir, n)\n", "x `class` File(dir, n)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        # A long backtick qualifier part, a backtick in a string before a backtick name, a name cut at the window.
        self.assertEqual([1], self.lines("throw `" + "c" * 280 + '`.IOException("x $n")\n'))
        self.assertEqual([1], self.lines('val s = "x`"; `Log`.d("t", n)\n'))
        self.assertEqual([1], self.lines("a" * 200 + "myfun File(dir, n)\n"))
        self.assertEqual([1], self.lines("myfun" + " " * 125 + "File(dir, n)\n"))  # cut exactly at `fun`
        # The io form never takes a folder first; the path form takes a folder only when named as one, with no
        # person's word, and only `dir`, `directory`, `root`, `folder` or a name ending in Dir or Directory.
        for src in ('val t = File.createTempFile(tmpDir, ".x")\n', 'val t = createTempFile(childDir, ".x")\n',
                    'val t = createTempFile(reportRoot, ".x")\n', 'val t = Files.createTempFile(parentFolder, ".x")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))

    def test_round_3_three_arguments_and_a_lone_backtick(self):
        # `Files.createTempFile(prefix, suffix, attrs)` takes a string first: three arguments make no folder; only a
        # first argument named as one is (a name like `target` is judged, fail closed).
        for src in ('val t = Files.createTempFile(p.name, ".tmp", OWNER_ONLY)\n',
                    'val t = kotlin.io.path.createTempFile(p.name, ".tmp", OWNER_ONLY)\n',
                    'val t = Files.createTempFile(p.name, null, OWNER_ONLY)\n', 'val t = Files.createTempFile(target, "cap-", ".jpg")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        # A lone backtick (no Kotlin that compiles) shifts no pair on a later line.
        self.assertEqual([2, 3], self.lines("val a = `x\n`Log`.d(T, p.name)\n`Log`.d(T, p.name)\n"))

    def test_round_4_every_part_of_a_path_forms_name(self):
        # The path forms and the bare form judge each of their first three arguments but a folder: a constant folder
        # not named as one no longer hides the suffix (re-verify round 4), and a `directory =` label is a folder.
        for src in ('val t = Files.createTempFile(TEMP_DIR, "x-", "-${p.name}")\n', 'val t = Files.createTempFile(TEMP_ROOT, "x-", p.name)\n',
                    'val t = kotlin.io.path.createTempFile(CACHE, "x-", p.name)\n',
                    'val t = Files.createTempFile(TMP, "a", p.name, OWNER_ONLY)\n',
                    'val t = Files.createTempFile(photoFile.name, "x-", p.name)\n',
                    'val t = Files.createTempFile(directory = TMP, prefix = "a", suffix = p.name)\n',
                    'val t = createTempFile(TMP, "a", p.name)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val t = Files.createTempFile(cacheDir.toPath(), "x-", ".jpg")\n', 'val t = Files.createTempFile(TMP, "a", ".x", OWNER_ONLY)\n',
                    'val t = Files.createTempFile(directory = workPath, prefix = "a", suffix = ".x")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_round_5_every_argument_but_a_folder_or_attributes(self):
        for src in ('val t = kotlin.io.createTempFile(directory = cacheDir, suffix = ".jpg", prefix = child.name)\n',
                    'val t = kotlin.io.createTempFile(directory = dir, prefix = "a", suffix = pupil.name)\n',
                    'val t = kotlin.io.createTempFile(prefix = "a", directory = dir, suffix = pupil.name)\n',
                    'val t = kotlin.io.path.createTempFile(attributes = *a, directory = dir, prefix = "a", suffix = pupil.name)\n',
                    'val t = Files.createTempFile(cacheDir, "cap-", ".jpg", *attrs)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val t = kotlin.io.createTempFile(directory = cacheDir, suffix = ".jpg", prefix = "cap-")\n',
                    'val t = kotlin.io.path.createTempFile(attributes = *a, directory = dir, prefix = "a", suffix = null)\n',
                    'val t = Files.createTempFile(cacheDir, "cap-", ".jpg", OWNER_ONLY)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))


class D247ReplayTest(unittest.TestCase):
    """D-247: the liaison's replay of 1117b084 (MH1, M1, M4's cheap parts, the k == 0 nit), each beside a safe twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_mh1_a_class_literal_on_the_line_before_a_cut_call_is_no_declaration(self):
        # The declaration window crosses lines: a line ending in `C::class` made the next line's cut sink call read as
        # `class File(`, so it was skipped (a regression against main, fail open). A class literal, a member's dot or a
        # backtick name before the keyword makes it no keyword.
        for src in ("fun m1(b: B, child: C) = b.apply {\n    val k = C::class\n    setContentText(\n        child.name)\n}\n",
                    "fun m1(b: B, child: C) = b.apply {\n    val k = C :: class\n    setContentText(\n        child.name)\n}\n",
                    "fun m(child: C) {\n    val k = C::class\n    val f = File(\n        dir, child.name)\n}\n",
                    "fun m(child: C) {\n    val k = C::class\n    val c = NotificationChannel(\n        ID, child.name, IMPORTANCE)\n}\n"):
            with self.subTest(src=src):
                self.assertEqual([3], self.lines(src), self.found(src))
        self.assertTrue(gate.declared("class File(", 6))
        self.assertFalse(gate.declared("val k = C::class\nFile(", 17))
        self.assertFalse(gate.declared("val k = C::\n    class\nFile(", 22))

    def test_mh1_a_declaration_cut_over_lines_is_still_one(self):
        # The other direction (the reviewer's N6, the window kept to the call's line): a keyword on the line before
        # still declares the name, so its parameters are no arguments.
        for src in ("fun\n    setContentText(\n        x: String) = Unit\n",
                    "class\nFile(\n    val a: String,\n    val b: String)\n",
                    "fun Builder.\n    setContentText(\n        x: String) = Unit\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m1_a_message_value_after_an_unspaced_plus(self):
        for src, value in (('fun f() { throw IllegalStateException("bad "+note+".") }\n', "note"),
                           ('fun f() { error("bad "+note+".") }\n', "note"),
                           ('fun f() { error("bad " +note) }\n', "note")):
            with self.subTest(src=src):
                found = gate.exception_problems(src)
                self.assertEqual(1, len(found), found)
                self.assertTrue(found[0][2].endswith(": " + value), found)
        self.assertEqual([], gate.exception_problems('fun f() { error("bad "+"input"+".") }\n'))
        # A number's exponent sign is no `+` between parts (the replay review's nit): the value is the number.
        found = gate.exception_problems('fun f() { error("x" + 1e+5) }\n')
        self.assertEqual(1, len(found), found)
        self.assertTrue(found[0][2].endswith(": 1e+5"), found)
        self.assertEqual(["a", "b1e", "5"], gate.plus_parts("a + b1e+5"))

    def test_m4_paths_and_path_imports(self):
        for src in ("import java.nio.file.Paths as P\n", "import java.nio.file.Path as Q\n",
                    "import java.nio.file.Paths.get\n", "import java.nio.file.Path.of\n", "import java.nio.file.Paths.*\n",
                    "typealias Q = Path\n", "typealias Q = java.nio.file.Path\n", "val r = Paths::get\n",
                    "val r = Path :: of\n"):  # a bare Path may be java.nio.file's (re-verifier, medium)
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("import java.nio.file.Paths\n", "import java.nio.file.Path\n",
                    "import androidx.compose.ui.graphics.Path as GPath\n", "typealias P = androidx.compose.ui.graphics.Path\n",
                    "val f = ::Path\n"):  # graphics `Path` is no sink (the replay review's low)
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m4_a_throwable_or_check_called_by_its_backtick_name(self):
        for src in ('fun f() { `error`("bad $note") }\n', 'fun f() { throw `Throwable`("bad $note") }\n',
                    'fun f() { `require`(ok) { "bad $reason" } }\n', 'fun f() { throw `IllegalStateException`("x $n") }\n'):
            with self.subTest(src=src):
                found = gate.exception_problems(src)
                self.assertEqual(1, len(found), found)
                self.assertNotIn("`", found[0][1])  # the key is the call as read, backticks unwrapped
        self.assertEqual([], gate.exception_problems('fun f() { `error`("bad input") }\n'))

    def test_a_qualifier_read_back_to_the_file_start_reads_no_last_character(self):
        # exception_calls read code[k - 1] with k == 0: the file's last character. A backtick there made a qualifier
        # of the whole file (a finding with an empty key); now it reads as the same text without it does.
        for text in ('.IllegalStateException("x $n")\nval a = `b c`', '.Error("x $n") + `q`'):
            with self.subTest(text=text):
                self.assertEqual(gate.exception_problems(text.rstrip("`")), gate.exception_problems(text))
                self.assertTrue(all(key for _, key, _ in gate.exception_problems(text)))


class D271Test(unittest.TestCase):
    """D-271: the replay lows of #213 (L1 to L3) and the D-247 Known gaps taken here, each beside a safe twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_l1_a_backtick_name_ending_a_line_lends_nothing_to_the_next_lines_keyword(self):
        # A line ending in a backtick name that is not a plain name made a true declaration cut over lines a call.
        for src in ("val k = `my value`\nclass File(\n    val a: String,\n    val b: String)\n",
                    "val k = `my value`\nfun setContentText(\n    x: String) = Unit\n",
                    "val k = a.\nfun setContentText(\n    x: String) = Unit\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        # Against the keyword, or a dot on its line, it is still no keyword (text that does not compile: fail closed).
        for src in ("val f = a `b c`fun File(dir, child.name)\n", "val f = x.fun File(dir, child.name)\n",
                    "val f = x. fun File(dir, child.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))

    def test_l2_a_graphics_path_star_import_is_no_static_call(self):
        self.assertEqual([], self.lines("import androidx.compose.ui.graphics.Path.*\n"))
        self.assertEqual([], self.lines("import android.graphics.Path.of\n"))
        for src in ("import java.nio.file.Path.*\n", "import java.nio.file.Path.of\n", "import kotlin.io.path.div\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))

    def test_l3_and_unlisted_sinks(self):
        bad = ("b.addMessage(child.name, t, p)\n", "s.addMessage(\n    \"Hi ${child.name}\", t, p)\n",
               "val m = NotificationCompat.MessagingStyle.Message(note, t, p)\n",
               "val p = Person.Builder().setName(child.name).build()\n",                "val o = context.openFileOutput(\"r-${child.name}.pdf\", 0)\n", "val o = openFileOutput(child.name, 0)\n",
               "val f = getFileStreamPath(child.name)\n", "val i = context.openFileInput(child.name)\n",
               "context.deleteFile(child.name)\n", "val d = getDatabasePath(child.name)\n", "val d = getDir(child.name, 0)\n",
               "val s = getSharedPreferences(child.name, 0)\n", "import androidx.core.app.NotificationCompat.MessagingStyle.Message\n",
               "val r = b::addMessage\n", "val r = ::openFileOutput\n")
        self.assertEqual([2], self.lines("val p = Person.Builder()\n    .setName(child.name)\n"))
        for src in bad:
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        ok = ("b.addMessage(getString(R.string.new_mark), t, p)\n", "b.addMessage(message)\n",
              "val p = Person.Builder().setName(getString(R.string.you)).build()\n", "val o = openFileOutput(\"secure\", 0)\n",
              "val s = getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE)\n", "val d = getDir(\"cache\", 0)\n")
        for src in ok:
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_kotlin_io_path_and_a_one_argument_paths_get(self):
        for src in ("val p = kotlin.io.path.Path(dir, child.name)\n", "val p = Path(base, \"r-${child.name}.pdf\")\n",
                    "val p = Paths.get(\"/data/${child.name}\")\n", "val p = Path.of(child.name)\n",
                    "val p = kotlin.io.path.Path(\"/d/\" + child.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ("val p = Path()\n", "val p = Paths.get(\"/data/${base}/report.pdf\")\n", "val p = Path(base, \"r.pdf\")\n",
                    "import kotlin.io.path.Path\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_url_keys_with_other_characters(self):
        for key in ("a:b", "a~b", "a+b", "a@b", "a!b"):
            src = f'val u = "https://x/y?{key}=${{child.name}}"\n'
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
            src = f'val u = "https://x/y?{key}=" + child.name\n'
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        self.assertEqual([], self.lines('val u = "https://x/y?a:b=${id}"\n'))

    def test_a_backtick_data_class_field(self):
        self.assertTrue(gate.data_class_problems("data class Pupil(val id: String, val `name`: String)\n"))
        self.assertTrue(gate.data_class_problems("data class Pupil(val id: String, var `childName`: List<String>)\n"))
        self.assertEqual([], gate.data_class_problems("data class Pupil(val id: String, val `count`: String)\n"))

    def test_m3_a_one_argument_files_folder_part_is_judged(self):
        for src in ('val f = File("/data/${c.name}/report.pdf")\n', 'val f = File("${base.path}/${c.name}/r.pdf")\n',
                    'val f = File("${c.name}${if (a) "/" else ""}.pdf")\n', 'val f = File("$who/r.pdf")\n',
                    'val f = File("${childDir.path}/r.pdf")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val f = File("${base.path}/r.pdf")\n', 'val f = File("$cacheDir/${UUID.randomUUID().toString()}.pdf")\n',
                    'val f = File("/data/$ROOT_NAME/r.pdf")\n', 'val f = File("${dir.absolutePath}/secure")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m4_imports_typealiases_and_references_cut_over_lines(self):
        for src, line in (("import java.io\n    .File as Doc\n", 1), ("import java.lang.System\n    .out\n", 1),
                          ("import java.nio.file\n    .Files.*\n", 1), ("val x = 1\ntypealias Doc =\n    java.io.File\n", 2),
                          ("typealias Doc = java.io\n    .File\n", 1), ("typealias `My Doc` = File\n", 1),
                          ("typealias Q =\n    java.nio.file\n    .Path\n", 1),
                          ("val r = Paths::\n    get\n", 1), ("val say = ::\n    println\n", 1), ("val r = b::\n    setContentText\n", 1)):
            with self.subTest(src=src):
                self.assertEqual([line], self.lines(src), self.found(src))
        for src in ("import java.io\n    .File\n", "import androidx.compose.ui.graphics\n    .Path.*\n",
                    "typealias Doc =\n    Map<String, Int>\n", "val r = Foo::\n    bar\n", "typealias `My Doc` = Map<String, Int>\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_m2_url_forms(self):
        for src, line in (('val u = "https://x/y?" + "name=${c.name}"\n', 1), ('val u = "https://x/y?" +\n    "name=${c.name}"\n', 1),
                          ('val u = "https://x/y?"\n    + "name=${c.name}"\n', 1), ('val u = "https://x/y?" +\n    "name=" + c.name\n', 1),
                          ('val u = "https://x/y?name=".plus(c.name)\n', 1), ('val u = "https://x/y?a=1&name=" .plus( c.name)\n', 1),
                          ('val u = "https://x/y?name=%s"\n    .format(c.name)\n', 1),
                          ('val u = String.format(\n    "https://x/y?name=%s", c.name)\n', 1),
                          ('val u = String.format(\n    Locale.ROOT,\n    "https://x/y?name=%s",\n    c.name)\n', 1),
                          ('api.call(X, token, query =\n    "name=${c.name}")\n', 1), ('api.call(X, token, query =\n    "q=" + typed)\n', 1)):
            with self.subTest(src=src):
                self.assertEqual([line], self.lines(src), self.found(src))
        for src in ('val u = "https://x/y?" + "id=${c.id}"\n', 'val u = "https://x/y?" +\n    "id=$id"\n',
                    'val u = "https://x/y?id=".plus(id)\n', 'val u = "https://x/y?id=%s"\n    .format(id)\n',
                    'val u = String.format(\n    "https://x/y?id=%s", id)\n', 'api.call(X, token, query =\n    "id=$id")\n',
                    'val a = "why?" + "no"\n', 'val q = x == y\nval query =\n    1\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_nested_cut_calls_are_bounded(self):
        for n in (1000, 3000):
            src = "val f = " + "File(\n" * n + "x" + ")" * n + "\n"
            start = time.time()
            found = gate.check_source(src)
            self.assertLess(time.time() - start, 5, n)
            self.assertTrue(any("too long to read" in p for _, _, p in found))
        src = "val f = File(\n    dir, " + '"' + "a" * 1200 + '")\n'  # long but under the bound: read as before
        self.assertEqual([], self.lines(src), self.found(src))
        self.assertEqual([1], self.lines("val f = File(\n    dir, " + '"' + "a" * 1600 + '")\n'))

    def test_a_qualifier_cut_before_a_sink_or_not_written_out(self):
        for src in ('val c = android.app.NotificationChannel("c", child.name, 3)\n',
                    "val a = androidx.core.app.NotificationCompat.Action.Builder(i, child.name, p)\n",
                    "val f = java.io\n    .File(dir, child.name)\n", "val t = java.nio.file.Files\n    .createTempFile(child.name, \".x\")\n",
"val f = kotlin.io.path\n    .Path(dir, child.name)\n",
                    "val c = NotificationCompat\n    .Action\n    .Builder(i, child.name, p)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val f = java.io.File(dir, "x")\n', "val f = java.io\n    .File(dir, UUID.randomUUID().toString())\n",
                    'val c = android.app.NotificationChannel("c", getString(R.string.ch), 3)\n', "val f = x().File(dir, child.name)\n",
                    "val f = Outer.File(dir, child.name)\n"):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        self.assertIn(1, self.lines("val t = Files.\n    createTempFile(child.name, \".x\")\n"))
        # Linear: a long spaced chain before a sink is read once (a pattern with the qualifier in it took 44 s here).
        start = time.time()
        self.assertEqual([1], self.lines("val x = " + "a . " * 20000 + "File(dir, child.name)\n"))
        self.assertLess(time.time() - start, 5)

    def test_review_round_1(self):
        # H1: a folder-named value is never a one-argument file's last part.
        for src in ('val f = File("/data/$base")\n', 'val f = File("/data/${row.base}")\n', 'val f = File("/x/$displayNameDir")\n',
                    'val f = File("$cacheDir")\n', 'val f = File("${base}${stableHash("a/b")}")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        # L1: a folder given by a call with an argument.
        self.assertEqual([], self.lines('val f = File("${context.getExternalFilesDir(null)}/report.pdf")\n'))
        # M4: the messaging style by another name.
        for src in ("import androidx.core.app.NotificationCompat.MessagingStyle.*\n",
                    "import androidx.core.app.NotificationCompat.MessagingStyle as MS\n", "typealias MS = NotificationCompat.MessagingStyle\n",
                    "val m = NotificationCompat.MessagingStyle.Message(child.name, 0L, p)\n",
                    "val m = Notification.MessagingStyle.Message(child.name, 0L, p)\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        # L3: String.format with its package, cut over lines.
        self.assertEqual([1], self.lines('val u = java.lang.String.format(\n    "https://x/y?name=%s", c.name)\n'))
        # M1 and M2: linear.
        for src in ("val x = " + "a." * 20000 + "Message(1)\n", "val x = " + "a\n." * 10000 + "Message(1)\n",
                    ('String.format("?a=%s",\n' * 174 + ")" * 174 + "\n") * 2):
            with self.subTest(n=len(src)):
                start = time.time()
                gate.check_source(src)
                self.assertLess(time.time() - start, 5)

    def test_reverify_round_1(self):
        for src in ('val f = File("/data/$base/")\n', 'val f = File("$base/")\n', 'val f = File("${base}/")\n',
                    'val f = File("$filesDir/$base/")\n', 'val f = File("/data/$base/.")\n', 'val f = File("$cacheDir/..")\n',
                    "typealias M = NotificationCompat.MessagingStyle.Message\n", "typealias M = MessagingStyle.Message\n"):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        for src in ('val f = File("$filesDir/report.pdf")\n', 'val f = File("$base/$EXPORT_NAME/")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        # Nested sink calls on one line: linear, and one longer than the bound is a finding.
        for src in ("val x = " + "s.addMessage(" * 20000 + ")" * 20000 + "\n", "val x = " + "File(" * 20000 + ")" * 20000 + "\n",
                    "val x = " + "MessagingStyle.Message(" * 20000 + ")" * 20000 + "\n", "val x = " + "File(" * 20000 + "\n"):
            with self.subTest(n=src[8:20]):
                start = time.time()
                found = gate.check_source(src)
                self.assertLess(time.time() - start, 5)
                self.assertTrue(found)
        self.assertIn("too long to read", " ".join(p for _, _, p in gate.check_source(
            'val f = File(dir, "' + "a" * 1600 + '")\n')))
        self.assertEqual([], self.lines('val f = File(dir, "' + "a" * 1200 + '")\n'))

    def test_a_too_long_calls_key_is_bounded(self):
        # Its key is the call's first CUT_CALL_MAX characters, never the line's rest (a slice per call was quadratic).
        found = gate.cut_call_problems("val x = " + "File(" * 2000 + "\nx\n")
        self.assertTrue(found)
        self.assertTrue(all(len(key) <= gate.CUT_CALL_MAX for _, key, _ in found), max(len(k) for _, k, _ in found))

    def test_reverify_round_2(self):
        pad = "/*" + "x" * 1600 + "*/"
        for src in ('fun f(c: C) {\n    val u = "https://x/y?name=%s".format(c.name ' + pad + ')\n}\n',
                    'fun f(c: C) {\n    val u = String.format("https://x/y?name=%s", c.name, ' + "1+" * 800 + '1)\n}\n',
                    'fun f(c: C) {\n    val u = "https://x/y?name="\n        .plus(c.name ' + pad + ')\n}\n',
                    'fun f(c: C) {\n    val u = "https://x/y?id=%s&t=%s&name=%s".format(c.id, "' + "x" * 300 + '", c.name,\n        1)\n}\n',
                    'val f = File("/data/$base//")\n', 'val f = File("""/data/$base/""")\n', 'val f = File("/data/$base/./")\n',
                    'val f = File("/data/$base/../")\n', 'val f = File("/data/" + c.name, "")\n', 'val f = File("/data/${c.name}", "")\n',
                    'val f = File(base, "")\n'):
            with self.subTest(src=src[:70]):
                self.assertTrue(self.lines(src), src[:70])
        for src in ('val f = File(dir, "report.pdf")\n', 'val f = File("$filesDir/x", "")\n', 'val f = File("$base/report.pdf")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_reverify_round_3_a_dot_child_is_the_parent(self):
        for src in ('val f = File(c.name, ".")\n', 'val f = File(c.name, "./")\n', 'val f = File(c.name, "/")\n',
                    'val f = File("/d/${c.name}", ".")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), self.found(src))
        self.assertEqual([], self.lines('val f = File("$base/report.pdf", ".")\n'))


class D272Test(unittest.TestCase):
    """D-272: a path's child read by its text, not its spelling (the liaison's replay of #220's last fix)."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    # Children that resolve to the parent: `File(parent, child)` names the parent.
    PARENT_FORMS = ('"."', '"././"', '".//"', '"//"', '"/."', '"./."', '"\\u002E"', '"\\u002F"', '"\\u002E\\u002F"',
                    '"${"."}"', '"${""}"', '"${"." + ""}"', '"." + ""', '"" + ""', '("." + "")', '"""."""', '"""/"""',
                    '""""""', '"""./"""', '"""${"."}"""')
    # Their safe twins: each names a fixed file.
    NAME_FORMS = ('"a"', '"./a"', '"a/."', '"a//"', '"\\u002Ea"', '"\\u002Fa"', '"${"a"}"', '"." + "a"', '"" + "a"',
                  '"""a"""', '"""./a"""', '"""${"a"}"""')

    def test_a_child_that_resolves_to_the_parent_names_the_parent(self):
        for child in self.PARENT_FORMS:
            with self.subTest(child=child):
                self.assertEqual([1], self.lines('val f = File(c.name, %s)\n' % child), child)
                self.assertEqual([], self.lines('val f = File("$base/report.pdf", %s)\n' % child),
                                 self.found('val f = File("$base/report.pdf", %s)\n' % child))

    def test_its_safe_twin_names_a_file(self):
        # (`("a")` and `"${"." + "a"}"` stay findings: a name in parentheses or a template's joined code is not a
        # fixed pattern to `safe_name`, fail closed as before D-272.)
        for child in self.NAME_FORMS:
            with self.subTest(child=child):
                self.assertEqual([], self.lines('val f = File(c.name, %s)\n' % child),
                                 self.found('val f = File(c.name, %s)\n' % child))

    def test_a_child_naming_a_folder_above_fails(self):
        for child in ('".."', '"a/.."', '"../a"', '"\\u002E\\u002E"', '"${".."}"', '"." + "."', '"""a/.."""'):
            with self.subTest(child=child):
                self.assertEqual([1], self.lines('val f = File("$base/report.pdf", %s)\n' % child), child)
        self.assertEqual([], self.lines('val f = File("$base/report.pdf", "a..b")\n'))

    def test_a_child_with_no_fixed_name_may_be_the_parent(self):
        # `"$FOO"` passes as a name, but may be empty: then the path names the parent, judged too (fail closed).
        for src in ('val f = File(c.name, "$FOO")\n', 'val f = File(c.name, "${FOO}/$BAR")\n',
                    'val f = File(c.name, "$FOO" + "")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val f = File(c.name, "$FOO.pdf")\n', 'val f = File("$base/report.pdf", "$FOO")\n',
                    'val f = File(c.name, FOO)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_a_path_whose_parts_resolve_to_the_first_names_it(self):
        head = "import java.nio.file.Paths\nimport java.nio.file.Path\n"
        for call in ('Paths.get(c.name, ".")', 'Path.of(c.name, ".")', 'Path(c.name, ".")', 'Paths.get(c.name, "")',
                     'Paths.get(c.name, ".", "")', 'java.nio.file.Paths.get(c.name, "./")', 'Path.of(c.name, "a/..")',
                     'Paths.get(c.name, "\\u002E")'):
            with self.subTest(call=call):
                self.assertEqual([3], self.lines(head + "val f = %s\n" % call), call)
        for call in ('Paths.get(c.name, "a")', 'Path.of(c.name, ".", "a")', 'Path(c.name, "a", ".")',
                     'Paths.get("$base/report.pdf", ".")', 'Path.of(dir, "report.pdf")'):
            with self.subTest(call=call):
                self.assertEqual([], self.lines(head + "val f = %s\n" % call), self.found(head + "val f = %s\n" % call))

    def test_accepted_false_positives_stay_fail_closed(self):
        # The safe direction, recorded in the D-272 row: a folder value named alone is no fixed path, and a raw
        # string holding quotes is not read.
        for src in ('val f = File(filesDir, ".")\n', 'val f = File(filesDir, "")\n', 'val f = File(dir, """"""")\n',
                    'val f = File(dir, """a"b""")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)

    def test_literal_text(self):
        for expr, text in (('"a"', "a"), ('"\\u002E"', "."), ('"${"."}"', "."), ('"." + ""', "."), ('"""/"""', "/"),
                           ('("." + "a")', ".a"), ('"\\$x"', "$x"), ('"\\n"', "\n")):
            with self.subTest(expr=expr):
                self.assertEqual(text, gate.literal_text(expr))
        for expr in ("name", '"$x"', '"${f()}"', "", '"a".trim()'):
            with self.subTest(expr=expr):
                self.assertIn(gate.UNKNOWN, gate.literal_text(expr))

    def test_a_one_argument_paths_last_part_read_by_its_text(self):
        # #220's list: `\u002E` or `${""}` as a path's last part names no file, so the folder value before it is the
        # name; `..` in any spelling names a folder above.
        for src in ('val f = File("/data/$base/\\u002E")\n', 'val f = File("/data/$base/${""}")\n',
                    'val f = File("/data/$base/${"."}/")\n', 'val f = File("""/data/$base/${"."}""")\n',
                    'val f = File("/data/$base/\\u002E\\u002E")\n', 'val f = File("/data/$base/${".."}")\n',
                    'val f = File("/data/x/..")\n', 'val f = File("..")\n', 'val f = File("\\u002E\\u002E")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val f = File("/data/$base/x.pdf")\n', 'val f = File("/data/$base/\\u002Ex.pdf")\n',
                    'val f = File("/data/$base/${"x"}.pdf")\n', 'val f = File("""/data/$base/x.pdf""")\n',
                    'val f = File("/data/$base/x.pdf/\\u002E")\n', 'val f = File("$base/report.pdf")\n',
                    'val f = File("""/data/$base/\\u002E""")\n'):  # a raw string's `\u002E` is its own text
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_url_text_joined_in_parentheses_or_by_plus(self):
        # #220's list: `"?" + ("name=...")`; a key with an escaped `$`, or pieces mixed (`a${x}b`). (An escaped `$`
        # before a name, `na\$me`, is still read as a template too: the string's kind is not known, fail closed.)
        for src in ('val u = "https://x/y?" + ("name=" + c.name)\n', 'val u = "https://x/y?" + ("name=${c.name}")\n',
                    'val u = "https://x/y?" + (("name=") + c.name)\n', 'val u = "https://x/y?".plus("name=${c.name}")\n',
                    'val u = "https://x/y?" + ( "name=" + c.name)\n', 'val u = "https://x/y?na\\$me=" + c.name\n',
                    'val u = "https://x/y?a${K}b=" + c.name\n', 'val u = "https://x/y?id=1&na\\$me=${c.name}"\n',
                    'val u = "https://x/y?" +\n    ("name=" + c.name)\n', 'val u = "https://x/y?" +\n    .plus("name=${c.name}")\n',
                    'val u = "https://x/y?na\\$me="\n    + c.name\n', 'val u = "https://x/y?a\\$=" + c.name\n', 'val u = "https://x/y?a${K}b="\n    + c.name\n'):
            with self.subTest(src=src):
                self.assertTrue(self.lines(src), src)
        for src in ('val u = "https://x/y?" + ("id=" + c.id)\n', 'val u = "https://x/y?" + ("id=${c.id}")\n',
                    'val u = "https://x/y?a\\$=" + c.id\n', 'val u = "https://x/y?" +\n    ("id=" + c.id)\n',
                    'val u = "https://x/y?a${K}b="\n    + c.id\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_key_at_end_is_read_from_the_end(self):
        for text in ('"?name="', '"?name=" ', '"""?name="""', '?na\\$me="', '?a${K}="', '?a$="', '?a.b="', "?a="):
            with self.subTest(text=text):
                self.assertTrue(gate.key_at_end(text), text)
        for text in ('"?name"', '"?name=x"', '"?=="', '"=" "', "=", '?a ="', ""):
            with self.subTest(text=text):
                self.assertFalse(gate.key_at_end(text), text)
        # #220's list (pre-existing): 40k characters of `.format(c.id)` after URL text took 7 s; now linear.
        src = 'val u = "https://x/y?id=$a" + "' + ".format(c.id)" * 3000 + '"\n'
        began = time.monotonic()
        gate.check_source(src)
        self.assertLess(time.monotonic() - began, 1.5)

    def test_the_deprecated_messaging_style_takes_text(self):
        # #220's list: `MessagingStyle(CharSequence)` takes the user's name as text.
        for src in ('val st = NotificationCompat.MessagingStyle(c.name)\n', 'val st = MessagingStyle("$who")\n',
                    'val st = Notification.MessagingStyle(user.displayName)\n', 'val st = MessagingStyle(c.name + "")\n',
                    'val st = androidx.core.app.NotificationCompat.MessagingStyle(c.name)\n', 'val st = MessagingStyle(title)\n',
                    'val st = MessagingStyle(\n    c.name)\n', 'val st = MessagingStyle(c.label())\n'):
            with self.subTest(src=src):
                self.assertTrue(self.lines(src), src)
        for src in ('val st = NotificationCompat.MessagingStyle(me)\n', 'val st = MessagingStyle(getString(R.string.you))\n',
                    'val st = MessagingStyle(Person.Builder().setName(getString(R.string.you)).build())\n',
                    'val st = MessagingStyle(self.person)\n', 'val st = MessagingStyle("You")\n',
                    'val st = NotificationCompat.MessagingStyle.Message("a", 1L, me)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_a_resolved_name_that_names_no_file_leaves_the_receiver(self):
        for src in ('val f = dir.resolve(".")\n', 'val f = dir.resolve("")\n', 'val f = dir.resolve("\\u002E")\n',
                    'val f = dir.resolve("a/..")\n', 'val f = dir.resolveSibling("./")\n', 'val f = p.resolve("""/""")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val f = dir.resolve("report.pdf")\n', 'val f = dir.resolve("./report.pdf")\n',
                    'val f = dir.resolveSibling("x.pdf")\n', 'val f = dir.resolve(REPORT)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_review_1_a_child_that_may_name_nothing_or_a_folder_above(self):
        # A `.` beside unknown pieces is no name (`"." + EXT` may be `.`); `..` beside them may be `..`.
        for src in ('val f = File(pupil.name, "." + EXT)\n', 'val f = File(pupil.name, ".$EXT")\n',
                    'val f = File(pupil.name, "$EXT.")\n', 'val f = File(pupil.name, "$A.$B")\n',
                    'val f = File("$base/report.pdf", "..$EXT")\n', 'val f = File("$base/report.pdf", "$EXT..")\n',
                    'val f = File("$base/report.pdf", "a/..$EXT")\n', 'val f = pupilDir.resolve("$EXT")\n',
                    'val f = base.resolve(".$EXT")\n', 'val f = base.resolve("..$EXT")\n', 'val f = base.resolveSibling("$EXT")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val f = File(pupil.name, "a.$EXT")\n', 'val f = File(pupil.name, "$EXT.pdf")\n',
                    'val f = File(pupil.name, "...x$EXT")\n', 'val f = File("$base/report.pdf", ".$EXT")\n',
                    'val f = base.resolve("r.$EXT")\n', 'val f = base.resolve(EXT)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_review_1_a_last_part_whose_text_holds_a_slash(self):
        for src in ('val f = File("/data/$base/\\u002F")\n', 'val f = File("/data/$base/${"/"}")\n',
                    'val f = File("/data/$base/${"/."}")\n', 'val f = File("/data/$base/.\\u002F")\n',
                    'val f = File("""/data/$base/${"/"}""")\n', 'val f = File("/data/$base/${"x/.."}")\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val f = File("/data/$base/\\u002Fx.pdf")\n', 'val f = File("/data/$base/${"/x.pdf"}")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_review_1_messaging_style_by_a_name_that_may_be_text(self):
        for src in ('val st = NotificationCompat.MessagingStyle(child)\n', 'val st = MessagingStyle(c.teacher)\n',
                    'val st = MessagingStyle(c.sender)\n', 'val st = MessagingStyle(c.from)\n', 'val st = MessagingStyle(label)\n'):
            with self.subTest(src=src):
                self.assertEqual([1], self.lines(src), src)
        for src in ('val st = MessagingStyle(you)\n', 'val st = MessagingStyle(myPerson)\n', 'val st = MessagingStyle(self)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))

    def test_review_1_literal_text_is_linear_in_its_parentheses(self):
        self.assertEqual(".", gate.literal_text("(" * 4000 + '"."' + ")" * 4000))
        self.assertIn(gate.UNKNOWN, gate.literal_text('("a") + ("b"'))
        self.assertEqual("ab", gate.literal_text('("a") + ("b")'))
        self.assertEqual(0, gate._outer_parens('("a") + ("b")'))
        self.assertEqual(0, gate._outer_parens("((x)"))  # unbalanced: none taken off (a mutant survived without it)
        self.assertEqual(1, gate._outer_parens("(f(x))"))
        self.assertEqual(2, gate._outer_parens('(("a") + ("b"))'.join("()")))
        began = time.monotonic()
        gate.literal_text("(" * 20000 + '"."' + ")" * 20000)
        self.assertLess(time.monotonic() - began, 1.0)

    def test_reverify_1_children_and_names(self):
        head = "import java.nio.file.Paths\n"
        for src in ('val f = File(pupil.name, EXT + ".")\n', 'val f = File(pupil.name, EXT + "")\n',
                    head + 'val f = Paths.get(pupil.name, EXT + ".")\n', 'val f = base.resolve(EXT + ".")\n',
                    'val f = File("/data/$dir/..$EXT")\n', 'val f = base.div("..")\n', 'val f = base.div(".$EXT")\n',
                    'val f = base.div("")\n', 'val st = MessagingStyle(namePerson)\n', 'val st = MessagingStyle(childNamePerson)\n',
                    'val st = MessagingStyle(user)\n', 'val st = MessagingStyle(c.user)\n', 'val st = MessagingStyle(USER)\n',
                    'val st = MessagingStyle(StringBuilder(child.name).build())\n', 'val st = MessagingStyle(self.user)\n',
                    'val st = MessagingStyle(childPerson)\n', 'val st = MessagingStyle(pupilPerson)\n', 'val f = base.div("..$EXT")\n',
                    'val f = base.div("a/..$EXT")\n'):
            with self.subTest(src=src):
                self.assertTrue(self.lines(src), src)
        # Accepted: a last part that may name nothing leaves a folder's value (no person's word) as the name.
        for src in ('val f = File(pupil.name, EXT + ".pdf")\n', 'val f = File("/data/$dir/r.$EXT")\n', 'val f = base.div("x.pdf")\n',
                    'val f = x.div(2)\n', 'val f = x.div(n)\n', 'val st = MessagingStyle(myPerson)\n', 'val f = File(dir, NAME)\n',
                    'val f = File("/data/$dir/$EXT")\n', 'val f = File("/data/$dir/.$EXT")\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        # Nested joins: no recursion error, read as unknown past the bound.
        self.assertIn(gate.UNKNOWN, gate.literal_text("(" * 500 + '"a"' + ' + "b")' * 500))
        self.assertEqual("ab", gate.literal_text("(" * 40 + '"a"' + ' + "b")' + ")" * 39))

    def test_reverify_2(self):
        for src in ('val f = base.div(other = "..")\n', 'val f = base.div(other = "")\n', 'val f = File("..$EXT")\n',
                    'val f = File("$EXT..")\n', 'val f = File("""..$EXT""")\n',
                    'val st = MessagingStyle(StringBuilder(Person.Builder()).build())\n',
                    'val st = MessagingStyle(foo(Person.Builder(), child.name).build())\n',
                    'val st = MessagingStyle(x.also { Person.Builder() }.build())\n', 'val st = MessagingStyle(chatPerson)\n',
                    'val st = MessagingStyle(nickPerson)\n', 'val st = MessagingStyle(contactPerson)\n'):
            with self.subTest(src=src):
                self.assertTrue(self.lines(src), src)
        for src in ('val f = base.div(other = "x.pdf")\n', 'val f = File("$EXT.pdf")\n', 'val f = File("a..$EXT")\n',
                    'val st = MessagingStyle(androidx.core.app.Person.Builder().setName(getString(R.string.you)).build())\n',
                    'val st = MessagingStyle(this.me)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))


class D273Test(unittest.TestCase):
    """D-273: URL text read by its spelling as well as its text; the unclosed `${` reads linear."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    # Each with a person's value, beside a twin with an id.
    FORMS = ('"https://e/x?\\u006eame=${c.%s}"', '"https://e/x\\u003Fname=${c.%s}"', '"https://e/x\\u003fname=${c.%s}"',
             '"https://e/x?id=1\\u0026name=${c.%s}"', '"https://e/x?name\\u003D${c.%s}"', '"https://e/x?name\\u003d${c.%s}"',
             '"https://e/x?na" + "me=${c.%s}"', '"https://e/x?na" + "me=" + c.%s', '"https://e/x?na".plus("me=${c.%s}")',
             '"https://e/x?na" + ("me=${c.%s}")', '"https://e/x?na" +\n    "me=${c.%s}"', '"https://e/x?a" + "b" + "c=${c.%s}"',
             '"https://e/x?na\\nme=${c.%s}"',
             # review 1
             '"https://e/x?name" + "=" + c.%s', '"https://e/x?" + "name" + "=" + c.%s', '"https://e/x?name" +\n "=${c.%s}"',
             '"https://e/x?na".plus(\n "me=${c.%s}")', '"https://e/x?" +\n "na" +\n "me=${c.%s}"',
             '"https://e/x?na" + "me".plus("=") + c.%s', '"https://e/x?name" + \'=\' + c.%s',
             '"https://e/x?" + ("name") + "=" + c.%s', '"https://e/x?name" + \"\"\"=\"\"\" + c.%s',
             '"https://e/x?" + k + "=" + c.%s'.replace("k + ", "KEY + "), '"https://e/x?name" + "$EQ" + c.%s',
             '"x\\u0026name=${c.%s}"')

    def test_a_url_key_spelled_another_way_is_read(self):
        for form in self.FORMS:
            with self.subTest(form=form):
                self.assertEqual([1], self.lines("val u = " + form % "name" + "\n"), form)
                self.assertEqual([], self.lines("val u = " + form % "id" + "\n"), self.found("val u = " + form % "id" + "\n"))
        # `${"?"}` and `${'?'}` start URL text too; the template itself is then a value: accepted, fail closed.
        for form in ('"https://e/x${"?"}name=${c.name}"', "\"https://e/x${'?'}name=${c.name}\"", '"https://e/x${"&"}name=${c.name}"',
                     '"https://e/x${"?"}" +\n "name=${c.name}"'):
            with self.subTest(form=form):
                self.assertIn("c.name", " ".join(p for _, p in self.found("val u = " + form + "\n")))
        self.assertTrue(self.lines('val u = "https://e/x${"?"}id=${c.id}"\n'))
        self.assertTrue(self.lines('val u = "https://e/x${"?"}" +\n "id=${c.id}"\n'))
        # Lone key pieces over lines, one of them starting URL text itself: each start reads on to the value.
        self.assertEqual([2, 3], self.lines('fun f() {\nval u = "?" +\n "\\u003Fa" +\n "b" +\n "c=${c.name}"\n}\n'))
        self.assertTrue(gate.key_at_end('"?name\\u003D"'))
        self.assertFalse(gate.key_at_end('"?name\\u003E"'))
        self.assertFalse(gate.key_at_end('"?a\\u003Dxyzxyz"'))
        self.assertIn("c.name", " ".join(p for _, p in self.found('val u = "https://e/x?name${"="}${c.name}"\n')))
        # A key holding a template of `$` (D-272's form) is still read.
        self.assertEqual([1], self.lines('val u = "https://e/x?${"$"}name=${c.name}"\n'))

    def test_an_unclosed_or_long_template_in_url_text_is_a_finding(self):
        self.assertIn("not closed", " ".join(p for _, p in self.found('val u = "https://e/x?a=${\n')))
        long = 'val u = "https://e/x?a=${\n' + "    1 +\n" * 300 + "    c.id\n}"
        self.assertIn("too long", " ".join(p for _, p in self.found(long + '"\n')))
        self.assertEqual([1], self.lines('val u = "https://e/x?a=${\n    c.name\n}"\n'))
        self.assertEqual([], self.lines('val u = "https://e/x?a=${\n    c.id\n}"\n'))

    def test_the_url_readers_stay_linear(self):
        for text in ('"?a=${' * 20000, '"?${' * 20000, '"?a${' * 20000, '"?${?' * 20000, '"?' + "${a" * 20000,
                     '"?na" + "' * 20000, '"a" + ' * 20000, '"?a=${"' + "?a${\n" * 20000, '"?' + '" + "a' * 20000,
                     '"?a=' + "${x}" * 20000 + '"', '"?a=${' + "${" * 40000 + "}", '"\\u003F' * 20000,
                     '"?" + ' + '"a" + ' * 20000, '"https://e/x?" +\n    "a=' + "${" * 40000 + '"',
                     '"?" +\n' + '"\\u003Fa" +\n' * 20000 + '"b=${c.name}"', '"?" +\n' + '"a" +\n' * 20000,
                     '"?" + ' + 'a + ' * 40000 + 'b', '"?a" + ' + '(' * 20000 + 'x' + ')' * 20000, '"?a" + ' + 'f(a + ' * 20000,
                     '"?a" + ' + '"b" + ' * 30000, '"?a".plus(' * 20000, '"?a" + ' * 30000) + tuple(
                # Re-verifier 4 (F3): a value joined on after a literal ending in `=`, each near 230 KB.
                head + unit * (230000 // len(unit)) for head, unit in (
                    ('"?a=" + ', '"=".plus('), ('"?a" + ', '"=".plus('), ('"?a=" + ', '"""=""".plus('),
                    ('"?a=" + ', '"=" + ('), ('"?a=" + ', '"=" + f('), ('"?a=" + ', '("=") + ('), ('', '"=" + f('),
                    ('', '("=") + ('), ('"?a=".plus(', '"=".plus('), ('"?a=" + ', '"=" + listOf('), ('', '"=" + listOf('),
                    ('"?a=" + ', '"=" + {'), ('', '"=" + {'), ('"?a=1" + ', '"a=".plus('), ('"?a=" + ', '"a=" + ('),
                    # D-274 (items 3 and 4): a format call per finding on one line, and a chain of blocks over lines.
                    ('', 'val u = String.format("?a=%s", '), ('', '{ "?a=" +\n'))):
            with self.subTest(text=text[:12]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\nval u = " + text + "\n}\n")), 1.5, text[:12])

    def test_reverify_4(self):
        # F1, F2: a raw string before a call, its operand ending in a raw string, is one literal no more.
        for form in ('"https://e/x?name" + """=x""".plus(c.%s) ?: """"""', '"https://e/x?name" + """=x""".plus(c.%s) cat """"""',
                     '"https://e/x?name".plus("""=x""".plus(c.%s) ?: """""")',
                     '"https://e/x?q" + """=x""".plus(pupil.first%s) ?: """"""',
                     '"https://e/x?name" + """=x""".plus(c.%s) ?: """""" + "&id=1"',
                     '"https://e/x?q" + """=x""".plus(pupil.first%s) ?: """""" + "&id=1"',
                     '"https://e/x?name" + """name=x""".plus(c.%s).takeIf { it.isNotBlank() } ?: """x"""',
                     '"https://e/x?name" + """=x""".let { it + c.%s } ?: """"""',
                     '"https://e/x?name" + """=%%s""".format(c.%s) ?: """"""',
                     '"https://e/x?name" + """=x""".replace("x", c.%s) ?: """"""'):
            with self.subTest(form=form):
                name = form % ("Name" if "first" in form else "name")
                self.assertEqual([2], self.lines("fun f(c: Pupil) {\nval u = " + name + "\n}\n"), form)
        for whole in ('"""a""b"""', '""""""', '"""x""""', '"""a"b"""'):
            self.assertTrue(gate.WHOLE_LITERAL.fullmatch(whole), whole)
        for two in ('"""=x""".plus(c.name) ?: """"""', '"""a""" + """b"""', '"""a"""x"""'):
            self.assertFalse(gate.WHOLE_LITERAL.fullmatch(two), two)
        # F4: the value after `=` over lines.
        for form in ('"https://e/x?name" +\n    "=x" + c.%s', '"https://e/x?name" +\n    "=x".plus(c.%s)',
                     '"https://e/x?name"\n    .plus("=x".plus(c.%s))', '"https://e/x?name"\n    .plus("=x")\n    .plus(c.%s)',
                     '"https://e/x?name"\n\n    .plus("=x")\n\n    .plus(c.%s)', '"https://e/x?name" +\n    "=x" +\n    c.%s',
                     '"https://e/x?name" +\n    "=${c.%s}"', '"https://e/x?name" +\n    "=x" +\n    "y" + c.%s',
                     # Cold review: a closing bracket, or a dot cut from `plus(`, goes on the chain.
                     '"https://e/x?name"\n    .plus(\n        "="\n    )\n    .plus(c.%s)', '"https://e/x?name".plus(\n    "="\n) + c.%s',
                     '"https://e/x?name".plus(\n    "="\n).plus(c.%s)', '("https://e/x?name" +\n    "="\n    ) + c.%s',
                     '"https://e/x?name".\n    plus("=" + c.%s)', '"https://e/x?name".\n    plus("=").plus(c.%s)',
                     # Mutants: a value before URL text on a line joined on; a template alone; a blank line between.
                     '"https://e/x?name" +\n    "=x" + c.%s + "&id=1"', '"https://e/x?name" +\n    "=x" +\n    "${c.%s}"',
                     '"https://e/x?name" +\n    "=x" +\n\n    c.%s'):
            with self.subTest(form=form):
                self.assertEqual([1], self.lines("val u = " + form % "name" + "\n"), form)
                self.assertEqual([], self.lines("val u = " + form % "id" + "\n"), self.found("val u = " + form % "id" + "\n"))

    def test_reverify_4_review_rounds(self):
        # Re-verifier 1 of the fix: a call after URL text over lines is no join (no false positive on a chain).
        for src in ('val req = Request.Builder()\n    .url("https://x/api?page=$page")\n    .header("Authorization", "Bearer " + token)\n    .build()\n',
                    'val u = "https://x/api?page=$page"\n    .toUri()\n    .buildUpon()\n    .appendPath(prefix + suffix)\n    .build()\n',
                    'val r = api.call(ContractV1.INBOX, token, query = "page=$page")\n    .map { it.items.size + offset }\n',
                    'val r = api.call(\n    ContractV1.INBOX, token, query = "page=$page"\n) { parse(it) + extra }\n',
                    'val u = Uri.parse("https://x/?page=$page")\n    .buildUpon()\n    .build()\n    .toString()\n    .let { label + it }\n',
                    'val u = "https://x/api?page=$page"\n    .also { log(it) }\n    .let { it.toString() + suffix }\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        for form in ('"https://x/?a=1&name="\n    ?.plus(c.%s)', '"https://x/?a=1"\n    .plus("&name=")\n    ?.plus(c.%s)', '"https://x/?a=1"\n    .plus("&name=")\n    )?.plus(c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([1], self.lines("val u = " + form % "name" + "\n"), form)
                self.assertEqual([], self.lines("val u = " + form % "id" + "\n"))
        # Re-verifier 2 of the fix: calls with no arguments, `!!` and `as T` between URL text and its join.
        for form in ('"https://x/?a=1&name="\n    .trim()\n    .plus(c.%s)', '"https://x/?a=1"\n    .plus("&name=")\n    .orEmpty()\n    .plus(c.%s)',
                     '"https://x/?a=1&name="\n    .trim() + c.%s', '"https://x/?a=1&name="\n    .lowercase().plus(c.%s)',
                     '("https://x/?a=1" +\n    "&name="\n    ).trim().plus(c.%s)', '"https://x/?a=1".plus(\n    "&name="\n).trim() + c.%s',
                     '("https://x/?a=1" +\n    "&name="\n    )!!.plus(c.%s)', '("https://x/?a=1&name="\n    )!! + c.%s',
                     '("https://x/?a=1" +\n    "&name="\n    ) as String + c.%s', '("https://x/?a=1&name="\n    ).toString() + c.%s'):
            with self.subTest(form=form):
                self.assertEqual([1], self.lines("val u = " + form % "name" + "\n"), form)
                self.assertEqual([], self.lines("val u = " + form % "id" + "\n"))
        # D-274 (item 2, fail closed): a value joined on after the call holding the URL text closes is read as URL
        # text: an accepted false positive (it was none since D-273's re-verifier 2).
        src = 'val r = api.call(ContractV1.INBOX, token, query = "page=$page")\n    ?.plus(cachedItems)\n'
        self.assertEqual([1], self.lines(src), self.found(src))
        for text in ('"https://x/?page=$page"\n' + ")\n" * 57500, '"https://x/?page=$page" +\n        x + "&p=1" ' + "+(" * 115000, '"https://x/?page=$page" +\n' + "+(" * 115000,
                     '"https://x/?page=$page" +\n' + "+ (" * 77000):
            with self.subTest(text=text[:30]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\nval u = " + text + "\n}\n")), 1.5, text[:30])

    def test_reverify_4_round_3(self):
        # Re-verifier 3 of the fix: a `query =` argument joined on from the next line; no join on to the result of the
        # call that holds the URL text; the chain's pattern linear.
        # D-281 (item 4): `query = "a=1"` then `.plus("&")` then `.plus("name=" + c.id)` is joined, and judged as the
        # one-line form judges it: the literal `"name="` holds a person's word (a finding on one line too).
        self.assertEqual([2], self.lines('fun f() {\nval q = f(query = "a=1"\n    .plus("&")\n    .plus("name=" + c.id))\n}\n'))
        self.assertEqual([2], self.lines('fun f() {\nval q = f(query = "a=1".plus("&").plus("name=" + c.id))\n}\n'))
        for form in ('api.call(\n    query = "school=$id"\n        + AMP + "name=" + c.%s\n)',
                     'f(query = prefix\n    + "name=" + c.%s)', 'f(query = "name"\n    + "=" + c.%s)'):
            with self.subTest(form=form):
                self.assertTrue(self.lines("fun f() {\n" + form % "name" + "\n}\n"), form)
                self.assertEqual([], self.lines("fun f() {\n" + form % "id" + "\n}\n"))
        for src in ('val items = repo.load("https://x/?page=$page")\n    .orEmpty()\n    + cached.map { it.title }\n',
                    'val items = repo.load("https://x/?page=$page")\n    .orEmpty()\n    .plus(localItems)\n',
                    'val i = repo.load("https://x/?page=$page")!!\n    .toList()\n    + pinnedItems\n',
                    'val n = client.get("https://x/?page=$page")\n    .execute()\n    .body()!!\n    .count()\n    + offset\n',
                    'val items = repo.load(\n    "https://x/?page=$page"\n).orEmpty() + cached\n'):
            with self.subTest(src=src):
                # D-274 (item 2, fail closed): joined on to the call's result, read as URL text, as on one line
                # (accepted false positives; D-273 had passed them).
                self.assertTrue(self.lines(src), self.found(src))
        self.assertIsNone(gate.CHAIN_LEADS_LINE.match(")" + "    as T" * 14 + " x"))
        # Re-verifier 4: a grouping bracket after a keyword, `->`, `to`, and `format(` or a block, read on.
        for form in ('return ("https://x/?page=1&name=")\n    + SEP + c.%s', 'return ("https://x/?page=1" +\n    "&name=")\n    + SEP + c.%s',
                     'val u = if (ok) ("https://x/?page=1&name=")\n    + SEP + c.%s else ""', 'val g = { k: C -> ("https://x/?page=1&name=")\n    + SEP + k.%s }',
                     'val m = mapOf("u" to ("https://x/?page=1&name=")\n    + SEP + c.%s)', 'val u = String.format("https://x/?a=%%s&name=", id)\n    + SEP + c.%s',
                     'val u = base.let { "$it?page=1&name=" }\n    + SEP + c.%s', 'val u = "${"https://x/?page=1&name="}"\n    + SEP + c.%s'):
            with self.subTest(form=form):
                found = self.found("fun f(c: C): String {\n" + form % "name" + "\n}\n")
                self.assertIn("c.name" if "k.%s" not in form else "k.name", " ".join(p for _, p in found), form)
        for text in ('"https://x/?a=1"\n' + " " * 230000 + "x", '"https://x/?a=1"\n)' + " " * 230000 + "x",
                     '"https://x/?a=1"\n        )' + "    as T" * 28000 + " x", '"https://x/?a=1" + f(' + "(" * 230000,
                     "f(" * 57000 + '"https://x/?a=1" +\n' + ")\n" * 57000, ('g(' + " " * 20 + '"?a=" +\n') * 8000):
            with self.subTest(text=text[:20]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\nval u = " + text + "\n}\n")), 1.5, text[:20])

    def test_reverify_4_survivors(self):
        # Survivors at cd91ffc: `++` and `+=` are no joins; a bracket past the bound is a finding; the next line's
        # literal and literal call are no values.
        for src in ('val u = "https://e/x?page=" + page++\n', 'val u = "https://e/x?page=" + page++ + PAGE_SIZE\n',
                    'm["https://e/x?a=" + PAGE_SIZE] += 1\n', 'val u = "https://e/x?id=1" +\n    "&page=2"\n',
                    'val u = "https://e/x?id=1" +\n    "&page=".plus(page)\n', 'val u = "https://e/x?id=1" +\n    """&page=2"""\n',
                    'val u = "https://e/x?" +\n    ("id=" + c.id)\n', 'val u = "https://e/x?" +\n    ("id=" + c.id + "&page=" + page)\n'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines(src), self.found(src))
        found = self.found('val u = "https://e/x?a" + (' + "x" * (gate.CUT_CALL_MAX + 1) + ")\n")
        self.assertIn(gate.TOO_LONG, " ".join(p for _, p in found))
        self.assertNotIn(gate.TOO_LONG, " ".join(p for _, p in self.found('val u = "https://e/x?a" + (' + "x" * (gate.CUT_CALL_MAX - 2) + ")\n")))

    def test_reverify_2(self):
        # Values joined on after URL text: in brackets, after a literal's call, from the next line.
        for form in ('"https://e/x?name" + \'=\' + (c.%s)', '"https://e/x?name" + \'=\' + (c.%s ?: "")',
                     '"https://e/x?name" + \'=\'.plus(c.%s)', '"https://e/x?name" + \'=\' + "%%s".format(c.%s)',
                     '"https://e/x?name" + \'=\' + "".plus(c.%s)', '"https://e/x?name" + \'=\' + "x".plus((c.%s))',
                     '"https://e/x?name" + \'=\' +\n    c.%s', '"https://e/x?name".plus("=")\n    .plus(c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([1], self.lines("val u = " + form % "name" + "\n"), form)
        for form in ('"https://e/x?name" + \'=\' + (c.%s)', '"https://e/x?name" + \'=\' +\n    c.%s',
                     '"https://e/x?name".plus("=")\n    .plus(c.%s)', '"https://e/x?" + ("id=" + c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines("val u = " + form % "id" + "\n"), self.found("val u = " + form % "id" + "\n"))
        # Accepted, fail closed: text ending in `?` joined to a value is read as URL text.
        self.assertTrue(self.lines('val u = "Delete?" + c.name\n'))
        for text in ('"?a" + ' + '("b" + ' * 20000, '"?a" + ' + '"b".plus(' * 20000, '"?a" + (' + "x" * 200000 + ")",
                     '"?a" + ' + '"""x""" + ' * 20000, '"?a=" + ' + '"""' * 60000, '"?a" + ' + '""" + ' * 40000):
            with self.subTest(text=text[:12]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\nval u = " + text + "\n}\n")), 1.5, text[:12])


class D274Test(unittest.TestCase):
    """D-274: rule (g)'s follow-ups; each input of the brief with a person's value, beside a twin with an id."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_url_text_after_the_call_closes_is_a_chain_of_its_own(self):
        # Item 1: a continued line's call closes on that line, and URL text starts again after the close.
        for form in ('val a = load(run { "https://x/?page=1" } +\n    "") + "https://x/?id=1&name=" + SEP +\n    "" + c.%s',
                     'val a = load(x, "https://x/?page=1" +\n    "") + "https://x/?id=1&name=" + SEP +\n    "" + c.%s',
                     'val a = load(x, "https://x/?page=1" +\n    "") + "https://x/?id=1&name=" + SEP +\n    c.%s'):
            with self.subTest(form=form):
                src = "fun f(c: C): String {\n    " + form % "name" + "\n    return a\n}\n"
                self.assertIn(3, self.lines(src), self.found(src))
                self.assertEqual([], self.lines("fun f(c: C): String {\n    " + form % "id" + "\n    return a\n}\n"))
        # A value joined on between the close and the new URL text is read with the first chain (fail closed).
        src = 'fun f(c: C): String {\n    val a = load(x, "https://x/?page=1" +\n    "") + c.name + "https://x/?id=1"\n}\n'
        self.assertEqual([2], self.lines(src), self.found(src))

    def test_a_value_joined_on_after_the_call_closes_is_read(self):
        # Item 2 (fail closed): a call returning its argument, then a value joined on over lines, as on one line.
        for form in ('val u = requireNotNull("https://x/?page=1&name=")\n        + SEP + c.%s',
                     'val u = requireNotNull("https://x/?page=1&name=")\n        .plus(c.%s)',
                     'val u = checkNotNull(\n        "https://x/?page=1&name="\n    ) + SEP +\n        c.%s',
                     'val u = f(requireNotNull("https://x/?page=1&name=")\n        + SEP + c.%s)',
                     'val u = requireNotNull("https://x/?page=1&name=") + SEP + c.%s'):
            with self.subTest(form=form):
                src = "fun f(c: C): String {\n    " + form % "name" + "\n    return u\n}\n"
                self.assertTrue(self.lines(src), form)
                self.assertEqual([], self.lines("fun f(c: C): String {\n    " + form % "id" + "\n    return u\n}\n"), form)
        # A join after the call's close on its line, then the value over the line's end.
        src = 'fun f(c: C): String {\n    val u = requireNotNull("https://x/?page=1&name=") + SEP +\n        c.%s\n}\n'
        self.assertEqual([2], self.lines(src % "name"), self.found(src % "name"))
        self.assertEqual([], self.lines(src % "id"), self.found(src % "id"))

    def test_each_line_is_stripped_once(self):
        # Item 3: one long line holding many findings is shown once, shared by them all (was a copy per finding).
        text = 'val u = String.format("?a=%s", ' * 100 + "\n"
        found = gate.check_source(text)
        self.assertTrue(found)
        self.assertEqual(1, len({id(shown) for _, shown, _ in found}))

    def test_cold_review(self):
        # High (introduced): runs of blank or comment lines were read once per line for the next code line (quadratic).
        for text in ("\n" * 230000, "//\n" * 76000):
            with self.subTest(text=text[:3]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {}\n" + text + "val x = 1\n")), 1.5)
        # Low (introduced): URL text on a later line of a chain read on past a call's close starts a chain of its own,
        # so its finding stays on its own line, as on main.
        for mid in ('"https://x/b?"', '"?"', '"&who="'):
            with self.subTest(mid=mid):
                src = 'fun f() {\n    val u = load("https://x/a?page=$page") +\n        %s\n        + c.name\n}\n' % mid
                self.assertIn(3, self.lines(src), self.found(src))

    def test_mutants(self):
        # Each kills a mutant of D-274's code that survived the tests above.
        P = "URL query value that is not an id, a code, a date or a number: "
        # URL text after the close that only a join or a dot at the line's end starts (not a start of its own).
        src = 'fun f(c: C) {\n    val a = load(x, "https://x/?page=1" +\n    "") + "https://x/?"\n    + SEP + c.name\n}\n'
        self.assertIn((3, P + "c.name"), self.found(src))
        # A fresh chain is read from the URL text after the close, not from URL text inside the call; URL text on a
        # later line then starts its own chain, as on main (D-275, 1).
        src = ('fun f(c: C) {\n    val a = load(x, "https://x/?page=1" +\n    "?a=1") + "https://x/?id=1" +\n'
               '    "https://x/?name=" +\n    c.name\n}\n')
        self.assertEqual([(4, P), (4, P + "c.name")], self.found(src))
        # A template opened before the URL text on its line is not read as URL text's template (as on main).
        src = 'fun f(c: C) {\n    val t = "${load("https://x/?id=1") +\n    c.name}"\n}\n'
        self.assertEqual([(2, P + "c.name")], self.found(src))
        # (b) after a raw string's close and blanks; (d) with the key in brackets on the next line.
        src = 'fun f(c: C) {\n    val u = """https://x/?name=\n"""   .plus(c.name)\n}\n'
        self.assertEqual([(2, P + "c.name")], self.found(src))
        src = 'fun f(c: C) {\n    val u = "https://x/?a=1" +\n    "&" +\n    ("name=" + c.name)\n}\n'
        self.assertIn((3, P + "c.name"), self.found(src))
        # The readers visit only the characters that matter: commas, braces, brackets and a leading join count.
        self.assertEqual("a", gate.operand("a, b", "a, b", 0))
        self.assertEqual("{ a + b }", gate.operand("{ a + b } + c", "{ a + b } + c", 0))
        self.assertEqual("+x", gate.operand("+x + y", "+x + y", 0))
        for plain in ("{ ) )", "[ ) )"):
            self.assertEqual(4, gate.url_scope(plain, 0, (("call", None), 0))[0], plain)
            self.assertEqual("group", gate.opener_kinds("f(" + plain[0], 0, 3)[0], plain)
        self.assertTrue(gate.bad_url_value("c.nameId"))  # an id's spelling, a person's word in it
        text = '"?a=" + x + "b=" + y'
        self.assertEqual([text.index('"b=')], [m.start() for m in gate.matches_from(gate.APPENDED, '"', text, 5)])
        self.assertIsNone(gate.QUERY_EQ.search("a>query = 1"))


class D275Test(unittest.TestCase):
    """D-275: rule (g)'s lows left by D-274; each with a person's value, beside a twin with an id."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_a_later_url_piece_keeps_main_s_line(self):
        # (1) URL text on a line after a fresh chain's starts a chain of its own, so its finding stays on its line.
        form = 'fun f(c: C) {\n    val u = load("https://x/?a="\n    as String) + "?id=1&name="\n    + "?" +\n    "?page=${c.%s}"\n}\n'
        self.assertIn((4, "URL query value that is not an id, a code, a date or a number: c.name"), self.found(form % "name"))
        self.assertNotIn(4, self.lines(form % "id"))

    def test_a_format_cut_over_lines_is_read_whole(self):
        # (2) `.format(` with its arguments on the next lines: the value, not an empty one.
        for form in ('val u = load("?p=1" +\n    x) + "&name=%%s".format(\n    c.%s)',
                     'val u = "https://x/?a=1&name=%%s".format(\n    c.%s)', 'val u = "https://x/?name=%%s".format(\n    id,\n    c.%s\n)'):
            with self.subTest(form=form):
                src = "fun f(c: C) {\n    " + form % "name" + "\n}\n"
                self.assertIn("c.name", " ".join(p for _, p in self.found(src)), self.found(src))
                self.assertNotIn("c.id", " ".join(p for _, p in self.found("fun f(c: C) {\n    " + form % "id" + "\n}\n")))
        # A `.format(` cut before the URL text's start on its line is read too (the comparison against main, at 382db14).
        src = 'fun f(c: C) {\n    x = String.format(!! + "?a=%s"\n    g(x, "https://x/?id=1"\n    ))\n}\n'
        self.assertIn(2, self.lines(src), self.found(src))
        # A cut call that cannot be read whole is judged on what it shows (fail closed).
        src = 'fun f(c: C) {\n    val u = "https://x/?name=%s".format(\n    c.id\n'
        self.assertTrue(self.lines(src), self.found(src))

    def test_a_query_value_with_a_person_s_word_is_judged(self):
        # (3) `query =` given a value whole, on one line or over two: judged when it holds a person's word.
        for form in ('api.call(token, query = c.%s)', 'api.call(token, query =\n        c.%s)', 'api.call(token, query = c.%s + "")',
                     'call(route, token, query = pupil.%s, pathId = id)'):
            with self.subTest(form=form):
                self.assertTrue(self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"), form)
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"), form)
        # Not judged: main's builders (each read where built), and a data class's copy (a field, no URL).
        for src in ('api.call(ContractV1.CHAT, token, query = if (contacts) "contacts=1" else null) { parseList(it) }',
                    'return api.call(ContractV1.CHAT_THREAD, token, query = query(cursor, before), pathId = id) { parseThread(it) }',
                    '_state.value = _state.value.copy(query = text)', 'OutlinedTextField(value = query, onValueChange = { query = it.take(60) })'):
            with self.subTest(src=src):
                self.assertEqual([], self.lines("fun f() {\n    " + src + "\n}\n"), self.found("fun f() {\n    " + src + "\n}\n"))

    def test_cold_review(self):
        P = "URL query value that is not an id, a code, a date or a number: "
        # High: a spaced `.format (`; a cut argument that starts with a literal and goes on.
        for form, value in (('"https://x/?name=%%s".format (\n    c.%s)', "c.name"), ('"https://x/?name=%%s".format  (\n    c.%s)', "c.name"),
                            ('"https://x/?name=%%s".format(\n    "" + c.%s)', '"" + c.name'),
                            ('"https://x/?name=%%s".format(\n    c.id,\n    "-" + c.%s)', '"-" + c.name')):
            with self.subTest(form=form):
                self.assertIn((2, P + value), self.found("fun f(c: C) {\n    val u = " + form % "name" + "\n}\n"))
        # High: many `query =` on one line read in linear time (the `copy(` test once per line).
        for body in ("g(" + "query = a, " * 20000 + ")", "x.copy(" + "query = a, " * 20000 + ")"):
            with self.subTest(body=body[:8]):
                # main took 2.1 to 2.6 s on this shape (left for D-276): the bound is the head's 2x of it.
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + body + "\n}\n"), 5.0), 5.0)
        # Medium: a literal joined to the value, on one line or over two; a `copy(` before another call's argument.
        for src in ('api.call(t, query = "" + c.name)', 'api.call(t, query =\n        "x" + c.name)', 's.copy(a), g(query = c.name)'):
            with self.subTest(src=src):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + src + "\n}\n"), src)
        self.assertEqual([], self.lines("fun f(c: C) {\n    s.copy(a = 1, query = text)\n}\n"))

    def test_mutants(self):
        P = "URL query value that is not an id, a code, a date or a number: "
        found = lambda body: self.found("fun f(c: C) {\n    " + body + "\n}\n")
        # A cut call read whole: its cut arguments are not judged too; a whole literal argument by its templates; one
        # longer than the bound keeps its cut arguments.
        self.assertEqual([], found('val u = "https://x/?name=%s".format(\n    c.id)'))
        self.assertEqual([], found('val u = "https://x/?name=%s".format(\n    "abc")'))
        self.assertEqual([(2, P)], found('val u = "https://x/?name=%s".format(\n    ' + "c.id + " * 300 + "c.id)"))
        # `query =`: an argument holding brackets; a place with no parenthesis before it on its line; `(` right after
        # the `=`; a name ending in `copy`; a `copy(` cut over lines.
        self.assertEqual([2], [n for n, _ in found("api.call(t, query = m[a, c.name])")])
        self.assertEqual([2], [n for n, _ in found("query = c.name, x.copy(")])
        self.assertEqual([], found("s.copy(query = (c.name))"))
        self.assertEqual([2], [n for n, _ in found("mycopy(query = c.name)")])
        self.assertEqual([], found("s.copy(query =\n        text)"))

    def test_reverify_1(self):
        # High: nested `query =` arguments read once each; cut `.format(` calls read once each, the file's closes found
        # once (each near 230 KB unless noted).
        # The `query =` shapes at the review's sizes (32 to 48 KB: 30 to 52 s before the fix): at 230 KB main itself
        # takes 2.3 to 3.6 s on them (each match's rest of the line read), left for D-276.
        for body in ("query = " * 4000 + "1", "query = a + " * 4000 + "1", "g(query = " * 4000 + "1" + ")" * 4000, "query = (" * 4000,
                     ('    val u = "https://x/?n=%s".format(' + 'a.format(' * 8 + '\n        ' + ')' * 9 + '\n') * 1800,
                     ('    val u = "https://x/?n=%s".format(' + 'a.format(' * 140 + '\n        ' + ')' * 141 + '\n') * 160):
            with self.subTest(body=body[:12]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + body + "\n}\n")), 1.5, body[:12])
        # `query = a + ` repeated over one line took 2.6 s at 230 KB on main too (each match's rest read): left for D-276.
        # A later `query =` on the line, outside the argument read before, is still read.
        self.assertEqual([2], self.lines("fun f(c: C) {\n    g(query = a, query = c.name)\n}\n"))
        self.assertEqual([2], self.lines("fun f(c: C) {\n    g(query = f(query = c.name))\n}\n"))
        # Re-verifier 2: a `query =` inside a `copy(query = ...)` argument is judged.
        for src in ("val u = c.copy(query = Q(query = c.name))", "val u = c.copy(query = Q(other = 1, query = c.name))",
                    'val u = copy(query = foo(query = "x" + c.name))'):
            with self.subTest(src=src):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + src + "\n}\n"), src)
        self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + "c.copy(query = " * 4000 + "1" + ")" * 4000 + "\n}\n")), 1.5)

    def test_liaison_reverify(self):
        # M1: a bare `format(` call cut over lines holding a nested cut `.format(`: its own arguments are read.
        for src in ('val u = format("https://x/?name=%s", c.name, "x".format(\n        id))',
                    'val u = with(String) { format("https://x/?name=%s&b=%s", c.name, "%d".format(\n        n)) }',
                    'val u = format("https://x/?name=%s", c.name, String.format(\n "%s", id), x)'):
            with self.subTest(src=src):
                self.assertIn("c.name", " ".join(p for _, p in self.found("fun f(c: C) {\n    " + src + "\n}\n")), src)
        # M2: nested cut `.format(` calls, one opened per line, each read whole once; low: `plus_parts` linear.
        blk = '"?a=%".format(\n' * 99 + 'c.id\n' + ')\n' * 99
        for text in ("fun f() {\nval u = " + blk * (229000 // len(blk)) + "}\n", 'fun f(c: C) {\n    query = ' + '+' * 230000 + 'a\n}\n'):
            with self.subTest(text=text[17:30]):
                self.assertLess(least_time(lambda: gate.check_source(text)), 1.5)

    def test_reverify_4(self):
        # High (from dc0519b): a cut `x. format(` (a blank after the dot) is read itself, not through its nested call.
        for src in ('x. format("https://x/?a=%s", c.name, "%s".format(\n        id))', 'x. format("https://x/?a=%s", c.name, format(\n        id))',
                    'g(Foo.format("https://x/?a=%s", c.name, String.format(\n "%s", id)))'):
            with self.subTest(src=src):
                self.assertIn("c.name", " ".join(p for _, p in self.found("fun f(c: C) {\n    val u = " + src + "\n}\n")), src)
        # Mutants: a call whose name only ends in `format` is not read whole; a leading `+` splits nothing.
        self.assertEqual([], self.found('fun f(c: C) {\n    val u = myformat("https://x/?a=%s", k, "x".format(\n        id))\n}\n'))
        self.assertEqual(["+x", "y"], gate.plus_parts("+x + y"))
        self.assertEqual(["+x", "y"], gate.plus_parts(" +x + y"))


class D276Test(unittest.TestCase):
    """D-276: `query =` read once a line; format calls cut in more places; each with a person's value and an id twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_many_query_arguments_on_a_line_read_in_linear_time(self):
        # Item 1 (high, on main): each `query =` had its rest of the line read (28 s at 230 KB).
        for body in ('query = "" + c.name, ' * 11000, "g(query = a, " * 17700, "query = {" * 25600, "copy(query = Q(query = a), " * 8500,
                     "x.copy(query = a, " * 12800):
            with self.subTest(body=body[:12]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n" + body + "\n}\n")), 1.5, body[:12])
        # Every `query =`'s values still judged: the second's rest is part of the first's.
        self.assertEqual([2], self.lines('fun f(c: C) {\n    api.call(t, query = "a=1", query = "b=" + c.name)\n}\n'))
        self.assertEqual([], self.lines('fun f(c: C) {\n    api.call(t, query = "a=1", query = "b=" + c.id)\n}\n'))

    def test_format_calls_cut_in_more_places(self):
        # Item 2: URL text on the line after the call opens; a dot ending the line before `format(`; a literal joined to
        # a value in a cut `String.format(`.
        for form in ('val u = format(\n        "https://x/?name=%%s", c.%s)', 'val u = x.format(\n        "https://x/?a=1&name=%%s", c.%s)',
                     'val u = "https://x/?name=%%s".\n        format(c.%s)', 'val u = String.format(\n        "https://x/?name=%%s", "$x" + c.%s)'):
            with self.subTest(form=form):
                self.assertIn("c.name", " ".join(p for _, p in self.found("fun f(c: C) {\n    " + form % "name" + "\n}\n")), form)
                if "$x" not in form:  # a literal joined to any value is judged whole: an accepted false positive
                    self.assertNotIn("c.id", " ".join(p for _, p in self.found("fun f(c: C) {\n    " + form % "id" + "\n}\n")), form)
        # Cut calls read once each over the file (linear).
        for text in ("val u = format(\n" + '"?a=%s", x,\n' * 1 + "c.id)\n") * 6000, "val u = format(\n" * 15000 + "x" + ")" * 15000:
            with self.subTest(text=text[:20]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + text + "\n}\n")), 1.5)

    def test_cold_review(self):
        # Medium, pre-existing (fail open): a cut `format(` call too long to read, or unclosed, with a format slot within
        # a cut call's bound is a finding unread; without a slot, none.
        long = "x" * 1600
        for form in ('val u = format(\n "https://x/?name=%s", c.name, ' + long + ')', 'val u = format(\n "https://x/?name=%s", c.name'):
            with self.subTest(form=form[:30]):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form + "\n}\n"))
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = format(\n "https://x/", c.name, ' + long + ')\n}\n'))
        for text in ("val u = format(\n" * 14000 + '"?a=%s"', ("val u = format(\n" + "y" * 1600 + ' "?a=%s"\n') * 140):
            with self.subTest(text=text[:20]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + text + "\n}\n")), 1.5)

    def test_mutants(self):
        # (h) leaves `String.format(` to (f), which skips its locale; a cut call with no format slot is no URL text.
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = String.format(\n locale, "https://x/?a=%s", c.id)\n}\n'))
        self.assertEqual([], self.lines("fun f(c: C) {\n    val s = x.format(\n c.name)\n}\n"))

    def test_reverify_1(self):
        # Medium: a slot across the end of one too-long call's window is found for a nested call whose window holds it.
        head = "fun f(c: C) {\n    val u = format(\n"
        pre = head + "        x, format(\n"
        for off in (1400, 1480, 1490):
            src = pre + '"' + "z" * (head.index("format") + off - len(pre) - 1) + "?" + "k" * 30 + '=%s"' + ", c.name, " + "y" * 1600 + ")\n    , " + "y" * 1600 + ")\n}\n"
            with self.subTest(off=off):
                self.assertIn(3, self.lines(src))

    def test_mutants_2(self):
        # (f)'s line by bisection, a call at a line's first column; `query_rest_values` reads each operand once.
        self.assertEqual([2], self.lines('fun f(c: C) {\nString.format(\n "https://x/?name=%s", c.name)\n}\n'))
        body = 'query = ' + '"a=" + f(' * 25000
        self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + body + "\n}\n")), 1.5)

    def test_reverify_2(self):
        # Medium: keys holding separators over joined lines after a too-long call (68 s at 223 KB); low: no finding for
        # an unclosed call near a file's end with no separator.
        text = 'fun f() = format(\n' + '    1,\n' * 300 + '  1)\nval s = "' + '\\u0026a" +\n "' * 17000 + '"\n'
        self.assertLess(least_time(lambda: gate.check_source(text)), 1.5)
        self.assertEqual([], self.lines('fun f() = format(\n  1,\n'))

    def test_reverify_3(self):
        # Medium: a slot whose key runs long past the bound (joins of literals) still makes the call a finding.
        head = 'fun f(c: C) {\n    val u = format(\n        "'
        for src in (head + "a" * 1400 + '?n" +\n' + '        "a" +\n' * 40 + '        "me=%s", c.name\n',
                    head + "a" * 1400 + '?n"' + ' + "a"' * 60 + ' + "me=%s", c.name\n'):
            with self.subTest(src=src[-40:]):
                self.assertIn(2, self.lines(src))

    def test_mutants_3(self):
        # An unclosed cut `format(` with a separator but no `%` after it holds no format slot: no finding.
        self.assertEqual([], self.lines('fun f() = format(\n "https://x/?a=1", x\n'))

    def test_liaison_reverify(self):
        # M1: a run of escaped quotes before `=" + x` after `query =`, read once (quadratic: 17 s at 57 KB).
        src = 'fun f() {\n    api.call(query = "' + '\\"' * 115000 + '=" + x)\n}\n'
        self.assertLess(least_time(lambda: gate.check_source(src)), 1.5)
        self.assertEqual([2], self.lines(src))
        # L1: a literal-led value given to a format is judged whole (`"$id"` alone is safe).
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = String.format(\n "https://x/?name=%s",\n "$id" + c.name)\n}\n'))


class D277Test(unittest.TestCase):
    """D-277: the gates' items left by D-276; each with a person's value and an id twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_escaped_percent_is_a_format_slot(self):
        # Item 1 (medium, on main, fail open): Kotlin reads `\u0025` (and `${"%"}`) in a literal as `%`.
        for form in ('val u = String.format("https://x/?name=\\u0025s", c.%s)', 'val u = "https://x/?name=\\u0025s".format(c.%s)',
                     'val u = String.format(\n "https://x/?name=\\u0025s", c.%s)', 'val u = format(\n "https://x/?name=\\u0025s", c.%s)',
                     'val u = "https://x/?name=\\u0025s"\n        .format(c.%s)', 'val u = "https://x/?name=${"\\u0025"}s".format(c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                if "${" not in form:  # a template of a literal in URL text is judged as a value (on main: fail closed)
                    self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))
        # A cut call too long to read, its slot written so: a finding unread.
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = format(\n "https://x/?name=\\u0025s", c.name, ' + "y" * 1600 + ')\n}\n'))

    def test_cut_call_separator_past_the_bound(self):
        # Item 2 (medium, on main, fail open): URL text more than CUT_CALL_MAX past a too-long or unclosed call's word.
        far = '"' + "a" * 1600 + '?name=%s", c.name'
        for form in ("val u = format(\n x, " + far, "val u = format(\n " + far + ", " + "y" * 100 + ")"):
            with self.subTest(form=form[:24]):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form + "\n}\n"))
        # No `%` after the separator: none (a slot needs one).
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = format(\n "' + "a" * 1600 + '?name=x", c.name, ' + "y" * 100 + ')\n}\n'))
        # No URL text in the call: none; a separator only after its close: none (the bound is the call's close).
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = format(\n "' + "a" * 1600 + '", c.name)\n}\n'))
        self.assertEqual([], self.lines('fun f() = format(\n  x, ' + "y" * 1600 + ')\nval s = "https://x/?a=%s"\n'))
        # Item 6: a `?` in code (`x?.y`) is no separator.
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = format(\n x?.y, ' + "z" * 1600 + ')\n    val p = 5 % 2\n}\n'))
        long = "val u = format(\n" + "y" * 1600 + ' "?a=%s"\n'
        self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + long * 140 + "\n}\n")), 1.5)

    def test_query_value_on_the_next_line(self):
        # Item 3: `query = c` then `.name` is read as one line (fail closed); a `copy(` names a field.
        self.assertEqual([2], self.lines("fun f(c: C) {\n    api.call(query = c\n        .name)\n}\n"))
        self.assertEqual([2], self.lines("fun f(c: C) {\n    api.call(query = c\n        ?.name, b = 1)\n}\n"))
        self.assertEqual([], self.lines("fun f(c: C) {\n    api.call(query = c\n        .id)\n}\n"))
        self.assertEqual([], self.lines("fun f(c: C) {\n    x.copy(query = c\n        .name)\n}\n"))
        # A line not going on with it is not joined (`run { query = c` then `name.length }`).
        self.assertEqual([], self.lines("fun f(c: C) {\n    run { query = c\n        name.length }\n}\n"))
        # By the rule's intent: `"x="` with no `?` or `&` is no URL text, and the `query =` argument is `1` (D-277 row).
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = "x=" + g(query = 1, c.name)\n}\n'))

    def test_quadratic_shapes_read_in_linear_time(self):
        # Item 4 (speed, on main): each at about 230 KB.
        n = 230000
        for body in ('val u = "?' + '\\"' * (n // 2) + '=" + x', 'val u = "?' + '\\"' * (n // 2) + '=x" + y',
                     'api.call(query = "' + '\\"' * (n // 2) + '")', 'val u = "' + '\\?' * (n // 2) + '"',
                     'val u = "' + '${"?"}' * (n // 6) + '"',
                     'val u = format(\n "?a=%s", ' + ("format(" * 200 + ")" * 200) * (n // 1400) + "\n)"):
            with self.subTest(body=body[:16]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n    " + body + "\n}\n")), 1.5, body[:16])
        # Still read: a value after a run of escaped quotes and its key.
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = "?' + '\\"' * 50 + '=" + c.name\n}\n'))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    api.call(query = "a\\"' + '\\"' * 50 + 'b=" + c.name)\n}\n'))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = "' + '\\?' * 50 + '?name=${c.name}"\n}\n'))
        # The last escaped quote of a key run is tried: its `[^"]*` runs past the run's end (`"ab\"x y?z=" + foo`).
        self.assertEqual([2], self.lines('fun f() {\n    api.call(query = "ab\\"x y?z=" + foo)\n}\n'))

    def test_mutants_left_by_d276(self):
        # Item 5: (h) skips a call opened inside one read whole (a mutant without it took 3.0 s).
        text = "val u = format(\n" * 180 + '"?a=%s"' + ")" * 180 + "\n"
        self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + text * (230000 // len(text)) + "}\n")), 1.5)
        # (c) reads `format(` on the next line only after a dot ending this one.
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = "https://x/?name=%s"\n    format(c.name)\n}\n'))

    def test_format_false_positives(self):
        # Item 6 (fail closed before): literals joined to literals, and named arguments' names, are no values.
        for form in ('val u = format("https://x/?a=%%s" + "&b=%%s", c.id, c.%s)', 'val u = "https://x/?a=%%s".format(args = c.%s)',
                     'val u = format(format = "https://x/?a=%%s", c.%s)', 'val u = format(\n format = "https://x/?a=%%s", args = c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = format("https://x/?a=%s" + c.name, c.id)\n}\n'))

    def test_generic_format_and_declarations(self):
        # Item 7: `format<T>(` is a call; a cut `fun format(` is none.
        for form in ('val u = format<String>(\n "https://x/?name=%%s", c.%s)', 'val u = format<String>("https://x/?name=%%s", c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))
        self.assertEqual([], self.lines('fun format(a: String = "https://x/?a=%s",\n  b: Int) = a\n'))


class D278Test(unittest.TestCase):
    """D-278: the gates' items left by D-277; each with a person's value and an id twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def test_named_format_first_in_string_format(self):
        # Item 1 (medium, on main, fail open): `format = "...?name=%s"` first in a `String.format(`, cut or on one line.
        for form in ('val u = String.format(\n format = "https://x/?name=%%s", c.%s)',
                     'val u = String.format(\n format = "https://x/?name=\\u0025s", c.%s)',
                     'val u = String.format(\n    format = "https://x/?name=%%s",\n    c.%s)',
                     'val u = String.format(format = "https://x/?name=%%s", c.%s)',
                     'val u = String.format(format = "https://x/?name=\\u0025s", c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))

    def test_timing_shapes_left_by_d277(self):
        # Item 2: shapes D-277 made slower, each at about 230 KB (the bounds and inputs as they were).
        n = 230000
        for body in ('val u = "' + "?a" * (n // 2) + '"', 'val u = "' + '?\\"' * (n // 3) + '=" + x',
                     'api.call(query = "' + '\\"' * (n // 2) + '=" + x)'):
            with self.subTest(body=body[:16]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n    " + body + "\n}\n")), 1.5, body[:16])

    def test_keys_joined_over_literals_read_in_linear_time(self):
        # Item 3 (speed, on main): a key joined on over literals with an escaped separator, read on from each one
        # (`"\\?a" + ...`: 6.5 s at 40 KB; `"\\u003fa" + ...`: 5.7 s at 40 KB on main), each at about 230 KB.
        n = 230000
        for unit in ('"\\?a" + ', '"\\u003fa" + ', '"${"?"}a" + ', '"\\u0026a" + '):
            for head in ("", '"%s" + '):
                body = "val u = " + head + unit * (n // len(unit)) + "x"
                with self.subTest(body=(head + unit)[:16]):
                    self.assertLess(least_time(lambda: gate.check_source("fun f() {\n    " + body + "\n}\n")), 1.5)
        # Still read: a key joined over literals, then its value.
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = "\\u003fa" + "\\u003fb" + "c=" + c.name\n}\n'))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    val u = "?a" + "b=%s".format(c.name)\n}\n'))
        self.assertEqual([], self.lines('fun f(c: C) {\n    val u = "\\u003fa" + "\\u003fb" + "c=" + c.id\n}\n'))

    def test_generic_format_leading_a_line(self):
        # Item 4 (low): `.format<T>(` on the next line, or `format<T>(` after a dot ending the line.
        for form in ('val u = "https://x/?name=%%s"\n        .format<String>(c.%s)',
                     'val u = "https://x/?name=%%s".\n        format<String>(c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))
        # A bare `format(` given to a `format<T>(` on a later line: judged at its own line too, as before D-277.
        found = self.found('fun f(c: C) {\n    val u = format<String>(\n x, format(\n "?a=%s", c.name))\n}\n')
        self.assertIn((3, gate.URL_PROBLEM.format("c.name")), found)
        # The cold review (high): the argument is still judged whole at the outer call's line, so a value joined after
        # the inner call is a finding.
        for tail in (" + c.name", " ?: c.name", ".plus(c.name)", "?.let { c.name }"):
            with self.subTest(tail=tail):
                src = 'fun f(c: C) {\n    load(format<String>(\n        "https://x/p?q=%s",\n        format(FMT, id)' + tail + "))\n}\n"
                self.assertEqual([2], self.lines(src))
        # Its id twin: the inner call's own arguments are no finding at its line (the outer call judges the call whole,
        # fail closed, as on main).
        self.assertNotIn(3, self.lines('fun f(c: C) {\n    val u = format<String>(\n c.id, format(\n "?a=%s", c.id))\n}\n'))

    def test_template_separator_in_a_cut_format(self):
        # Item 5 (low, on main): a separator given by a constant template (`${Q}name=%s`), fail closed.
        for form in ('val u = format(\n "https://x/${Q}name=%%s", c.%s)', 'val u = String.format(\n "https://x/${Q}name=%%s", c.%s)',
                     'val u = format(\n "https://x/$Q" + "name=%%s", c.%s)', 'val u = format(\n "https://x/$Q" +\n "name=%%s", c.%s)',
                     'val u = "https://x/${Q}name=%%s".format(\n c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([3], self.lines('const val Q = "?"\nfun f(c: C) {\n    ' + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines('const val Q = "?"\nfun f(c: C) {\n    ' + form % "id" + "\n}\n"))
        # Linear: a template then a long name (the cold review, high: 5 s at 230 KB), in each form read.
        for text in ('    load(String.format(\n        "$' + "a" * 1400 + '",\n        c.id))\n',
                     '    load(format(\n        "$' + "a" * 1400 + '",\n        c.id))\n',
                     '    load("$' + "a" * 1400 + '".format(\n        c.id))\n',
                     '    load(format(\n        "' + "${" * 700 + '",\n        c.id))\n'):
            with self.subTest(text=text[:24]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n" + text * (230000 // len(text)) + "}\n")), 1.5)
        # Linear: a run of templates in a cut call.
        text = "val u = format(\n" + '"' + "$a" * 700 + '=%s", x)\n'
        self.assertLess(least_time(lambda: gate.check_source("fun f() {\n" + text * (230000 // len(text)) + "}\n")), 1.5)

    def test_query_in_string_text_is_no_argument(self):
        # Item 6 (low, fail closed): a `query =` in string text before a chained line is no `query =` argument.
        self.assertEqual([], self.lines('fun f() {\n    val r = db.find(query = "where query = x"\n        .first())\n}\n'))
        # Read from the code `query =`, not from inside its text (the problem shows the whole argument).
        found = self.found('fun f() {\n    val r = db.find(query = "where query = title"\n        .first())\n}\n')
        self.assertIn((2, gate.URL_PROBLEM.format('"where query = title" .first()')), found)
        self.assertNotIn((2, gate.URL_PROBLEM.format('title" .first()')), found)
        # The cold review (medium): one in string text outside a code `query =`'s argument is read as before.
        for form in ('load("https://x/p?query=" + c.id\n        ?: c.%s)', 'load("https://x/p?a=1&query=" + c.id\n        .let { c.%s })',
                     'g(query = a, "https://x/p?query=" + c.id\n        ?: c.%s)',
                     # Re-verifier 1 (medium): inside a `copy(`'s `query =`, which is not judged.
                     's.copy(query = load("https://x/p?query=" + c.id\n        ?: c.%s))',
                     's.copy(query = g(x, "https://x/p?a=1&query=" + c.id\n        .let { c.%s }))'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    api.call(query = c\n        .name)\n}\n'))
        self.assertEqual([2], self.lines('fun f(c: C) {\n    api.call(x = "a", query = c\n        .name)\n}\n'))
        # The liaison's re-verifier (medium): a raw string as the code `query =`'s argument, the text `query =` on its
        # first line, a template with a person's value on the next line going on with it.
        for form in ('api.call(query = """where query = x\n.a=${c.%s}""")', 'api.call(query = """where query = x\n+ ${c.%s}""")',
                     'api.call(query = """where query = x\n!!${c.%s}""")', 'api.call(query = """where query = x\nas ${c.%s}""")',
                     'api.call(query = """where query = x\n?: ${c.%s}""")', 'api.call(query = """https://x/p?query=x\n+${c.%s}""")',
                     'db.find(x = 1, query = """...query=x\n?: ${c.%s}""")'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines("fun f(c: C) {\n    " + form % "name" + "\n}\n"))
                self.assertEqual([], self.lines("fun f(c: C) {\n    " + form % "id" + "\n}\n"))
        self.assertEqual([2], self.lines('fun f(c: C, name: String) {\n    api.call(query = """where query = x\n+ $name""")\n}\n'))


class D279Test(unittest.TestCase):
    """D-279: the gates' items left by D-278; each with a person's value and an id twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    def wrapped(self, form: str) -> str:
        return "fun f(c: C) {\n    " + form + "\n}\n"

    def test_url_value_going_on_over_the_line(self):
        # Item 1 (high, on main, fail open): the next line goes on with `?:`, `.let` and the like.
        for form in ('load("https://x/p?name=" + c.id\n        ?: c.%s)', 'load("https://x/p?name=" + c.id\n        .let { c.%s })',
                     'load("https://x/p?name=" + c.id\n        ?.let { c.%s })', 'load("https://x/p?name=" + c.id\n        ?: "x" + c.%s)',
                     'load("https://x/p?name=" + c.id\n        ?.takeIf { true } ?: c.%s)',
                     'load("https://x/p\\u003fquery=" + c.id\n        ?: c.%s)',
                     'f(a, "x?name=".plus(c.id)\n        ?: c.%s)', 'load("https://x/p?name=" + c.id ?:\n        c.%s)',
                     'load("https://x/p?name=" + c.id\n        ?.takeIf { true }\n        ?: c.%s)',
                     # What goes on is read to its argument's end, not to its first join.
                     'load("https://x/p?name=" + c.id\n        ?: c.id + c.%s)', 'f(a, "x?name=".plus(c.id)\n        ?: c.id + c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        # The `c.id` twin is clean where the one-line rule leaves it clean.
        for form in ('load("https://x/p?name=" + c.id\n        )', 'f(a, "x?name=".plus(c.id)\n        ?: c.id)',
                     'f(a, "x?name=".plus(c.id)\n        .let { c.id })', 'load("https://x/p?name=" + c.id\n        ?.let { "x" })'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        # A word in the URL text on the line going on is its text's, not a value (`.plus("&name=")`).
        self.assertEqual([], self.lines(self.wrapped('val u = "https://x/?a=1"\n        .plus("&name=")\n        ?.plus(c.id)')))
        # The cold review: a key written as text is read too (fail closed).
        for form in ('load("https://x/p?name=" + c.id\n        ?: c["%s"])', 'load("https://x/p?name=" + c.id\n        ?: c.get("%s"))'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                # D-280 (item 5): an alternative is judged as the one-line form judges it (`c.id ?: c["id"]` is a
                # finding there), fail closed.
                self.assertEqual([2], self.lines(self.wrapped(form % "id")))
                self.assertEqual([2], self.lines(self.wrapped((form % "id").replace("\n        ", " "))))
        # A `copy(`'s `query =` names a field (D-277).
        self.assertEqual([], self.lines(self.wrapped('x.copy(query = c\n        .name)')))

    def test_url_value_matrix(self):
        # Item 1: 7 keys, 4 separators, 8 leads, 9 ways of going on: each with a person's value a finding; each `c.id`
        # twin no finding where the one-line form is none.
        keys = ["name", "query", "q", "who", "filter[name]", "a-b", "${K}"]
        seps = ["?", "&", "\\u003f", "\\u0026"]
        leads = ['load("https://x/p{s}{k}=" + c.id', 'val u = "https://x/p{s}{k}=" + c.id', 'api.get(url = "/p{s}{k}=" + c.id',
                 'return "x{s}{k}=" + c.id', 'f(a, "x{s}{k}=".plus(c.id)', 'load("x{s}{k}=" + (c.id)', 'x = "p{s}{k}=" + c.id',
                 'load(base + "{s}{k}=" + c.id']
        wraps = ["?: {v})", ".let {{ {v} }})", "?.let {{ {v} }})", '?: "x" + {v})', "?.takeIf {{ true }} ?: {v})",
                 "!! + {v})", "?.plus({v}))", "?: run {{ {v} }})", "\n?: {v})"]
        missed, twins = [], []
        for k, s, lead, w in itertools.product(keys, seps, leads, wraps):
            head = lead.format(s=s, k=k)
            if not gate.check_source(head + "\n" + w.format(v="c.name")):
                missed.append(head + " / " + w)
            two = gate.check_source(head + "\n" + w.format(v="c.id"))
            if two and not gate.check_source(head + " " + w.format(v="c.id").replace("\n", " ")):
                twins.append(head + " / " + w)
        self.assertEqual([], missed[:5])
        self.assertEqual([], twins[:5])

    def test_raw_string_template_on_a_later_line(self):
        # Item 2 (medium, on main, fail open): a raw string's template on a later line, no separator before it.
        for form in ('api.call(query = """where x\n.a=${c.%s}""")', 'load("""https://x/p?a=x\n${c.%s}""")',
                     'api.call(query = """where query = x\n.a\n.b=${c.%s}""")', 'load("""https://x/p?a=x\n// c\n${c.%s}""")',
                     'api.call(query = """where x\n""" + c.%s)', 'load("""https://x/p?a=x\n\n\n${c.%s}""")',
                     'api.call(query = """where x\n.a\n""" + c.%s)',
                     # The cold review: `query =` ends its line, the raw string opens on the next.
                     'api.call(query =\n"""where x\n.a=${c.%s}""")'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # Only a `query =` that ends its line is read on into the raw string the next line opens.
        self.assertEqual([], self.lines(self.wrapped('val a = f(query = c.id)\n    val b = """x\n${c.name}"""')))
        # Item 5 (accepted): a template that names no person is judged as the one-line rule judges it.
        self.assertEqual([2], self.lines(self.wrapped('api.call(query = """where x\n.a=${f(c.id)}""")')))

    def test_format_calls_read(self):
        # Item 3 (low): `?.format(` cut onto the next line, a nested type argument, a template slot on one line, and a
        # dot cut before `format(` whose receiver holds it.
        for form in ('val u = "https://x/?name=%%s"\n        ?.format<String>(c.%s)', 'val u = "https://x/?name=%%s"\n        ?.format(c.%s)',
                     'val u = format<Map<String, Int>>("https://x/?name=%%s", c.%s)',
                     'val u = format<Map<String, Int>>(\n        "https://x/?name=%%s", c.%s)',
                     'val u = "https://x/?name=%%s".format<Map<String, Int>>(c.%s)',
                     'val u = format("${Q}name=%%s", c.%s)', 'val u = "${Q}name=%%s".format(c.%s)',
                     'val u = "${Q}name=%%s".\n        format(c.%s)', 'val u = "${Q}name=%%s"\n        .format(c.%s)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # Cut over three lines: its cut arguments judged (fail closed), as a cut `.format(` is.
        self.assertEqual([2], self.lines(self.wrapped('val u = "https://x/?name=%s"\n        ?.format<String>(\n            c.id)')))

    def test_appended_and_nested_calls_linear(self):
        # Item 4 (speed, on main): `APPENDED` on one long literal of escaped separators, on its line and on the next
        # (`unsafe_url_values`); a call nested many times on one line. Each at about 230 KB.
        n = 230000
        for body in ('val u = "' + '\\u003fa\\u003d' * (n // 12) + '"', 'val u = "' + '\\u003fa\\u003d' * (n // 12),
                     'val u = "' + '\\?a' * (n // 3) + '="', 'api.call(query = "' + '\\u003fa\\u003d' * (n // 12) + '")',
                     'api.call(query = "' + '\\?a' * (n // 3) + '=")', 'val u = "\\"' + '\\?a' * (n // 3) + '="',
                     'api.call(query =\n "' + '\\?a' * (n // 3) + '=")', 'val u = "https://x/?" +\n "' + '\\?a' * (n // 3) + '="',
                     'val u = "https://x/?a=" + ' + "File(" * (n // 6) + ")" * (n // 6),
                     # Escaped quotes in one key run on the next line: each place read once over all quotes.
                     'api.call(query =\n "' + '\\u003fa\\"' * (n // 8) + '")'):
            with self.subTest(body=body[:24]):
                self.assertLess(least_time(lambda: gate.check_source("fun f() {\n    " + body + "\n}\n")), 1.5, body[:24])
        # Still read: a value after such a run and its key.
        self.assertEqual([2], self.lines(self.wrapped('val u = "' + '\\u003fa' * 50 + '\\u003d" + c.name')))
        self.assertEqual([2], self.lines(self.wrapped('val u = "' + '\\?a' * 50 + '=" + c.name')))

    def test_appended_reading_equals_the_pattern(self):
        # Item 4: `appended_match` and `appended_finditer` give `APPENDED`'s matches, place for place.
        rng = random.Random(279)
        alpha = ['"', '"', '\\"', '?', '&', '\\u003f', '\\u0026', '${"?"}', '${ "=" }', '=', '\\u003d', '${"="}', 'a', '%',
                 ' ', '+', '.plus(', ')', '$', '${x}', '${', '}', '\\', 'u', '\n', '\\$', "'", '"""']
        for _ in range(20000):
            text = "".join(rng.choice(alpha) for _ in range(rng.randint(1, 18)))
            memo = {}
            for i in (k for k, c in enumerate(text) if c == '"'):
                a, b = gate.APPENDED.match(text, i), gate.appended_match(text, i, memo)
                self.assertEqual(a and a.span(), b and (b.start(), b.end()), (text, i))
            self.assertEqual([m.span() for m in gate.APPENDED.finditer(text)],
                             [(m.start(), m.end()) for m in gate.appended_finditer(text)], text)
        text = "a\nbc\n\nd"
        breaks = [k for k, c in enumerate(text) if c == "\n"]
        self.assertEqual([text.find("\n", k) for k in range(len(text) + 1)],
                         [gate.next_break(breaks, k) for k in range(len(text) + 1)])

    def test_new_readers_linear(self):
        # Items 1 and 2: each line is read in one chain and one join at most (a chain of lines going on, a raw string
        # over many lines with URL text on each), about 230 KB each.
        n = 230000
        for body in ('val u = load("https://x/?a=" + c.id\n' + '        ?: "https://x/?a=" + c.id\n' * (n // 34) + ")",
                     'val u = load("""https://x/?a=x\n' + '?a=x\n' * (n // 5) + '""")',
                     'api.call(query = """where x\n' + 'query = x\n' * (n // 10) + '""")',
                     'val u = "https://x/?a=" + c.id\n' + '        .let { it }\n' * (n // 20)):
            with self.subTest(body=body[:24]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n    " + body + "\n}\n")), 1.5, body[:24])
        # A join on the way is passed over, and the chain goes on after it.
        self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?name=" + c.id +\n        c.id\n        ?: c.name)')))


class D280Test(unittest.TestCase):
    """D-280: the gates' fail-open items left by D-279; each with a person's value and its `c.id` twin."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)
    wrapped = D279Test.wrapped

    def test_lambda_body_on_the_next_line(self):
        # Item 1 (medium, on main, fail open): `.let {`, `?.let {`, `?: run {`, `.also {` end the line, the person's
        # value on the next; on the URL line itself or on a line going on from it.
        for form in ('load("https://x/p?id=" + c.id).let {\n        c.%s }',
                     'load("https://x/p?id=" + c.id)?.let {\n        c.%s }', 'load("https://x/p?id=" + c.id).also {\n        log(c.%s) }',
                     'load("https://x/p?id=" + c.id)\n        ?.let {\n        c.%s }',
                     'load("https://x/p?id=" + c.id)\n        .also { x ->\n        log(c.%s) }', 'load("https://x/p?id=" + c.id)\n        .also {\n        c.%s }'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # `?: run {` stands in for the value, and `c.id.let {` is read on from it: each twin judged as the one-line form
        # judges it (a finding there). D-281 (item 1): so is a lambda opened on its own line on a value still open.
        for form in ('load("https://x/p?id=" + c.id.let {\n        c.%s })', 'load("https://x/p?id=" + c.id ?: run {\n        c.%s })', 'load("https://x/p?id=" + c.id\n        ?: run {\n        c.%s })',
                     'load("https://x/p?id=" + c.id\n        .let {\n        c.%s })', 'val u = "https://x/p?id=" + c.id\n        ?.let {\n        c.%s }'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([2], self.lines(self.wrapped((form % "id").replace("\n        ", " "))))
                self.assertEqual([2], self.lines(self.wrapped(form % "id")))
        # No lambda opener (`if (...) {`): the body is code, not a value.
        self.assertEqual([], self.lines(self.wrapped('if (load("https://x/p?id=" + c.id)) {\n        show(c.name) }')))

    def test_query_argument_over_lines(self):
        # Items 2 and 3 (medium, on main, fail open): `query =` ends its line, its argument goes on over the next ones.
        for form in ('api.call(query =\n        trimmed(\n        """where a=${c.%s}"""))', 'api.call(query =\n        "where x " +\n        "a=${c.%s}")',
                     'api.call(query =\n        trimmed(\n        """where x\n        a=${c.%s}"""))', 'api.call(query =\n        "where x "\n        + "a=${c.%s}")',
                     'api.call(query =\n        "where x " +\n        "y " +\n        "a=${c.%s}")', 'api.call(query =\n        "where x ".plus(\n        "a=${c.%s}"))',
                     # Item 4 (low): `=` leading the next line.
                     'api.call(query\n        = c.%s)', 'api.call(query\n        = trimmed(\n        "a=${c.%s}"))'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # A `copy(`'s `query =` names a field; `query ==` is a comparison. D-281 (item 2): the cut `copy(` form taken
        # back to main's reading (the liaison's re-verifier, high, below): clean, while the one-line form is judged
        # (`s.copy(query = trimmed("""...${c.name}"""))`: fail open, as on main; left for D-282).
        self.assertEqual([2], self.lines(self.wrapped('s.copy(query = trimmed("""where a=${c.name}"""))')))
        for form in ('s.copy(query =\n        trimmed(\n        """where a=${c.name}"""))', 's.copy(query\n        = c.name)',
                     'val b = query\n        == c.name'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))

    def test_key_on_the_next_line(self):
        # Item 4 (low, fail open): the key on the next line (`?: c[` then `"name"])`), and the same for a value read on.
        for form in ('load("https://x/p?id=" + c.id\n        ?: c[\n        "%s"])', 'load("https://x/p?id=" + c.id\n        ?: c.data[\n        "%s"])',
                     'load("https://x/p?id=" + c.id)\n        .let { it[\n        "%s"] }'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        # Its twin: `?: c["id"]` is judged as the one-line form judges it (a finding: item 5); a key chained on a
        # result is clean.
        self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=" + c.id\n        ?: c[\n        "id"])')))
        self.assertEqual([], self.lines(self.wrapped('load("https://x/p?id=" + c.id)\n        .let { it[\n        "id"] }')))

    def test_alternative_judged_as_on_one_line(self):
        # Item 5 (low, fail closed): an alternative for a value still open is judged as the one-line form is.
        for tail in ("?: c.label", "?: c.code + c.label", "?: c.%s" % "count.toString()"):
            for cut in ("\n        ", " "):
                with self.subTest(tail=tail, cut=cut):
                    self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=" + c.id' + cut + tail + ")")))
        self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=" + c.id ?:\n        c.label)')))
        # The twin is clean, and so is an alternative after a closed call (the one-line form is clean too).
        for form in ('load("https://x/p?id=" + c.id\n        ?: c.id)',
                     'load("https://x/p?id=${c.id}")\n        ?: return', 'load("https://x/p?id=" + c.id)\n        ?: c.label'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        # On one line, `c.id ?: c.id` is a finding (the one-line rule); a closed call's alternative is not.
        self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=" + c.id ?: c.id)')))
        for form in ('load("https://x/p?id=${c.id}") ?: return', 'load("https://x/p?id=" + c.id) ?: c.label'):
            self.assertEqual([], self.lines(self.wrapped(form)))

    def test_appended_tries_separators_first(self):
        # Item 6 (low): `appended_match` tries the separators first, the last first, then none, as `APPENDED` does.
        text = '"${&="+}${\'=\'}".plus('
        self.assertEqual((0, 7), gate.APPENDED.match(text).span())
        m = gate.appended_match(text, 0, {})
        self.assertEqual((0, 7), (m.start(), m.end()))
        rng = random.Random(280)
        alpha = ['${&="+}', "${'='}", '${&', '${?=', '"', '?', '&', '=', 'a', '$', '{', '}', '\\', 'u003f', 'u003d', '+',
                 ' ', '.plus(', "'", ')', '${"?"}', '${"="}', '\\"', '\\?']
        for _ in range(20000):
            text = '"' + "".join(rng.choice(alpha) for _ in range(rng.randint(1, 16)))
            a, b = gate.APPENDED.match(text), gate.appended_match(text, 0, {})
            self.assertEqual(a and a.span(), b and (b.start(), b.end()), text)
            self.assertEqual([m.span() for m in gate.APPENDED.finditer(text)],
                             [(m.start(), m.end()) for m in gate.appended_finditer(text)], text)
        # No finding dropped: the value after the template is still judged.
        self.assertEqual([2], self.lines(self.wrapped('val u = "${&="+}${\'=\'}".plus(c.name)')))

    def test_raw_templates_on_later_lines(self):
        # Item 7 (check): raw templates on the third line or later, and after a comment line, are reported.
        for form in ('api.call(query = """where x\n        and y\n        and a=${c.%s}""")',
                     'load("""https://x/p?a=x\n        // c\n        ${c.%s}""")', 'load("""https://x/p?a=x\n        /* c */\n        ${c.%s}""")',
                     'api.call(query = """where x\n        // c\n        and y\n        a=${c.%s}""")',
                     'load("""https://x/p?a=\n        x\n        y\n        ${c.%s}""")', 'load("""https://x/p?a=x\n        y\n        z\n        $%s""")',
                     'api.call(query =\n        """where x\n        y\n        a=${c.%s}""")'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))

    def test_new_paths_linear(self):
        # Each new path at about 230 KB: a chain of lambdas opened at line ends, alternatives line after line, a
        # `query =` argument joined over many lines (each kind), a long line ending with an index or a lambda opened.
        n = 230000
        for body in ('val u = "https://x/?a=" + c.id\n' + '        ?.let {\n        it }\n' * (n // 24),
                     'val u = load("https://x/?a=" + c.id\n' + '        ?: c.id\n' * (n // 16) + ")",
                     'api.call(query =\n' + '        "a=x" +\n' * (n // 16) + '        "b")',
                     'api.call(query =\n' + '        trimmed(\n' * (n // 17) + '        "b"' + ")" * (n // 17) + ")",
                     'api.call(query =\n' + '        "a=${c.id}"\n        + "b"\n' * (n // 31) + "        )",
                     'val u = "https://x/?a=" + c.id' + ".a" * (n // 2) + "[\n        c.id]",
                     'val u = "https://x/?a=" + c.id' + ".a{" * (n // 3) + "\n        c.id }",
                     'val u = "https://x/?a=" + c.id' + " a" * (n // 2) + " ?:\n        c.id",
                     'val u = "https://x/?a=" + c.id\n        ?.let { x' + ", x" * (n // 3) + " ->\n        c.id }"):
            with self.subTest(body=body[:40]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n    " + body + "\n}\n")), 1.5, body[:40])

    def test_mutants(self):
        # The chain ends at a body's line, which starts its own chain: a later line's finding keeps main's line.
        self.assertEqual([2, 5], self.lines(self.wrapped(
            'f(a, "x${"?"}name=".plus(c.name)\n        ?: run {\n        c.label }\n        .plus("&q=")\n        ?: c.title)')))
        self.assertEqual([3], self.lines(self.wrapped(
            'val u = load("https://x/p?id=" + c.id)?.let {\n        load("https://x/p&a=" + c.id)\n            ?: c.title }')))
        # A `query =` argument's join does not run on into a lambda's body (its statements are read on their own).
        self.assertEqual([5], self.lines(self.wrapped(
            'api.call(query =\n        f(c.id))\n        .also {\n        api.call(query = """where x\n        .a=${c.id.trim()}""")\n    }')))
        # An alternative after `as String ?:` ending the line.
        self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=" + c.id\n        as String ?:\n        c.label)')))
        # The body is read from the opener, not from the line's start (its URL text's key is no value).
        self.assertEqual([], self.lines(self.wrapped('load("https://x/p?name=" + c.id).let {\n        c.id }')))

    def test_cold_review(self):
        # High (introduced, fixed): a nested `query =` whose raw string opens on the next line is still read.
        for form in ('val r = load(query =\n        api.call(query =\n        """where x\n        .a=${c.%s}"""))',
                     'val query =\n        api.call(query =\n        """where x\n        a=${c.%s}""")',
                     'load(query =\n        wrap(\n        api.call(query =\n        """where x\n        .a=${c.%s}""")))',
                     's.copy(query\n        = api.call(query =\n        """where x\n        .a=${c.%s}"""))'):
            with self.subTest(form=form):
                self.assertTrue(self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # Low (introduced, fixed): an alternative in a `query =` value is judged by a person's word, as on one line.
        for form in ('api.call(query = c.id ?:\n        c["id"])', 'val query = it.id ?:\n        c["id"]',
                     'val query = c.id\n        ?:\n        c["id"]'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
                self.assertEqual([], self.lines(self.wrapped(form.replace("\n        ", " "))))
        # Medium (introduced, fixed: timing): a `query =` joined over many `File(` lines is read by the URL readers
        # alone, the sink readers having read each line; about 230 KB.
        n = 230000
        body = "api.call(query =\n" + "        java.io.File(\n" * (n // 21) + '        "x"' + ")" * (n // 21) + ")"
        self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n    " + body + "\n}\n")), 1.5)


class D281Test(unittest.TestCase):
    """D-281: the gates' items left by D-280; each with a person's value and its `c.id` twin, which is clean where the
    one-line form is clean and a finding where it is one."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)
    wrapped = D279Test.wrapped

    def one_line(self, form: str) -> str:
        return self.wrapped(form.replace("\n        ", " "))

    def agree(self, form: str):
        """[form]'s person's value and its twin are found as the one-line form finds them."""
        self.assertEqual([2], self.lines(self.wrapped(form % "name")), form)
        self.assertEqual([2], self.lines(self.one_line(form % "name")), form)
        self.assertEqual(self.lines(self.one_line(form % "id")), self.lines(self.wrapped(form % "id")), form)

    def test_lambda_body_joined_on_judged_as_on_one_line(self):
        # Item 1 (medium, on main, fail open): a value in a lambda's body with no person's word in `PERSONAL` (`label`,
        # `author`, `teacher`, `child`, `sender`) is judged as the one-line form judges it (fail closed).
        for word in ("label", "author", "teacher", "child", "sender"):
            for form in ('load("https://x/p?id=" + c.id\n        .let {\n        it + c.%s })',
                         'load("https://x/p?id=" + c.id.let {\n        it + c.%s })',
                         'val u = "https://x/p?id=" + c.id\n        ?.let {\n        c.%s }'):
                with self.subTest(form=form, word=word):
                    self.assertEqual([2], self.lines(self.wrapped(form % word)))
                    self.assertEqual([2], self.lines(self.one_line(form % word)))
        # On a closed call or literal, a value joined on in the body is judged as the one-line rule judges a value
        # joined on after URL text (a finding there); the twin `it + c.id` is clean, and so is `c.label` not joined.
        for form in ('load("https://x/p?id=" + c.id)\n        .let {\n        it + c.%s }',
                     'load("https://x/p?id=${c.id}"\n        .let {\n        it + c.%s })',
                     'load("https://x/p?id=" + c.id)\n        .let {\n        it\n        + c.%s }'):
            for word in ("label", "name"):
                with self.subTest(form=form, word=word):
                    self.assertEqual([2], self.lines(self.wrapped(form % word)))
                    self.assertEqual([2], self.lines(self.one_line(form % word)))
            self.assertEqual([], self.lines(self.wrapped(form % "id")))
            self.assertEqual([], self.lines(self.one_line(form % "id")))
        # A body on the line going on is read as main reads it (D-273: `.let { label + it }` clean).
        self.assertEqual([], self.lines(self.wrapped('load("https://x/p?id=" + c.id)\n        .let { it + c.label }')))
        self.assertEqual([], self.lines(self.wrapped('load("https://x/p?id=" + c.id)\n        .let {\n        c.label }')))
        self.assertEqual([], self.lines(self.one_line('load("https://x/p?id=" + c.id)\n        .let {\n        c.label }')))

    def test_query_call_opened_on_its_line(self):
        # Item 2 (medium, on main, fail open): the call opened on the `query =` line, its string on the next.
        for form in ('api.call(query = trimmed(\n        """where a=${c.%s}"""))', 'api.call(query = trimmed(\n        "a=${c.%s}"))'):
            with self.subTest(form=form):
                self.agree(form)
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # A `copy(`'s: taken back to main's reading (the liaison's re-verifier, high): clean as on main, while the
        # one-line form is judged (fail open, as on main; left for D-282).
        for form in ('s.copy(query = trimmed(\n        """where a=${c.%s}"""))', 's.copy(query =\n        trimmed(\n        """where a=${c.%s}"""))',
                     's.copy(query = """where x\n        a=${c.%s}""")'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form % "name")))
                self.assertEqual([2], self.lines(self.one_line(form % "name")))

    def test_comma_and_call_paren_in_the_join(self):
        # Items 3 and 4 (medium, on main, fail open): a line ending in a comma inside the join; the call's `(` leading
        # the next line.
        for form in ('val query =\n        f(1,\n        """where a=$%s""")', 'val query = trimmed\n        ("""where a=${c.%s}""")',
                     'api.call(query = "where x ".plus\n        ("a=${c.%s}"))', 'api.call(query = f(1,\n        "a=${c.%s}"))'):
            with self.subTest(form=form):
                self.agree(form)
                self.assertEqual([], self.lines(self.wrapped(form % "id")))

    def test_openers_with_typed_or_destructured_parameters(self):
        # Item 5 (low, on main, fail open): an opener on its own line with typed or destructured parameters.
        for form in ('load("https://x/p?id=" + c.id\n        .let { x: C ->\n        c.%s })',
                     'load("https://x/p?id=" + c.id\n        ?.let { (a, b) ->\n        c.%s })',
                     'load("https://x/p?id=" + c.id\n        .also { log(\n        c.%s) })'):
            with self.subTest(form=form):
                self.agree(form)
        # A raw string's key cut before its `=`: read joined, as the one line holds it.
        self.assertEqual([2], self.lines(self.wrapped('load("""https://x/p?a\n=x y z $name""")')))
        self.assertEqual([2], self.lines(self.wrapped('load("""https://x/p?a=x y z $name""")')))
        self.assertEqual([], self.lines(self.wrapped('load("""https://x/p?a\n=x y z $id""")')))
        self.assertEqual([], self.lines(self.wrapped('load("""https://x/p?a=x y z $id""")')))
        # A raw string with no separator on its opening line starts no join (its later lines are read as before).
        self.assertEqual([2], self.lines('val u = """\nimport ?name=${child.name}\n"""\n'))

    def test_messages_name_the_value(self):
        # Item 6 (low, on main): an opener ending a line, a body over two lines, `?: run` then `{`: a message names the
        # person's value, not only the opener's text.
        for form in ('load("https://x/p?id=" + c.id.let { x: C ->\n        c.name })', 'load("https://x/p?id=" + c.id?.let { (a, b) ->\n        c.name })',
                     'load("https://x/p?id=" + c.id?.get(\n        c.name))', 'load("https://x/p?id=" + c.id.also { log(\n        c.name) })',
                     'load("https://x/p?id=" + c.id\n        ?: with(c) {\n        c.name })', 'load("https://x/p?id=" + c.id\n        .let {\n        c\n        .name })',
                     'load("https://x/p?id=" + c.id\n        ?: run\n        { c.name })', 'load("https://x/p?id=" + c.id\n        ?.get(\n        c.name))'):
            with self.subTest(form=form):
                found = self.found(self.wrapped(form))
                self.assertEqual({2}, {n for n, _ in found})
                self.assertTrue(any("name" in p.rsplit(": ", 1)[-1] for _, p in found), found)

    def test_alternatives_after_a_closed_literal(self):
        # Item 7 (low, introduced by D-280, fail closed): after the close of the literal its URL text is in, an
        # alternative's alternative is none of the URL's: clean as on one line; a person's value is still found.
        for tail in ('?: run {\n        %s })', '?: run{\n        %s })', '?:run {\n        %s })', '?: c[\n        "%s"])',
                     '?: c.data[\n        "%s"])', '?: with(c) {\n        %s })', '?: c.%s)'):
            form = 'load("https://x/p?id=${c.id}"\n        ?: c.id\n        ' + tail
            for value in (("c.%s" if "run" in tail else "%s") % "id",):
                with self.subTest(form=form):
                    self.assertEqual([], self.lines(self.wrapped(form % value)))
                    self.assertEqual([], self.lines(self.one_line(form % value)))
            person = ("c.%s" if "run" in tail else "%s") % "name"
            self.assertEqual([2], self.lines(self.wrapped(form % person)), form)
        # After a join the value is the URL's again (`+ "&b=" + c.id` then `?: c.label`), as on one line.
        form = 'load("https://x/p?id=${c.id}"\n        + "&b=" + c.id\n        ?: c.label)'
        self.assertEqual([2], self.lines(self.wrapped(form)))
        self.assertEqual([2], self.lines(self.one_line(form)))

    def test_mutants(self):
        # A join ending a line opens the value again (`"...${c.id}" +` then `c.id` then `?: c.label`), as on one line.
        form = 'load("https://x/p?id=${c.id}" +\n        c.id\n        ?: c.label)'
        self.assertEqual([2], self.lines(self.wrapped(form)))
        self.assertEqual([2], self.lines(self.one_line(form)))
        # The raw string's next line read from its first character (its indentation is not part of the key).
        self.assertEqual([2], self.lines(self.wrapped('load("""https://x/p?a\n        =x y z $name""")')))
        # The re-verifier (medium): `query` then `= c.name` inside an earlier join is read, at main's line.
        for form in ('api.call(query = trimmed(\n        query\n        = c.%s))', 'x.copy(query =\n        c.id, query\n        = c.%s)',
                     'api.call(query = a +\n        query\n        = c.%s)'):
            with self.subTest(form=form):
                self.assertIn(3, self.lines(self.wrapped(form % "name")))
                self.assertNotIn(3, self.lines(self.wrapped(form % "id")))
        # `.plus(` with no `+` on the line: the appended value is still read.
        self.assertEqual([2], self.lines(self.wrapped('api.call(query = "a=".plus(c.label))')))
        # The body joined once over many lines, and a raw string's lines: linear (the cold review, high and medium).
        n = 230000
        for body in ('load("https://x/p?id=" + c.id.let {\n        c\n' + "        .a\n" * (n // 11) + "        })",
                     'load("""https://x/p?a\n' + "a\n" * (n // 2) + '""")'):
            with self.subTest(body=body[:30]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n    " + body + "\n}\n")), 1.5)

    def test_query_inside_an_earlier_join_keeps_its_value(self):
        # The second re-verifier (medium, introduced since 1275951): a `query =` line inside an earlier join dropped
        # the value main reports (`b.copy(query = a +` / `"where " + query =` / `x.copy(query =` / `c.name))`). Its
        # family: `+` joins, ordinary and raw strings, `copy` and plain calls, two and three levels, `query` then `=`.
        # Each person's value is reported at least where main reports it; each `c.id` twin is clean, as on main.
        for form in ('b.copy(query = a +\n        "where " + query =\n        x.copy(query =\n        c.%s))',
                     'load(query = a +\n        "where " + query =\n        x.copy(query =\n        c.%s))',
                     'b.copy(query = """where """ +\n        """where """ + query =\n        x.copy(query =\n        c.%s))',
                     'load(query = a +\n        "where " + query =\n        load(query =\n        c.%s))',
                     'b.copy(query = a +\n        "where " + query =\n        x.copy(query =\n        y.copy(query =\n'
                     '        c.%s)))',
                     'b.copy(query = a + query =\n        x.copy(query =\n        c.%s))',
                     'b.copy(query = a +\n        query\n        = x.copy(query =\n        c.%s))',
                     'b.copy(query = a +\n        query\n        = x.copy(query =\n        "a=${c.%s}"))',
                     'b.copy("""x?a\n        "where " + query =\n        """ + where +\n        c.%s))',
                     'b.copy("""x?a\n        "where " + query =\n        """ + where\n        .plus(c.%s))'):
            with self.subTest(form=form):
                found = self.found(self.wrapped(form % "name"))
                self.assertIn(2, [n for n, _ in found])
                self.assertTrue(any("c.name" in p for _, p in found), found)
                self.assertFalse(any("c.id" in p for _, p in self.found(self.wrapped(form % "id"))))
        # A raw string closed at a line's start, then `+ query =`: the twin is clean, as on main (a break with no `=`
        # after it is joined with a space).
        form = 'b.copy("""x?a\n        x""" + query =\n        x.copy(query =\n        c.%s))'
        self.assertTrue(any("c.name" in p for _, p in self.found(self.wrapped(form % "name"))))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # The third re-verifier (medium, introduced by item 5): a line inside a join begun on an open string with a URL
        # separator is read, the value reported (main: line 3, reading the text `query =` as code, the twin too; the
        # head: line 2, the open string read whole, as one line is). And a `?query=` line inside a `copy(`'s open raw
        # string starts its own join, as on main, so the value appended after the string's close is named.
        form = 'load("""x?a\n        query = f(a,\n        note""" + c.%s)'
        self.assertTrue(any("c.label" in p for _, p in self.found(self.wrapped(form % "label"))))
        self.assertTrue(self.lines(self.wrapped(form % "id")))
        for form in ('load(query("""\n        ?query=\n        """+\n        c.%s))',
                     'b.copy(query = """\n        ?query=\n        """+\n        c.%s)'):
            with self.subTest(form=form):
                self.assertTrue(any("c.name" in p for n, p in self.found(self.wrapped(form % "name")) if n == 3))
                self.assertFalse(any("c.id" in p for _, p in self.found(self.wrapped(form % "id"))))
        # The whole-diff review (medium, introduced by item 5): a break joined with no space only before an `=`; a
        # template glued to the next line (`$label` then `Id`) is no id.
        for form in ('api.call(query = """where x\n        .a=$%s\n        Id""")',
                     'api.call(query = trimmed("""\n        where a = 1\n        and b = $%s\n        _id = 2"""))',
                     'load("""https://x/p?a=1&\n        b=$%s\n        Id""")'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "label")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        self.assertEqual([2], self.lines(self.wrapped('load("""https://x/p?a\n        =$name""")')))
        self.assertEqual([], self.lines(self.wrapped('load("""https://x/p?a\n        =$id""")')))
        # The final review (medium, introduced by item 7): a going-on line with a literal or a join of its own opens a
        # URL value again, so an alternative after it is judged; its `c.id` twin stays clean.
        for form in ('val u = "https://x/?a=${c.id}"\n        .replace("x", "&b=" + c.id\n        ?: c.%s)',
                     'val u = "https://x/?a=${c.id}"\n        .format("&b=" + c.id\n        ?: c.%s))'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "label")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # A copy's field cut as `x.copy` then `(query =` inside an earlier copy join: main's lines 2 and 4 (once accepted
        # by the liaison as line 2 alone; back to main's reading with item 2's `copy(` part). The one-line form is clean.
        form = 'b.copy(query = a +\n        x.copy\n        (query =\n        y.copy(query =\n        c.%s)))'
        self.assertEqual([2, 4], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.one_line(form % "name")))
        # D16's mutants: each part of c33579d's rule opens the value again on its own (a quote, a `+`, a `plus`), fail
        # closed; `.let` then `{` on the next line is an opener (`OPENS_NEXT`); a lambda body joined on after a
        # `query =` value stays clean, as on one line.
        for form in ('load("https://x/p?id=${c.id}"\n        .get("x").id\n        ?: c.%s)',
                     'load("https://x/p?id=${c.id}"\n        .get(a + c.id).id\n        ?: c.%s)',
                     'load("https://x/p?id=${c.id}"\n        .get(a.plus(c.id)).id\n        ?: c.%s)',
                     'load("https://x/p?id=" + c.id)\n        .let\n        { it + c.%s }'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form % "label")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
        self.assertEqual([], self.lines(self.wrapped('api.call(query = c.id\n        .let {\n        it + c.label })')))
        # A copy's named argument follows its `(` or a `,` only: `copy(a = 1, query = c.name)` stays a field.
        self.assertEqual([], self.lines(self.wrapped('b.copy(a = 1, query = c.name)')))

    def test_cut_copy_query_read_as_main(self):
        # The liaison's re-verifier (high, introduced by item 2's `copy(` part): `b.copy(query =` cut over lines with a
        # nested copy's `query =` dropped main's line 4 and the file passed. Back to main's reading: line 4, the `c.id`
        # twin clean, the one-line form clean (a `copy`'s named argument is a field).
        seconds = ("x.copy(\n        query =", "x.copy\n        (query =", "x.copy(a = 1,\n        query =")
        values = ("c.%s", "c.%s + c.id", "trimmed(\n        c.%s)")
        for second, value in itertools.product(seconds, values):
            form = "val u = b.copy(query =\n        " + second + "\n        y.copy(query =\n        " + value + ")))"
            with self.subTest(form=form):
                self.assertEqual([4], self.lines(self.wrapped(form % "name")))
                self.assertEqual([], self.lines(self.wrapped(form % "id")))
                self.assertEqual([], self.lines(self.one_line(form % "name")))
        # Its siblings joined on with `+`: the file fails, and the person's value is named (at main's line, or at the
        # first line of the join it is in, as on 9f1a813).
        for start, mid, second, value in itertools.product(("b.copy(query = a +", 'b.copy(query = "w" +'),
                                                           ("", '\n        "where " + query ='), seconds, values):
            form = start + mid + "\n        " + second + "\n        y.copy(query =\n        " + value + ")))"
            with self.subTest(form=form):
                found = self.found(self.wrapped(form % "name"))
                self.assertTrue(any("c.name" in p for _, p in found), found)

    def test_mutants_left_by_the_copy_change(self):
        # D16's mutants on 7d70590: `(` leading the next line goes on in the join (`CONT_LEADS`), after `.plus` too.
        form = 'val query = f(1)\n        .plus\n        ("a=${c.%s}")'
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # A join begun only on a string open at the line's end does not cover its lines (`sep_to`): main's line 3 kept.
        form = 'load("""x?a\n        ?query=\n        .also { log(\n        ?.let { x: C -> x.name }\n        trimmed("""\n    )'
        self.assertEqual([2, 3], self.lines(self.wrapped(form)))

    def test_moved_line_in_kotlin_that_lexes(self):
        # Item 8 (records): a nested `query =` call in a join is reported at the join's first line (main 1fb3f8c: line
        # 4): an allowance keyed by the line's text would no longer match it, so the gate fails closed.
        form = 'load(query =\n        wrap(\n        api.call(query = """where x\n        .a=${c.%s}""")))'
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))

    def test_template_slot_search_equals_the_pattern(self):
        # Item 9: `template_slot` gives `TEMPLATE_SLOT.search`'s match, from any start and to any end.
        rng = random.Random(281)
        alpha = ['$', '${', '}', 'a', 'Q', '=', '%', '\\u003d', '\\u0025', '${"="}', '${"%"}', '"', ' + ', '.plus(', '(',
                 '\\', '?', '&', '-', '\n', ' ', '`', '{', '1']
        for _ in range(20000):
            text = "".join(rng.choice(alpha) for _ in range(rng.randint(1, 14)))
            start = rng.randint(0, len(text))
            end = rng.choice([None, rng.randint(start, len(text))])
            a = gate.TEMPLATE_SLOT.search(text, start, len(text) if end is None else end)
            b = gate.template_slot(text, start, end)
            self.assertEqual(a and a.span(), b and b.span(), (text, start, end))

    def test_new_paths_linear(self):
        # Each new path at about 230 KB: openers line after line (typed, a call, `?: run` then `{`), a body read on
        # over lines, `query =` joins going on with `,`, `(` leading, a call opened on the line, a copy's, and a raw
        # string cut before its `=`; a long value with no join after `query =` (item 10).
        n = 230000
        for body in ('val u = "https://x/?a=" + c.id\n' + '        .let { x: C ->\n        c.id }\n' * (n // 40),
                     'val u = "https://x/?a=" + c.id\n' + '        ?.get(\n        c.id)\n' * (n // 30),
                     'val u = "https://x/?a=" + c.id\n' + '        ?: run\n        { c.id }\n' * (n // 30),
                     'val u = "https://x/?a=" + c.id\n        .let {\n        c\n' + '        .a\n' * (n // 11) + "        }",
                     'api.call(query = f(1,\n' + '        2,\n' * (n // 11) + '        "b")',
                     'val query = trimmed\n' + '        ("a")\n' * (n // 15),
                     'api.call(query = trimmed(\n' + '        trimmed(\n' * (n // 17) + '        "b"' + ")" * (n // 17) + ")",
                     's.copy(query =\n' + '        "a=x" +\n' * (n // 16) + '        "b")',
                     'load("""https://x/p?a\n' + '        x\n' * (n // 10) + '=$id""")',
                     'api.call(query =\n "' + '\\?a' * (n // 3) + '=")', 'api.call(query = "' + 'a' * n + '")',
                     # The second re-verifier's fix: nested `query =` lines in one join, a join's last line starting
                     # its own, and an open-string join going on past the string's close.
                     'b.copy(query = a +\n' + '        "w" + query =\n        x.copy(query =\n' * (n // 45) + '        c.id'
                     + ')' * (n // 45) + ')',
                     'b.copy("""x?a\n' + '        x""" + query =\n        """y\n' * (n // 35) + '        """)',
                     'load("""https://x/p?a\n        """ +\n' + '        a +\n' * (n // 12) + '        b)',
                     'b.copy(query = a +\n' + '        query\n        = x.copy(query = a +\n' * (n // 45) + '        c.id'
                     + ')' * (n // 45) + ')',
                     # The third re-verifier's fix: `query =` lines, and strings closed and opened again, inside one
                     # open string's join.
                     'load("""x?a\n' + '        query = f(a,\n' * (n // 22) + '        note""" + c.id)',
                     'load("""x?a\n' + '        y""" + """z?a\n' * (n // 30) + '        note""" + c.id)'):
            with self.subTest(body=body[:40]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n    " + body + "\n}\n")), 1.5, body[:40])

    def test_left_for_d282(self):
        # Part B, pinned as they read now (Left for D-282), each with its twin.
        # A two-level type argument: not read as a format call (fail open, left).
        form = 'val u = format<Map<String, List<Int>>>(\n        "https://x/?name=%%s", c.%s)'
        self.assertEqual([], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # A join running to the file's end in Kotlin that does not compile: its value still found.
        form = 'api.call(query =\n        trimmed(\n        "a=${c.%s}"'
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # Next-line templates judged by `bad_url_value` alone (fail closed, accepted): `${f(c.id)}` is a finding.
        form = 'load("""https://x/p?a=x\n        ${f(c.%s)}""")'
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([2], self.lines(self.wrapped(form % "id")))
        # A nested format call reported at the outer `format<T>(` or `?.format(` line as well as at its own; and on a
        # template-slot receiver line, merged into the outer finding.
        for head in ("format<String>(", "f?.format(", '"${Q}a=%%s".format('):
            form = 'val u = ' + head + '\n        "%%s",\n        format("https://x/?name=%%s", c.%s))'
            src = 'const val Q = "?"\n' + self.wrapped(form % "name")
            self.assertIn(3, self.lines(src), form)
            self.assertTrue(set(self.lines(src)) - {3}, form)
            self.assertEqual([3], self.lines('const val Q = "?"\n' + self.wrapped(form % "id")), form)
        # A value split as `?:` alone on its line is named `?:` in the message (the value is still found).
        found = self.found(self.wrapped('load("https://x/p?id=" + c.id\n        ?:\n        c.name)'))
        self.assertIn((2, gate.URL_PROBLEM.format("?:")), found)
        self.assertIn((2, gate.URL_PROBLEM.format("c.name")), found)
        # `query` then `= c.name` inside an outer `query =` join: read since the re-verifier's fix (closed in D-281).
        form = 'load(query =\n        f(query\n        = c.%s))'
        self.assertEqual([3], self.lines(self.wrapped(form % "name")))
        self.assertEqual([], self.lines(self.wrapped(form % "id")))
        # The join shapes at about twice main's time and `File(` nested many times on one line: their findings (their
        # full-size timings are in the D-281 row, over the 1.0 s acceptance bound on main too).
        form = 'val u = "https://x/?a=" + File(\n        """${c.%s}""")'
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([2], self.lines(self.wrapped(form % "id")))
        form = 'val u = "https://x/?a=" + ' + "File(" * 50 + "c.%s" + ")" * 50
        self.assertEqual([2], self.lines(self.wrapped(form % "name")))
        self.assertEqual([2], self.lines(self.wrapped(form % "id")))


class D282Test(unittest.TestCase):
    """D-282: a person property outside `PERSONAL` judged by its word (item 2), a `copy(`'s `query =` a field (item 3).
    Item 1 (the cut statement families) is as on main: taken back after two review fixes (D-282 row, Left for D-288)."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)

    @staticmethod
    def wrapped(form: str) -> str:
        return "fun f(c: C) {\n    " + form + "\n}\n"

    def test_person_property_words(self):
        # Item 2 (low, from D-281's item 7): `c.teacher`, `c.author`, `c.sender` (and their plurals) are judged by their
        # word, as `PERSONAL`'s are: an alternative after a closed URL literal, a `query =` value given whole.
        # A capital first letter (`primaryTeacher`) and a camel-case word after (`authorUid`) are read too (round 4).
        for word in ("teacher", "author", "sender", "teachers", "authorName", "senderName", "primaryTeacher", "authorUid"):
            with self.subTest(word=word):
                self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=${c.id}")\n        ?: c.' + word)))
                self.assertEqual([2], self.lines(self.wrapped("api.call(query = c.%s)" % word)))
        # An id stays an id; `Authorization` is no author; `PERSON_WORD`'s other words (`family(t).child(`) are not read.
        for form in ('load("https://x/p?id=${c.id}")\n        ?: c.authorId', "api.call(query = c.teacherId)",
                     'val r = Request.Builder().url("https://x/api?page=$page")\n        .header("Authorization", "Bearer " + t)',
                     'listOf("c1?x=1").forEach {\n        check(family(t).child("t", it)) }'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))

    def test_copy_query_is_a_field(self):
        # Item 3 (decided): a `copy(`'s `query = c.name` sets a data class's field (ComposeModel's on-phone filter,
        # which never travels): not reported, as on main; where the field is sent, the URL readers judge it.
        for form in ("s.copy(query = c.name)", "s.copy(open = false, query = text)", "_state.value.copy(query = text)"):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        self.assertEqual([2], self.lines(self.wrapped("api.call(query = c.name)")))


class D288Test(unittest.TestCase):
    """D-288: a template open at a line's end read as its one-line form (item 1), `PERSON_PROPERTY`'s other words judged
    by their word (item 2), the cut format-slot forms and a `String.format(` locale (item 3)."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)
    wrapped = staticmethod(D282Test.wrapped)

    def test_template_open_at_line_end(self):
        # Item 1: D-282's second family, clean on main while its one-line form reports, judged at the run's first line.
        # The `query =` form is reported at line 2 on main too (D-294, L6: the comment had called it clean on main).
        for form in ('val u = "${\n        Q}a=%s".format(f(c.name))', 'val u = "${\n        Q}a=%s".format(c.name)',
                     'load(query = "${\n        Q}" + c.email)'):
            with self.subTest(form=form):
                self.assertEqual([2], self.lines(self.wrapped(form)))
        for form in ('val u = "${\n        Q}a=%s".format(c.id)', 'val u = "${\n        list.map {\n        it.id }}a"',
                     'val u = "${ Q}a=%s".format(c.id)'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        # A run longer than a cut call is read, or past the file's budget, is a finding unread (fail closed). D-294 (L5):
        # by the run's own text, not (h)'s `TOO_LONG`, which a run read whole also gives (the per-run bound off).
        run_too_long = gate.TEMPLATE_RUN_TOO_LONG.split("`")[0]
        long = 'val u = "${\n' + "        Q +\n" * 200 + '    }a=%s".format(c.id)'
        self.assertIn(run_too_long, " ".join(p for _, _, p in gate.check_source(self.wrapped(long))))
        many = '    val u = "${\n        Q}a=%s".format(c.id)\n' * (gate.TEMPLATE_RUNS_MAX // 40)
        found = gate.check_source("fun f(c: C) {\n" + many + "}\n")
        self.assertTrue(found and all(p.startswith(run_too_long) for _, _, p in found))
        self.assertEqual(found[0][0], 2 + 2 * (gate.TEMPLATE_RUNS_MAX // 45))  # the first past the budget (45 a run)
        # Main's findings in a run are kept, and the run not read again (main reports this at line 3 alone).
        self.assertEqual([3], self.lines(self.wrapped('val u = "${\n        Q}&b=${c.name}"')))
        self.assertEqual([2, 3], self.lines(self.wrapped('val u = "https://x/p?a=${\n        c.id}&b=${c.name}"')))

    def test_person_words(self):
        # Item 2 (decided: reported): `PERSON_PROPERTY`'s words that `person_value` missed are a person's data.
        for word in ("feedback", "teacherFeedback", "requestedBy", "decidedBy", "child", "children", "from"):
            with self.subTest(word=word):
                self.assertEqual([2], self.lines(self.wrapped('load("https://x/p?id=${c.id}")\n        ?: c.' + word)))
                self.assertEqual([2], self.lines(self.wrapped("api.call(query = c.%s)" % word)))
        # `child` and `from` as a call or a named argument are no property; ids stay ids.
        for form in ('api.call(query = family(t).child("t", it))', "api.call(query = q(from = 1))",
                     "api.call(query = Query.from(x))", "api.call(query = c.childId)", "api.call(query = c.fromDate)",
                     "api.call(query = c.requestedById)", "api.call(query = c.datefrom)", 'listOf("c1?x=1").forEach {\n        check(family(t).child("t", it)) }'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))

    def test_format_slot_cut_forms(self):
        # Item 3: a format slot cut over lines, the format second after a value that is no locale, or in a receiver
        # closed on the format's line.
        self.assertEqual([2], self.lines(self.wrapped('val u = String.format(\n        c.name, "https://x/p?n=%s")')))
        self.assertEqual([4], self.lines(self.wrapped('val u = listOf(\n        "https://x/p?n=%s"\n    ).first().format(c.name)')))
        self.assertEqual([4], self.lines(self.wrapped('val u = listOf(\n        "https://x/p?n=%s"\n    )!!.format(\n        c.name)')))
        self.assertEqual([4], self.lines(self.wrapped('val u = listOf("https://x/p?n=%s").\n        first(\n        ).format(c.email)')))
        # D-294 (L5): two links between the receiver's close and `.format(` are read; a bare word first in a cut
        # `String.format(` is a value, not a locale.
        self.assertEqual([4], self.lines(self.wrapped('val u = listOf(\n        "https://x/p?n=%s"\n    ).first()!!.format(c.name)')))
        self.assertEqual([2], self.lines(self.wrapped('val u = String.format(\n        name, "https://x/p?n=%s")')))
        self.assertEqual([2], self.lines(self.wrapped('val u = listOf("https://x/p?n=%s").first().format(c.email)')))
        for form in ('val u = listOf(\n        "https://x/p?n=%s"\n    ).first().format(c.id)',
                     'val u = String.format(\n        Locale.US, "https://x/p?n=%s", c.id)',
                     'val u = listOf(\n        "a"\n    ).first().format(c.name)'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        # A locale first in a one-line `String.format(` is no URL value (on main, `locale` was reported); the others are.
        for first in ("locale", "Locale.US", "Locale.getDefault()", "java.util.Locale.ROOT"):
            with self.subTest(first=first):
                self.assertEqual([], self.lines(self.wrapped('val u = String.format(%s, "https://x/p?n=%%s", c.id)' % first)))
                self.assertEqual([2], self.lines(self.wrapped('val u = String.format(%s, "https://x/p?n=%%s", c.name)' % first)))
        # A locale written another way is read as a value (reported on main too, D-294 L6).
        self.assertEqual([2], self.lines(self.wrapped('val u = String.format(c.lang, "https://x/p?n=%s", c.id)')))
        # D-294 (L5): a locale is dropped only with a format and a value after it: `String.format(locale, "...")` keeps
        # `locale` a value (fail closed), as on main.
        self.assertEqual([2], self.lines(self.wrapped('val u = String.format(locale, "https://x/p?n=%s")')))

    def test_timing(self):
        # Each new reading is linear: runs, a long run, receivers and nested receivers (main: 0.07 to 0.39 s).
        for body in ('    val u = "${\n        Q}a=%s".format(c.id)\n' * (230000 // 44),
                     '    val u = "${\n' + "        Q +\n" * 20000 + '    }a=%s".format(c.id)\n',
                     '    val u = listOf(\n        "https://x/p?n=%s"\n    ).first().format(c.id)\n' * (230000 // 70),
                     "    val u = " + "f(\n" * 20000 + '"?n=%s"\n' + ").format(a)\n" * 20000):
            with self.subTest(body=body[:24]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n" + body + "}\n"), 1.0), 1.0)
        # Round 1 (high, medium): a long chain after a `)` with `format` in the file (main 0.16 s, 0.09 s), and nested
        # cut receivers (main 0.49 s, 0.53 s): each `)` tried once, a receiver inside one read already not read again.
        unit = '(\n"?a=%s").format(' * 85 + "c.id" + ")" * 85 + "\n"
        for text in ("val format = 1\nfun f() = listOf(\n 1)" + "\n    .map()" * 20000 + "\n",
                     "val format = 1\nfun f() {\n  val x = listOf(\n 1)" + ".a()" * 50000 + "\n}\n",
                     "fun f() {\n" + ("val u = " + unit) * (220000 // (len(unit) + 8)) + "}\n",
                     "fun f() {\n" + ("val u = " + '(\n"?a=%s").format(' * 20 + "c.id" + ")" * 20 + "\n") * 600 + "}\n"):
            with self.subTest(text=text[-24:]):
                self.assertLess(least_time(lambda: gate.check_source(text), 1.0), 1.0)

    def test_left_for_d294(self):
        # D-282's first, third and fourth families: clean as on main (recorded in the D-288 row, Left for D-294).
        for form in ('load("https://x/p?id=" + c.id\n        .let { it +\n        c.name })',
                     'load(query = a + "where " + query = x\n        .copy(query\n        = c.email))',
                     'load(query = load("https://x/p?id=${c.id}".plus(c.id\n        ) ?: c.name))'):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))


class D294Test(unittest.TestCase):
    """D-294: a template run with no URL mark not read (L1), a locale dropped from its own `String.format(` only (L2);
    L3 and L4 as on main (Left for D-300)."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)
    wrapped = staticmethod(D282Test.wrapped)

    def test_run_without_url_mark(self):
        # L1 (the liaison's re-verifier): a run with no URL mark in its string text and no `query` is neither read nor
        # reported, too long or past the budget (main, 33a68b0: reported; before D-288: clean).
        run_too_long = gate.TEMPLATE_RUN_TOO_LONG.split("`")[0]
        long = 'val s = "Items: ${xs.joinToString {\n' + "        it.id\n" * 160 + '    }}"'
        self.assertEqual([], gate.check_source(self.wrapped(long)))
        many = "fun f(x: X) {\n" + '    t("Total: ${\n        x.total}")\n' * 1200 + "}\n"
        self.assertEqual([], gate.check_source(many))
        # Each mark, or `query`, keeps the run read (fail closed): too long, it is reported.
        for mark in ("?", "&", "=", "%", "/", "\\\\u003f", "${\"?\"}"):
            with self.subTest(mark=mark):
                text = 'val s = "a%s${xs.joinToString {\n' % mark + "        it.id\n" * 160 + '    }}"'
                found = [p for _, _, p in gate.check_source(self.wrapped(text))]
                self.assertTrue(found and all(p.startswith(run_too_long) for p in found), found)
        text = 'val s = "a${xs.joinToString {\n' + "        it.id\n" * 160 + '    }}?n="'  # a mark on its last line
        self.assertIn(run_too_long, " ".join(p for _, _, p in gate.check_source(self.wrapped(text))))
        text = 'val s = "a${xs.joinToString {\n' + "        it.id\n" * 160 + '    }}".let { load(query = it) }'
        self.assertIn(run_too_long, " ".join(p for _, _, p in gate.check_source(self.wrapped(text))))
        # A mark in code only (`?.`, `=`, `/`) is no URL text.
        code = 'val s = "Items: ${xs.joinToString {\n' + "        it?.id ?: a / b\n" * 120 + '    }}"'
        self.assertEqual([], gate.check_source(self.wrapped(code)))
        # The runs main and D-288 report on URL text are kept (D288Test.test_template_open_at_line_end too).
        self.assertEqual([2], self.lines(self.wrapped('val u = "${\n        Q}a=%s".format(c.name)')))
        self.assertEqual([3], self.lines(self.wrapped('val u = "${\n        Q}\\u003fa=%s".format(c.name)')))  # main's line
        # GEN (seed 2, source 15082, reduced): a run on a line the reader faults on is read as on main, its marks being
        # out of step there (`a=%s` blanked as code): main's `c.from` is kept at its line.
        faulted = ('    load(query = "Total: ${\n    }" + "?n=" + f(c.name))\n    val s = "Total: ${xs.joinToString {\n'
                   '        list.map {\n    }}a=%s".format(c.code)\n    f(String.format(name, "${Q}n=%s", name), '
                   'y.format(c.id, "https://x/p?n=%s", c.id))\n        "a").format(c.from)\n}')
        self.assertIn((3, "c.from"), [(n, p.split(": ")[-1]) for n, _, p in gate.check_source(faulted)])
        # The fault on a line of the run past its first (a string broken before it): main's `c.from` at its line.
        faulted = faulted.replace('val s = "Total: ${', 'val s = "Total\n: ${')
        self.assertIn((4, "c.from"), [(n, p.split(": ")[-1]) for n, _, p in gate.check_source(faulted)])

    def test_locale_of_its_own_call(self):
        # L2 (the liaison's re-verifier): a locale is dropped only from the `String.format(` that gives it first; one
        # given to another `.format(` on the line is a value, as on main before D-288.
        for form in ('val u = String.format(locale, "https://x/p?n=%s", c.id); val v = "https://x/p?l=%s".format(locale)',
                     'f(String.format(locale, "https://x/p?n=%s", c.id), "https://x/p?l=%s".format(locale))',
                     'f(String.format(locale, "https://x/p?n=%s", c.id), y.format(locale, "https://x/p?n=%s", c.id))'):
            with self.subTest(form=form):
                self.assertIn("locale", [v for _, v in self.values(form)])
        for form in ('val u = String.format(locale, "https://x/p?n=%s", c.id)',
                     'f(String.format(locale, "https://x/p?n=%s", c.id), String.format(locale, "https://x/p?m=%s", c.id))',
                     'val u = String.format(locale, "https://x/p?n=%s", c.id, y.format(c.id))'):  # `.format` in its arguments
            with self.subTest(form=form):
                self.assertNotIn("locale", [v for _, v in self.values(form)])
        # The key: the call's argument count and its first two arguments, blanks and dots not counted (a `.format` in them
        # read by `methods` as ` format`); a value that is no locale is never dropped.
        for form, given in (('val v = String.format(locale, F.format(a), c.id) + "https://x/p?n=%s".format(c.id)',
                             ["F format(a)", "a"]),
                            ('f(y.format(Locale . US, "https://x/q?m=%s", c.id), String.format(Locale.US, "https://x/p?n=%s", c.id))',
                             ["Locale . US"]),
                            ('f(y.format(Locale . US, "https://x/p?n=%s"), String.format(Locale.US, "https://x/p?n=%s", c.id))',
                             ["Locale . US"]),
                            ('f(y.format(loc.ale, "https://x/p?n=%s", c.id), String.format(locale, "https://x/p?n=%s", c.id))',
                             ["loc.ale"])):
            with self.subTest(form=form):
                self.assertEqual(given, sorted(v for _, v in self.values(form)))

    def values(self, form: str) -> list:
        """The URL values reported for [form], as (line, value)."""
        return [(n, p.split(": ", 1)[1]) for n, _, p in gate.check_source(self.wrapped(form)) if p.startswith(gate.URL_FINDING)]

    def test_left_for_d300(self):
        # L3 and L4 (the liaison's re-verifier), taken back to main's reading in this PR: clean as on main. Reading an
        # enclosing receiver, or three links, lost main's finding of a cut receiver in its arguments (round 1, medium),
        # and with a skip window kept apart for main's reads, receivers nested in arguments were read again: 2.3 and
        # 2.5 times main (recorded in the D-294 row, Left for D-300).
        nest = 'val u = listOf(\n        listOf(\n        "https://x/p?b=%s").first().format(c.id)\n    ).first().format(c.email)'
        three = 'val u = listOf(\n        "https://x/p?n=%s"\n    ).first().trim().a().format(c.name)'
        for form in (nest, three):
            with self.subTest(form=form):
                self.assertEqual([], self.lines(self.wrapped(form)))
        # Main's findings kept: a receiver in the arguments of one main does not read, at its own line.
        for outer in ('listOf(\n        "https://x/p?a=%s"\n    ).first().trim().a()',
                      'listOf(\n        listOf(\n        "https://x/p?b=%s").first().format(c.id)\n    ).first()'):
            with self.subTest(outer=outer):
                form = "val u = " + outer + '.format(listOf(\n        "https://x/p?b=%s"\n    ).first().format(c.name))'
                self.assertEqual(form.count("\n") + 2, self.lines(self.wrapped(form))[-1])

    def test_timing(self):
        # L1: runs with no mark, and runs with a mark on their last line only, each line looked at once; L2: a
        # `String.format(locale, ...)` and a `.format(locale, ...)` on each line, and a nest (main 0.2 to 0.4 s).
        for body in ('    t("Total: ${\n        x.total}")\n' * (230000 // 34),
                     '    val s = "a${xs.joinToString {\n' + "        it?.id ?: a / b\n" * 9000 + '    }}?n="\n',
                     '    f(String.format(locale, "https://x/p?n=%s", c.id), y.format(locale, "https://x/p?n=%s", c.id))\n'
                     * (230000 // 98),
                     # Round 2 (medium): `String.format(locale, ...)` nested 30 deep (main 0.28 s; keyed whole, 0.55 s).
                     ("    val u = " + 'String.format(locale, "https://x/p?n=%s", ' * 30 + "c.id" + ")" * 30 + "\n")
                     * (220000 // 1300)):
            with self.subTest(body=body[:30]):
                self.assertLess(least_time(lambda: gate.check_source("fun f(c: C) {\n" + body + "}\n"), 1.0), 1.0)

class D300Test(unittest.TestCase):
    """D-300: URL builders read (Uri, OkHttp, Ktor, `buildString`); L3, L4 and chained `.format(` as on main (known limits)."""

    lines = D247Test.lines
    found = staticmethod(D247Test.found)
    wrapped = staticmethod(D282Test.wrapped)
    values = D294Test.values


    def test_uri_and_ktor_builders(self):
        # Liaison M2: Uri's `query(`, `path(`, `fromParts(` and `withAppendedPath(`; Ktor's `parameter(`,
        # `appendPathSegments(` and `parameters.append(` (read in any file); each at the call's line.
        for form, value in (('Uri.Builder().query("n=" + c.name)', '"n=" + c.name'),
                            ('Uri.Builder().path("/children/" + c.name)', '"/children/" + c.name'),
                            ('url.newBuilder().query("n=${c.name}")', '"n=${c.name}"'),
                            ('Uri.fromParts("mailto", c.email, null)', "c.email"),
                            ('Uri.withAppendedPath(BASE_URI, c.name)', "c.name"),
                            ('parameter("n", c.name)', "c.name"),
                            ('URLBuilder(x).appendPathSegments(c.name)', "c.name"),
                            ('url {\n        parameters.append("n", c.name)\n    }', "c.name")):
            with self.subTest(form=form):
                self.assertEqual([(form.count("\n") + 2 - (1 if "parameters" in form else 0), value)], self.values(form))
        for form in ('parameter("n", c.id)', 'query(cursor, before)', 'sb.append(c.name)'):
            with self.subTest(form=form):
                self.assertEqual([], self.values(form))

    def test_each_builder_name(self):
        # Liaison L3 (tests only): each name `URL_BUILDER` reads, and Ktor's `encodedParameters.` and `parameters?.`.
        for name in ("appendQueryParameter", "appendPath", "appendEncodedPath", "encodedQuery", "encodedPath",
                     "encodedFragment", "fragment", "addQueryParameter", "addEncodedQueryParameter", "setQueryParameter",
                     "setEncodedQueryParameter", "addPathSegment", "addPathSegments", "addEncodedPathSegment",
                     "addEncodedPathSegments", "setPathSegment", "query", "path", "parameter", "appendPathSegments",
                     "appendEncodedPathSegments", "withAppendedPath", "fromParts"):
            with self.subTest(name=name):
                self.assertEqual([(2, "c.name")], self.values("b." + name + "(c.name)"))
        for form in ('url {\n        encodedParameters.append("n", c.name)\n    }',
                     'url {\n        parameters?.append("n", c.name)\n    }'):
            with self.subTest(form=form):
                self.assertEqual([(3, "c.name")], self.values(form))

    def test_builder_lines_and_arguments(self):
        # Liaison L2: a person value in an argument that is not the last one, and each finding at its call's line.
        self.assertEqual([(4, "c.name")], self.values(
            'val u = buildString {\n        append("https://x/p?n=")\n        append(c.name, 0, 3)\n    }'))
        self.assertEqual([(2, "c.email")], self.values('b.appendQueryParameter(\n        "name",\n        c.email)'))
        self.assertEqual([(3, "c.name"), (4, "c.email")], self.values(
            'val b = Uri.Builder()\n    b.appendQueryParameter("n", c.name)\n    b.appendPath(c.email, 1)'))

    def test_url_builders(self):
        for form, value in (('val u = buildString {\n        append("https://x/p?n=")\n        append(c.name)\n    }', "c.name"),
                            ('b.appendQueryParameter("name", c.name)', "c.name"),
                            ('b.appendQueryParameter(\n        "name",\n        c.email)', "c.email"),
                            ('b.addQueryParameter("q", "${c.name}")', '"${c.name}"'),
                            ('b.appendPath(c.teacher).build()', "c.teacher"),
                            ('val s = StringBuilder()\n    s.append("/p/").append(c.name)', "c.name"),
                            ('val u = buildString {\n        append(BASE)\n        append("/children/")\n        append(c.name)\n    }', "c.name"),
                            ('val u = buildString { append(BASE); append("?"); append(c.name) }', "c.name"),
                            ('val u = StringBuilder("https://x/p?n=").append(c.name)', "c.name"),
                            ('fun appendPath(x: String = b.appendQueryParameter("n", c.name).toString()) = x', "c.name"),
                            ('val u = buildString {\n        append(\"\"\"https://x/p?n=\"\"\")\n        appendLine(c.name)\n    }', "c.name"),
                            ('b.addQueryParameter(name = "q", value = c.email)', "c.email"),
                            ('b.appendQueryParameter("a", c.id).appendPath(\n        c.name)', "c.name")):
            with self.subTest(form=form):
                self.assertIn(value, [v for _, v in self.values(form)])
        # An id or a literal key is clean; `append(` with a person value in a file that appends no URL text is clean.
        for form in ('b.appendQueryParameter("name", c.id).appendPath("name")', 'val s = buildString { append(c.name) }',
                     'b.addQueryParameter(name = "q", value = c.id)',
                     'fun appendPath(name: String) = 1'):
            with self.subTest(form=form):
                self.assertEqual([], self.values(form))
        # Unclosed: a finding (fail closed).
        self.assertTrue(any(p.startswith("URL builder call") for _, _, p in
                            gate.check_source(self.wrapped('b.appendQueryParameter("q", c.id'))))

    def test_append_url_text_anywhere_on_its_line(self):
        # Round 8 (medium, on main too): URL text in any literal after `append(` on its line marks the file, not only
        # in its first argument; each `append(c.name)` then judged, at its line.
        for first in ('append(BASE + "?n=")', 'append("https:" + "//x/p?n=")', 'append(if (x) "?n=" else "&n=")',
                      'append(String.format("%s?n=", base))', 'appendLine(BASE_URL + "/children/")'):
            with self.subTest(first=first):
                self.assertIn((4, "c.name"), self.values("val u = buildString {\n        " + first + "\n        append(c.name)\n    }"))
        self.assertEqual([(2, "c.name")], self.values('val u = buildString { append(base + "?n=").append(c.name) }'))
        # Round 9 (medium): a first literal on the line after the `(` still counts, as before round 8.
        for first in ('append(\n            "https://x/children?name="\n        )', 'appendLine( // c\n "/children/")',
                      'val b = StringBuilder(\n            "https://x/children?name=")\n        b.append(c.name)\n        append(x)'):
            with self.subTest(first=first):
                n = first.count("\n") + 4
                self.assertIn((n, "c.name"), self.values("val u = buildString {\n        " + first + "\n        append(c.name)\n    }"))
        self.assertEqual([(3, "c.name")], self.values('val b = StringBuilder(base + "?n=")\n    b.append(c.name)'))
        # No URL text after an `append(` on its line (one before it on its line not counted): not judged (as before).
        self.assertEqual([], self.values('val s = "a/b"\n    val u = buildString { append(c.name); append(x + "n") }'))
        self.assertEqual([], self.values('val s = "a/b"; val u = buildString { append(c.name) }'))

    def test_timing(self):
        # L3 and L4 (read as on main) repeated, nested 30 deep in receivers and in arguments (main 0.20 to 0.35 s).
        nest = '    val u = listOf(\n        listOf(\n        "https://x/p?b=%s").first().format(c.id)\n    ).first().format(c.email)\n'
        three = '    val u = listOf(\n        "https://x/p?n=%s"\n    ).first().trim().a().format(c.name)\n'
        for body in (nest, three, "    val u = " + "listOf(\n" * 30 + '"https://x/p?b=%s"\n' + ").first().format(c.id)\n" * 30,
                     "    val u = " + "listOf(\n" * 30 + '"https://x/p?b=%s"\n' + ")!!.a()!!.format(c.id)\n" * 30,
                     "    val u = " + 'listOf(\n"https://x/p?a=%s"\n).first().trim().a().format(' * 30 + "c.name" + ")" * 30 + "\n",
                     # Enclosing receivers nested in a read one's arguments (main 0.47 s).
                     '    val u = ' + 'listOf(\nlistOf(\n"?b=%s").a().format(c.id)\n).a().format(' * 30 + 'c.id' + ')' * 30 + '\n',
                     '    val u = buildString {\n        append("https://x/p?n=")\n        append(c.id)\n    }\n'):
            with self.subTest(body=body[:40]):
                src = "fun f(c: C) {\n" + body * (220000 // len(body)) + "}\n"
                self.assertLess(least_time(lambda: gate.check_source(src), 1.0), 1.0)
        # Round 1 (high, medium): builder calls on many lines, nested, unclosed, and in chains, at 440 KB (quadratic
        # before: a line counted from the file's start per call, each nested level judged again; 3 to 4.5 s).
        url = '    append("https://x/p?n=")\n'
        for body in ('    append("' + "?" * 2000 + '")\n',  # round 2 (high): `?..=` backtracked over each `?`
url + "    append(c.id)\n" * 50, url + "    " + "append(" * 100 + "c.name" + ")" * 100 + "\n",
                     url + "    append(\n" * 50, '    b.appendQueryParameter("q", c.id)\n',
                     '    Uri.Builder().appendQueryParameter("a", c.id).appendQueryParameter("b", c.id).appendPath("x").build()\n',
                     # Round 8: every line has an `append(` and literals with no URL text, so each is searched whole.
                     '    append(c.id + "a" + "b" + "c" + "d" + "e" + "f" + "g" + "h")\n'):
            with self.subTest(body=body[:60]):
                src = "fun f(c: C) {\n" + body * (440000 // len(body)) + "}\n"
                self.assertLess(least_time(lambda: gate.check_source(src), 1.0), 1.0)


class D301Test(unittest.TestCase):
    """D-301: known limits (13), (14) and (15) of D-300 read in a pass of their own (`d301_problems`), only adding."""

    values = D294Test.values
    wrapped = staticmethod(D282Test.wrapped)

    def problems(self, form: str) -> list:
        return [(n, p) for n, _, p in gate.check_source(D282Test.wrapped(form))]

    def test_each_added_name(self):
        # Limit 13: OkHttp's and Uri's other setters, and Ktor's `URLBuilder(`; each at its call's line.
        for name in ("setEncodedPathSegment", "username", "encodedUsername", "password", "encodedPassword",
                     "opaquePart", "encodedOpaquePart", "authority", "encodedAuthority", "URLBuilder"):
            with self.subTest(name=name):
                self.assertEqual([(2, "c.name")], self.values("b." + name + "(c.name)"))
                self.assertEqual([(3, "c.email")], self.values("val x = 1\n    b." + name + "(\n        0, c.email)"))
                self.assertEqual([], self.values("b." + name + "(c.id)"))
        self.assertEqual([], self.values("fun password(x: String = c.name) = x"))  # a declaration, as on main
        # Tree: a bare call of the file's own function (AccountSecurity.kt's `password(`) is not read; `b.` is.
        own = "private fun password(r: String, body: String) = r\n    "
        self.assertEqual([], self.values(own + "password(c.name, body)"))
        self.assertEqual([(3, "c.name")], self.values(own + "b.password(c.name)"))
        self.assertEqual([(3, "c.name")], self.values(own + "b.username(c.name)"))

    def test_scope_blocks_and_bangs(self):
        # Limit 14: `append(` in a scope block on parameters (the file read, fail closed) and after `!!`.
        for form, line in (('url {\n        with(parameters) {\n            append("n", c.name)\n        }\n    }', 4),
                           ('url {\n        parameters.apply {\n            append("n", c.name)\n        }\n    }', 4),
                           ('url {\n        parameters.also { it.append("n", c.name) }\n    }', 3),
                           ('url {\n        parameters.run {\n            set("n", c.name)\n        }\n    }', 4),
                           ('url {\n        encodedParameters?.let { it.appendAll("n", listOf(c.name)) }\n    }', 3),
                           ('url {\n        with(url.parameters!!) { append("n", c.name) }\n    }', 3),
                           ('url.parameters!!.append("n", c.name)', 2),
                           ('url.parameters !!.\n        append("n", c.name)', 3)):
            with self.subTest(form=form):
                self.assertEqual([line], [n for n, v in self.values(form) if "c.name" in v])
        for form in ('url { with(parameters) { append("n", c.id) } }', 'sb.append(c.name)',
                     'with(other) { append("n", c.name) }', 'map.set("n", c.name)', 'b.appendAll(c.name)'):
            with self.subTest(form=form):
                self.assertEqual([], self.values(form))

    def test_ktor_setters(self):
        # Limit 15: Ktor's other setters and assignments, and a comment between `parameters.` and `append`.
        for form, value in (('url {\n        parameters["n"] = c.name\n    }', "c.name"),
                            ('url.parameters?.set("n", c.name)', "c.name"),
                            ('url.parameters.appendAll("n", listOf(c.name))', "listOf(c.name)"),
                            ('url {\n        encodedPath = "/p/" + c.name\n    }', '"/p/" + c.name'),
                            ('url {\n        fragment = c.email\n    }', "c.email"),
                            ('url {\n        encodedPathSegments = listOf(c.name)\n    }', "listOf(c.name)"),
                            ('url.encodedPath += c.name', "c.name"),
                            ('url.parameters. /* a comment that is longer than forty characters */ append("n", c.name)', "c.name"),
                            ('url.parameters.\n        // a comment that is longer than forty characters, on its line\n        append("n", c.name)', "c.name")):
            with self.subTest(form=form):
                self.assertEqual([value], [v for _, v in self.values(form)])
        self.assertEqual([(2, "listOf(c.name)"), (2, "listOf(c.name))")], self.values('URLBuilder(pathSegments = listOf(c.name))'))
        self.assertEqual([(3, "c.email"), (3, "c.name;")], self.values(  # each value up to the next assignment
            'url {\n        fragment = c.name; encodedPath = c.email\n    }'))
        for form in ('url { fragment = c.id }', 'fragment = MyFragment()', 'url.parameters["n"] = c.code',
                     'if (fragment == c.name) x()', 'url.parameters.set("n", c.id)'):
            with self.subTest(form=form):
                self.assertEqual([], self.values(form))

    def test_fail_closed(self):
        # An assignment with no value on its line, or an unclosed bracket in it; an unclosed new call.
        for form in ('url {\n        encodedPath =\n            c.name\n    }', 'url {\n        parameters["n"] = listOf(\n            c.name)\n    }',
                     'b.username(c.name'):
            with self.subTest(form=form):
                self.assertTrue(any(p.startswith("URL builder call the gate cannot read") for _, p in self.problems(form)))

    def test_round_1(self):
        # Medium: a comment or blanks before the dot (and `!!`); found nowhere before the fix.
        for form in ('url.parameters /* a comment that is longer than forty characters here */.append("n", c.name)',
                     'url.parameters\n        // a comment that is longer than forty characters, aaaaaaaaaa\n        .append("n", c.name)',
                     'url.parameters!! /* a comment that is longer than forty characters here */ .append("n", c.name)',
                     'url.parameters' + " " * 45 + '?.append("n", c.name)', 'url.encodedParameters !! . set("n", c.name)'):
            with self.subTest(form=form):
                self.assertEqual(["c.name"], [v for _, v in self.values(form)])
        self.assertEqual([], self.values('url.parametersX /* c */ .append("n", c.name)'))
        # Medium: a value going on over lines is a finding (fail closed); low-medium: an index with `=` or left open.
        for form in ('url {\n        encodedPath = "/p/" +\n            c.name\n    }', 'url {\n        fragment = c.id\n            ?: c.name\n    }',
                     'url {\n        encodedPath = base\n\n            .plus(c.name)\n    }', 'url {\n        parameters[\n            "n"] = c.name\n    }'):
            with self.subTest(form=form):
                self.assertEqual([3], [n for n, p in self.problems(form) if p.startswith("URL builder call the gate cannot read")])
        self.assertEqual([(2, "c.name")], self.values('url.parameters[key(a = 1)] = c.name'))
        self.assertEqual([], self.problems('url {\n        fragment = c.id\n        encodedPath = c.code\n    }'))

    def test_round_2(self):
        # High: the file's own `password(` declared, a bare call in a builder's scope is still read.
        self.assertEqual([(4, "c.name")], self.values(
            'class R { private fun password(): String = "" }\n    fun g(c: C) = HttpUrl.Builder().apply {\n'
            '        password(c.name)\n    }.build()'))
        self.assertEqual([(3, "c.name")], self.values('fun Other.username(x: String) = x\n    uri.buildUpon().apply { username(c.name) }'))
        # High: an index over 200 characters before `] = c.name`; medium: an `if` with no `else`, a raw string left open.
        for form in ('url {\n        parameters["' + "a" * 201 + '"] = c.name\n    }',
                     'url {\n        encodedPath = if (ok)\n            c.name\n        else ""\n    }',
                     'url {\n        encodedPath = """\n/p/${c.name}\n"""\n    }'):
            with self.subTest(form=form[:60]):
                self.assertIn(3, [n for n, p in self.problems(form) if p.startswith("URL builder call the gate cannot read")])
        self.assertEqual([], self.problems('url { encodedPath = if (ok) c.id else "" }'))

    def test_round_3(self):
        # Medium: the key judged; a receiver after blanks; the own-function skip off in a file with a scope call.
        self.assertEqual([(3, "c.name")], self.values('url {\n        parameters[c.name] = "1"\n    }'))
        self.assertEqual([], self.values('url {\n        parameters["n"] = "1"\n    }'))
        own = "private fun password(r: String) = r\n    "
        self.assertEqual([(3, "c.name")], self.values(own + "b. /* " + "x" * 60 + " */ password(c.name)"))
        self.assertEqual([(3, "c.name")], self.values(own + "with(b) { password(c.name) }"))
        self.assertEqual([], self.values(own + "val y = 1; password(c.name)"))

    def test_mutants(self):
        # Each name read in a file holding `parameters` too (`D301_BUILDER`, not only `D301_NAMES`).
        for name in ("setEncodedPathSegment", "username", "encodedUsername", "password", "encodedPassword",
                     "opaquePart", "encodedOpaquePart", "authority", "encodedAuthority", "URLBuilder"):
            with self.subTest(name=name):
                self.assertEqual([(3, "c.name")], self.values('url.parameters.append("n", c.id)\n    b.' + name + "(c.name)"))
        # The own-function skip is off with `Builder`, `buildUpon`, `.apply {` and `.run {` in the file.
        own = "private fun password(r: String) = r\n    "
        for form in ("fun HttpUrl.Builder.creds(c: C) { password(c.name) }", "edit(uri.buildUpon()) { password(c.name) }",
                     "b.apply { password(c.name) }", "b.run { password(c.name) }"):
            with self.subTest(form=form):
                self.assertEqual([(3, "c.name")], self.values(own + form))
        # Each assignment target and index form read as a value; unreadable ones fail closed.
        for form in ("url.encodedFragment = c.name", 'url.parameters!!["n"] = c.name', 'url.parameters?["n"] = c.name',
                     'url.encodedParameters["n"] = c.name', 'url.parameters["' + "a" * 150 + '"] = c.name'):
            with self.subTest(form=form[:40]):
                self.assertEqual([(2, "c.name")], self.values(form))
        cannot = "URL builder call the gate cannot read"
        for form in ('url.parameters["' + "a" * 201 + '"] += c.name', 'url.encodedParameters["' + "a" * 201 + '"] = c.name',
                     'url.parameters!!["' + "a" * 201 + '"] = c.name', 'url.encodedParameters[\n        "n"] = c.name',
                     'url.parameters!![\n        "n"] = c.name'):
            with self.subTest(form=form[:40]):
                self.assertIn(2, [n for n, p in self.problems(form) if p.startswith(cannot)])
        self.assertEqual([(3, "c.name;")], self.values('url {\n        fragment = c.name; encodedPath = x\n            .trim()\n    }'))
        # Not findings: a read key, a literal key or value, a comparison, other receivers, declarations.
        for form in ('url.parameters["n"] = c.id', 'url.parameters["name"] = c.id', 'if (parameters["a"] == c.name) x()',
                     'parameters;append("n", c.name)', 'myparameters.append("n", c.name)', 'b.username("name")',
                     "fun <T> password(x: T) = x\n    password(c.name)", "fun B.password(x: String) = x\n    password(c.name)",
                     "fun HttpUrl.Builder.username(x: String = c.name) = x"):
            with self.subTest(form=form):
                self.assertEqual([], self.problems(form))

    def test_only_adds(self):
        # Main's builder pass is unchanged: a main finding is not repeated, and a call main reads keeps its line.
        self.assertEqual([(2, "c.name")], self.values('url { parameters.append("n", c.name) }'))
        self.assertEqual([(2, "c.name")], self.values('b.appendQueryParameter("n", c.name)'))
        self.assertEqual([(2, "c.name"), (4, "c.email")], self.values(
            'b.username(c.name).appendQueryParameter(\n        "n", c.id)\n    b.appendQueryParameter("e", c.email)'))

    def test_timing(self):
        # Builder-dense and scope-block-dense inputs, and assignments, at 440 KB: linear.
        for body in ('    b.username(c.id).password(c.id).authority(c.id).setEncodedPathSegment(0, c.id)\n',
                     '    url { parameters.apply { append("n", c.id); set("m", c.id) } }\n',
                     '    with(parameters) {\n        append("n", c.id)\n    }\n',
                     '    url { parameters["n"] = c.id; fragment = c.id; encodedPath = c.id }\n',
                     '    parameters.' + " " * 200 + 'append("n", c.id)\n',
                     '    url { with(parameters) { ' + "set(" * 100 + "c.id" + ")" * 100 + ' } }\n',
                     '    ' + "fragment = " * 300 + "c.id\n",
                     '    b.username(\n' * 50,
                     # Round 2 (high): `parameters[` many times on a line before one `]` (99.5 s at 85ba3a6).
                     '    x = ' + "parameters[" * 2000 + '] = c.id\n', '    url { parameters[k] = c.id; ' + "parameters[i] = c.id; " * 200 + '}\n'):
            with self.subTest(body=body[:50]):
                src = "fun f(c: C) {\n" + body * (440000 // len(body)) + "}\n"
                self.assertLess(least_time(lambda: gate.check_source(src), 1.0), 1.0)

    def test_timing_round_5(self):
        # Liaison's re-verifier (high): blanks or a blanked comment after `parameters` backtracked quadratically
        # (5.8 s at 32 KB); (medium): `fun <` with no `>` scanned to the line's end each time. Each at 440 KB.
        comment = ("fun f(c: C, sb: StringBuilder) {\n    val p = call.parameters\n    /*\n"
                   + ("     * " + "x" * 70 + "\n") * 420 + "     */\n    sb.append(c.id)\n}\n")
        block = "    val x = url.parameters\n    /*\n" + ("     * " + "x" * 70 + "\n") * 40 + '     */.append("n", c.id)\n'
        sources = [("    val x = url.parameters" + " " * w + '.append("n", c.id)\n') for w in (400, 1000)]
        sources = ["fun f(c: C) {\n" + b * (440000 // len(b)) + "}\n" for b in sources + [block]]
        sources += [comment * (440000 // len(comment)),
                    "fun f(c: C) {\n    b.password(c.id)\n" + ("    " + "fun <" * 8000 + "\n") * 11 + "}\n"]
        for src in sources:
            with self.subTest(src=src[:60]):
                self.assertGreater(len(src), 400000)
                self.assertLess(least_time(lambda: gate.check_source(src), 1.0), 1.0)

    def test_timing_round_6(self):
        # Liaison (medium): a reported assignment copied its whole line each time (quadratic on one long line).
        nested = "    x = " + "f(fragment = " * 79000 + "1" + ")" * 79000 + "\n"
        flat = "    " + "u(b = 1, fragment = 1); " * 18000 + "\n"
        for body in (nested, flat):
            with self.subTest(body=body[:30]):
                src = "fun u(b: Int, fragment: Int) {}\nfun f(c: C) {\n" + body + "}\n"
                self.assertLess(least_time(lambda: gate.check_source(src), 1.0), 1.0)

    def test_round_5_still_reported(self):
        # The fixes keep the findings: a value after blanks or a comment, and a call in a file whose `fun <` is not read.
        self.assertTrue(self.problems("    url.parameters" + " " * 400 + '.append("n", c.name)'))
        self.assertTrue(self.problems("    url.parameters /* x */ ?.append(\"n\", c.name)"))
        self.assertTrue(self.problems("    b.password(c.name)\n    " + "fun <" * 300))
        self.assertTrue(self.problems("    password(c.name)\n}\nfun <" + "T" * 300 + "> password(x: T) {"))
        # A generic up to 200 characters is still read as the file's own declaration (the bound is not shorter).
        own = "private fun <T : " + "A" * 150 + "> password(r: T) = r\n    "
        self.assertEqual([], self.values(own + "password(c.name)"))
        # Blanks after `!!` or `?` still read (`parameters !! .append(`, `parameters ? [`).
        self.assertTrue(self.problems('    url.parameters !! .append("n", c.name)'))
        self.assertTrue(self.problems('    with(parameters !! ) {\n        append("n", c.name)\n    }'))
        self.assertEqual([(2, "c.name")], self.values('    url.parameters !! ["n"] = c.name'))  # read, not cut
        self.assertTrue(self.problems('    url.parameters !! [\n        "n"] = c.name'))
        self.assertTrue(self.problems('    url.parameters !! [k("' + "k" * 210 + '")] = c.name'))
