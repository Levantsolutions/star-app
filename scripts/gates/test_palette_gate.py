"""Tests for the palette gate's literal check (D-202): Kotlin and Swift comments are skipped, code and text are not."""
import unittest

import palette_gate as gate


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

    def test_line_numbers_hold_after_a_block_comment(self):
        self.assertEqual([4], found("/*\n two\n three */\nval c = Color.Blue\n"))

    def test_swift_comments_are_skipped_and_code_caught(self):
        src = "// Color.red in a comment\n/* UIColor(red: 1) */\nlet c = Color.red\n"
        self.assertEqual([3], found(src, ".swift"))

    def test_xml_keeps_its_own_rule(self):
        self.assertEqual([1], found('<color name="x">#2563EB</color>\n', ".xml"))
        self.assertEqual([], found("<!-- #2563EB -->\n", ".xml"))


if __name__ == "__main__":
    unittest.main()
