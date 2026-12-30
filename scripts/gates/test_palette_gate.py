"""Tests for the palette gate's literal check (D-202): Kotlin and Swift comments are skipped, code and text are not."""
import unittest

import palette_gate as gate
from timing import least_time  # D-320: the shared timing helper, its tries spaced


def found(text: str, suffix: str = ".kt") -> list[int]:
    """The line numbers with a colour literal in [text]."""
    return sorted({int(p.split(":")[1]) for p in gate.literal_problems("A.kt", suffix, text)})


class PaletteGateTest(unittest.TestCase):
    def test_a_colour_in_a_comment_is_skipped(self):
        src = (
            "// see PR #165 and #FFF\n"
            "/* #2563EB was the old blue */\n"
            "/**\n"
            " * KDoc naming #B45309 and Color(0xFF00FF00)\n"
            " */\n"
            "val x = 1 // Color.Red in a trailing comment\n"
        )
        self.assertEqual([], found(src))

    def test_a_colour_in_a_string_is_caught(self):
        self.assertEqual([1], found('val c = "#2563EB"\n'))

    def test_a_colour_in_a_raw_string_is_caught(self):
        self.assertEqual([2], found('val s = """\n  #2563EB\n"""\n'))

    def test_a_colour_after_a_nested_comment_is_caught(self):
        src = "/* outer /* inner */ still a comment #FFF */ val c = Color(0xFF2563EB)\n"
        self.assertEqual([1], found(src))

    def test_a_colour_after_a_slash_slash_in_a_string_is_caught(self):
        # The old reading cut the line at the first `//`, so a literal after a web address in a string was missed.
        self.assertEqual([1], found('val u = "https://example.org"; val c = Color.Red\n'))

    def test_a_comment_marker_inside_a_string_does_not_hide_the_string(self):
        self.assertEqual([1], found('val s = "/* not a comment #2563EB */"\n'))

    def test_code_literals_are_still_caught(self):
        src = "val a = Color(0xFF2563EB)\nval b = Color(1, 2, 3)\nval c = android.graphics.Color.RED\n"
        self.assertEqual([1, 2, 3], found(src))

    def test_float_named_and_hsv_colours_are_caught(self):
        # D-204: components as Floats, by name, or as hue, and android.graphics.Color by its short name.
        src = (
            "val a = Color(0.5f, 0.2f, 0.1f)\n"
            "val b = Color(.5f, .2f, 1f)\n"
            "val c = Color(red = 1f, green = 0f, blue = 0f)\n"
            "val d = Color(alpha = 0.5f, red = 1f, green = 0f, blue = 0f)\n"
            "val e = Color(value = 0xFF00FF00UL)\n"
            "val f = Color.hsv(10f, 0.5f, 0.5f)\n"
            "val g = Color.hsl(1f, 1f, 1f)\n"
            "canvas.drawColor(Color.WHITE)\n"
            "val h = Color.rgb(1, 2, 3)\n"
            'val i = Color.parseColor("red")\n'
            "val j = Color(0XFF0000FF)\n"
            "val k = Color(1.0e0f, 0f, 0f)\n"
            "val l = Color.Companion.Red\n"
            "val m = Color.hsv (10f, 1f, 1f)\n"
            "val n = Color(4278190335L)\n"
            "val o = Color(value = 4278190335UL)\n"
            "val p = Color(colorSpace = cs, red = 1f, green = 0f, blue = 0f)\n"
            "val q = androidx.compose.ui.graphics.Color.Red\n"
        )
        self.assertEqual(list(range(1, 19)), found(src))

    def test_colours_that_name_no_colour_pass(self):
        # Not a colour of their own: a colour passed on, no colour, and the theme's tokens.
        src = (
            "val a = Color(argb)\nval b = Color.Unspecified\nval c = Color.Transparent\nval d = StarColors.surface\n"
            "val e = c.copy(alpha = 0.5f)\nval f = TextColor.WHITE\nval g = MyColor.rgb(1, 2, 3)\n"
            "val h = BrandColor(0.5f, 0f, 0f)\nval i = Color(alpha = a, red = r, green = g, blue = b)\n"
            "val j = Color.hsv(h, s, v)\nval k = Color.argb(a, r, g, b)\nval l = Color(alpha = 0.5f, red = r, green = g, blue = b)\n"
        )
        self.assertEqual([], found(src))

    def test_the_forms_d204_recorded_are_caught(self):
        # D-211: each form D-204 listed as not caught; the line reported is where the call starts.
        cases = {
            "val c = Color(\n    1f,\n    0f,\n    0f,\n)\n": [1],
            "val c = Color(\n    alpha = a,\n    red = 1f, green = g, blue = b,\n)\n": [1],
            "val c = Color.valueOf(1f, 0f, 0f)\n": [1],
            "val c = Color(red = f(x), green = 1f, blue = b)\n": [1],
            "val c = Color(red = (1f), green = g, blue = b)\n": [1],
            "val c = Color(colorSpace = cs, alpha = a, " + "x = y, " * 40 + "red = 1f, green = g, blue = b)\n": [1],
            "val c = Color(1_000)\nval d = Color(0b1111)\n": [1, 2],
            "import android.graphics.Color as AColor\nval c = AColor.RED\nval d = AColor(1f, 0f, 0f)\n": [2, 3],
            "import androidx.compose.ui.graphics.Color as C\nval c = C.Red\nval d = C(\n 0xFF00FF00\n)\n": [2, 3],
            'val c = "red".toColorInt()\n': [1],
            "val c = 0xFF00FF00.toInt()\n": [1],
            'val c = Color(red = f(")"), green = 1f, blue = b)\n': [1],  # a bracket in a string never ends the call
            # From the cold review (D-211):
            "val c = Color.valueOf(0x7F00FF00)\nval d = Color.valueOf(\n 0x7F00FF00\n)\n": [1, 2],
            "val c = androidx.compose.ui.graphics.Color(\n1f, 0f, 0f)\n": [1],
            'val c = Color(\n g("${f(")")}"), red = 1f, green = 0f, blue = 0f)\n': [1],
            'val c = Color(\n g("""a")b"""), red = 1f, green = 0f, blue = 0f)\n': [1],
            "val c = Color(+1f, 0f, 0f)\nval d = Color(\n-(1f), 0f, 0f)\n": [1, 2],
            "val c = 0xFF_00_FF_00.toInt()\n": [1],
            # From the re-verifier (D-211):
            "val c = Color(color = 0xFFFF0000)\nval d = Color(\n color = 0xFFFF0000\n)\n": [1, 2],
            "val c = Color(\n 0x80FF0000.toInt())\n": [1],
            'val c = """red""".toColorInt()\nval d = f("a") + "red".toColorInt()\n': [1, 2],
        }
        for src, lines in cases.items():
            with self.subTest(src=src):
                self.assertEqual(lines, found(src))

    def test_calls_that_name_no_colour_still_pass(self):
        src = (
            "val a = Color(\n    argb,\n)\n"
            "val b = Color(\n    alpha = 0.5f,\n    red = r, green = g, blue = b,\n)\n"
            "val c = Color.valueOf(packed)\n"
            "val d = name.toColorInt()\n"
            "val e = 0xFFFF.toInt()\n"
            "val f = BrandColor(1f, 0f, 0f)\n"
            "import android.graphics.Color as AColor\nval g = AColor.valueOf(packed)\nval h = AColor(argb)\n"
            'val i = Color(\n    "(1f, 0f, 0f)".length,\n)\n'
            'val j = "$hex".toColorInt()\nval k = "#${hex}".toColorInt()\n'
            'val l = """$x""".toColorInt()\nval m = "#${a}${"ff"}".toColorInt()\nval n = theme.Color(\n 1)\n'
        )
        self.assertEqual([], found(src))

    def test_a_long_number_is_read_in_linear_time(self):
        def run():
            for _ in range(20):
                found("val x = Color(" + "1" * 1990 + "x)\n")
        self.assertLess(least_time(run, 2.0), 2.0, "one way to read each number: no backtracking (D-211 review)")

    def test_line_numbers_hold_after_a_block_comment(self):
        self.assertEqual([4], found("/*\n two\n three */\nval c = Color.Blue\n"))

    def test_swift_keeps_the_line_rule(self):
        # A line comment is cut; a block comment is still read as code (Swift has no Swift-aware reading yet).
        self.assertEqual([2, 3], found("// Color.red in a comment\n/* UIColor(red: 1) */\nlet c = Color.red\n", ".swift"))

    def test_a_swift_raw_string_cannot_hide_the_code_after_it(self):
        # Line 4 was missed by the line rule alone (cut at the `//` in the string); the Swift reading catches it (D-213).
        src = 'let a = #"He said "hi"#\nlet g = "/*"\nlet c = Color.red\nlet u = "https://x.org"; let d = Color.red\n'
        self.assertEqual([3, 4], found(src, ".swift"))

    def test_the_swift_reading_catches_what_the_line_rule_cut(self):
        cases = {
            'let u = "a // b"; let c = Color.red\n': [1],
            'let r = #"a"b // c"#; let c = Color.red\n': [1],
            'let r = ##"a"#b // c"##; let c = Color.red\n': [1],
            'let s = "\\(f("a // b")) x"; let c = Color.red\n': [1],
            'let re = #/a//b/#; let c = Color.red\n': [1],
            'let m = """\nx "a // b" Color.red\n"""\n': [2],  # text in a multi-line string: a // there is text
            'let r = #"a\\#"# b // c"#; let c = Color.red\n': [1],  # an escaped quote in a raw string
            'let c = Color(red: 1, green: 0, blue: 0) // Color.red\n': [1],
        }
        for src, lines in cases.items():
            with self.subTest(src=src):
                self.assertEqual(lines, found(src, ".swift"))

    def test_the_swift_reading_is_linear_in_runs_of_hashes(self):
        def run():
            gate.swift_comments_blanked("#" * 40000 + "\n")
            gate.swift_comments_blanked("#" * 150000 + '"' + "x" * 150000 + "\n")  # a raw string with many #: built once
            gate.swift_comments_blanked("#" * 150000 + "/" + "x" * 150000 + "\n")  # and a regex literal
        self.assertLess(least_time(run, 1.0), 1.0, "a run of # is taken whole (D-213 re-verifier)")

    def test_swift_comments_are_blanked_by_the_reading(self):
        src = "let a = 1 // Color.red\n/* x /* Color.red */ y */\nlet b = 2\n"
        blanked = gate.swift_comments_blanked(src)
        self.assertNotIn("Color", blanked)
        self.assertEqual(src.count("\n"), blanked.count("\n"))

    def test_the_swift_reading_never_takes_a_finding_away(self):
        # D-213: a line is flagged when the line rule or the Swift reading finds a colour, so nothing the line rule
        # finds is lost; over generated sources, every line-rule finding stays.
        import random
        rnd = random.Random(213)
        parts = ['"a"', '#"', '"#', '"""', "\n", "//", "/*", "*/", "\\(", ")", "#/", "/#", "Color.red", "#2563EB",
                 "UIColor(red: 1)", "let x = 1", '"\\""']
        real = gate.swift_comments_blanked
        for _ in range(2000):
            src = " ".join(rnd.choice(parts) for _ in range(rnd.randint(1, 8)))
            with self.subTest(src=src):
                gate.swift_comments_blanked = lambda text: "\n".join(line.split("//")[0] for line in text.splitlines())
                try:
                    before = found(src, ".swift")
                finally:
                    gate.swift_comments_blanked = real
                self.assertTrue(set(before) <= set(found(src, ".swift")))

    def test_a_backtick_name_with_a_quote_does_not_open_a_string(self):
        src = 'fun `a"b`() {}\nval u = "http://x"; val c = Color.Red\n'
        self.assertEqual([2], found(src))

    def test_a_comment_marker_in_a_kotlin_string_does_not_hide_a_hex(self):
        self.assertEqual([1], found('val s = "<!--"; val c = "#2563EB"\n'))

    def test_nothing_is_skipped_when_the_reading_cannot_keep_the_lines(self):
        # A form feed inside a comment splits lines for splitlines() but not for the reading: the line count differs,
        # so the whole text is read as it is and the code below is still caught.
        src = "/* a \x0c b */\n// #2563EB\nval c = Color.Red\n"
        self.assertEqual([3, 4], found(src), "read as it is: the commented hex counts too")

    def test_xml_keeps_its_own_rule(self):
        self.assertEqual([1], found('<color name="x">#2563EB</color>\n', ".xml"))
        self.assertEqual([], found("<!-- #2563EB -->\n", ".xml"))


if __name__ == "__main__":
    unittest.main()
