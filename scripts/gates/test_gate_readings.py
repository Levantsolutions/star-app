"""D-243: the repository gates' reading gaps, closed. For each, a planted violation the gate missed before now fails,
and a negative control (what must still pass) passes."""
import base64
import hashlib
import pathlib
import inspect
import tempfile
import unittest

import common
import manifest_gate
import name_gate
import no_ai_gate
import osv_gate
import palette_gate
import privacy_gate
import strings_gate


def catalogue(xml: str) -> dict:
    with tempfile.TemporaryDirectory() as d:
        path = pathlib.Path(d) / "strings.xml"
        path.write_text(f"<resources>{xml}</resources>", encoding="utf-8")
        return strings_gate.catalogue(path)


class DecodedTest(unittest.TestCase):
    def test_escapes_references_invisible_characters_and_fullwidth_letters_are_read(self):
        self.assertEqual("abcdefgh", common.decoded("a\\u0062c&#100;&#x65;f\u200bg\uff48"))
        self.assertEqual("plain text, Arabic العائلة", common.decoded("plain text, Arabic العائلة"))
        self.assertEqual("\\uZZZZ", common.decoded("\\uZZZZ"))


class StringsGateReadingTest(unittest.TestCase):
    def test_text_after_an_inline_element_and_android_escapes_are_read(self):
        found = catalogue('<string name="a">Total <b>bold</b> ٣ items</string><string name="b">\\u0663 days</string>')
        self.assertEqual("Total bold ٣ items", found["string:a"])
        self.assertEqual("٣ days", found["string:b"])
        en = {"string:a": "Total 3 items", "string:b": "3 days"}
        self.assertEqual(2, len([p for p in strings_gate.arabic_problems(en, found) if "Eastern" in p]))
        tagged = catalogue('<string name="c">Hello <xliff:g xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">%1$s</xliff:g></string>')
        self.assertEqual(["%1$s"], strings_gate.placeholders(tagged["string:c"]))

    def test_the_informal_french_t_apostrophe_is_found(self):
        fr = catalogue("<string name=\"a\">Si t\\'as un souci</string><string name=\"b\">Aujourd\\'hui et l\\'école</string>")
        self.assertTrue(strings_gate.INFORMAL["French"].search(fr["string:a"]))
        self.assertFalse(strings_gate.INFORMAL["French"].search(fr["string:b"]))

    def test_hard_coded_text_is_read_by_the_reader(self):
        for src in ('Text("Visit https://example.org")', 'Text(\n    "Hello"\n)', 'Text("""Hello""")',
                    'Button(title =\n "Save")', 'Text("a /* b")'):
            with self.subTest(src=src):
                self.assertEqual([1], strings_gate.hard_coded_lines(src))
        # Neither reading flags these (main's line rule, kept beside the reader, still flags text in a block comment).
        for src in ("Text(stringResource(R.string.x))", '// Text("Hello")', 'val s = "Text(\\"Hi\\")"',
                    'Text("")', "Text(\"\"\"\"\"\")"):
            with self.subTest(src=src):
                self.assertEqual([], strings_gate.hard_coded_lines(src))

    def test_a_forbidden_word_in_escapes_in_what_ships_is_found(self):
        escaped = "".join(f"\\u{ord(c):04x}" for c in "الأسرة")
        self.assertIn("الأسرة", common.decoded(f'val s = "{escaped}"'))


class PaletteGateReadingTest(unittest.TestCase):
    def test_a_colour_on_a_line_with_an_xml_comment_is_found(self):
        self.assertTrue(palette_gate.literal_problems("a.xml", ".xml", '<color name="x">#FF0000</color> <!-- note -->\n'))
        self.assertEqual([], palette_gate.literal_problems("a.xml", ".xml", "<!-- was\n #FF0000\n -->\n<color name=\"x\">@color/a</color>\n"))


class ManifestGateReadingTest(unittest.TestCase):
    def test_secure_window_must_be_a_call_in_code(self):
        def shell(body):
            return "fun SignedShell(a: Int) {\n" + body + "\n    }\n"
        self.assertEqual([], manifest_gate.signed_shell_problems(shell("        SecureWindow()")))
        for body in ("        // SecureWindow()", "        /* SecureWindow() */", '        val s = "SecureWindow()"',
                     "        NotSecureWindow()"):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(shell(body)))


class NameGateReadingTest(unittest.TestCase):
    def setUp(self):
        self.saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"abcdefgh").hexdigest()  # a stand-in word of the same length

    def tearDown(self):
        name_gate.WORD_SHA256 = self.saved

    def test_the_word_hidden_by_escapes_references_or_invisible_characters_is_found(self):
        for text in ("abcdefgh", "a\\u0062cdefgh", "abc&#100;efgh", "abcd\u200befgh", "ABCD\u00adEFGH", "\uff41bcdefgh"):
            with self.subTest(text=text):
                self.assertTrue(name_gate.contains_word(text))
        self.assertFalse(name_gate.contains_word("abcdefgX, abcd efgh"))

    def test_a_text_file_that_is_not_utf8_fails(self):
        with tempfile.TemporaryDirectory(dir=common.ROOT) as d:
            text = pathlib.Path(d) / "x.kt"
            text.write_bytes("val a = 1".encode("utf-16"))
            image = pathlib.Path(d) / "x.png"
            image.write_bytes(b"\x89PNG\xff")
            self.assertTrue(name_gate.encoding_problems(text, common.read_text(text)))
            self.assertEqual([], name_gate.encoding_problems(image, common.read_text(image)))


class NoAiGateReadingTest(unittest.TestCase):
    def test_an_endpoint_in_escapes_is_found(self):
        host = base64.b64decode(no_ai_gate.SOURCE_PATTERNS_B64[1]).decode()
        escaped = "".join(f"\\u{ord(c):04x}" for c in host)
        self.assertTrue(no_ai_gate.file_problems("shared/src/commonMain/X.kt", "X.kt", f'val u = "https://{escaped}"'))
        self.assertEqual([], no_ai_gate.file_problems("shared/src/commonMain/X.kt", "X.kt", 'val u = "https://example.org"'))


class PrivacyGateReadingTest(unittest.TestCase):
    def test_libraries_in_every_form_are_read(self):
        toml = ("a = { module = 'g.one:a' }\nb = { name = \"b\", group = \"g.two\", version = \"1\" }\n"
                "c = { group = 'g.three', name = 'c' }\nd = { module = \"g.four:d\" }\n")
        self.assertEqual(["g.one:a", "g.four:d", "g.three:c", "g.two:b"], privacy_gate.catalogue_modules(toml))
        kts = 'implementation(group = "g.five", name = "e", version = "1")\nimplementation("g.six:f:1")'
        self.assertEqual(["g.six:f", "g.five:e"], privacy_gate.script_modules(kts))

    def test_a_library_file_in_the_repo_fails(self):
        self.assertTrue(privacy_gate.library_file_problems(["androidApp/libs/tracker.aar", "libs/x.jar"]))
        self.assertEqual([], privacy_gate.library_file_problems(["gradle/wrapper/gradle-wrapper.jar", "a.kt"]))

    def test_a_card_number_with_other_spaces_is_found(self):
        for sep in ("\u00a0", "\u2009", "\u202f", "\u2011"):
            with self.subTest(sep=hex(ord(sep))):
                self.assertTrue(privacy_gate.card_numbers(sep.join(["4242"] * 4)))
        self.assertEqual([], privacy_gate.card_numbers("4242\u00a04242\u00a04242\u00a04241"))  # fails Luhn


class OsvGateReadingTest(unittest.TestCase):
    def test_a_scanner_error_is_never_read_as_no_vulnerabilities(self):
        with tempfile.TemporaryDirectory() as d:
            tool = pathlib.Path(d) / "osv-scanner"
            tool.write_text('#!/bin/sh\necho \'{"results": []}\'\nexit 127\n')
            tool.chmod(0o755)
            found, why = osv_gate.scan(str(tool), [pathlib.Path(d) / "gradle.lockfile"])
            self.assertEqual(-1, found)
            self.assertIn("127", why)
            tool.write_text('#!/bin/sh\necho \'{"results": []}\'\nexit 0\n')
            self.assertEqual((0, ""), osv_gate.scan(str(tool), [pathlib.Path(d) / "gradle.lockfile"]))

    def test_no_shipped_dependency_fails(self):
        saved = osv_gate.SHIPPED
        with tempfile.TemporaryDirectory(dir=common.ROOT) as d:
            lock = pathlib.Path(d) / "gradle.lockfile"
            lock.write_text("\ufeffa:b:1=releaseRuntimeClasspath\nc:d:1=debugRuntimeClasspath\nempty=\n", encoding="utf-8")
            osv_gate.SHIPPED = {str(lock.relative_to(common.ROOT)): {"releaseRuntimeClasspath"}}
            try:
                self.assertEqual(["a:b:1"], osv_gate.shipped_entries())  # a BOM never hides the first entry
                osv_gate.SHIPPED = {str(lock.relative_to(common.ROOT)): {"renamedClasspath"}}
                self.assertEqual([], osv_gate.shipped_entries())
            finally:
                osv_gate.SHIPPED = saved


class WiringTest(unittest.TestCase):
    def test_each_gate_runs_its_fix(self):
        # The helpers above are what each gate's main() calls; a fix left uncalled would pass the tests above.
        for gate, calls in ((name_gate, ["encoding_problems(path, text)"]), (no_ai_gate, ["file_problems("]),
                            (privacy_gate, ["catalogue_modules(toml)", "script_modules(", "library_file_problems(",
                                            "card_numbers(decoded(text))"]),
                            (strings_gate, ["hard_coded_lines(text)", "word in shown"]),
                            (osv_gate, ["if n == 0:"])):
            source = inspect.getsource(gate.main)
            for call in calls:
                with self.subTest(gate=gate.__name__, call=call):
                    self.assertIn(call, source)
        self.assertIn("xml_comments_blanked(text)", inspect.getsource(palette_gate.literal_problems))
        self.assertIn("strings_blanked(code_only(source))", inspect.getsource(manifest_gate.signed_shell_problems))


if __name__ == "__main__":
    unittest.main()
