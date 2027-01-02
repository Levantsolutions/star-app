"""D-243: the repository gates' reading gaps, closed. For each, a planted violation the gate missed before now fails,
and a negative control (what must still pass) passes."""
import base64
import contextlib
import hashlib
import pathlib
import re
import sys
import inspect
import io
import json
import os
import tempfile
import tomllib
import unittest
import unittest.mock
import xml.etree.ElementTree as ET

import child_safety_gate
import common
import manifest_gate
import name_gate
import no_ai_gate
import osv_gate
import palette_gate
import privacy_gate
from timing import least_time  # D-320: every timing through one helper, its tries spaced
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
        self.assertEqual("a", common.decoded("\\uuuu0061"))  # Java allows any number of u
        self.assertEqual("ab", common.decoded("&#000000000000097;&#x00000000000062;"))  # leading zeros, as XML reads them
        self.assertEqual("ab", common.decoded("a\u180b\u17b4b"))
        self.assertEqual("ab", common.decoded("a\u034fb\ufe0f\u3164\u2800"))  # invisible, outside category Cf
        long_ref = "&#" + "9" * 5000 + ";"
        self.assertEqual(long_ref, common.decoded(long_ref))  # no crash on a reference too long to be a character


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
        # A colour inside a comment over lines is flagged, as main flags it (main's reading is kept beside, review A1).
        self.assertEqual(["a.xml:2: colour literal; use a token"],
                         palette_gate.literal_problems("a.xml", ".xml", "<!-- was\n #FF0000\n -->\n<color name=\"x\">@color/a</color>\n"))


    def test_no_colour_main_flags_passes_after_a_comment_opener_that_is_not_one(self):
        # Review A1: a `<!--` in CDATA, a processing instruction or a DOCTYPE entity, or one never closed, once blanked
        # the rest of the file; main's line reading is kept beside the comment-blanked one.
        for text in ('<a><![CDATA[ <!-- ]]></a>\n<color name="x">#FF0000</color>\n', '<?note <!-- ?>\n<color name="x">#FF0000</color>\n',
                     '<!DOCTYPE r [ <!ENTITY e "<!--"> ]>\n<color name="x">#FF0000</color>\n', '<!-- note\n<color name="x">#FF0000</color>\n'):
            with self.subTest(text=text):
                self.assertEqual(["res/values/x.xml:2: colour literal; use a token"], palette_gate.literal_problems("res/values/x.xml", ".xml", text))
        # and the gap this PR closed: a colour after a closed comment on the same line
        self.assertEqual(["res/values/x.xml:1: colour literal; use a token"],
                         palette_gate.literal_problems("res/values/x.xml", ".xml", '<!-- c --> <color name="x">#FF0000</color>\n'))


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

    def test_a_library_file_is_binary_not_a_text_file_that_is_not_utf8(self):
        # Review A11: the kinds the privacy gate forbids get one finding there, not a second "not UTF-8" one here.
        for suffix in (".klib", ".dex", ".apk", ".aab", ".dylib"):
            with self.subTest(suffix=suffix):
                self.assertIn(suffix, name_gate.BINARY_SUFFIXES)

    def test_the_word_as_the_build_and_the_screen_show_it_is_found(self):
        # Review A8: a reference before an escape (a), aapt2's backslash rule and inline markup in resources (b),
        # unassigned invisible code points (c), an escaped surrogate pair (d), Swift's \\u{...} (e).
        self.assertTrue(name_gate.contains_word("abc&#92;u0064efgh"))
        self.assertTrue(name_gate.contains_word(common.shown_resources('<resources><string name="x">abc\\defgh</string></resources>')))
        self.assertTrue(name_gate.contains_word(common.shown_resources('<resources><string name="x">abcd<b>efgh</b></string></resources>')))
        for ch in ("\u2065", "\ufff0", "\ufff8", "\U000e0000", "\U000e0fff", "\U0001bca0", "\U0001d17a", "\u061c", "\u00ad",
                   "\u115f", "\u1160", "\uffa0", "\u17b5", "\u180f"):
            with self.subTest(ch=hex(ord(ch))):
                self.assertTrue(name_gate.contains_word("abcd" + ch + "efgh"))
        self.assertTrue(name_gate.contains_word("a\\uD835\\uDC1Bcdefgh"))  # MATHEMATICAL BOLD SMALL B, escaped as a pair
        self.assertTrue(name_gate.contains_word("abc\\u{64}efgh"))
        self.assertEqual("\\UFFFFFFFF", common.decoded("\\UFFFFFFFF"))  # no crash

    def test_the_word_hidden_by_escapes_references_or_invisible_characters_is_found(self):
        for text in ("abcdefgh", "a\\u0062cdefgh", "abc&#100;efgh", "abcd\u200befgh", "ABCD\u00adEFGH", "\uff41bcdefgh"):
            with self.subTest(text=text):
                self.assertTrue(name_gate.contains_word(text))
        self.assertFalse(name_gate.contains_word("abcdefgX, abcd efgh"))

    def test_the_word_split_by_xml_markup_is_found_in_an_xml_file(self):
        for text in ("<string>abc<b></b>defgh</string>", "<string>abcd<!-- x -->efgh</string>", '<string>abc"d"efgh</string>',
                     "<string><![CDATA[abcd]]>efgh</string>"):
            with self.subTest(text=text):
                self.assertFalse(name_gate.contains_word(text))
                self.assertTrue(name_gate.contains_word(name_gate.shown_by_markup(text)))
        self.assertEqual('say "hi"', name_gate.shown_by_markup('<string>say \\"hi\\"</string>'))  # an escaped quote is shown
        self.assertTrue(name_gate.contains_word(name_gate.shown_by_markup("<string>abcd<!-- a > b <c> -->efgh</string>")))
        self.assertEqual("ab", name_gate.shown_by_markup("a<!-- x" + "<!-- y" * 3) + "b")  # an unclosed comment runs to the end
        self.assertIn(".svg", name_gate.MARKUP_SUFFIXES)

    def test_a_text_file_that_is_not_utf8_fails(self):
        with tempfile.TemporaryDirectory() as d:
            self.addCleanup(setattr, common, "ROOT", common.ROOT)  # a tree outside the repository (review A10)
            common.ROOT = pathlib.Path(d)
            text = pathlib.Path(d) / "x.kt"
            text.write_bytes("val a = 1".encode("utf-16"))
            image = pathlib.Path(d) / "x.png"
            image.write_bytes(b"\x89PNG\xff")
            self.assertTrue(name_gate.encoding_problems(text, common.read_text(text)))
            self.assertEqual([], name_gate.encoding_problems(image, common.read_text(image)))
            bare = pathlib.Path(d) / "y.kt"  # UTF-16 without a BOM: valid UTF-8 byte for byte, a NUL between letters
            bare.write_bytes("val a = 1".encode("utf-16-le"))
            self.assertTrue(name_gate.encoding_problems(bare, common.read_text(bare)))
            fine = pathlib.Path(d) / "z.kt"
            fine.write_text("val a = 1 // العائلة", encoding="utf-8")
            self.assertEqual([], name_gate.encoding_problems(fine, common.read_text(fine)))


class NoAiGateReadingTest(unittest.TestCase):
    def test_a_key_in_escapes_is_found(self):
        key = "sk-" + "A1b2" * 6
        escaped = "".join(f"\\u{ord(c):04x}" for c in key)
        self.assertTrue(no_ai_gate.file_problems("shared/src/commonMain/X.kt", "X.kt", f'val k = "{escaped}"'))

    def test_an_endpoint_in_escapes_is_found(self):
        host = base64.b64decode(no_ai_gate.SOURCE_PATTERNS_B64[1]).decode()
        escaped = "".join(f"\\u{ord(c):04x}" for c in host)
        self.assertTrue(no_ai_gate.file_problems("shared/src/commonMain/X.kt", "X.kt", f'val u = "https://{escaped}"'))
        self.assertEqual([], no_ai_gate.file_problems("shared/src/commonMain/X.kt", "X.kt", 'val u = "https://example.org"'))


class PrivacyGateReadingTest(unittest.TestCase):
    def test_libraries_in_every_form_are_read(self):
        toml = ("a = { module = 'g.one:a' }\nb = { name = \"b\", group = \"g.two\", version = \"1\" }\n"
                "c = { group = 'g.three', name = 'c' }\nd = { module = \"g.four:d\" }\n")
        self.assertEqual(["g.one:a", "g.four:d", "g.three:c", "g.two:b"], privacy_gate.catalogue_modules("[libraries]\n" + toml))
        # As TOML reads it: keys apart or in any order, the short form, a multi-line string, a quoted key.
        toml = ("[libraries]\ne = { name = \"e\", version = \"1\", group = \"g.e\" }\nf = \"g.f:f:1.0\"\n"
                "g = { \"module\" = \"\"\"g.g:g\"\"\" }\nh = { group = \"g.h\", version.ref = \"v\", name = \"h\" }\n")
        self.assertEqual(["g.e:e", "g.f:f", "g.g:g", "g.h:h"], sorted(privacy_gate.catalogue_modules(toml)))
        self.assertTrue(any("unreadable" in m for m in privacy_gate.catalogue_modules("[libraries]\nx = { version = \"1\" }\n")))
        kts = 'implementation(group = "g.five", name = "e", version = "1")\nimplementation("g.six:f:1")\nimplementation(name = "n", group = "g.seven")'
        self.assertEqual(["g.six:f", "g.five:e", "g.seven:n"], privacy_gate.script_modules(kts))
        groovy = "implementation 'com.mixpanel.android:mixpanel-android:7.0'\nlibrary(\"m\", \"g.eight\", \"m\")"
        self.assertEqual(["com.mixpanel.android:mixpanel-android", "g.eight:m"], privacy_gate.script_modules(groovy))
        forms = ("implementation group: 'g.nine', name: 'n', version: '1'\nimplementation name: 'o', group: 'g.ten'\n"
                 "library('x', 'g.eleven', 'p')\nimplementation(\"g.twelve\", \"q\", \"1\")")
        two = 'implementation("io.un", "thing")\nimplementation("io.v", "w", version = "1")\nimplementation("un", "x", "1")\nimplementation("io.y", "z", v)'
        self.assertEqual({"io.un:thing", "io.v:w", "un:x", "io.y:z"}, set(privacy_gate.script_modules(two)))
        self.assertEqual({"g.nine:n", "g.ten:o", "g.eleven:p", "g.twelve:q"}, set(privacy_gate.script_modules(forms)))
        apart = ("implementation group: 'io.a', version: '1', name: 'thing'\nimplementation(group = \"io.b\", version = \"1\", name = \"n\")\n"
                 "library 'mp', 'io.c', 'c'\ncoreLibraryDesugaring(\"io.d\", \"d\", \"1\")")
        self.assertTrue({"io.a:thing", "io.b:n", "io.c:c", "io.d:d"} <= set(privacy_gate.script_modules(apart)))
        self.assertTrue(any("unreadable catalogue" in m for m in privacy_gate.catalogue_modules('libraries = ["a", "b"]\n')))
        tables = "[libraries.mp]\nmodule = \"io.unapproved:thing\"\n"
        self.assertEqual(["io.unapproved:thing"], privacy_gate.catalogue_modules(tables))
        self.assertTrue(any("unreadable" in m for m in privacy_gate.catalogue_modules("[libraries]\nx = [\"g:a\"]\n")))
        self.assertTrue(privacy_gate.BUILD_SCRIPT.search("build.gradle") and privacy_gate.BUILD_SCRIPT.search("settings.gradle.kts"))

    def test_a_groovy_build_script_is_scanned_for_trackers_and_push(self):
        # Re-verifier, round 2: DENY and NOT_YET read single-quoted Groovy, and every build script is scanned.
        import contextlib
        import io
        import sys
        with tempfile.TemporaryDirectory() as d:
            self.addCleanup(setattr, common, "ROOT", common.ROOT)  # a tree outside the repository (review A10)
            common.ROOT = pathlib.Path(d)
            extra = pathlib.Path(d) / "extra.toml"  # a second catalogue's [plugins] (round 3)
            extra.write_text('[plugins]\ngms = { id = "com.google.gms.google-services" }\n')
            script = pathlib.Path(d) / "build.gradle"
            script.write_text("plugins { id 'com.google.gms.google-services' }\n"
                              "dependencies { implementation group: 'com.mixpanel.android', name: 'mixpanel-android', version: '7.0' }\n")
            saved, saved_argv = privacy_gate.tracked_files, sys.argv
            privacy_gate.tracked_files, sys.argv = (lambda: [script, extra]), ["gate"]
            out = io.StringIO()
            try:
                with contextlib.redirect_stdout(out), self.assertRaises(SystemExit):
                    privacy_gate.main()
            finally:
                privacy_gate.tracked_files, sys.argv = saved, saved_argv
            text = out.getvalue()
            self.assertIn("library not approved: com.mixpanel.android:mixpanel-android", text)
            self.assertIn("tracking or analytics reference: mixpanel", text)
            self.assertIn("waits for the owner's approval (D-061; only firebase-messaging is approved, D-102): com.google.gms", text)
            self.assertIn("extra.toml: push, Firebase or Google project reference", text)

    def test_a_library_file_in_the_repo_fails(self):
        for path in ("androidApp/libs/tracker.aar", "libs/x.jar", "src/main/jniLibs/arm64-v8a/libtrack.so", "x.klib", "Y.AAR",
                     "classes.dex", "x.apk", "x.aab", "x.dylib"):
            with self.subTest(path=path):
                self.assertTrue(privacy_gate.library_file_problems([path]))
        self.assertEqual([], privacy_gate.library_file_problems(["gradle/wrapper/gradle-wrapper.jar", "a.kt"]))

    def test_card_numbers_are_read_in_linear_time(self):
        # Round 5: a long run of digit groups once took seconds; round 9: each run against every IBAN. Growth, not a
        # clock limit (review A10: a busy machine once used 74% of a fixed 2 s): four times the input, at most eight
        # times the time (linear is about four, quadratic sixteen).
        import time

        # D-274 (item 5): it once failed under load and passed alone. The sizes are now timed in turn (small, large,
        # small, ...), so a busy spell slows both alike, on this process's CPU clock, which other processes' load does
        # not advance; the best of three for each size, the inputs and the ratio unchanged.
        def took(k: int) -> float:
            start = time.process_time()
            privacy_gate.card_numbers(" ".join(["4242"] * (2500 * k)))
            privacy_gate.card_numbers(" ".join(["7"] * (6000 * k)))
            privacy_gate.card_numbers("DE44 5001 0517 5407 3249 31 " * (2500 * k))
            return time.process_time() - start
        took(1)  # warm
        pairs = [(took(1), took(4)) for _ in range(3)]
        small, large = min(p[0] for p in pairs), min(p[1] for p in pairs)
        self.assertLess(large / small, 8.0, (small, large))

    def test_an_iban_is_read_for_its_country_s_length_and_no_further(self):
        # Round 10: the registry's examples of four countries, each read for exactly its length (22, 20, 15, 22).
        for text in ("GB82 WEST 1234 5698 7654 32", "EE38 2200 2210 2014 5685", "NO93 8601 1117 947", "DE89 3704 0044 0532 0130 00"):
            with self.subTest(text=text):
                self.assertEqual([(0, len(text))], privacy_gate.iban_spans(text))
        # No IBAN: a digit before the code, two separators together, a letter in the check digits (its check passing),
        # a letter outside ASCII in it (no crash).
        for text in ("1DE89 3704 0044 0532 0130 00", "DE89 3704  0044 0532 0130 00", "DE0T 3704 0044 0" "532 0130 01",
                     "DE89 3704 0044 0532 0130 0\u00e9", "DE89 3704 0044 0532 0130 0\u00c9 0"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.iban_spans(text))

    def test_a_card_number_with_other_spaces_is_found(self):
        for sep in ("\u00a0", "\u2009", "\u202f", "\u2011", "\u2014", "\u2212"):
            with self.subTest(sep=hex(ord(sep))):
                self.assertTrue(privacy_gate.card_numbers(sep.join(["4242"] * 4)))
        for sep in ("\t", "  ", " - ", "/"):  # not `_`, which joins the numbers of ids (round 4)
            with self.subTest(sep=repr(sep)):
                self.assertTrue(privacy_gate.card_numbers(sep.join(["4242"] * 4)))
        self.assertEqual([], privacy_gate.card_numbers("2026-12-24 and 2026/12/25"))
        # Digits after a card never hide it (re-verifier, round 2): every span of the digit groups is read.
        for text in ("4242 4242 " "4242 4242 / 12", "4242 4242 " "4242 4242 - 12", "4242-4242-" "4242-4242  12",
                     "4242 4242 " "4242 4242\t12", "card 42424242" "42424242_1", "7 4242 424" "2 4242 4242",
                     "pay 1234 4242 42" "42 4242 4242", "3782 822" "463 10005 / 12", "3782 8224" "63 10005 12",
                     "AB1234 4242 42" "42 4242 4242", "VISA4789 7541" "92 13638 12",  # letters touching a run that is no IBAN
                     "NV9 7343373" "441979236", "Ql7908/8969/" "2913/0721",  # nor one whose check passes by chance
                     "ZZ11 4242 424" "2 4242 4242", "DE79 4242 424" "2 4242 4242",  # a code not in the registry; a failed check
                     "card is 4242 4242 4" "242 4242 94", "card it 4111 1111 1" "111 1111 51", "card no 5555 5555 5" "555 4444 33",
                     "GR 8921-5176-" "1540-9148-5x", "de44 5001 0517 " "5407 3249 31",  # an English word, a wrong length, lower case: no IBAN
                     "DE96 42 4242 42" "42 4242 4242", "de95 42 4242 42" "42 4242 4242", "XDE95 42 4242 42" "42 4242 4242",  # a failed check;
                     "DE95 42 4242 42" "42 4242 4242x",  # lower case; no IBAN start; no IBAN end (as DE95 42 4242 4242 4242 4242 is)
                     "DE95 42 4242 4242 4242 4242 and 2914 1777 6" "317 0666 12", "2914 1777 6" "317 0666 12 and DE95 42 4242 4242 4242 4242",
                     "3056 9309" "02 5904 12", "2486 8465 " "2606 04 12",  # a 4-6-4 card, a 14-digit card's short last group
                     "Ref 7\u00a04242424" "2 42424242", "42424242" "42 424242\u00a01", "id 3\u201337828" "2 246310005"):  # main's reading
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.card_numbers(text))
        # Runs of small numbers are not cards (round 3's false positives): scores, pairs of dates.
        # The last two pass the Luhn check if read across their numbers: a window of any shape, or a whole run read across
        # `/`, would flag them.
        for text in ("12 15 9 18 11 14 16 13 10 17 12 15", "01/02/2026 03/04/2026", "3 1 4 1 5 9 2 6 5 3 5 8 9 7 9",
                     "506 754 981 254 337 750 255 988", "28/05/2026 14/09/2026", "2022 2023 2024 2025 2026",
                     "1234_5678_9012_3456_7890", "4242_4242_4242_4242",
                     "6911 7710 3724 5303 8423 8230",  # a card-shaped window only in the middle of a run is not read
                     "96 8555 3637 9363 9976 41",  # nor one with digits on both sides
                     "3303 9011 0756 9894 8271 0928",  # nor one with more than four digits beside it
                     "2022 2018 2016 2001 2019 61",  # nor a list of years, a short number after it
                     "IBAN DE44 5001 0517 5407 3249 31", "DE 44 5001 0517 5407 3249 31", "DE44-5001-0517-5407-3249-31",  # nor an IBAN
                     "IBAN DE44 5001 0517 5407 3249 31 to pay", "DE44 5001 0517 5407 3249 31 DE44 5001 0517 5407 3249 31",  # nor one before a word
                     "DE44\u00a05001 0517 " "5407 3249 31.", "(DE44500105175407324931)",
                     "IT60 X054 2811 1010 0000 0123 456", "IT30 X273 6592 7709 6268 0746 467", "DE95 42 4242 4242 4242 4242", "DE44\u00a05001\u00a00517\u00a05407\u00a03249\u00a031",
                     "9312 - 88323 - 89857 - 2558"):  # nor groups not shaped as a card is written
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.card_numbers(text))
        self.assertEqual([], privacy_gate.card_numbers("4242\u00a04242\u00a04242\u00a04241"))  # fails Luhn


class PrivacyGateReviewTest(unittest.TestCase):
    """The liaison's review of #209 (A3 to A7): each case fails without its fix."""

    def run_privacy(self, files: dict) -> tuple:
        """privacy_gate.main over [files] alone (path: text), in a tree outside the repository: exit code, output."""
        return run_main(privacy_gate, files)

    def test_a_toml_file_toml_cannot_read_is_a_finding(self):
        # A4: a traceback before; now a finding that names the file. A byte-order mark is reported, not stripped.
        for name, text in (("gradle/extra.toml", "[libraries]\nx = {{ app_name }}\n"), ("gradle/bad.toml", "[libraries\n"),
                           ("gradle/bom.toml", "\ufeff[libraries]\nx = \"a:b:1\"\n"), ("gradle/dup.toml", "a = 1\na = 2\n")):
            with self.subTest(name=name):
                code, out = self.run_privacy({name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: not valid TOML", out)

    def test_a_tracker_standing_alone_in_a_build_file_fails(self):
        # A5: a dotted plugin id or group, a second catalogue's [plugins], a Kotlin map: no quote right before it.
        for name, text in (("gradle/plugins.toml", '[plugins]\ns = { id = "io.sentry.android.gradle", version = "4" }\n'),
                           ("androidApp/build.gradle.kts", 'plugins { id("io.sentry.android.gradle") version "4.0.0" }\n'),
                           ("settings.gradle.kts", 'plugins { id("io.sentry.android.gradle") version "4.0.0" apply false }\n'),
                           ("androidApp/build.gradle.kts", 'dependencies { implementation(mapOf("group" to "com.mixpanel.android", "name" to "x")) }\n')):
            with self.subTest(text=text):
                code, out = self.run_privacy({name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: tracking or analytics", out)
        # In sources: a tracker's package on an import line fails; the app's own word or class does not.
        self.assertTrue(any(privacy_gate.deny_hit(d, "import io.sentry.sentry", False) for d in privacy_gate.DENY))
        self.assertFalse(any(privacy_gate.deny_hit(d, "import com.starucation.app.ui.components.segment\nval segment = 1", False)
                             for d in privacy_gate.DENY))

    def test_a_tracker_only_in_a_lockfile_fails(self):
        # A6: a library of a library; DENY only, as the approved firebase-messaging brings Firebase and Play services.
        code, out = self.run_privacy({"androidApp/gradle.lockfile": "io.sentry:sentry-android-core:7.0.0=releaseRuntimeClasspath\n"})
        self.assertEqual(1, code, out)
        self.assertIn("androidApp/gradle.lockfile: tracking or analytics library: sentry", out)
        code, out = self.run_privacy({"androidApp/gradle.lockfile": "com.google.firebase:firebase-messaging:24.0.0=releaseRuntimeClasspath\n"
                                                                    "com.google.android.gms:play-services-basement:18.0.0=releaseRuntimeClasspath\n"})
        self.assertEqual((None, "Privacy gate: passed\n"), (code, out))

    def test_an_escaped_coordinate_in_a_build_script_fails(self):
        # A8f: one Kotlin \\u escape in a coordinate once passed the approved list and the tracker scan.
        code, out = self.run_privacy({"androidApp/build.gradle.kts":
                                      'dependencies { implementation("com.mix\\u0070anel.android:mixpanel-android:7.0") }\n'})
        self.assertEqual(1, code, out)
        self.assertIn("library not approved: com.mixpanel.android:mixpanel-android", out)
        self.assertIn("tracking or analytics", out)

    def test_swift_escapes_and_an_escaped_ai_library_are_read(self):
        # A8e and T-11: Swift's \\u{...} under iosApp/, and a Kotlin \\u escape in an AI library's coordinate.
        import no_ai_gate
        self.assertTrue(no_ai_gate.file_problems("iosApp/App/A.swift", "A.swift", 'let u = "https://api.\\u{6f}penai.com/v1"'))
        self.assertTrue(no_ai_gate.file_problems("androidApp/build.gradle.kts", "build.gradle.kts", 'implementation("com.\\u006fpenai:openai-java:1")'))

    def test_the_retired_arabic_word_in_resource_markup_or_escapes_fails(self):
        # A8b: the word split by inline markup, or by aapt2's backslash rule, in a shipped resource.
        import strings_gate
        word = next(w for w in strings_gate.FORBIDDEN_AR if w != "ستاريكيشن")
        for value in (word[:2] + "<b>" + word[2:] + "</b>", word[:2] + "\\" + word[2:]):
            with self.subTest(value=value):
                self.assertIn(word, common.shown_resources(f'<resources><string name="x">{value}</string></resources>'))

    def test_a_card_at_a_sentence_end_is_found(self):
        # A7: a full stop is a boundary only with a digit on its other side.
        for name, text in (("shared/demo/note.json", '{"note": "Pay with 42424242' '42424242."}'),
                           ("androidApp/src/main/res/values/strings.xml", "<resources><string name=\"x\">Card 4242 4242 " "4242 4242.</string></resources>"),
                           ("shared/src/commonMain/kotlin/A.kt", 'val note = "Paid by 4242-4242-' '4242-4242."\n')):
            with self.subTest(name=name):
                code, out = self.run_privacy({name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: looks like a card number", out)
        self.assertEqual([], privacy_gate.card_numbers("version 1.4242424242424242 and 4242424242424242.5"))

    def test_a_decoded_card_held_in_the_written_ones_digits_is_one_place(self):
        # D-247 (MA4): as written, `\u00a0` before a card lends its last 0 to the digit run (14 digits); decoded, the
        # escape is a no-break space and the run is the 13 after it, held in the written one's: one card, reported once
        # (the match's `d in w` side). Correction (liaison's replay): the line-level mutant (`w in d` only) is
        # equivalent while the 8-digit shared run (`same_place`'s SAME_PLACE_RUN) is on, since the two share 13 digits;
        # this test kills it only with the shared run also off, where the decoded card is then a second finding.
        text = 'val note = "\\u00a0421111' '2421200"\n'
        self.assertEqual(1, len(privacy_gate.card_numbers(text)))
        code, out = self.run_privacy({"shared/src/commonMain/kotlin/A.kt": text})
        self.assertEqual(1, code, out)
        self.assertEqual(1, out.count("looks like a card number"), out)

    def test_r11_6_one_card_whose_digits_decoding_changes_is_one_finding(self):
        # D-247 (R11-6): fullwidth and math bold digits are `\\d` as written and ASCII once decoded (NFKC); a
        # reference inside a run lets the two readings take overlapping windows that neither holds. One card, once.
        card = "42424242" "42424176"
        for text in (card[:5] + "\uff12" + card[6:], card[:5] + "\U0001d7d0" + card[6:], "61 973477" "084004038&#52;465",
                     "0440&#56;8" "41762462" "43452 9819", "5001&#57;89060219" "997 93262"):  # the last share 11 digits
            with self.subTest(text=text):
                code, out = self.run_privacy({"shared/demo/a.json": text})
                self.assertEqual(1, code, out)
                self.assertEqual(1, out.count("looks like a card number"), out)
        # Two cards are still two, and the same card in two places is still two.
        for text in (card + " and " + "41111111" "11111111", card + " and " + card):
            with self.subTest(text=text):
                self.assertEqual(2, self.run_privacy({"shared/demo/a.json": text})[1].count("looks like a card number"))
        self.assertEqual("42242", privacy_gate.card_digits("4\uff12\U0001d7d04-2"))

    def test_r11_10_the_helper_reads_the_trees_own_files_never_the_repositorys(self):
        # D-247 (R11-10, TS6): run_main points privacy_gate's own files at the tree. An approved file of the tree's with
        # an entry that has no decision fails; the repository's own file has none such, so this fails if it is read.
        code, out = self.run_privacy({"config/approved-dependencies.txt": "com.example:lib  no record\n"})
        self.assertEqual(1, code, out)
        self.assertIn("approved dependency without a decision record: com.example:lib", out)
        # A library the repository approves is not approved by the tree's own (empty) file.
        code, out = self.run_privacy({"gradle/libs.versions.toml": '[libraries]\nc = "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.0"\n'})
        self.assertEqual(1, code, out)
        self.assertIn("kotlinx-coroutines-core", out)
        # And they are the repository's again after the run.
        self.assertEqual(common.ROOT / "config/approved-dependencies.txt", privacy_gate.APPROVED)
        self.assertEqual(common.ROOT / "gradle/libs.versions.toml", privacy_gate.TOML)
        self.assertEqual(common.ROOT / "config/allowed-permissions.txt", privacy_gate.PERMISSIONS)


def run_main(module, files: dict, argv=("gate",)) -> tuple:
    """[module].main over [files] alone (path: text or bytes) in a tree outside the repository: exit code, output."""
    import contextlib, io, sys
    with tempfile.TemporaryDirectory() as d:
        root = pathlib.Path(d)
        for name, data in files.items():
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            (root / name).write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))
        saved = module.tracked_files, sys.argv, common.ROOT
        module.tracked_files, sys.argv, common.ROOT = (lambda: [root / f for f in files]), list(argv), root
        own = None
        if module is privacy_gate:  # its own files bound at import: the tree's, or minimal ones, never the repository's (L10)
            own = privacy_gate.TOML, privacy_gate.APPROVED, privacy_gate.PERMISSIONS
            picked = []
            for name, minimal in (("gradle/libs.versions.toml", "[libraries]\n"), ("config/approved-dependencies.txt", ""),
                                  ("config/allowed-permissions.txt", "")):
                if name not in files:
                    (root / name).parent.mkdir(parents=True, exist_ok=True)
                    (root / name).write_text(minimal, encoding="utf-8")
                picked.append(root / name)
            privacy_gate.TOML, privacy_gate.APPROVED, privacy_gate.PERMISSIONS = picked
        out, code = io.StringIO(), None
        try:
            with contextlib.redirect_stdout(out):
                try:
                    module.main()
                except SystemExit as e:
                    code = e.code
        finally:
            module.tracked_files, sys.argv, common.ROOT = saved
            if own:
                privacy_gate.TOML, privacy_gate.APPROVED, privacy_gate.PERMISSIONS = own
        return code, out.getvalue()


class ReviewTestsThatCouldNotFailTest(unittest.TestCase):
    """The liaison's review of #209, A12 (T-02 to T-11, F5): behaviour no test pinned; each fails on its mutant."""

    def test_t02_every_separator_and_shape_is_read(self):
        for sep in "\u0020\t\u00a0\u2007\u2009\u202f\u2010\u2011\u2012\u2013\u2014\u2015\u2212/-":
            with self.subTest(sep=hex(ord(sep))):
                self.assertTrue(privacy_gate.card_numbers(sep.join(["4242"] * 4)))
        for text in ("4242 2019 0" "000 0005 12", "4242 4242 4" "242 4242 6 12", "4242\u201342" "4242424242", "424242\u202f" "4242424242"):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.card_numbers(text))

    def test_t02_the_decoded_card_reading_is_used(self):
        for name, text in (("androidApp/src/main/res/values/strings.xml",
                            "<resources><string name=\"x\">&#52;242 424" "2 4242 4242</string></resources>"),
                           ("shared/src/commonMain/kotlin/A.kt", 'val c = "\\u0034242 42' '42 4242 4242"\n')):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: looks like a card number", out)

    def test_t03_t04_libraries_and_the_build_scripts_own_push_line(self):
        for name, text, message in (
                ("androidApp/build.gradle.kts", 'dependencies { freeImplementation("g.x", "a", "1") }\n', "library not approved: g.x:a"),
                ("androidApp/build.gradle", "dependencies {\n  implementation group: 'g.y',\n    name: 'b', version: '1'\n}\n", "library not approved: g.y:b"),
                ("gradle/extra.toml", '[libraries]\nz = "g.z:c:1"\n', "library not approved: g.z:c"),
                ("androidApp/libs/x.aar", b"PK\x03\x04", "library file in the repo"),
                ("androidApp/build.gradle", "plugins { id 'com.google.gms.google-services' }\n", "androidApp/build.gradle: push, Firebase")):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {name: text})
                self.assertEqual(1, code, out)
                self.assertIn(message, out)

    def test_t05_t06_the_name_gate_main_reads_markup_and_encoding(self):
        import hashlib
        saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"abcdefgh").hexdigest()
        self.addCleanup(setattr, name_gate, "WORD_SHA256", saved)
        for name, text in (("a/x.xml", "<r><s>abcd<b></b>efgh</s></r>\n"), ("a/x.html", "<p>abcd<!-- c -->efgh</p>\n")):
            with self.subTest(name=name):
                code, out = run_main(name_gate, {name: text}, ("gate", "--branch", "main"))
                self.assertEqual(1, code, out)
                self.assertIn(name, out)
        code, out = run_main(name_gate, {"a/x.kt": "val a = 1".encode("utf-16-le")}, ("gate", "--branch", "main"))
        self.assertEqual(1, code, out)
        self.assertIn("a/x.kt", out)

    def test_t07_decoded_reads_every_form(self):
        self.assertEqual("aaاا", common.decoded("\\U00000061&#X61;&#1575;&#x627;"))
        for lo, hi in ((0x200b, 0x200f), (0x202a, 0x202e), (0x2060, 0x206f), (0xfe00, 0xfe0f), (0xfff0, 0xfff8),
                       (0x1bca0, 0x1bca3), (0x1d173, 0x1d17a), (0xe0000, 0xe0fff)):
            for cp in (lo, hi):
                with self.subTest(cp=hex(cp)):
                    self.assertEqual("ab", common.decoded("a" + chr(cp) + "b"))
        self.assertEqual("\\UFFFFFFFF", common.decoded("\\UFFFFFFFF"))

    def test_t08_catalogue_reads_plurals_arrays_and_newlines(self):
        import strings_gate
        with tempfile.TemporaryDirectory() as d:
            path = pathlib.Path(d) / "strings.xml"
            path.write_text('<resources><plurals name="p"><item quantity="one">a <b>bold</b> end</item></plurals>'
                            '<string-array name="s"><item>x <b>y</b> z</item></string-array>'
                            '<string name="n">a\\nb</string></resources>', encoding="utf-8")
            texts = " | ".join(str(v) for v in strings_gate.catalogue(path).values())
        self.assertIn("end", texts)
        self.assertIn("z", texts)
        self.assertIn("a\nb", texts)

    def test_t09_hard_coded_text_on_the_next_line_and_with_a_template(self):
        import strings_gate
        for src in ('Icon(i, contentDescription =\n    "Close")\n', 'TextField(v, {}, label = {\n    Text("Name") })\n',
                    'Text(\n    text = "Hello")\n', 'TextField(v, {}, placeholder = {\n    Text("Type") })\n', 'Text("${a} Hello")\n'):
            with self.subTest(src=src):
                self.assertTrue(strings_gate.hard_coded_lines(src), src)

    def test_t10_the_escaped_arabic_word_in_shipped_code_fails_and_in_a_test_does_not(self):
        import strings_gate
        word = next(w for w in strings_gate.FORBIDDEN_AR if w != "ستاريكيشن")
        escaped = "".join(f"\\u{ord(c):04x}" for c in word)
        code, out = run_main(strings_gate, {"androidApp/src/main/java/A.kt": f'val s = "{escaped}"\n'})
        self.assertEqual(1, code, out)
        self.assertIn(f"contains {word}", out)
        code, out = run_main(strings_gate, {"androidApp/src/test/java/A.kt": f'val s = "{escaped}"\n'})
        self.assertNotIn(f"contains {word}", out)

    def test_f5_an_unregistered_iban_country_gets_the_windows(self):
        # `IBAN_LENGTHS.get(...) or 22` survived: ZZ is no IBAN country, so the card after it is read.
        self.assertTrue(privacy_gate.card_numbers("ZZ11 4242 424" "2 4242 4242"))
        self.assertTrue(privacy_gate.card_numbers("QQ39 42 4242 42" "42 4242 4242"))  # its check passes at length 22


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
            # No shipped dependency fails the gate itself, before any scan (the configuration names changed).
            saved_shipped, saved_scanner = osv_gate.SHIPPED, osv_gate.scanner
            lock = pathlib.Path(d) / "x.lockfile"
            lock.write_text("a:b:1=debugRuntimeClasspath\nempty=\n", encoding="utf-8")
            osv_gate.SHIPPED, osv_gate.scanner = {str(lock): {"releaseRuntimeClasspath"}}, lambda: str(tool)
            try:
                with self.assertRaises(SystemExit) as stop:
                    osv_gate.main()
                self.assertEqual(1, stop.exception.code)
                saved_argv = osv_gate.sys.argv
                osv_gate.sys.argv = ["osv_gate.py", "--write-shipped", str(pathlib.Path(d) / "out.lockfile")]
                try:
                    with self.assertRaises(SystemExit) as stop:  # CI's step writes nothing and fails too
                        osv_gate.main()
                    self.assertEqual(1, stop.exception.code)
                finally:
                    osv_gate.sys.argv = saved_argv
            finally:
                osv_gate.SHIPPED, osv_gate.scanner = saved_shipped, saved_scanner

    def test_the_report_is_read_whatever_the_exit(self):
        # Review A9: a listed vulnerability fails at any exit; exit 1 with none listed is untrusted; 2, 128 and a
        # signal with nothing listed are a scan that did not run.
        vuln = '{"results": [{"packages": [{"vulnerabilities": [{"id": "X"}]}]}]}'
        with tempfile.TemporaryDirectory() as d:
            tool = pathlib.Path(d) / "osv-scanner"
            lock = [pathlib.Path(d) / "gradle.lockfile"]
            for body, expected in ((f"echo '{vuln}'\nexit 2\n", 1), (f"echo '{vuln}'\nexit 128\n", 1),
                                   ("echo '{\"results\": []}'\nexit 1\n", -2), ("echo '{\"results\": []}'\nexit 2\n", -1),
                                   ("echo '{\"results\": []}'\nexit 128\n", -1), ("kill -9 $$\n", -1),
                                   # a later result and a later package are read too (R11-8)
                                   ("echo '{\"results\": [{\"packages\": []}, {\"packages\": [{\"vulnerabilities\": [{\"id\": \"X\"}]}]}]}'\nexit 0\n", 1),
                                   ("echo '{\"results\": [{\"packages\": [{}, {\"vulnerabilities\": [{\"id\": \"X\"}]}]}]}'\nexit 0\n", 1)):
                with self.subTest(body=body):
                    tool.write_text("#!/bin/sh\n" + body)
                    tool.chmod(0o755)
                    self.assertEqual(expected, osv_gate.scan(str(tool), lock)[0])

    def test_a_report_that_cannot_be_read_is_a_scan_that_did_not_run(self):
        # Re-verify H1: at exit 0, an unreadable report or one of another shape is no "none found"; a vulnerability
        # that can be read still fails beside a part that cannot.
        with tempfile.TemporaryDirectory() as d:
            tool = pathlib.Path(d) / "osv-scanner"
            lock = [pathlib.Path(d) / "gradle.lockfile"]
            cut = '{"results": [{"packages": [{"vulnerabilities": [{"id": "X"}]}'
            for out in ("", "a text line", cut, "[]", "null", '{"results": null}', '{"results": [{"packages": null}]}',
                        '{"results": [null]}', '{"results": [{"packages": [{"vulnerabilities": null}]}]}', "[" * 5000,
                        '{"results": [{"packages": [null]}]}', '{"results": [{"packages": ["x"]}]}',
                        '{"results": [{"packages": [{"vulnerabilities": {}}]}]}',
                        '{"results": [{"packages": [{"vulnerabilities": ""}]}]}', '{"results": [{}]}',
                        '{}', '{"other": 1}'):  # no results at all (R11-3)
                with self.subTest(out=out[:40]):
                    tool.write_text("#!/bin/sh\ncat <<'EOF'\n" + out + "\nEOF\nexit 0\n")
                    tool.chmod(0o755)
                    self.assertEqual(-1, osv_gate.scan(str(tool), lock)[0])
            # At exit 1 (vulnerabilities found) a report that cannot be read is one that cannot be trusted (D-247, F8).
            tool.write_text("#!/bin/sh\necho 'garbage'\nexit 1\n")
            self.assertEqual(-2, osv_gate.scan(str(tool), lock)[0])
            mixed = '{"results": [{"packages": [{"vulnerabilities": [{"id": "X"}]}]}, {"packages": null}]}'
            tool.write_text(f"#!/bin/sh\necho '{mixed}'\nexit 0\n")
            self.assertEqual(1, osv_gate.scan(str(tool), lock)[0])
        # Nesting too deep for the JSON reader is a RecursionError, read as a report that cannot be read (TS7).
        self.assertEqual((0, False), osv_gate.report_count("[" * 100000))
        # A number too long for int() is a ValueError, not a JSONDecodeError (Python 3.11 and later): also a report that
        # cannot be read (D-247, F9), never a crash.
        self.assertEqual((0, False), osv_gate.report_count('{"results": [' + "1" * 5000 + "]}"))

    def test_strict_main_fails_an_unreadable_report_and_an_untrusted_exit_1(self):
        saved_shipped, saved_scanner, saved_env = osv_gate.SHIPPED, osv_gate.scanner, osv_gate.os.environ.get("OSV_STRICT")
        with tempfile.TemporaryDirectory() as d:
            tool = pathlib.Path(d) / "osv-scanner"
            lock = pathlib.Path(d) / "x.lockfile"
            lock.write_text("a:b:1=releaseRuntimeClasspath\nempty=\n", encoding="utf-8")
            osv_gate.SHIPPED, osv_gate.scanner = {str(lock): {"releaseRuntimeClasspath"}}, lambda: str(tool)
            osv_gate.os.environ["OSV_STRICT"] = "1"
            try:
                for body, said in (("echo 'garbage'\nexit 0\n", "its report could not be read"),
                                   ("echo '{\"results\": []}'\nexit 1\n", "cannot be trusted")):
                    with self.subTest(body=body):
                        tool.write_text("#!/bin/sh\n" + body)
                        tool.chmod(0o755)
                        out = io.StringIO()
                        with self.assertRaises(SystemExit) as stop, contextlib.redirect_stdout(out):
                            osv_gate.main()
                        self.assertEqual(1, stop.exception.code)
                        self.assertIn(said, out.getvalue())
                # Not strict: an untrusted exit 1 still fails (TS8); a report too deep to read is a skip (TS7).
                osv_gate.os.environ.pop("OSV_STRICT", None)
                for body, code, said in (("echo '{\"results\": []}'\nexit 1\n", 1, "cannot be trusted"),
                                         ("python3 -c 'print(\"[\" * 100000)'\nexit 0\n", None, "SKIPPED")):
                    with self.subTest(body=body, strict=False):
                        tool.write_text("#!/bin/sh\n" + body)
                        out = io.StringIO()
                        with contextlib.redirect_stdout(out):
                            try:
                                osv_gate.main()
                                got = None
                            except SystemExit as e:
                                got = e.code
                        self.assertEqual(code, got, out.getvalue())
                        self.assertIn(said, out.getvalue())
                osv_gate.os.environ["OSV_STRICT"] = "1"
                tool.write_text("#!/bin/sh\npython3 -c 'print(\"[\" * 100000)'\nexit 0\n")
                with self.assertRaises(SystemExit) as stop, contextlib.redirect_stdout(io.StringIO()):
                    osv_gate.main()
                self.assertEqual(1, stop.exception.code)
            finally:
                osv_gate.SHIPPED, osv_gate.scanner = saved_shipped, saved_scanner
                if saved_env is None:
                    osv_gate.os.environ.pop("OSV_STRICT", None)
                else:
                    osv_gate.os.environ["OSV_STRICT"] = saved_env

    def test_one_modules_renamed_configuration_fails(self):
        # Review A9: counted per lockfile, so the other module's entries no longer hide an emptied one.
        saved = osv_gate.SHIPPED
        with tempfile.TemporaryDirectory() as d:
            app, shared = pathlib.Path(d) / "app.lockfile", pathlib.Path(d) / "shared.lockfile"
            app.write_text("a:b:1=freeReleaseRuntimeClasspath\n", encoding="utf-8")
            shared.write_text("c:d:1=releaseRuntimeClasspath\n", encoding="utf-8")
            osv_gate.SHIPPED = {str(app): {"releaseRuntimeClasspath"}, str(shared): {"releaseRuntimeClasspath"}}
            try:
                self.assertEqual(["c:d:1"], osv_gate.shipped_entries())
                problems = osv_gate.empty_lockfiles()
                self.assertEqual(1, len(problems))
                self.assertIn("app.lockfile", problems[0])
            finally:
                osv_gate.SHIPPED = saved

    def test_no_shipped_dependency_fails(self):
        saved = osv_gate.SHIPPED
        with tempfile.TemporaryDirectory() as d:
            lock = pathlib.Path(d) / "gradle.lockfile"
            lock.write_text("\ufeffa:b:1=releaseRuntimeClasspath\nc:d:1=debugRuntimeClasspath\nempty=\n", encoding="utf-8")
            osv_gate.SHIPPED = {str(lock): {"releaseRuntimeClasspath"}}
            try:
                self.assertEqual(["a:b:1"], osv_gate.shipped_entries())  # a BOM never hides the first entry
                osv_gate.SHIPPED = {str(lock): {"renamedClasspath"}}
                self.assertEqual([], osv_gate.shipped_entries())
            finally:
                osv_gate.SHIPPED = saved


class WiringTest(unittest.TestCase):
    def test_each_gate_runs_its_fix(self):
        # The helpers above are what each gate's main() calls; a fix left uncalled would pass the tests above. The
        # no-AI and strings gates' wiring and the main catalogue's TOML reading are tested through main() now
        # (ReVerifyRound10Test, re-verify M2 and L10), so their source pins are gone.
        for gate, calls in ((name_gate, ["encoding_problems(path, text)", "contains_word(shown_by_markup(text))"]), 
                            (privacy_gate, ["catalogue_modules(text, tables)", "BUILD_SCRIPT.search(p.name)",
                                            "or BUILD_SCRIPT.search(path.name)", '".gradle")', '"libraries" in tables',
                                            "script_modules(", "library_file_problems(",
                                            "card_numbers(decoded(text))"]),
                            (osv_gate, ["if empty_lockfiles():"])):
            source = inspect.getsource(gate.main)
            for call in calls:
                with self.subTest(gate=gate.__name__, call=call):
                    self.assertIn(call, source)
        self.assertIn("xml_comments_blanked(text)", inspect.getsource(palette_gate.literal_problems))
        self.assertIn("in MARKUP_SUFFIXES and contains_word(shown_by_markup(text))", inspect.getsource(name_gate.main))
        self.assertIn("strings_blanked(code_only(source))", inspect.getsource(manifest_gate.secure_calls))  # D-270: the reader moved
        self.assertIn("secure_calls(source)", inspect.getsource(manifest_gate.signed_shell_problems))


class ReVerifyRound10Test(unittest.TestCase):
    """The liaison's re-verify of d181358a: each case fails on its mutant (H1 and the OSV cases are in OsvGateReadingTest)."""

    def privacy(self, files):
        return run_main(privacy_gate, files)

    def test_h2_main_flags_these_so_the_gate_does(self):
        for name, text in (("shared/demo/a.json", '{"a": "422222' '2222222 123456."}'),
                           ("shared/demo/b.json", '{"a": "Ref.12345 422222' '2222222"}'),
                           ("androidApp/src/main/res/values/c.xml", '<resources><string name="x">Receipt no.20241 4242 4242 ' '4242 4242</string></resources>'),
                           ("shared/demo/d.json", '{"note": "Paid with 42424242 ' '42424242 12."}'),
                           ("androidApp/src/main/res/values/e.xml", '<resources><string name="x">Pay GB05 AB 4000 0566 ' '5566 5556 now</string></resources>')):
            with self.subTest(text=text):
                code, out = self.privacy({name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: looks like a card number", out)
        # Main's reading, exactly main's (main privacy_gate.py:107): a run cannot end before a stop, so it gives the card back.
        self.assertEqual(["42424242 " "42424242"], [m.group(0) for m in privacy_gate.MAIN_CARD_RUN.finditer("Paid with 42424242 " "42424242 12.")])
        self.assertEqual("(?<![\\d.])\\d(?:[ -]?\\d){12,18}(?![\\d.])", privacy_gate.MAIN_CARD_RUN.pattern)
        # The A7 gains stay.
        for text in ("No.4242 4242 " "4242 4242", "Pay with 42424242" "42424242."):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.card_numbers(text))

    def test_l3_a_valid_iban_that_only_card_run_reads_is_no_card(self):
        text = "Pay DE97\u00a09390\u00a07283\u00a0" "6715\u00a04225\u00a022 now"
        self.assertTrue(privacy_gate.iban_spans(text))
        self.assertEqual([], privacy_gate.card_numbers(text))

    def test_l4_each_new_readings_full_stop_boundary(self):
        for text in ('{"a": "Pay 4242424\u2013' '242424242."}', '{"a": "Ref 1234\t4242\t4242\t4242\t4242."}',
                     '{"a": "No.4242424\u2013' '242424242"}', '{"a": "No.4242\t4242\t4242\t4242"}'):  # each boundary (TS5)
            with self.subTest(text=text):
                code, out = self.privacy({"shared/demo/x.json": text})
                self.assertEqual(1, code, out)
                self.assertIn("shared/demo/x.json: looks like a card number", out)

    def test_l5_every_whole_separator_inside_a_run(self):
        # A literal list, not the code's own WHOLE_SEP, so a member removed there fails here (TS3); after "No." only
        # the new readings read it.
        for sep in " \u00a0\u2007\u2009\u202f\u2010\u2011\u2012\u2013\u2014\u2015\u2212-":
            with self.subTest(sep=hex(ord(sep))):
                self.assertTrue(privacy_gate.card_numbers("No.4242" + sep + "424242424242"))

    def test_l9_l11_one_finding_per_place(self):
        code, out = self.privacy({"shared/demo/r.json": '{"a": "&#52;242 4242 ' '4242 4242", "b": "&#52;' '242 4242 4242 4242"}'})
        self.assertEqual(2, out.count("shared/demo/r.json: looks like a card number"), out)
        code, out = self.privacy({"shared/demo/m.json": '{"a": "4242 4242 ' '4242 4242", "b": "4242 4242 ' '4242 4242"}'})
        self.assertEqual(2, out.count("shared/demo/m.json: looks like a card number"), out)  # M1's fixture (TS9)
        for text in ("4242 4242 " "4242 4242\u00a012", "Card 4242 4242 " "4242 4242 12."):
            with self.subTest(text=text):
                self.assertEqual(1, len(privacy_gate.card_numbers(text)), privacy_gate.card_numbers(text))
        # One card where decoding changes its separators is one finding (re-check M-a).
        for sep in "\u00a0\u2007\u2009\u202f\u2011":
            with self.subTest(sep=hex(ord(sep))):
                code, out = self.privacy({"shared/demo/s.json": '{"a": "' + sep.join(["4242"] * 4) + '"}'})
                self.assertEqual(1, out.count("shared/demo/s.json: looks like a card number"), out)
        # Two cards a new reading bridges stay two (re-check L-b); the second and third give 1 on round 10 (R11-1).
        for text in ("4242 4242 " "4242 4242\u201340" "00 0566 5566 5556", "317876" "6935408\u20133" "178 7669 3540 8",
                     "66431803" "96648552\u221266" "4-3-18-03-9-664-8-552"):
            with self.subTest(text=text):
                self.assertEqual(2, len(privacy_gate.card_numbers(text)))
                code, out = self.privacy({"shared/demo/b.json": '{"a": "' + text + '"}'})
                self.assertEqual(2, out.count("shared/demo/b.json: looks like a card number"), out)
        # The same card twice, each with an escape decoded the same: two, not one by value (R11-2).
        code, out = self.privacy({"shared/demo/v.json": '{"a": "4242 4242 ' '4242 4242\\u0031", "b": "4242 4242 ' '4242 4242\\u0031"}'})
        self.assertEqual(2, out.count("shared/demo/v.json: looks like a card number"), out)
        # Matching by digits, either way, each written finding answering for one decoded one (R11-4).
        for text, n in (('{"a": "4242 4242 ' '4242 4242\u00a012"}', 1),
                        ('{"a": "4242 4242 ' '4242 4242", "b": "&#52;24' '2 4242 4242 4242"}', 2)):
            with self.subTest(text=text):
                code, out = self.privacy({"shared/demo/w.json": text})
                self.assertEqual(n, out.count("shared/demo/w.json: looks like a card number"), out)

    def test_m2_each_gate_runs_its_reading(self):
        code, out = run_main(no_ai_gate, {"shared/src/commonMain/kotlin/A.kt": 'val u = "https://' + base64.b64decode(no_ai_gate.SOURCE_PATTERNS_B64[1]).decode() + '/v1"\n'})  # encoded, as the gate's own list is (D-270: tests are read too)
        self.assertEqual((1, True), (code, "shared/src/commonMain/kotlin/A.kt: AI provider endpoint or key" in out), out)
        code, out = run_main(no_ai_gate, {"androidApp/src/main/res/values/a.xml":
                                          '<resources><string name="x">api.open\\ai.com</string></resources>'})
        self.assertEqual((1, True), (code, "androidApp/src/main/res/values/a.xml: AI provider endpoint or key" in out), out)
        code, out = run_main(strings_gate, {"androidApp/src/main/java/A.kt": 'fun f() { Text("Hello there") }\n'})
        self.assertEqual(1, code, out)
        self.assertIn("androidApp/src/main/java/A.kt:1: hard-coded user-facing text; use a string resource", out)
        code, out = run_main(strings_gate, {"androidApp/src/main/res/values-ar/a.xml":
                                            '<resources><string name="x">\u0627\u0644\u0623\u0633\\\u0631\u0629</string></resources>'})
        self.assertEqual(1, code, out)
        self.assertIn("androidApp/src/main/res/values-ar/a.xml: contains \u0627\u0644\u0623\u0633\u0631\u0629", out)
        for text, word in (('plugins { id("io.sen\\u0074ry.android.gradle") version "4.0.0" }\n', "tracking or analytics reference: sentry"),
                           ('plugins { id("com.google.\\u0067ms.google-services") }\n', "push, Firebase or Google project reference")):
            with self.subTest(text=text):
                code, out = self.privacy({"androidApp/build.gradle.kts": text})
                self.assertEqual(1, code, out)
                self.assertIn(f"androidApp/build.gradle.kts: {word}", out)

    def test_m2_l7_the_name_gate_reads_resources_and_references(self):
        saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"qzxjvkwp").hexdigest()  # a stand-in word of the same length
        try:
            code, out = run_main(name_gate, {"androidApp/src/main/res/values/a.xml":
                                             '<resources><string name="x">qzxj\\vkwp</string></resources>'}, ("gate", "--branch", "b"))
            self.assertEqual(1, code, out)
            self.assertIn("a.xml: contains the earlier name as the app shows its resources", out)
            code, out = run_main(name_gate, {"docs/zz.md": "qzx\\u0026#106;vkwp\n"}, ("gate", "--branch", "b"))
            self.assertEqual(1, code, out)
            self.assertIn("docs/zz.md:1", out)
            code, out = run_main(name_gate, {"androidApp/libs/a.klib": b"\xff\xfe\x00 not text"}, ("gate", "--branch", "b"))
            self.assertEqual((None, "Name gate: passed\n"), (code, out))  # L3: a binary kind, not a text file that is not UTF-8
        finally:
            name_gate.WORD_SHA256 = saved

    def test_m3_l7_invisible_ranges_and_the_second_reference_pass(self):
        for ch in ("\u115f", "\u1160", "\uffa0", "\u17b5", "\u180f"):
            with self.subTest(ch=hex(ord(ch))):
                self.assertEqual("ab", common.decoded("a" + ch + "b"))
        self.assertEqual("a", common.decoded("\\u0026#97;"))

    def test_m4_trackers_in_lockfiles_and_properties(self):
        for name in ("androidApp/gradle.lockfile", "shared/gradle.lockfile"):
            with self.subTest(name=name):
                code, out = self.privacy({name: "com.datadoghq:dd-sdk-android-rum:2.14.0=releaseRuntimeClasspath\n"})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: tracking or analytics library: datadog", out)
                code, out = self.privacy({name: "empty=io.sentry\n"})  # only the stand-alone rule reads this line
                self.assertIn(f"{name}: tracking or analytics library: sentry", out)
        code, out = self.privacy({"gradle.properties": "plugin.id=io.sentry.android.gradle\n"})
        self.assertIn("gradle.properties: tracking or analytics library: sentry", out)
        code, out = self.privacy({"androidApp/gradle.lockfile": b"io.s\xe9ntry:x:1=releaseRuntimeClasspath\n"})
        self.assertEqual(1, code, out)
        self.assertIn("androidApp/gradle.lockfile: the gate cannot read it as UTF-8 text", out)

    def test_m5_a_catalogue_nested_too_deep_is_a_finding(self):
        code, out = self.privacy({"gradle/zz_deep.toml": "x = " + "[" * 600 + "]" * 600 + "\n"})
        self.assertEqual(1, code, out)
        self.assertIn("gradle/zz_deep.toml: not valid TOML", out)

    def test_l1_the_build_rules_edges(self):
        for name, text in (("androidApp/build.gradle.kts", 'val provider = "sentry2"\n'),
                           ("gradle/extra.toml", '[libraries]\ns = { id = "sentry2", version = "1" }\n')):
            with self.subTest(text=text):
                code, out = self.privacy({name: text})
                self.assertIn(f"{name}: tracking or analytics reference: sentry", out)
        self.assertFalse(privacy_gate.deny_hit("sentry", 'val a = "my-sentry"', True))
        self.assertFalse(privacy_gate.deny_hit("sentry", 'val a = "presentryx"', True))

    def test_l10_the_main_catalogue_toml_cannot_read_is_a_finding(self):
        seen = []
        real = privacy_gate.toml_tables
        privacy_gate.toml_tables = lambda path, text, problems: (seen.append(path), real(path, text, problems))[1]
        try:
            code, out = self.privacy({"gradle/libs.versions.toml": "[libraries\n"})
        finally:
            privacy_gate.toml_tables = real
        self.assertEqual(1, code, out)
        self.assertIn("gradle/libs.versions.toml: not valid TOML", out)
        # The gate's own catalogue is the tree's, not the repository's (TS4: the helper's patch pinned).
        self.assertFalse(str(seen[0]).startswith(str(common.ROOT)), seen[0])
        self.assertTrue(str(seen[0]).endswith("gradle/libs.versions.toml"), seen[0])

    def test_l_c_a_toml_integer_too_long_is_a_finding(self):
        code, out = self.privacy({"gradle/zz_big.toml": "x = " + "9" * 5000 + "\n"})
        self.assertEqual(1, code, out)
        self.assertIn("gradle/zz_big.toml: not valid TOML", out)

    def test_l6_plural_items_are_shown(self):
        self.assertIn("abcdefgh", common.shown_resources('<resources><plurals name="x"><item quantity="one">abcd\\efgh</item></plurals></resources>'))

    def test_l8_hard_coded_lines_in_linear_time(self):
        import time

        # D-342 (R2's Q3): D-274's treatment, as it once failed under load: the sizes timed in turn, on this process's
        # CPU clock, the best of three for each; the input and the ratio unchanged.
        def took(k: int) -> float:
            start = time.process_time()
            strings_gate.hard_coded_lines('Text("Hello there")\n' * (6000 * k))  # every line a finding
            return time.process_time() - start
        took(1)  # warm
        # #261 review (R3 L3), on top of D-342's: up to five tries, spaced, as the helper does for bounds in seconds
        # (D-320); it passes on the first ratio under eight. Inputs and ratio unchanged; a quadratic reading (sixteen)
        # fails every try.
        ratios = []
        for attempt in range(5):
            if attempt:
                time.sleep(0.25 * attempt)
            pairs = [(took(1), took(4)) for _ in range(3)]
            small, large = min(p[0] for p in pairs), min(p[1] for p in pairs)
            ratios.append(large / small)
            if ratios[-1] < 8.0:
                break
        self.assertLess(min(ratios), 8.0, ratios)


class D270PluginIdTest(unittest.TestCase):
    """D-270 (#209 Part B, F2's second half): every plugin id is approved, and every approved one is a catalogue entry."""

    CATALOGUE = '[libraries]\n[plugins]\nandroid-application = { id = "com.android.application", version = "8" }\n'
    APPROVED = "com.android.application   D-270 build plugin\n"

    def gate(self, files: dict) -> tuple:
        base = {"gradle/libs.versions.toml": self.CATALOGUE, "config/approved-dependencies.txt": self.APPROVED}
        base.update(files)
        return run_main(privacy_gate, base)

    def test_an_approved_plugin_through_its_alias_passes(self):
        code, out = self.gate({"build.gradle.kts": "plugins {\n    alias(libs.plugins.android.application) apply false\n}\n"})
        self.assertFalse(code, out)
        self.assertIn("Privacy gate: passed", out)

    def test_a_plugin_not_approved_fails_in_every_form(self):
        for name, text in (("build.gradle.kts", 'plugins {\n    id("com.example.evil") version "1"\n}\n'),
                           ("app/build.gradle", "plugins {\n    id 'com.example.evil'\n}\n"),
                           ("settings.gradle.kts", 'plugins {\n    id("com.example.evil")\n}\n'),
                           ("app/build.gradle", "apply plugin: 'com.example.evil'\n"),
                           ("app/build.gradle.kts", 'apply(plugin = "com.example.evil")\n'),
                           ("app/build.gradle.kts", 'plugins {\n    id("com.example.\\u0065vil")\n}\n'),
                           ("gradle/extra.toml", '[plugins]\nevil = { id = "com.example.evil", version = "1" }\n'),
                           ("gradle/extra.toml", '[plugins]\nevil = "com.example.evil:1"\n')):
            with self.subTest(name=name, text=text):
                code, out = self.gate({name: text})
                self.assertEqual(1, code, out)
                self.assertIn("build plugin not approved: com.example.evil", out)
        code, out = self.gate({"build.gradle.kts": 'plugins {\n    kotlin("kapt")\n}\n'})
        self.assertIn("build plugin not approved: org.jetbrains.kotlin.kapt", out)
        # A catalogue's plugin not approved fails even if nothing applies it, and through its alias.
        code, out = self.gate({"gradle/libs.versions.toml": self.CATALOGUE + 'evil = { id = "com.example.evil" }\n',
                               "build.gradle.kts": "plugins {\n    alias(libs.plugins.evil)\n}\n"})
        self.assertEqual(1, code, out)
        self.assertIn("build plugin not approved: com.example.evil", out)

    def test_an_alias_no_catalogue_holds_fails(self):
        code, out = self.gate({"build.gradle.kts": "plugins {\n    alias(libs.plugins.nowhere.to.be)\n}\n"})
        self.assertEqual(1, code, out)
        self.assertIn("build.gradle.kts: plugin alias that no catalogue's [plugins] holds: nowhere.to.be", out)

    def test_an_approved_plugin_the_catalogue_lacks_fails(self):
        code, out = self.gate({"config/approved-dependencies.txt": self.APPROVED + "com.example.other   D-270\n"})
        self.assertEqual(1, code, out)
        self.assertIn("approved plugin not in gradle/libs.versions.toml [plugins]: com.example.other", out)

    def test_kotlin_in_dependencies_is_a_library_not_a_plugin(self):
        code, out = self.gate({"build.gradle.kts": 'dependencies {\n    implementation(kotlin("stdlib"))\n}\n'})
        self.assertNotIn("build plugin", out)

    def test_a_tracker_plugin_fails_approved_or_not(self):
        code, out = self.gate({"config/approved-dependencies.txt": self.APPROVED + "io.sentry.android.gradle   D-1\n",
                               "build.gradle.kts": 'plugins {\n    id("io.sentry.android.gradle")\n}\n'})
        self.assertEqual(1, code, out)
        self.assertIn("tracking or analytics plugin: io.sentry.android.gradle", out)

    def test_the_repository_lists_exactly_its_ten_plugins(self):
        approved = privacy_gate.listed(privacy_gate.APPROVED)
        tables = tomllib.loads(privacy_gate.TOML.read_text())
        ids = set(privacy_gate.catalogue_plugins(tables)[0].values())
        self.assertEqual({a for a in approved if ":" not in a}, ids)
        self.assertEqual(10, len(ids))


class D270NoAiReachTest(unittest.TestCase):
    """D-270 (F6, L-06): dependency words in every build file, endpoints in every file outside docs/, SDK packages."""

    @staticmethod
    def word(k: int) -> str:
        return base64.b64decode(no_ai_gate.DEPENDENCY_PATTERNS_B64[k]).decode()

    def test_dependency_words_in_every_build_file(self):
        dep = self.word(1)
        for r in ("gradle/extra.toml", "app/build.gradle", "gradle.properties", "gradle/verification.lockfile",
                  "buildSrc/src/main/kotlin/Deps.kt", "build-logic/convention/src/main/kotlin/A.kt", "iosApp/Podfile.lock",
                  "settings-gradle.lockfile"):
            with self.subTest(r=r):
                found = no_ai_gate.file_problems(r, r.rsplit("/", 1)[-1], f'x = "com.example:{dep}-client:1"\n')
                self.assertIn(f"{r}: dependency looks like an AI/LLM SDK", found)
        self.assertEqual([], no_ai_gate.file_problems("README.md", "README.md", f"{dep}\n"))

    def test_endpoints_in_every_file_outside_docs(self):
        host = base64.b64decode(no_ai_gate.SOURCE_PATTERNS_B64[1]).decode()
        for r in ("scripts/tool.py", "README.md", ".github/workflows/x.yml", "baselineprofile/src/main/A.kt"):
            with self.subTest(r=r):
                self.assertIn(f"{r}: AI provider endpoint or key", no_ai_gate.file_problems(r, r.rsplit("/", 1)[-1], f"u = 'https://{host}'\n"))
        self.assertEqual([], no_ai_gate.file_problems("docs/TOOLS.md", "TOOLS.md", f"https://{host}\n"))

    def test_sdk_packages_and_swift_modules_in_sources(self):
        pkg = base64.b64decode(no_ai_gate.PACKAGE_PATTERNS_B64[3]).decode()
        mod = base64.b64decode(no_ai_gate.SWIFT_MODULES_B64[1]).decode()
        found = no_ai_gate.file_problems("shared/src/commonMain/A.kt", "A.kt", f"import {pkg}.GenerativeModel\n")
        self.assertIn("shared/src/commonMain/A.kt: AI/LLM SDK package", found)
        found = no_ai_gate.file_problems("iosApp/A.swift", "A.swift", f"@preconcurrency import {mod}\n")
        self.assertIn("iosApp/A.swift: AI/LLM SDK module import", found)
        found = no_ai_gate.file_problems("iosApp/B.swift", "B.swift", f"import struct {mod}.GenerativeModel\n")
        self.assertIn("iosApp/B.swift: AI/LLM SDK module import", found)  # an import of one declaration
        # A longer package that only begins with one, and the module's name in prose, are not.
        self.assertEqual([], no_ai_gate.file_problems("shared/A.kt", "A.kt", f"import x{pkg}.Y\nimport {pkg}x.Y\n"))
        self.assertEqual([], no_ai_gate.file_problems("iosApp/A.swift", "A.swift", f"// see {mod}\nlet x = 1\n"))


class D270CoordinateTest(unittest.TestCase):
    """D-270 (F9): a coordinate the patterns cannot see is a finding; every form the gate reads whole passes."""

    CATALOGUE = '[libraries]\njunit4 = { module = "junit:junit", version = "4" }\n[bundles]\ntests = ["junit4"]\n'
    APPROVED = "junit:junit   D-5\norg.jetbrains.kotlin:kotlin-test   D-4\n"

    def gate(self, files: dict) -> tuple:
        base = {"gradle/libs.versions.toml": self.CATALOGUE, "config/approved-dependencies.txt": self.APPROVED}
        base.update(files)
        return run_main(privacy_gate, base)

    def test_hidden_coordinates_fail(self):
        for name, text in (("a/build.gradle.kts", 'val g = "com.evil"\ndependencies {\n    implementation("$g:lib:1")\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    implementation("com.evil" + ":lib:1")\n}\n'),
                           ("a/build.gradle.kts", 'val c = "com.evil:lib:1"\ndependencies {\n    implementation(c)\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    implementation(evil())\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    add("implementation", c)\n}\n'),
                           ("a/build.gradle.kts", 'kotlin { sourceSets { commonMain.dependencies {\n    api(c)\n} } }\n'),
                           ("a/build.gradle", "dependencies {\n    implementation coord\n}\n"),
                           ("a/build.gradle", 'dependencies {\n    implementation "${g}:lib:1"\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    implementation(libs.not.there)\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    implementation(libs.junit4).also { implementation(c) }\n}\n'),
                           ("a/build.gradle.kts", 'dependencies {\n    implementation(group = g, name = "lib")\n}\n'),
                           ("buildSrc/src/main/kotlin/Deps.kt", 'fun DependencyHandler.x() {}\nval d = dependencies {\n    implementation(c)\n}\n')):
            with self.subTest(name=name, text=text):
                code, out = self.gate({name: text})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: a dependency the gate cannot read", out)

    def test_readable_declarations_pass(self):
        text = ('dependencies {\n    implementation(libs.junit4)\n    testImplementation(libs.bundles.tests)\n'
                '    implementation(platform(libs.junit4))\n    implementation(project(":shared"))\n'
                '    testImplementation(kotlin("test"))\n    implementation("junit:junit:4.13") { because("x") }\n'
                '    implementation(group = "junit", name = "junit", version = "4")\n    constraints { x(y) }\n'
                '    // implementation(c)\n    /* api(c) */\n}\n')
        code, out = self.gate({"a/build.gradle.kts": text, "b/build.gradle": "dependencies {\n    implementation 'junit:junit:4'\n}\n"})
        self.assertFalse(code, out)

    def test_kotlin_shorthand_is_a_library_to_approve(self):
        code, out = self.gate({"a/build.gradle.kts": 'dependencies {\n    implementation(kotlin("reflect"))\n}\n'})
        self.assertIn("library not approved: org.jetbrains.kotlin:kotlin-reflect", out)
        for text in ('dependencies {\n    implementation("evil:lib:1")\n}\n',
                     'dependencies {\n    implementation(group = "evil", version = "1", name = "lib")\n}\n',
                     'dependencies {\n    implementation(\n        group = "evil",\n        name = "lib",\n    )\n}\n'):
            with self.subTest(text=text):  # a group with no dot, and named literals, are read for approval too
                self.assertIn("library not approved: evil:lib", self.gate({"a/build.gradle.kts": text})[1])

    def test_a_comment_between_settings_library_arguments_hides_nothing(self):
        text = 'dependencyResolutionManagement { versionCatalogs { create("x") {\n    library("e", /* c */ "com.evil", "lib").version("1")\n} } }\n'
        code, out = self.gate({"settings.gradle.kts": text})
        self.assertIn("library not approved: com.evil:lib", out)

    def test_a_script_applied_from_a_url_fails(self):
        code, out = self.gate({"a/build.gradle": "apply from: 'https://example.org/x.gradle'\n"})
        self.assertEqual(1, code, out)
        self.assertIn("a build script applied from a URL", out)


class D270ArabicFormsTest(unittest.TestCase):
    """D-270 (F7): the retired Arabic word for family is found in its ordinary forms, in what ships."""

    def gate(self, text: str) -> tuple:
        return run_main(strings_gate, {"androidApp/src/main/res/values-ar/extra.xml": f'<resources><string name="x">{text}</string></resources>'})

    def test_ordinary_forms_fail(self):
        for form in ("الاسرة", "الأُسْرَة", "الأســرة", "ٱلأسرة", "ﺍﻷﺳﺮﺓ", "أسرة", "إسرة", "آسرة", "وللأسرة", "بالأسرة",
                     "فبالأسرة", "كالأسرة", "لأسرتي", "أسرتهم", "الأسرتان", "أسرتين", "مع أسرتك.", "أسرةٌ"):
            with self.subTest(form=form):
                self.assertTrue(strings_gate.forbidden_arabic(form), form)
                code, out = self.gate(form)
                self.assertEqual(1, code, out)
                self.assertIn("use العائلة for family", out)
        self.assertTrue(strings_gate.forbidden_arabic("ستاريكِيشن"))  # the misspelt name, with a mark, too

    def test_other_words_pass(self):
        # العائلة; a longer word (the fastest); a word that only ends in the letters (bareheaded); the bare plural, the
        # glossary owner's call; the verb form with no ending.
        for word in ("العائلة", "الأسرع", "حاسرة", "الأسر", "أسر", "أسرت", "ستاريوكيشن"):
            with self.subTest(word=word):
                self.assertEqual([], strings_gate.forbidden_arabic(word), word)
        code, out = self.gate("العائلة والأسرع")
        self.assertFalse(code, out)


class D270ScopeTest(unittest.TestCase):
    """D-270: the gates' scopes come from settings.gradle(.kts): every included module, every source set but tests."""

    LEAK = "fun f(child: P) = println(child.name)\n"

    def test_test_sets_are_told_from_the_others(self):
        for name in ("test", "androidTest", "testDebug", "androidTestDebug", "commonTest", "androidUnitTest", "iosArm64Test",
                     "androidInstrumentedTest", "testFixtures", "testFixturesRelease", "jvmTest", "iosSimulatorArm64Test",
                     "androidUnitTestDebug", "testFree"):
            with self.subTest(name=name):
                self.assertTrue(common.is_test_set(name))
        for name in ("main", "debug", "release", "free", "freeDebug", "commonMain", "androidMain", "iosMain", "iosArm64Main",
                     "contest", "latest", "attestation", "Test",
                     # D-271 (L8): a flavour named ...Test is no test set (Android reserves test and androidTest only).
                     "freeTest", "abTest", "loadTest", "freeTestDebug"):
            with self.subTest(name=name):
                self.assertFalse(common.is_test_set(name))

    def test_settings_are_read(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "settings.gradle.kts").write_text('include(":shared", ":feature:x")\ninclude(\n    ":more",\n)\n'
                                                      '// include(":ghost")\n/* include(":ghost2") */\n', encoding="utf-8")
            (root / "settings.gradle").write_text("include ':groovy', ':two'\n", encoding="utf-8")
            self.assertEqual({"shared", "feature/x", "more", "groovy", "two"}, common.settings_modules(root))
        self.assertIn("baselineprofile", common.settings_modules())  # the repository's own settings
        mods = {"androidApp", "feature/x"}
        self.assertTrue(common.shipped_source("feature/x/src/release/kotlin/A.kt", mods))
        self.assertTrue(common.shipped_source("iosApp/A.swift", mods))
        for r in ("feature/x/src/test/A.kt", "feature/x/build.gradle.kts", "feature/y/src/main/A.kt", "androidApp/src/A.kt"):
            with self.subTest(r=r):
                self.assertFalse(common.shipped_source(r, mods))

    def test_code_outside_the_old_scopes_is_read(self):
        files = {"settings.gradle.kts": 'include(":feature:x")\n', "feature/x/src/main/kotlin/A.kt": self.LEAK,
                 "androidApp/src/release/kotlin/B.kt": self.LEAK, "androidApp/src/free/kotlin/E.kt": self.LEAK,
                 "shared/src/iosArm64Main/kotlin/C.kt": self.LEAK, "baselineprofile/src/main/kotlin/F.kt": self.LEAK,
                 "androidApp/src/testDebug/kotlin/D.kt": self.LEAK, "shared/src/iosArm64Test/kotlin/G.kt": self.LEAK}
        files["settings.gradle.kts"] = 'include(":feature:x", ":baselineprofile")\n'
        import child_safety_gate
        shipped = ("feature/x/src/main/kotlin/A.kt", "androidApp/src/release/kotlin/B.kt", "androidApp/src/free/kotlin/E.kt",
                   "shared/src/iosArm64Main/kotlin/C.kt", "baselineprofile/src/main/kotlin/F.kt")
        out = run_main(child_safety_gate, files)[1]
        for r in shipped:
            self.assertIn(f"{r}:1: logging", out)
        out_p = run_main(privacy_gate, files)[1]
        for r in shipped:
            self.assertIn(f"{r}: logging in app code", out_p)
        for r in ("D.kt", "G.kt"):
            self.assertNotIn(r, out + out_p)
        out_s = run_main(strings_gate, {"settings.gradle": "include ':feature'\n",
                                        "androidApp/src/debug/kotlin/D.kt": 'fun x() { Text("Hello") }\n',
                                        "feature/src/main/res/values/s.xml": '<resources><string name="a">الأسرة</string></resources>',
                                        "feature/src/free/kotlin/A.kt": 'val s = "\\u0627\\u0644\\u0623\\u0633\\u0631\\u0629"\n'})[1]
        self.assertIn("androidApp/src/debug/kotlin/D.kt:1: hard-coded user-facing text", out_s)
        self.assertIn("feature/src/main/res/values/s.xml: contains الأسرة", out_s)
        self.assertIn("feature/src/free/kotlin/A.kt: contains الأسرة", out_s)
        out_t = run_main(privacy_gate, {"settings.gradle.kts": 'include(":feature")\n',
                                        "feature/src/main/kotlin/T.kt": "import com.google.firebase.analytics.FirebaseAnalytics\n"})[1]
        self.assertIn("feature/src/main/kotlin/T.kt: push, Firebase", out_t)


class D270CommitRangeTest(unittest.TestCase):
    """D-270: run_all.sh checks origin/main..HEAD's commit messages when no range is given; a range git cannot read
    fails; an explicit "" checks none and says so."""

    def name_args(self, *args) -> str:
        import subprocess
        script = (pathlib.Path(__file__).parent / "run_all.sh").read_text(encoding="utf-8")
        head = script.split("python3 palette_gate.py")[0].replace("python3 name_gate.py", "echo name_gate")
        return subprocess.run(["bash", "-c", head, "run_all.sh", *args], capture_output=True, text=True,
                              cwd=pathlib.Path(__file__).parent).stdout

    def test_the_default_range(self):
        self.assertEqual("name_gate --commits origin/main..HEAD\n", self.name_args())
        self.assertEqual("name_gate --commits a..b\n", self.name_args("a..b"))
        self.assertEqual("name_gate\nName gate: commit messages not checked (an empty range was given)\n", self.name_args(""))

    def test_an_unreadable_range_fails(self):
        code, out = run_main(name_gate, {"a.txt": "x\n"}, argv=("gate", "--commits", "no-such-ref..HEAD", "--branch", "b"))
        self.assertEqual(1, code, out)
        self.assertIn("the commit range no-such-ref..HEAD cannot be read", out)
        code, out = run_main(name_gate, {"a.txt": "x\n"}, argv=("gate", "--commits", "HEAD..HEAD", "--branch", "b"))
        self.assertFalse(code, out)


class D270IndexTest(unittest.TestCase):
    """D-270: the gates read the index (what is committed), not the working tree."""

    def repo(self, d: str, staged: dict, worktree: dict) -> pathlib.Path:
        import subprocess
        root = pathlib.Path(d)
        git = lambda *a: subprocess.run(["git", *a], cwd=root, check=True, capture_output=True)
        git("init", "-q")
        for name, text in staged.items():
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            (root / name).write_bytes(text.encode("utf-8"))
        git("add", "-A")
        for name, text in worktree.items():
            if text is None:
                (root / name).unlink()
            else:
                (root / name).write_bytes(text.encode("utf-8"))
        return root

    def in_repo(self, root, fn):
        saved = common.ROOT
        common.ROOT = root
        try:
            common.drop_index()
            return fn()
        finally:
            common.ROOT = saved
            common.drop_index()

    def test_the_index_is_read(self):
        with tempfile.TemporaryDirectory() as d:
            root = self.repo(d, {"a.txt": "staged\r\nline", "gone.txt": "kept", "bin.dat": "x"},
                             {"a.txt": "work tree", "gone.txt": None})
            (root / "new.txt").write_text("untracked", encoding="utf-8")
            got = self.in_repo(root, lambda: [common.read_text(root / n) for n in ("a.txt", "gone.txt", "new.txt", "no.txt")])
            self.assertEqual(["staged\nline", "kept", "untracked", None], got)
            self.assertEqual(b"staged\r\nline", self.in_repo(root, lambda: common.read_bytes(root / "a.txt")))
        with tempfile.TemporaryDirectory() as d:  # each run (tracked_files) reads the index anew
            import subprocess
            root = self.repo(d, {"a.txt": "one"}, {})

            def twice():
                first = common.read_text(root / "a.txt")
                (root / "a.txt").write_text("two", encoding="utf-8")
                subprocess.run(["git", "add", "a.txt"], cwd=root, check=True)
                common.tracked_files()
                return first, common.read_text(root / "a.txt")
            self.assertEqual(("one", "two"), self.in_repo(root, twice))
        with tempfile.TemporaryDirectory() as d:  # a folder inside a work tree is not one: its files are read
            root = self.repo(d, {"sub/a.txt": "staged"}, {"sub/a.txt": "work"})
            self.assertEqual("work", self.in_repo(root / "sub", lambda: common.read_text(root / "sub/a.txt")))
        with tempfile.TemporaryDirectory() as d:  # outside a work tree: the files
            (pathlib.Path(d) / "a.txt").write_text("disk", encoding="utf-8")
            self.assertEqual("disk", self.in_repo(pathlib.Path(d), lambda: common.read_text(pathlib.Path(d) / "a.txt")))

    def test_a_gate_reads_what_is_staged(self):
        leak, clean = "fun f(child: P) = println(child.name)\n", "fun f() = Unit\n"
        name = "androidApp/src/main/kotlin/A.kt"

        def run(module):
            import contextlib, io, sys
            out, saved = io.StringIO(), sys.argv
            sys.argv = ["gate"]
            try:
                with contextlib.redirect_stdout(out):
                    try:
                        module.main()
                        code = 0
                    except SystemExit as e:
                        code = e.code or 0
            finally:
                sys.argv = saved
            return code, out.getvalue()

        with tempfile.TemporaryDirectory() as d:
            root = self.repo(d, {name: leak}, {name: clean})
            out = self.in_repo(root, lambda: run(privacy_gate))[1]
            self.assertIn(f"{name}: logging in app code", out)
        with tempfile.TemporaryDirectory() as d:
            root = self.repo(d, {name: clean}, {name: leak})
            out = self.in_repo(root, lambda: run(privacy_gate))[1]
            self.assertNotIn(name, out)
        import ci_gate
        with tempfile.TemporaryDirectory() as d:
            wf = ".github/workflows/a.yml"
            root = self.repo(d, {wf: "on:\n  schedule:\n    - cron: '0 0 * * *'\n"}, {wf: "on:\n  workflow_dispatch:\n"})
            (root / ".github/workflows/untracked.yml").write_text("on:\n  schedule:\n", encoding="utf-8")
            saved = ci_gate.WORKFLOWS
            ci_gate.WORKFLOWS = root / ".github" / "workflows"
            try:
                out = self.in_repo(root, lambda: run(ci_gate))[1]
            finally:
                ci_gate.WORKFLOWS = saved
            self.assertIn("a.yml", out)
            self.assertNotIn("untracked.yml", out)


class D270DtdTest(unittest.TestCase):
    """D-270: an XML document type that can declare entities is a finding in every markup file."""

    def test_entities_fail(self):
        for name, text in (("a/res/values/s.xml", '<!DOCTYPE resources [ <!ENTITY w "x"> ]>\n<resources><string name="a">&w;</string></resources>'),
                           ("a/res/values/s.xml", '<!doctype resources [\n]>\n<resources/>'),
                           ("a/b.svg", '<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/x.dtd">\n<svg/>'),
                           ("a/b.xml", '<!DOCTYPE r SYSTEM "r.dtd">\n<r/>'),
                           ("a/c.html", "<!ENTITY a 'b'>"), ("a/d.plist", "<!Entity a 'b'>")):
            with self.subTest(name=name, text=text):
                code, out = run_main(name_gate, {name: text}, argv=("gate", "--branch", "b"))
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: an XML document type that can declare entities", out)

    def test_other_files_pass(self):
        for name, text in (("a/c.html", "<!DOCTYPE html>\n<html></html>"), ("a/b.xml", "<r>DOCTYPE [</r>"),
                           ("a/T.kt", 'val s = "<!DOCTYPE r [ <!ENTITY a \'b\'> ]>"')):
            with self.subTest(name=name):
                code, out = run_main(name_gate, {name: text}, argv=("gate", "--branch", "b"))
                self.assertFalse(code, out)


class D270BidiTest(unittest.TestCase):
    """D-270: bidi controls written as is are findings; a word shown reversed by an override is read as shown."""

    def setUp(self):
        self.saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"abcdefgh").hexdigest()  # a stand-in word of the same length

    def tearDown(self):
        name_gate.WORD_SHA256 = self.saved

    def test_a_word_reversed_by_an_override_is_found(self):
        for text in ("x = \"\\u202Ehgfedcba\"", "\u202dhgfedcba\u202c tail", "s=\\u202e hgfedcba", "&#x202E;hgfedcba"):
            with self.subTest(text=text):
                self.assertTrue(name_gate.contains_word(text))
        self.assertFalse(name_gate.contains_word("\\u202Ehgfe\\u202Cdcba"))  # the pop ends it
        self.assertFalse(name_gate.contains_word("hgfedcba"))
        self.assertTrue(name_gate.contains_word("\\u202E\\u0061bcdefgh"))  # read in its order too, as code compiles it
        self.assertFalse(name_gate.contains_word("\\u202Eab\nhgfedcba"))  # a run ends at the line's end
        self.assertFalse(name_gate.contains_word("\\u202Ehgfe\\u2069dcba"))  # and at an isolate's end
        escaped = "".join(f"\\u{ord(c):04x}" for c in "الأسرة"[::-1])
        self.assertTrue(strings_gate.forbidden_arabic(common.decoded(f'val s = "\\u202D{escaped}"')))

    def test_controls_written_as_is_fail(self):
        for ch in ("\u202a", "\u202b", "\u202c", "\u202d", "\u202e", "\u2066", "\u2067", "\u2068", "\u2069"):
            with self.subTest(ch=hex(ord(ch))):
                code, out = run_main(name_gate, {"a/T.kt": f"val a = 1\nval s = \"x{ch}y\"\n"}, argv=("gate", "--branch", "b"))
                self.assertEqual(1, code, out)
                self.assertIn(f"a/T.kt:2: a bidi control character written as is (U+{ord(ch):04X})", out)
        code, out = run_main(name_gate, {"a/T.kt": 'val s = "x\\u202Ey\u200f"\n'}, argv=("gate", "--branch", "b"))
        self.assertFalse(code, out)  # an escape, and a direction mark, pass


class D270SplitsTest(unittest.TestCase):
    """D-270: Java octal escapes, Markdown emphasis and .properties continued lines hide no word."""

    def setUp(self):
        self.saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"abcdefgh").hexdigest()  # a stand-in word of the same length

    def tearDown(self):
        name_gate.WORD_SHA256 = self.saved

    def name(self, files: dict) -> tuple:
        return run_main(name_gate, files, argv=("gate", "--branch", "b"))

    def test_octal_escapes_are_read(self):
        self.assertEqual("abc", common.decoded("\\141b\\143"))
        self.assertEqual("a1", common.decoded("\\1411"))  # three digits at most
        self.assertEqual(" 0", common.decoded("\\400"))  # \40 then 0: above \377 is two digits
        self.assertEqual("\x07", common.decoded("\\7"))
        code, out = self.name({"a/X.java": 'String s = "abc\\144efgh";\n'})
        self.assertIn("a/X.java:1", out)

    def test_markdown_emphasis_is_read(self):
        for text in ("abc*defgh*", "ab__cdef__gh", "abc`defgh`", "abc~~d~~efgh", "abcd<b>efgh</b>", "abcd<!-- x\ny -->efgh"):
            with self.subTest(text=text):
                code, out = self.name({"README.md": f"# Title\n{text}\n"})
                self.assertIn("README.md: contains the earlier name as the Markdown is shown", out)
        self.assertFalse(self.name({"README.md": "abc*d efgh\n", "a.txt": "abc*defgh"})[0])  # a word apart; not Markdown

    def test_properties_continuations_are_joined(self):
        self.assertEqual("k=abcd\nj=2", common.properties_read("k=ab\\\n   cd\nj=2"))
        self.assertEqual("k=ab\\\\\ncd", common.properties_read("k=ab\\\\\ncd"))  # an escaped backslash ends the line
        self.assertEqual("k=ab\\\\cd", common.properties_read("k=ab\\\\\\\n cd"))  # three: the last goes on
        code, out = self.name({"gradle.properties": "k=abcd\\\n    efgh\n"})
        self.assertIn("gradle.properties: contains the earlier name once its continued lines are joined", out)
        self.assertFalse(self.name({"gradle.properties": "k=abcd\\\\\nefgh\n"})[0])
        code, out = run_main(privacy_gate, {"gradle.properties": "x=mix\\\n   panel\n"})
        self.assertIn("gradle.properties: tracking or analytics library: mixpanel", out)
        code, out = run_main(privacy_gate, {"gradle.properties": "x=mix\\\n   \\u0070anel\n"})
        self.assertIn("gradle.properties: tracking or analytics library: mixpanel", out)

    def test_no_ai_reads_both(self):
        endpoint = no_ai_gate.decode(no_ai_gate.SOURCE_PATTERNS_B64)[0]
        a, b = endpoint[:3], endpoint[3:]
        for r, text in (("gradle.properties", f"k={a}\\\n   {b}\n"), ("README.md", f"see {a}*{b}*\n")):
            with self.subTest(r=r):
                self.assertIn(f"{r}: AI provider endpoint or key", no_ai_gate.file_problems(r, r, text))


class D270BranchTest(unittest.TestCase):
    """D-270 (F10): Branch's library is found by its group and packages (io.branch), not only its web host."""

    def test_branch_is_found(self):
        for name, text in (("a/build.gradle.kts", 'dependencies {\n    implementation("io.branch.sdk.android:library:5.0.0")\n}\n'),
                           ("gradle/libs.versions.toml", '[libraries]\nb = { module = "io.branch.sdk.android:library", version = "5" }\n'),
                           ("androidApp/src/main/kotlin/A.kt", "import io.branch.referral.Branch\n"),
                           ("gradle.lockfile", "io.branch.sdk.android:library:5.0.0=releaseRuntimeClasspath\n")):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {name: text})
                self.assertIn(f"{name}: tracking or analytics", out)
                self.assertIn("io.branch", out)
        code, out = run_main(privacy_gate, {"androidApp/src/main/kotlin/A.kt": "val io = 1\nval branch = io.branchName\n"})
        self.assertNotIn("io.branch", out)  # a plain name in code is no reference


class D270CardReachTest(unittest.TestCase):
    """D-270 (F13, docs F8): the card scan reads every tracked text file, no folder exempt."""

    CARD = "4242 4242 " "4242 4242"

    def test_every_text_file_is_read(self):
        names = ("README.md", "docs/guide.md", ".github/workflows/a.yml", "androidApp/src/debug/kotlin/A.kt",
                 "shared/src/iosMain/kotlin/B.kt", "scripts/demo/data.csv", "androidApp/src/main/assets/x.html", "Notes")
        code, out = run_main(privacy_gate, {n: f"paid with {self.CARD}\n" for n in names})
        for n in names:
            self.assertIn(f"{n}: looks like a card number", out)

    def test_no_folder_is_exempt(self):
        files = {"scripts/gates/test_x.py": f"x = '{self.CARD}'\n", "docs/DECISIONS.md": f"`{self.CARD}`\n"}
        code, out = run_main(privacy_gate, files)
        for n in files:
            self.assertIn(f"{n}: looks like a card number", out)
        # A fixture built from parts at run time holds no card as written, and a binary kind is not read.
        split = 'x = "4242 4242 " "4242 4242"\n'
        self.assertNotIn(self.CARD, split)
        code, out = run_main(privacy_gate, {"scripts/gates/test_y.py": split,
                                            "androidApp/src/main/res/drawable/a.png": self.CARD.encode("ascii") + b"\xff\xfe"})
        self.assertFalse(code, out)
        code, out = run_main(privacy_gate, {"docs/other.md": b"\xff\xfe not text"})
        self.assertIn("docs/other.md:", out)  # a text file that is not UTF-8 is still a finding
        self.assertEqual([], privacy_gate.card_numbers((pathlib.Path(__file__).read_text(encoding="utf-8"))))


class D270SymlinkTest(unittest.TestCase):
    """D-270 (F15, R10): a tracked symbolic link is a finding, in the index and outside a work tree."""

    def run_name(self, root):
        import contextlib, io, sys
        saved, argv = common.ROOT, sys.argv
        common.ROOT, sys.argv = root, ["gate", "--branch", "b"]
        out = io.StringIO()
        try:
            common.drop_index()
            with contextlib.redirect_stdout(out):
                try:
                    name_gate.main()
                    code = 0
                except SystemExit as e:
                    code = e.code or 0
        finally:
            common.ROOT, sys.argv = saved, argv
            common.drop_index()
        return code, out.getvalue()

    def test_a_link_fails(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "a.txt").write_text("plain\n", encoding="utf-8")
            (root / "link.xml").symlink_to("a.txt")
            subprocess.run(["git", "init", "-q"], cwd=root, check=True)
            subprocess.run(["git", "add", "-A"], cwd=root, check=True)
            code, out = self.run_name(root)
            self.assertEqual(1, code, out)
            self.assertIn("link.xml: a symbolic link", out)
            self.assertNotIn("a.txt: a symbolic link", out)
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "a.txt").write_text("plain\n", encoding="utf-8")
            (root / "b").symlink_to("a.txt")
            saved = common.ROOT
            common.ROOT = root
            try:
                common.drop_index()
                self.assertEqual([root / "b"], common.tracked_links([root / "a.txt", root / "b"]))
            finally:
                common.ROOT = saved
                common.drop_index()


class D270OsvTest(unittest.TestCase):
    """D-270: a scan that hangs is a scan that did not run (R11); blanks in a lockfile hide no entry (R14)."""

    def test_a_hung_scan_did_not_run(self):
        with tempfile.TemporaryDirectory() as d:
            fake = pathlib.Path(d) / "osv-scanner"
            fake.write_text("#!/bin/sh\nsleep 30\n", encoding="utf-8")
            fake.chmod(0o755)
            saved = os.environ.get("OSV_TIMEOUT")
            os.environ["OSV_TIMEOUT"] = "1"
            try:
                self.assertEqual((-1, "OSV-Scanner did not finish within 1 s"), osv_gate.scan(str(fake), []))
            finally:
                os.environ.pop("OSV_TIMEOUT") if saved is None else os.environ.__setitem__("OSV_TIMEOUT", saved)
        self.assertEqual(900, osv_gate.SCAN_TIMEOUT)

    def test_blanks_hide_no_entry(self):
        with tempfile.TemporaryDirectory() as d:
            lock = pathlib.Path(d) / "gradle.lockfile"
            lock.write_text("a:b:1=releaseRuntimeClasspath \n c:d:2 = debugRuntimeClasspath, releaseRuntimeClasspath\n"
                            "e:f:3=debugRuntimeClasspath\nempty=\n", encoding="utf-8")
            saved = osv_gate.SHIPPED
            osv_gate.SHIPPED = {str(lock): {"releaseRuntimeClasspath"}}
            try:
                self.assertEqual({str(lock): {"a:b:1", "c:d:2"}}, osv_gate.shipped_by_lockfile())
            finally:
                osv_gate.SHIPPED = saved


class D270TestRunnerTest(unittest.TestCase):
    """D-270 (L-04): every test module runs, and each failing or skipped test is named; a skip fails in strict mode."""

    MODULES = {
        "test_fake_ok.py": "import unittest\nclass A(unittest.TestCase):\n    def test_a(self): pass\n"
                           "    def test_s(self): self.skipTest('no tool here')\n",
        "test_fake_bad.py": "import unittest\nclass B(unittest.TestCase):\n    def test_f(self): self.fail('x')\n"
                            "    def test_e(self): raise KeyError(1)\n    @unittest.expectedFailure\n    def test_u(self): pass\n",
        "test_fake_broken.py": "import no_such_module_here\n",
        "test_fake_empty.py": "x = 1\n",
    }

    def run_in(self, names: list, strict: bool) -> tuple:
        import subprocess, shutil, sys
        with tempfile.TemporaryDirectory() as d:
            for name, text in self.MODULES.items():
                (pathlib.Path(d) / name).write_text(text, encoding="utf-8")
            shutil.copy(pathlib.Path(__file__).parent / "run_tests.py", d)
            env = {k: v for k, v in os.environ.items() if k != "OSV_STRICT"}
            if strict:
                env["OSV_STRICT"] = "1"
            r = subprocess.run([sys.executable, "run_tests.py", *names], cwd=d, capture_output=True, text=True, env=env)
            return r.returncode, r.stdout

    def test_each_outcome_is_named(self):
        code, out = self.run_in([], strict=False)  # every test_*.py of the folder
        self.assertEqual(1, code, out)
        self.assertIn("test_fake_ok: OK, 2 tests, 1 skipped\n  SKIPPED: test_fake_ok.A.test_s: no tool here", out)
        self.assertIn("test_fake_bad: FAILED, 3 tests\n  FAIL: test_fake_bad.B.test_f\n  ERROR: test_fake_bad.B.test_e\n"
                      "  UNEXPECTED SUCCESS: test_fake_bad.B.test_u", out)
        self.assertIn("test_fake_broken: FAILED, cannot be loaded", out)
        self.assertIn("test_fake_empty: FAILED, 0 tests", out)
        self.assertEqual((0, "test_fake_ok: OK, 2 tests, 1 skipped\n  SKIPPED: test_fake_ok.A.test_s: no tool here\n"),
                         self.run_in(["test_fake_ok"], strict=False))
        self.assertEqual(1, self.run_in(["test_fake_ok"], strict=True)[0])  # a check that did not run is no pass
        self.assertEqual(1, self.run_in(["test_fake_empty"], strict=False)[0])  # no test ran
        self.assertEqual(1, self.run_in(["test_fake_broken"], strict=False)[0])

    def test_run_all_runs_it(self):
        script = (pathlib.Path(__file__).parent / "run_all.sh").read_text(encoding="utf-8")
        self.assertIn("\npython3 run_tests.py || status=1\n", script)
        self.assertNotIn("unittest", script)


class D270TemplatesTest(unittest.TestCase):
    """D-270 (F14): a template that joins a file's constants is read as what it shows."""

    def setUp(self):
        self.saved = name_gate.WORD_SHA256
        name_gate.WORD_SHA256 = hashlib.sha256(b"abcdefgh").hexdigest()  # a stand-in word of the same length

    def tearDown(self):
        name_gate.WORD_SHA256 = self.saved

    def test_constants_are_put_in(self):
        text = ('const val A = "abcd"\nprivate val B: String = "ef"\nlet C = "g"\ndef D = \'h\'\n'
                'val s = "$A${ B }\\( C )$D $OTHER ${ E }"\n')
        self.assertIn('val s = "abcdefgh $OTHER ${ E }"', common.templates_joined(text))
        self.assertEqual("", common.templates_joined('val s = "$A"\n'))  # no constant declared
        self.assertEqual("", common.templates_joined('val A = "x"\nval s = "plain"\n'))  # none named
        self.assertEqual("", common.templates_joined('val A = "$B"\nval s = "$A"\n'))  # not a plain string
        for decl in ('val A = "abcd"', 'var A = "abcd"', 'internal const val A = "abcd"', 'public static final String A = "abcd"',
                     "def A = 'abcd'", 'let A = "abcd"', 'val A: String = "abcd"'):
            with self.subTest(decl=decl):
                self.assertIn('"abcdefgh"', common.templates_joined(decl + '\nval s = "${A}efgh"\n'))

    def test_the_gates_read_it(self):
        code, out = run_main(name_gate, {"a/A.kt": 'const val A = "abcd"\nconst val B = "efgh"\nval s = "$A$B"\n'},
                             argv=("gate", "--branch", "b"))
        self.assertIn("a/A.kt: contains the earlier name once its templates' constants are put in", out)
        endpoint = no_ai_gate.decode(no_ai_gate.SOURCE_PATTERNS_B64)[0]
        text = f'val H = "{endpoint[:4]}"\nval P = "{endpoint[4:]}"\nval u = "https://${{H}}$P"\n'
        self.assertIn("a/B.kt: AI provider endpoint or key", no_ai_gate.file_problems("a/B.kt", "B.kt", text))
        word = "الأسرة"
        code, out = run_main(strings_gate, {"androidApp/src/main/kotlin/C.kt": f'val A = "{word[:3]}"\nval B = "{word[3:]}"\nval s = "$A$B"\n'})
        self.assertIn("androidApp/src/main/kotlin/C.kt: contains الأسرة", out)


class D270SignedShellTest(unittest.TestCase):
    """D-270 (Manifest: REG-5, dead code, F12, R12): SecureWindow() is a call that always runs in SignedShell's
    brace-matched body; the self-test makes its regressions at the calls found; linear in the file's length."""

    OK = ("        SecureWindow()", "        SecureWindow( )", "        SecureWindow(/* why */)", "        run { SecureWindow() }",
          '        val s = "${SecureWindow()}"',
          "        SecureWindow(); val a = 1", "        try {\n            SecureWindow()\n        } finally { }",
          "        with(a) {\n            SecureWindow()\n        }", "        run { return@run }\n        SecureWindow()",
          "        val returned = 1\n        foo(a)\n        SecureWindow()\n        return")
    DEAD = ("        if (false) SecureWindow()", "        if (false) {\n            SecureWindow()\n        }",
            "        if (BuildConfig.DEBUG) {\n            SecureWindow()\n        }", "        val f = {\n            SecureWindow()\n        }",
            "        fun local() {\n            SecureWindow()\n        }", "        when (x) {\n            1 -> SecureWindow()\n        }",
            "        x?.let {\n            SecureWindow()\n        }", "        if (a) { } else {\n            SecureWindow()\n        }",
            "        for (i in l) {\n            SecureWindow()\n        }", "        while (x) {\n            SecureWindow()\n        }",
            "        false && SecureWindow()", "        x.SecureWindow()", "        // SecureWindow()", '        val s = "SecureWindow()"',
            "        if (x) when (y) {\n            else -> { SecureWindow() }\n        }",
            "        if (f(g(x))) {\n            SecureWindow()\n        }", "        x\n            .SecureWindow()",
            # review M2: a bare head on the line before, a leave before it (also under a condition), a block whose
            # head is not known to run it (forEach, a composable's content), after `?.`.
            "        if (BuildConfig.DEBUG)\n            SecureWindow()", "        if (BuildConfig.DEBUG) return\n        SecureWindow()",
            "        throw IllegalStateException()\n        SecureWindow()", "        x ?: return\n        SecureWindow()",
            "        emptyList<Int>().forEach { SecureWindow() }", "        Box {\n            SecureWindow()\n        }",
            "        x?.run {\n            SecureWindow()\n        }", "        val y =\n            SecureWindow()",
            # re-verifier 1: a run-now head governed by a condition, a return in an inner block, a local function.
            "        if (debug) run {\n            SecureWindow()\n        }", "        if (a) { } else run {\n            SecureWindow()\n        }",
            "        x ?: run {\n            SecureWindow()\n        }", "        for (i in xs) run {\n            SecureWindow()\n        }",
            "        if (debug) with(look) {\n            SecureWindow()\n        }", "        if (x) {\n            return\n        }\n        SecureWindow()",
            "        when (x) { else -> return }\n        SecureWindow()", "        run { if (x) return }\n        SecureWindow()",
            "        fun never() = run {\n            SecureWindow()\n        }", "        maybe ?:\n            SecureWindow()",
            "        x.also {\n            SecureWindow()\n        }", "        a && SecureWindow()", "        a &&\n            SecureWindow()")

    @staticmethod
    def shell(body: str, extra: str = "") -> str:
        return f"class A {{\n    @Composable\n    private fun SignedShell(s: S, look: L) {{\n{body}\n    }}\n{extra}}}\n"

    def test_calls_that_run_pass_and_dead_ones_fail(self):
        for body in self.OK:
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))
        for body in self.DEAD:
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(manifest_gate.signed_shell_problems(self.shell(body))))

    def test_the_body_is_brace_matched(self):
        # F12: a nested block closing at the body's own indent no longer ends it.
        self.assertEqual([], manifest_gate.signed_shell_problems(self.shell("        if (x) {\n    }\n        SecureWindow()")))
        self.assertEqual([], manifest_gate.signed_shell_problems(self.shell('        val s = "}"\n        SecureWindow()')))
        self.assertIn("must call", manifest_gate.signed_shell_problems(self.shell("        a()", "    fun b() {\n        SecureWindow()\n    }\n"))[0])
        for source, why in ((self.shell("        SecureWindow()", "    private fun SignedShell(x: Int) { }\n"), "more than one"),
                            ("class A { fun Other() { SecureWindow() } }", "not found"),
                            ("class A { fun SignedShell() = SecureWindow() }", "body not found"),
                            ("class A { fun SignedShell() = run { SecureWindow() } }", "body not found"),
                            ("class A { fun SignedShell() { SecureWindow()", "not closed"),
                            ("class A { fun SignedShell(): Unit { SecureWindow() } }", None)):
            with self.subTest(source=source):
                got = manifest_gate.signed_shell_problems(source)
                self.assertEqual([], got) if why is None else self.assertIn(why, " ".join(got))

    def test_the_self_test_takes_valid_calls(self):
        manifest = common.read_text(manifest_gate.MAIN)
        reader = lambda app, attr, out: manifest_gate.xml_ref(app, attr, "AndroidManifest.xml", out)
        for body in self.OK:
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.self_test(manifest, reader, self.shell(body)))

    def test_the_self_test_makes_the_dead_cases(self):
        manifest = common.read_text(manifest_gate.MAIN)
        reader = lambda app, attr, out: manifest_gate.xml_ref(app, attr, "AndroidManifest.xml", out)
        saved = manifest_gate._RUN_HEAD
        manifest_gate._RUN_HEAD = re.compile(r"")  # the dead-code rule lost (every head runs): the self-test must say so
        try:
            got = " ".join(manifest_gate.self_test(manifest, reader, self.shell("        SecureWindow()")))
        finally:
            manifest_gate._RUN_HEAD = saved
        for name in ("under if (false)", "under if (BuildConfig.DEBUG)", "in a lambda never called"):
            self.assertIn(f"SecureWindow {name}", got)

    def test_linear(self):
        sources = (self.shell("        SecureWindow()") + "fun SignedShell(" * 5000,
                   self.shell("        SecureWindow()\n" + "        run {\n" * 5000),
                   self.shell("        run { SecureWindow() }\n" * 3000),
                   self.shell("        if (x) {\n" * 3000 + "        SecureWindow()\n" + "        }\n" * 3000),
                   "fun SignedShell(" + "(" * 5000)
        for source in sources:
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(source), 2.0), 2.0)


class D270ReviewTest(unittest.TestCase):
    """D-270's cold review: each finding's witness, fixed (H1, M2 in D270SignedShellTest, M3 to M5, L7)."""

    def test_an_intent_to_add_file_is_read_from_disk(self):  # H1: the fonts job's `git add -N`
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / "a.txt").write_text("x", encoding="utf-8")
            subprocess.run(["git", "init", "-q"], cwd=root, check=True)
            subprocess.run(["git", "add", "-A"], cwd=root, check=True)
            (root / "font.ttf").write_bytes(b"\x00\x01abcdefgh")
            subprocess.run(["git", "add", "-N", "font.ttf"], cwd=root, check=True)
            saved = common.ROOT
            common.ROOT = root
            try:
                common.drop_index()
                self.assertEqual(b"\x00\x01abcdefgh", common.read_bytes(root / "font.ttf"))
            finally:
                common.ROOT = saved
                common.drop_index()

    def test_hidden_dependencies_fail(self):  # M3
        keys = {"okhttp", "\0libs"}
        for text in ("dependencies { implementation(myDeps.okhttp) }",
                     "kotlin { sourceSets.commonMain.dependencies { implementation(lib) } }",
                     'kotlin { sourceSets["commonMain"].dependencies { implementation(lib) } }',
                     'dependencies.add("implementation", "com.ev" + "il:sdk:1")',
                     'project.dependencies.implementation(coord)'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.dependency_problems(text, keys)[0])
        self.assertEqual(([], []), privacy_gate.dependency_problems("dependencies { implementation(libs.okhttp) }", keys))
        self.assertEqual([], privacy_gate.dependency_problems('dependencies.add("implementation", libs.okhttp)', keys)[0])
        code, out = run_main(privacy_gate, {"gradle/libs.versions.toml": '[libraries]\nok = { module = "a:b", version = "1" }\n',
                                            "gradle/more.versions.toml": '[libraries]\nx = { module = "a:b", version = "1" }\n',
                                            "config/approved-dependencies.txt": "a:b   D-1\n",
                                            "settings.gradle.kts": 'dependencyResolutionManagement { versionCatalogs { create("tools") { } } }\n',
                                            "a/build.gradle.kts": "dependencies {\n    implementation(libs.ok)\n    implementation(more.x)\n"
                                                                  "    implementation(tools.ok)\n    implementation(other.ok)\n}\n"})
        self.assertEqual(1, out.count("a dependency the gate cannot read"), out)
        self.assertIn("other.ok", out)

    def test_plugins_applied_by_the_handler_are_read(self):  # M4
        for text, ids, bad in (('pluginManager.apply("kotlin-parcelize")', ["kotlin-parcelize"], 0),
                               ('project.plugins.apply("com.x")', ["com.x"], 0),
                               ("apply(plugin = name)", [], 1), ("plugins { id(name) }", [], 1),
                               ("pluginManager.apply(Foo::class)", [], 1), ('plugins { id("a.b") }', ["a.b"], 0)):
            with self.subTest(text=text):
                found, problems = privacy_gate.script_plugins(text, {})
                self.assertEqual(ids, found)
                self.assertEqual(bad, len(problems), problems)

    def test_markdown_is_linear(self):  # M5
        self.assertLess(least_time(lambda: self.assertEqual("", common.markdown_read("<!--x" * 20000)), 1.0), 1.0)

    def test_a_module_that_exits_fails(self):  # L7
        import subprocess, shutil, sys
        with tempfile.TemporaryDirectory() as d:
            (pathlib.Path(d) / "test_quits.py").write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            shutil.copy(pathlib.Path(__file__).parent / "run_tests.py", d)
            r = subprocess.run([sys.executable, "run_tests.py"], cwd=d, capture_output=True, text=True)
            self.assertEqual(1, r.returncode, r.stdout)
            self.assertIn("test_quits: FAILED, cannot be loaded: SystemExit", r.stdout)


class D270ReVerifyTest(unittest.TestCase):
    """D-270's re-verifier, round 1: each variant that still passed, now a finding (2 to 5; 1 in D270SignedShellTest)."""

    def test_the_handler_scan_is_linear(self):  # 2
        for text in ("dependencies.x(" * 5000, "dependencies {" * 5000, "dependencies { a(b) }\n" * 3000,
                     "dependencies { " * 3000 + "}" * 3000, "dependencies.x(" * 3000 + ")" * 3000):
            self.assertLess(least_time(lambda: (privacy_gate.dependency_problems(text, set()),
                                                privacy_gate.script_plugins(text, {})), 2.0), 2.0)
        self.assertIn("not closed", " ".join(privacy_gate.dependency_problems("dependencies { implementation(x)", set())[0]))
        self.assertIn("not closed", " ".join(privacy_gate.dependency_problems('dependencies.add("i", x', set())[0]))

    def test_other_uses_of_the_handler_fail(self):  # 3
        keys = {"ok", "\0libs"}
        for text in ('dependencies.apply { add("implementation", coord) }', "dependencies.run { }",
                     'with(dependencies) { add("implementation", coord) }', 'val d = dependencies\nd.add("implementation", coord)',
                     'project.getDependencies().add("implementation", coord)'):
            with self.subTest(text=text):
                self.assertIn("handler used in a way", " ".join(privacy_gate.dependency_problems(text, keys)[0]))
        for text in ("dependencies { implementation(libs.ok) }", 'dependencies.add("implementation", libs.ok)',
                     "// the dependencies above\n", "/* dependencies */"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.dependency_problems(text, keys)[0])

    def test_other_plugin_forms_fail(self):  # 4
        for text in ('plugins { id("$name") }', 'plugins { id("a.${x}") }', "apply<EvilPlugin>()", "apply { plugin(x) }",
                     'getPluginManager().apply("evil.p")', 'val pm = pluginManager\npm.apply("evil.p")',
                     "apply plugin: name", 'apply(plugin = "a.$x")'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.script_plugins(text, {})[1])
        for text, ids in (('apply plugin: "a.b"', ["a.b"]), ('id( "a.b")', ["a.b"]), ("Properties().apply { load(x) }", []),
                          ('pluginManager.apply("a.b")', ["a.b"])):
            with self.subTest(text=text):
                self.assertEqual((ids, []), privacy_gate.script_plugins(text, {}))

    def test_a_module_that_ends_the_run_fails(self):  # 5
        import subprocess, shutil, sys
        mods = {"test_a_setup.py": "import sys, unittest\ndef setUpModule(): sys.exit(0)\nclass A(unittest.TestCase):\n    def test_a(self): pass\n",
                "test_b_class.py": "import unittest\nclass B(unittest.TestCase):\n    @classmethod\n    def setUpClass(cls): raise SystemExit(0)\n    def test_b(self): pass\n",
                "test_c_osexit.py": "import os, unittest\nclass C(unittest.TestCase):\n    def test_c(self): os._exit(0)\n",
                "test_d_ok.py": "import unittest\nclass D(unittest.TestCase):\n    def test_d(self): pass\n"}
        with tempfile.TemporaryDirectory() as d:
            for name, text in mods.items():
                (pathlib.Path(d) / name).write_text(text, encoding="utf-8")
            shutil.copy(pathlib.Path(__file__).parent / "run_tests.py", d)
            r = subprocess.run([sys.executable, "run_tests.py"], cwd=d, capture_output=True, text=True)
            self.assertEqual(1, r.returncode, r.stdout)
            self.assertIn("test_a_setup: FAILED", r.stdout)
            self.assertIn("test_b_class: FAILED", r.stdout)
            self.assertIn("test_c_osexit: FAILED, its run ended early (exit 0)", r.stdout)
            self.assertIn("test_d_ok: OK, 1 tests", r.stdout)  # the modules after still run


class D270ReVerify2Test(unittest.TestCase):
    """D-270's re-verifier, round 2: items 1 to 5, 7, 8 and 10 fixed (6, 9 and 11 recorded)."""

    @staticmethod
    def shell(body: str) -> str:
        return f"class A {{\n    private fun SignedShell(s: S) {{\n{body}\n    }}\n}}\n"

    def test_secure_window(self):  # 2, 3, 4, 8
        for body in ("        return@SignedShell\n        SecureWindow()", "        xs.forEach { return@SignedShell }\n        SecureWindow()",
                     '        if (debug) "${SecureWindow()}"', '        val s = if (d) "${SecureWindow()}" else ""',
                     '        if (d) foo("${SecureWindow()}")', '        val s = x?.let { "${SecureWindow()}" }', '        val s = x?.f("${SecureWindow()}")',
                     "        if (x) { return }\n        SecureWindow()", "        for (i in xs) { return }\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("        for (i in xs) { if (i > 2) break }\n        SecureWindow()",
                     "        while (a) { continue }\n        SecureWindow()", "        run { return@run }\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("run {\n" * 2500 + "SecureWindow()\n" * 2500, "try {\n" * 1000 + "SecureWindow()\n" * 1000,
                     "run {\n" * 2500 + "throw x\n" * 2500, "for (i in x) {\n" * 2500 + "break\n" * 2500):
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(self.shell(body)), 2.0), 2.0)

    def test_privacy(self):  # 1, 5, 7, 10
        keys = {"ok", "\0libs"}
        for text in ("dependencies { constraints { dependencies { implementation(evil) } } }",
                     "dependencies { components { dependencies { implementation(evil) } } }"):
            with self.subTest(text=text):
                self.assertIn("inside another", " ".join(privacy_gate.dependency_problems(text, keys)[0]))
        for text in ('tasks.named("dependencies")', 'description = "Prints the dependencies"', "val s = 'dependencies'"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.dependency_problems(text, keys)[0])
        for text in ('pluginManager.withPlugin("x") { }', 'pluginManager.hasPlugin("a.b")', 'pluginManager.findPlugin("a")',
                     "// the pluginManager applies them", "/* apply { } */", 'val s = "use pluginManager"', 'val t = "apply<X>"'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.script_plugins(text, {})[1])
        for text in ("apply<X>()", 'plugins { id("$n") }', "apply { plugin(x) }", "getPluginManager()", "val pm = pluginManager"):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.script_plugins(text, {})[1])
        self.assertLess(least_time(lambda: privacy_gate.script_plugins("plugins { " * 5000 + "}" * 5000, {}), 2.0), 2.0)


class D270ReVerify3Test(unittest.TestCase):
    """D-270's re-verifier, round 3: items 1 to 4 fixed."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_3(self):
        for body in ("        fun h() = 1\n        if (x) { return }\n        SecureWindow()",  # 1
                     "        try { throw E() } finally { }\n        SecureWindow()",
                     '        fun g(a: String = "${SecureWindow()}") {}', '        class L(val a: String = "${SecureWindow()}")'):  # 4
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("        for (i in xs) { if (c) { break } }\n        SecureWindow()",):  # the flag holds for inner blocks
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("run {\n" * 2500 + "for (i in x) {\n" + "break\n" * 2500,  # 2
                     "run {\n" * 5000 + "fun f() {\n" + "return\n" * 5000, "for (i in x) {\n" * 5000 + "break\n" * 5000):
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(self.shell(body)), 2.0), 2.0)
        raw = 'val s = """a"b"""; '  # 3: a raw string with an odd count of quotes hides no code
        for text in (raw + 'with(dependencies) { implementation(v) }; val t = "z"', raw + 'val d = dependencies; val t = "z"'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.dependency_problems(text, {"\0libs"})[0])
        self.assertTrue(privacy_gate.script_plugins(raw + 'apply<X>(); val t = "z"', {})[1])
        self.assertEqual([], privacy_gate.dependency_problems('val s = """the dependencies"""', {"\0libs"})[0])


class D270ReVerify4Test(unittest.TestCase):
    """D-270's re-verifier, round 4: items 1 to 4 fixed."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_4(self):
        for body in ('        fun g(\n            a: String = "${SecureWindow()}"\n        ) {}',  # 1
                     '        class L(\n            val a: String = "${SecureWindow()}"\n        )',
                     '        constructor(\n            a: String = "${SecureWindow()}"\n        )'):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("        fun h(a: Int = 1) { if (c) { return } }\n        SecureWindow()",  # 3; round 7: fail closed
                     "        fun h(): Map<String, Int> { return m }\n        SecureWindow()",
                     "        fun h(): () -> Unit { return {} }\n        SecureWindow()", '        foo(a, "${SecureWindow()}")'):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        raw = 'val s = "' '""a""' '""; '  # a raw string ending in four quotes
        for text in (raw + 'with(dependencies) { implementation(v) }; val t = "z"',  # 2
                     "def s = '" "''a'b''" "'; def d = dependencies; def t = 'z'"):  # 4
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.dependency_problems(text, {"\0libs"})[0])
        self.assertTrue(privacy_gate.script_plugins(raw + 'apply<X>(); val t = "z"', {})[1])
        self.assertEqual([], privacy_gate.dependency_problems("def s = '" "''the dependencies''" "'", {"\0libs"})[0])


class D270ReVerify5Test(unittest.TestCase):
    """D-270's re-verifier, round 5: items 1 and 2 fixed."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_5(self):
        for body in ("        listOf(fun(a: Int) = a).forEach { return }\n        SecureWindow()",  # 1
                     "        run(fun() = 1) { throw E() }\n        SecureWindow()",
                     "        if (ok(fun() = 1)) { return }\n        SecureWindow()",
                     '        fun g(\n            a: () -> Unit = {},\n            b: String = "${SecureWindow()}"\n        ) {}',  # 2
                     '        fun g(a: String = "${x}", b: String = "${SecureWindow()}") {}'):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ("        private fun h(): Map<String, Int> { return m }\n        SecureWindow()",  # round 7: fail closed
                     "        val f = fun(): Int { return 1 }\n        SecureWindow()",
                     "        val g: () -> Int = fun(): Int { throw E() }\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))


class D270ReVerify6Test(unittest.TestCase):
    """D-270's re-verifier, round 6: an argument's `fun` over lines, and a declaration past a long default."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_6(self):
        for body in ("        listOf(\n            fun(a: Int) = a).forEach { return }\n        SecureWindow()",
                     "        if (ok(\n            fun() = 1)) { return }\n        SecureWindow()",
                     '        fun g(\n            a: String = "' + "x" * 400 + '",\n            b: String = "${SecureWindow()}"\n        ) {}'):
            with self.subTest(body=body[:60]):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        self.assertTrue(manifest_gate.signed_shell_problems(self.shell('        foo(bar(1), "${SecureWindow()}")')))  # round 7
        far = "        fun h(x: Int) = 1\n" + "        val pad = 1\n" * 30 + '        val s = "${SecureWindow()}"'
        self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(far)))  # a closed paren list is none
        for body in ('        val s = "${SecureWindow()}"\n' * 5000, "        foo(\n" * 5000 + '"${SecureWindow()}"'):
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(self.shell(body)), 2.0), 2.0)


class D270ReVerify7Test(unittest.TestCase):
    """D-270's re-verifier, round 7: a template counts in one plain form only; any exit before the call but a loop's
    break or continue makes it dead."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_7(self):
        for body in ("        foo(\n            fun() = 1, bar { return })\n        SecureWindow()",
                     '        fun g(\n            a: String = "' + "x" * 400 + '",\n            b: String = id("${SecureWindow()}")\n        ) {}',
                     '        fun g(\n            a: Int = 1\n        ): String = "${SecureWindow()}"', '        class L(a: Int) : B("${SecureWindow()}")',
                     '        class L(\n            val a: String = "${SecureWindow()}"\n        )', '        fun g() =\n            "${SecureWindow()}"',
                     '        foo("${SecureWindow()}")'):
            with self.subTest(body=body[:60]):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        for body in ('        val s = "${SecureWindow()}"', '        "${SecureWindow()}"', '        val s: String = "${SecureWindow()}"',
                     '        run {\n            val s = "${SecureWindow()}"\n        }', '        val s = "a ${SecureWindow()}"'):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))


class D270ReVerify8Test(unittest.TestCase):
    """D-270's re-verifier, round 8: a bare head's condition is matched by parentheses, however deep."""

    shell = staticmethod(D270ReVerify2Test.shell)

    def test_round_8(self):
        for body in ('        if (f(g(h())))\n            "${SecureWindow()}"', '        for (x in f(g(h(i()))))\n            "${SecureWindow()}"',
                     "        if (f(g(h())))\n            SecureWindow()", "        while (a(b(c(d(e())))))\n            SecureWindow()",
                     "        if (" + "(" * 1500 + "x" + ")" * 1500 + ")\n            SecureWindow()",
                     # round 9: the keyword far from its `(`, by blanks or a comment
                     "        if" + " " * 45 + "((((x))))\n            SecureWindow()",
                     "        if /*" + "c" * 45 + "*/ ((((x))))\n            SecureWindow()",
                     "        while\n/*" + "c" * 45 + "*/\n((((x))))\n            SecureWindow()",
                     "        for" + " " * 45 + "(i in ((((xs)))))\n            SecureWindow()",
                     "        if" + " " * 2100 + "((((x))))\n            SecureWindow()"):
            with self.subTest(body=body[:60]):
                self.assertTrue(manifest_gate.signed_shell_problems(self.shell(body)))
        self.assertEqual([], manifest_gate.signed_shell_problems(self.shell("        foo(a(b(c(d()))))\n        SecureWindow()")))
        self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(
            self.shell("        foo(a(b()))\n        SecureWindow()\n" * 5000)), 2.0), 2.0)


class D270MergedManifestTest(unittest.TestCase):
    """D-270: the privacy gate's --merged-manifest reads its file (a str from argparse once crashed read_bytes)."""

    MANIFEST = ('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><uses-permission '
                'android:name="android.permission.{}"/><application/></manifest>')

    def run_merged(self, permission: str) -> tuple:
        with tempfile.TemporaryDirectory() as d:
            merged = pathlib.Path(d) / "AndroidManifest.xml"
            merged.write_text(self.MANIFEST.format(permission), encoding="utf-8")
            return run_main(privacy_gate, {"config/allowed-permissions.txt": "android.permission.INTERNET\n"},
                            argv=("gate", "--merged-manifest", str(merged)))

    def test_allowed_passes_and_other_fails(self):
        code, out = self.run_merged("INTERNET")
        self.assertFalse(code, out)
        code, out = self.run_merged("READ_CONTACTS")
        self.assertEqual(1, code, out)
        self.assertIn("merged manifest: permission added by a library: android.permission.READ_CONTACTS", out)


if __name__ == "__main__":
    unittest.main()


class _WorkflowsAt:
    """ci_gate, its WORKFLOWS taken from the tree run_main builds (its ROOT at run time)."""
    def __init__(self, module):
        self.module = module

    def __getattr__(self, name):
        return getattr(self.module, name)

    def __setattr__(self, name, value):
        if name == "module":
            object.__setattr__(self, name, value)
        else:
            setattr(self.module, name, value)

    def main(self):
        self.module.WORKFLOWS = common.ROOT / ".github/workflows"
        return self.module.main()


class _RootAt(_WorkflowsAt):
    """palette_gate, its ROOT taken from the tree run_main builds."""
    def main(self):
        self.module.ROOT = common.ROOT
        return self.module.main()


class D271Test(unittest.TestCase):
    """D-271: the gaps D-270 recorded (a missing merged manifest, L6, L8, exits before SecureWindow(), a call wrapped in
    its own parentheses), each beside a safe twin."""

    shell = staticmethod(D270SignedShellTest.shell)

    def test_a_merged_manifest_that_cannot_be_read_is_a_clear_failure(self):
        with tempfile.TemporaryDirectory() as d:
            bad_utf8, bad_xml = pathlib.Path(d, "a.xml"), pathlib.Path(d, "b.xml")
            bad_utf8.write_bytes(b"<manifest>\xff</manifest>")
            bad_xml.write_text("<manifest><application", encoding="utf-8")
            for path, why in ((pathlib.Path(d, "missing.xml"), "cannot be read"), (bad_utf8, "UTF-8"),
                              (bad_xml, "not well-formed XML"), (pathlib.Path(d), "cannot be read")):
                with self.subTest(path=path):
                    got = manifest_gate.merged_file_problems(str(path))
                    self.assertEqual(1, len(got), got)
                    self.assertIn(why, got[0])
            good = pathlib.Path(d, "ok.xml")
            good.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application '
                            'android:allowBackup="false" android:fullBackupContent="false" '
                            'android:networkSecurityConfig="@xml/n" /></manifest>', encoding="utf-8")
            self.assertEqual([], manifest_gate.merged_file_problems(str(good)))
        # Through main: exit 1 and the message, no traceback.
        out, code = io.StringIO(), None
        saved = os.sys.argv
        os.sys.argv = ["manifest_gate.py", "--merged-manifest", "/nonexistent/merged.xml"]
        try:
            with contextlib.redirect_stdout(out):
                try:
                    manifest_gate.main()
                except SystemExit as e:
                    code = e.code
        finally:
            os.sys.argv = saved
        self.assertEqual(1, code)
        self.assertIn("merged manifest /nonexistent/merged.xml: cannot be read", out.getvalue())

    def test_l6_a_file_that_is_not_utf8_is_a_finding(self):
        import ci_gate, demo_gate
        wf = ".github/workflows/x.yml"
        saved_wf = ci_gate.WORKFLOWS
        try:
            code, out = run_main(_WorkflowsAt(ci_gate), {wf: b"on: workflow_dispatch\n# \xff\n"})
        finally:
            ci_gate.WORKFLOWS = saved_wf
        self.assertEqual(1, code)
        self.assertIn("x.yml: the gate cannot read it as UTF-8", out)
        problems = []
        with tempfile.TemporaryDirectory() as d:
            p = pathlib.Path(d, "f.txt")
            p.write_bytes(b"\xff")
            self.assertEqual("", common.text_or_problem(p, problems))
            self.assertEqual(1, len(problems))
            p.write_text("ok", encoding="utf-8")
            self.assertEqual("ok", common.text_or_problem(p, problems))
            self.assertEqual("", common.text_or_problem(pathlib.Path(d, "none"), problems))
            self.assertEqual(1, len(problems))
            self.assertTrue(common.unreadable(pathlib.Path(d, "f.txt")) is False)
        palette = palette_gate.palette
        saved = palette_gate.ROOT
        with tempfile.TemporaryDirectory() as d:
            pathlib.Path(d, "config").mkdir()
            pathlib.Path(d, "config/brand-palette.txt").write_bytes(b"#FFFFFF\n\xff\n")
            palette_gate.ROOT = pathlib.Path(d)
            try:
                found = []
                self.assertEqual(set(), palette(found))
                self.assertIn("brand-palette.txt: the gate cannot read it as UTF-8", " ".join(found))
            finally:
                palette_gate.ROOT = saved
        self.assertTrue(demo_gate.text_or_problem is common.text_or_problem)

    def test_l6_the_manifest_gates_own_files(self):
        with tempfile.TemporaryDirectory() as d:
            xml = pathlib.Path(d, "res/xml")
            xml.mkdir(parents=True)
            (xml / "n.xml").write_bytes(b"<network-security-config>\xff</network-security-config>")
            saved = manifest_gate.XML_DIR
            manifest_gate.XML_DIR = xml
            try:
                problems = []
                app = ET.fromstring('<application xmlns:android="http://schemas.android.com/apk/res/android" '
                                    'android:networkSecurityConfig="@xml/n" />')
                self.assertIsNone(manifest_gate.xml_ref(app, "networkSecurityConfig", "M", problems))
                self.assertIn("cannot read as UTF-8", " ".join(problems))
            finally:
                manifest_gate.XML_DIR = saved
        self.assertIn("not well-formed XML", manifest_gate.parsed(lambda: manifest_gate.merged_problems(""), "M")[0])

    def test_exits_before_secure_window_make_it_dead(self):
        dead = ("        TODO()\n        SecureWindow()", '        error("no")\n        SecureWindow()',
                "        exitProcess(0)\n        SecureWindow()", "        kotlin.system.exitProcess(0)\n        SecureWindow()",
                '        kotlin.error("x")\n        SecureWindow()', "        while (true) { }\n        SecureWindow()",
                "        if (x) TODO()\n        SecureWindow()", "        if (c) (\n            SecureWindow())",
                "        f(SecureWindow())", "        run { (SecureWindow()) }")
        for body in dead:
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(manifest_gate.signed_shell_problems(self.shell(body))))
        for body in ("        SecureWindow()\n        TODO()", "        val terror = 1\n        SecureWindow()",
                     "        x.error(\"y\")\n        SecureWindow()", "        while (x) { }\n        SecureWindow()",
                     "        f(a)\n        SecureWindow()", "        run { SecureWindow() }"):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))

    def test_jvm_exits_and_constant_loops_before_secure_window_make_it_dead(self):
        # #220's list (D-272): the JVM's and Android's exits, and a loop whose condition holds no name.
        for body in ("        System.exit(0)\n        SecureWindow()", "        java.lang.System.exit(0)\n        SecureWindow()",
                     "        Runtime.getRuntime().exit(0)\n        SecureWindow()",
                     "        Runtime.getRuntime().halt(1)\n        SecureWindow()", "        r.\n            exit(0)\n        SecureWindow()",
                     "        exit(0)\n        SecureWindow()", "        Process.killProcess(Process.myPid())\n        SecureWindow()",
                     "        while (!false) { }\n        SecureWindow()", "        while (true && true) { }\n        SecureWindow()",
                     "        while ((1 == 1)) { }\n        SecureWindow()", "        do { } while (!false)\n        SecureWindow()",
                     "        if (x) System.exit(0)\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(manifest_gate.signed_shell_problems(self.shell(body))))
        for body in ("        SecureWindow()\n        System.exit(0)", "        while (!x) { }\n        SecureWindow()",
                     "        while (x == 1) { }\n        SecureWindow()", "        val exitCode = 1\n        SecureWindow()",
                     "        onExit(1)\n        x.exitNow()\n        SecureWindow()", "        val halted = 0\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))

    def test_plugin_forms_d270_recorded(self):
        for text in ('project.getPlugins().apply(name)\n', 'val p = plugins\np.apply("com.x.y")\n',
                     'val p = project.plugins\np.apply("com.x.y")\n', 'project.apply {\n    plugin("com.x.y")\n}\n',
                     'apply(mapOf("plugin" to name))\n', 'val m = mapOf("plugin" to "com.x.y")\napply(m)\n',
                     "apply([plugin: 'com.x.y'])\n", 'the<DependencyHandler>().add("implementation", c)\n',
                     'fun DependencyHandler.mine() = add("implementation", c)\n', 'val p = getPlugins()\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.script_plugins(text, {})[1], text)
        for text, ids in (('project.getPlugins().apply("com.x.y")\n', ["com.x.y"]),
                          ('apply(mapOf("plugin" to "com.x.y"))\n', ["com.x.y"]),
                          ('apply(plugin = "com.x.y")\n', ["com.x.y"]), ("apply plugin: 'com.x.y'\n", ["com.x.y"]),
                          ('plugins {\n    alias(libs.plugins.x) apply false\n}\nval p = Properties().apply { }\n', None),
                          ('plugins.withType<JavaPlugin> { }\nif (plugins.hasPlugin("a")) { }\n', [])):
            with self.subTest(text=text):
                found, problems = privacy_gate.script_plugins(text, {"x": "com.x"})
                self.assertEqual([], problems)
                if ids is not None:
                    self.assertEqual(ids, found)

    def test_l6_the_palette_gate_fails_ui_text_that_is_not_utf8_but_not_a_binary_kind(self):
        ui = palette_gate.UI_ROOTS[0] if isinstance(palette_gate.UI_ROOTS, tuple) else palette_gate.UI_ROOTS
        saved = palette_gate.subprocess.run, palette_gate.ROOT
        palette_gate.subprocess.run = lambda *a, **k: type("R", (), {"returncode": 0, "stdout": ""})()
        try:
            for files, bad in (({ui + "x/a.kt": b"val c = 1 // \xff\n", ui + "x/f.ttf": b"\x00\xff"}, True),
                               ({ui + "x/a.kt": b"val c = 1\n", ui + "x/f.ttf": b"\x00\xff", ui + "x/p.png": b"\x89PNG\xff"}, False)):
                with self.subTest(files=list(files)):
                    tree = {name: (common.ROOT / name).read_bytes() for name in ("config/brand-palette.txt",
                                                                          "design/tokens/star-tokens.json")}
                    tree.update(files)
                    palette_gate.ROOT = None
                    code, out = run_main(_RootAt(palette_gate), tree)
                    self.assertEqual(bad, "a.kt: the gate cannot read it as UTF-8" in out, out)
                    self.assertNotIn(".ttf", out)
                    self.assertNotIn(".png", out)
        finally:
            palette_gate.subprocess.run, palette_gate.ROOT = saved


    def test_review_l6_each_gates_main_reads_its_files_strictly(self):
        # Manifest: a malformed main manifest and a MainActivity that is not UTF-8, through main.
        with tempfile.TemporaryDirectory() as d:
            bad_xml, bad_kt = pathlib.Path(d, "AndroidManifest.xml"), pathlib.Path(d, "MainActivity.kt")
            bad_xml.write_text("<manifest><application", encoding="utf-8")
            bad_kt.write_bytes(b"fun SignedShell() { SecureWindow() } // \xff\n")
            for attr, path, why in (("MAIN", bad_xml, "not well-formed XML"), ("MAIN_ACTIVITY", bad_kt, "cannot read it as UTF-8")):
                with self.subTest(attr=attr):
                    saved, saved_argv = getattr(manifest_gate, attr), os.sys.argv
                    setattr(manifest_gate, attr, path)
                    os.sys.argv, out, code = ["manifest_gate.py"], io.StringIO(), None
                    try:
                        with contextlib.redirect_stdout(out):
                            try:
                                manifest_gate.main()
                            except SystemExit as e:
                                code = e.code
                    finally:
                        setattr(manifest_gate, attr, saved)
                        os.sys.argv = saved_argv
                    self.assertEqual(1, code)
                    self.assertIn(why, out.getvalue())
        # OSV: a shipped lockfile that is not UTF-8 stops the gate with a message.
        with tempfile.TemporaryDirectory() as d:
            for name in osv_gate.SHIPPED:
                (pathlib.Path(d) / name).parent.mkdir(parents=True, exist_ok=True)
                (pathlib.Path(d) / name).write_bytes(b"a:b:1=releaseRuntimeClasspath\n\xff\n")
            saved = osv_gate.ROOT
            osv_gate.ROOT = pathlib.Path(d)
            try:
                with self.assertRaises(SystemExit) as e:
                    osv_gate.shipped_by_lockfile()
                self.assertIn("cannot read it as UTF-8", str(e.exception.code))
            finally:
                osv_gate.ROOT = saved
        # Palette: main fails a brand palette that is not UTF-8.
        saved = palette_gate.subprocess.run, palette_gate.ROOT
        palette_gate.subprocess.run = lambda *a, **k: type("R", (), {"returncode": 0, "stdout": ""})()
        try:
            for name, data in (("config/brand-palette.txt", b"#FFFFFF\n\xff\n"), ("design/tokens/star-tokens.json", b"{\xff}")):
                with self.subTest(name=name):
                    tree = {n: (common.ROOT / n).read_bytes() for n in ("config/brand-palette.txt", "design/tokens/star-tokens.json")}
                    tree[name] = data
                    code, out = run_main(_RootAt(palette_gate), tree)
                    self.assertEqual(1, code)
                    self.assertIn(name.rsplit("/", 1)[1] + ": the gate cannot read it as UTF-8", out)
        finally:
            palette_gate.subprocess.run, palette_gate.ROOT = saved
        # Demo: a screenshot test that is not UTF-8 (written beside the real ones, not tracked, removed after).
        import demo_gate
        shot = common.ROOT / demo_gate.SHOTS / "ZzD271NotUtf8Test.kt"
        saved = demo_gate.tracked_files
        shot.write_bytes(b"val t = \"Ayla\" // \xff\n")
        demo_gate.tracked_files = lambda: saved() + [shot]
        out, code = io.StringIO(), None
        try:
            with contextlib.redirect_stdout(out):
                try:
                    demo_gate.main()
                except SystemExit as e:
                    code = e.code
        finally:
            demo_gate.tracked_files = saved
            shot.unlink()
        self.assertEqual(1, code)
        self.assertIn("ZzD271NotUtf8Test.kt: the gate cannot read it as UTF-8", out.getvalue())

    def test_review_plugin_forms_after_a_receiver(self):
        for text in ('project.apply(mapOf("plugin" to "com.evil"))\n', 'rootProject.apply(mapOf("plugin" to name))\n',
                     'project.apply(mutableMapOf("plugin" to "com.evil"))\n', 'project.apply {\n    from("x.gradle")\n}\n'):
            with self.subTest(text=text):
                found, problems = privacy_gate.script_plugins(text, {})
                self.assertTrue(problems or found == ["com.evil"], (found, problems))
        self.assertEqual((["com.evil"], []), privacy_gate.script_plugins('project.apply(mapOf("plugin" to "com.evil"))\n', {}))
        self.assertTrue(privacy_gate.script_plugins('project.apply(mutableMapOf("plugin" to "com.evil"))\n', {})[1])
        self.assertTrue(privacy_gate.script_plugins('project.apply {\n    from("x.gradle")\n}\n', {})[1])
        self.assertEqual(1, len(privacy_gate.script_plugins("plugins.apply(name)\n", {})[1]))
        self.assertTrue(common.is_test_set("androidHostTest") and common.is_test_set("androidDeviceTest"))

    def test_reverify_round_1(self):
        for text in ('project(":app").apply { from("https://evil.example/x.gradle") }\n',
                     'getRootProject().apply { from("https://evil.example/x.gradle") }\n',
                     'subprojects { p -> p.apply { from("https://evil.example/x.gradle") } }\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)))
        for text in ("android { defaultConfig { it.apply { minSdk = 1 } } }\n", "this.apply { }\n",
                     'tasks.register<Copy>("c") { from("src/x") }\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.script_plugins(text, {})[1])
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        # The palette gate fails a missing tokens file with a message (it was a KeyError).
        saved = palette_gate.subprocess.run, palette_gate.ROOT
        palette_gate.subprocess.run = lambda *a, **k: type("R", (), {"returncode": 0, "stdout": ""})()
        try:
            code, out = run_main(_RootAt(palette_gate), {"config/brand-palette.txt": (common.ROOT / "config/brand-palette.txt").read_bytes()})
        finally:
            palette_gate.subprocess.run, palette_gate.ROOT = saved
        self.assertEqual(1, code)
        self.assertIn("star-tokens.json is missing or empty", out)

    def test_reverify_round_2(self):
        for text in ('project(":app").apply { this.from("https://evil/x.gradle") }\n', 'this.apply { from("""https://evil/x""") }\n',
                     'p.apply { from(uri("https://evil/x")) }\n', 'p.apply { from("HTTPS://evil/x") }\n', 'p.apply { from("$s://evil/x") }\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)))
        self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code('tasks.register<Copy>("c") { from("src/x") }\n')))


class D272ReadingsTest(unittest.TestCase):
    """D-272: the readings items of #220's list."""

    shell = staticmethod(D270SignedShellTest.shell)

    def test_a_script_applied_must_come_from_a_fixed_local_path(self):
        # `from(u)`, `apply(from = ...)` with `uri(...)`, a raw string, a template or another scheme, an escaped or
        # computed scheme; and a copy's local `from(uri("src"))` or raw string no longer a finding.
        for text in ('apply(from = "https://evil/x.gradle")\n',
                     'apply from: "https://evil/x.gradle"\n',
                     "apply from: 'http://e/x'\n",
                     'apply(from = uri("https://e/x"))\n',
                     'apply(from = """https://e/x""")\n',
                     'apply(from = "$s://e/x")\n',
                     'apply(from = "ftp://e/x")\n',
                     'apply(from = u)\n',
                     'apply(from = "gradle/$x.gradle")\n',
                     'p.apply { from(u) }\n',
                     'project(":a").apply { this.from(u) }\n',
                     'p.apply {\n    from(uri("src/x"))\n}\n',
                     'p.apply { from("""x.gradle""") }\n',
                     'p.apply { from("HTTPS://e/x") }\n',
                     'tasks.register<Copy>("c") { from("ht\\u0074ps://e/x") }\n',
                     'tasks.register<Copy>("c") { from("https:" + "//e/x") }\n',
                     'tasks.register<Copy>("c") { from(s + "://e/x") }\n',
                     'tasks.register<Copy>("c") { from("https\\u003A//e/x") }\n',
                     'tasks.register<Copy>("c") { from(uri("https://e/x")) }\n',
                     'apply(from = "a\\u002Fb")\n',
                     'p.apply { from("https://e/x") }\n',
                     'apply(from = "jar:file:/x!/y")\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ('apply(from = "gradle/x.gradle")\n', 'apply(from = "x.gradle", to = t)\n',
                     "apply from: 'gradle/x.gradle'\n",
                     'apply(from = file("gradle/x.gradle"))\n',
                     'apply(from = rootProject.file("gradle/x.gradle"))\n',
                     'p.apply { from("gradle/x.gradle") }\n',
                     'tasks.register<Copy>("c") { from("src/x") }\n',
                     'tasks.register<Copy>("c") { from(uri("src/x")) }\n',
                     'tasks.register<Copy>("c") { from("""src/x""") }\n',
                     'tasks.register<Copy>("c") { from(file) }\n',
                     'tasks.register<Copy>("c") { from(layout.buildDirectory.dir("x")) }\n',
                     'android { defaultConfig { it.apply { minSdk = 1 } } }\n',
                     'tasks.register<Copy>("c") { from("$dir/x") }\n',
                     'val from = 1\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        # A `)` or a newline in a string ends no argument.
        self.assertEqual('"a)b"', privacy_gate._argument('"a)b") + 1', 0, paren=True))
        self.assertEqual('"""a)b""" + f(x)', privacy_gate._argument('"""a)b""" + f(x)) + 1', 0, paren=True))
        self.assertEqual("'a\\'b'", privacy_gate._argument("'a\\'b')", 0, paren=True))
        self.assertEqual("'x'", privacy_gate._argument("'x'\nnext", 0, paren=False))
        self.assertEqual("'x'", privacy_gate._argument("'x')", 0, paren=False)[:3])
        # In the gate: the copy's URL hidden after a `)` in a string is read.
        self.assertTrue(privacy_gate.remote_script('tasks.register<Copy>("c") { from("a)" + "https://e/x") }\n'))

    def test_a_tokens_value_of_another_shape_is_a_finding(self):
        # #220's list: a tokens JSON value that is not an object crashed the gate (a TypeError or KeyError).
        ok = {"color": {"a": "#ffffff"}, "tags": {"t": {"bg": "#000000"}}, "themes": {"x": {"p": "#111111"}},
              "darkColor": {"b": "#222222"}, "accents": {"f": {"a": "#333333"}}}
        problems = []
        self.assertEqual(["#FFFFFF", "#222222", "#000000", "#111111", "#333333"], palette_gate.token_colours(ok, problems))
        self.assertEqual([], problems)
        for tokens, word in (([], "not a JSON object"), ("x", "not a JSON object"), (1, "not a JSON object"),
                             ({**ok, "color": ["#fff"]}, "color is not an object"),
                             ({**ok, "tags": {"t": "#fff"}}, "tags.t is not an object"),
                             ({**ok, "themes": {"x": {"p": 1}}}, "themes.x.p is not a colour text"),
                             ({**ok, "color": {"a": None}}, "color.a is not a colour text"),
                             ({**ok, "darkColor": "x"}, "darkColor is not an object"),
                             ({**ok, "accents": {"f": ["#fff"]}}, "accents.f is not an object"),
                             ({k: v for k, v in ok.items() if k != "themes"}, "themes is missing")):
            with self.subTest(tokens=tokens):
                problems = []
                palette_gate.token_colours(tokens, problems)
                self.assertIn(word, " ".join(problems))
        # What can be read is still read; an optional section may be missing.
        problems = []
        self.assertIn("#111111", palette_gate.token_colours({**ok, "color": [1]}, problems))
        self.assertEqual(["#FFFFFF", "#000000", "#111111"], palette_gate.token_colours(
            {k: v for k, v in ok.items() if k not in ("darkColor", "accents")}, problems := []))
        self.assertEqual([], problems)
        # In the gate: a clear message and exit 1, also for text that is not JSON.
        saved = palette_gate.subprocess.run, palette_gate.ROOT
        palette_gate.subprocess.run = lambda *a, **k: type("R", (), {"returncode": 0, "stdout": ""})()
        palette = {"config/brand-palette.txt": (common.ROOT / "config/brand-palette.txt").read_bytes()}
        try:
            for text, word in (("[1]", "not a JSON object"), ("{nope", "is not JSON"), ('{"color": 1}', "color is not an object")):
                with self.subTest(text=text):
                    code, out = run_main(_RootAt(palette_gate), {**palette, "design/tokens/star-tokens.json": text})
                    self.assertEqual(1, code)
                    self.assertIn(word, out)
        finally:
            palette_gate.subprocess.run, palette_gate.ROOT = saved

    def test_review_1_scripts_applied(self):
        # Cold review 1: a block given to `apply(`, a `}` in a string, named arguments in any order, Groovy's `from 'x'`;
        # a scheme joined from literals or any other scheme (two mutants survived without these).
        for text in ('apply({ from(uri(u)) })\n',
                     'apply(Action { from(uri(u)) })\n',
                     'apply({ from("""$u""") })\n',
                     'apply {\n    val s = "}"\n    from(uri(u))\n}\n',
                     'apply(plugin = "java", from = "https://x.y/a.gradle")\n',
                     'apply(to = project, from = u)\n',
                     "apply plugin: 'java', from: 'https://x.y/a.gradle'\n",
                     "p.apply { from 'https://e/x' }\n",
                     "p.apply {\n    from 'x' + u\n}\n",
                     'apply(Action<ObjectConfigurationAction> { from(u) })\n',
                     'tasks.register<Copy>("c") { from("ht" + "tps:/" + "/x.y") }\n',
                     'tasks.register<Copy>("c") { from("jar:file:x.gradle") }\n',
                     'tasks.register<Copy>("c") { from("data:text/plain,x") }\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ("p.apply { from 'gradle/x.gradle' }\n",
                     'apply(plugin = "java")\n',
                     'apply {\n    val s = "}"\n    from("gradle/x.gradle")\n}\n',
                     'tasks.register<Copy>("c") { from("src/x") }\n',
                     'tasks.register<Copy>("c") { from "src/x" }\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        self.assertEqual("'x' ", privacy_gate._argument("'x' }", 0, paren=False))
        self.assertEqual('a " " b """ """ \'  \'', privacy_gate.strings_blank('a "}" b """{""" \'\\}\''))

    def test_review_1_exits_and_loops(self):
        for body in ('        while ("" == "") { }\n        SecureWindow()', "        while ('a' == 'a') { }\n        SecureWindow()",
                     "        while (1L == 1L) { }\n        SecureWindow()", "        while (0x1 == 0x1) { }\n        SecureWindow()",
                     "        while (1 in 0..2) { }\n        SecureWindow()", "        System.`exit`(0)\n        SecureWindow()",
                     "        kotlin.system.`exitProcess`(0)\n        SecureWindow()", "        check(false)\n        SecureWindow()",
                     "        require(false)\n        SecureWindow()", "        Process.sendSignal(p, 9)\n        SecureWindow()",
                     "        `TODO`()\n        SecureWindow()"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(manifest_gate.signed_shell_problems(self.shell(body))))
        for body in ("        while (x in 0..2) { }\n        SecureWindow()", "        while (i < 10) { }\n        SecureWindow()",
                     "        check(x)\n        SecureWindow()", '        val s = "`exit`("\n        SecureWindow()',
                     "        `my fun`(0)\n        SecureWindow()", '        while (s == "") { }\n        SecureWindow()'):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell(body)))

    def test_review_1_tokens_null_or_too_deep(self):
        saved = palette_gate.subprocess.run, palette_gate.ROOT
        palette_gate.subprocess.run = lambda *a, **k: type("R", (), {"returncode": 0, "stdout": ""})()
        palette = {"config/brand-palette.txt": (common.ROOT / "config/brand-palette.txt").read_bytes()}
        try:
            for text, word in (("null", "not a JSON object"), ("[" * 100000, "is not JSON")):
                with self.subTest(text=text[:10]):
                    code, out = run_main(_RootAt(palette_gate), {**palette, "design/tokens/star-tokens.json": text})
                    self.assertEqual(1, code)
                    self.assertIn(word, out)
        finally:
            palette_gate.subprocess.run, palette_gate.ROOT = saved

    def test_reverify_1_every_from_in_an_apply_statement(self):
        # Re-verifier 1: `from` after a newline, in any argument place, in any lambda or object given to `apply(`, a
        # map's `"from" to`, Groovy's `from u`, a `}` in a template's code; a `from` the gate cannot read fails.
        for text in ('apply(\n  from = "https://x/a.gradle"\n)\n',
                     "apply(\n  from: 'https://x/a.gradle'\n)\n",
                     'apply(\n  from = u)\n',
                     'apply(closureOf<ObjectConfigurationAction> { from(uri(u)) })\n',
                     'apply(action = { from(uri(u)) })\n',
                     'apply(object : Action<ObjectConfigurationAction> { override fun execute(a: ObjectConfigurationAction) { a.from(uri(u)) } })\n',
                     'apply(closureOf<ObjectConfigurationAction> { from("""$u""") })\n',
                     'apply(closureOf<ObjectConfigurationAction> { from(uri("jar:file:x.jar!/a.gradle")) })\n',
                     'tasks.register<Copy>("c") { from(uri("data:x")) }\n',
                     'apply(\n  plugin = "java",\n  from = "https://x"\n)\n',
                     "apply plugin: 'java',\n      from: 'https://x/a.gradle'\n",
                     'apply(to = f(a), from = u)\n',
                     'apply(plugin = "a(b)", from = u)\n',
                     'apply(mapOf("plugin" to "j", "from" to u))\n',
                     'project.apply(mapOf("from" to u))\n',
                     'apply { from u }\n',
                     'apply {\n val s = "${"}"}"\n from(u) }\n',
                     'p.apply {\n    from\n    (u)\n}\n',
                     'apply { val f = from; f(u) }\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ('apply(\n  from = "gradle/x.gradle"\n)\n',
                     'apply(plugin = "java")\n',
                     'apply {\n    val s = "${"}"}"\n    from("gradle/x.gradle")\n}\n',
                     'tasks.register<Copy>("c") { from("src/x") }\n',
                     'tasks.register<Copy>("c") { from(file) }\n',
                     'apply(mapOf("plugin" to "j", "from" to "gradle/x.gradle"))\n',
                     'apply { description = "copied from x" }\n',
                     'android { defaultConfig { it.apply { minSdk = 1 } } }\n',
                     'apply plugin: \'java\'\ntasks.register<Copy>("c") { from(file) }\n',
                     'x.apply { a = 1 }\nfrom(file)\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        self.assertEqual('"${" "}" " "', privacy_gate.strings_blank('"${"}"}" "}"'))
        self.assertEqual('"   " \'  \'', privacy_gate.strings_blank('"\\"}" \'\\}\''))

    def test_reverify_1_exits(self):
        for body in ('check(false, { "m" })', 'check(value = false)', 'kotlin.check(false)', 'kotlin.require(false)', '`check`(false)',
                     '`require`(false)', 'checkNotNull(null)', 'requireNotNull(null)', 'check(!true)', 'check(1 == 2)',
                     'while (null == null) { }', 'while (1e3 > 0) { }', 'while (true or true) { }', 'while (true and true) { }',
                     'while (1 in 0 until 3) { }', 'Os.kill(Os.getpid(), 9)', '`kotlin`.error("x")', 'kotlin.`system`.exitProcess(0)'):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for body in ('check(x)', 'check(x == 1)', 'checkNotNull(x)', 'while (i until 3 == x) { }', 'val killed = 1',
                     'require(ok) { "m" }', 'requireNotNull(v, { "m" })', 'checkNotNull(nullable)'):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()")))

    def test_reverify_2_exits_and_cost(self):
        for body in ('check(1 shl 2 == 3)', 'check(1 ushr 1 == 9)', 'checkNotNull((null))', 'checkNotNull(null as String?)', 'null!!',
                     '(null as String?)!!', '((null))!!', 'f(null!!)', 'requireNotNull(value = null)'):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for body in ('checkNotNull(nullable)', 'x!!', 'check(a shl 2 == 3)', 'val y = nullable!!', 'notnull!!'):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()")))
        # A long comment after `check(` (blanked to spaces) backtracked: 32k blanks took 38 s.
        for lead in ("check(", "require(", "check(value = ", "checkNotNull(", "x = ("):
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(
                self.shell("        " + lead + "/*" + " " * 32000 + "*/ x)\n        SecureWindow()")), 1.5), 1.5, lead)

    def test_reverify_2_remote_script_is_linear(self):
        for text in ('from("src/a")\n' * 4000, 'apply { from("a.gradle") }\n' * 4000, "apply(\n" * 4000, "apply {" * 4000 + "}" * 4000):
            self.assertLess(least_time(lambda: privacy_gate.remote_script(privacy_gate.script_code(text)), 1.5), 1.5, text[:20])
        self.assertTrue(privacy_gate.remote_script("apply {" * 50 + 'from(u)' + "}" * 50))

    def test_reverify_3(self):
        # A brace in a template's code blanked the rest of the file; a value given to `apply(` is the plugin reader's.
        for text in ('val t = "${a.map { it }}"\napply from: "https://e/x"\n', 'val t = "${a.map { it }}"\np.apply { from("https://e/x") }\n',
                     'val t = """${f { 1 }}"""\napply(from = "https://e/x")\n', 'apply plugin: "j",\n   from: u\n',
                     'apply(from = f("a" (' + "x" * 3000, 'apply(from = file(' + '"a", ' * 600 + '"b"))\n'):
            with self.subTest(text=text[:40]):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        self.assertEqual([], privacy_gate.remote_script('val t = "${a.map { it }}"\napply(from = "gradle/x.gradle")\n'))
        self.assertTrue(privacy_gate.script_plugins("val a = Action<ObjectConfigurationAction> { from(uri(u)) }\napply(a)\n", {})[1])
        for text in ("apply from: u,\n" * 8000, "apply x,\n" * 8000, 'from("a" (' * 8000):
            self.assertLess(least_time(lambda: privacy_gate.remote_script(privacy_gate.script_code(text)), 1.5), 1.5, text[:20])
        for body in ("checkNotNull(null as List<String>?)", "(null as Map<String, Int>?)!!", "checkNotNull(null as? String)"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for lead in ("val y = null as /*" + " " * 32000 + "*/ String?", "val y = null as" + "\n" * 32000 + " String?"):
            self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(
                self.shell("        " + lead + "\n        SecureWindow()")), 1.5), 1.5)

    def test_reverify_4(self):
        for text in ('apply plugin: "java",\n\n  from: "https://e.com/x"\n', 'apply plugin: "java",\n// c\n  from: "https://e.com/x"\n',
                     'apply plugin: "java",\n/* c */\n  from: "https://e.com/x"\n', 'apply plugin: "j",   \n\t\n from: "https://e.com/x"\n',
                     'apply(\n  from = "a" +\n    "https://x"\n)\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ("apply from: 'a.gradle'\n\ndependencies {\n implementation 'x:y:1'\n}\n", 'apply from: "a.gradle"\napply from: "b.gradle"\n',
                     'tasks.register<Copy>("c") {\n  from(files(' + ", ".join('"src/d%d/file.txt"' % i for i in range(120)) + '))\n}\n',
                     "apply plugin: 'java'\n\nfrom: 'https://x'\n"):
            with self.subTest(text=text[:40]):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        self.assertLess(least_time(lambda: privacy_gate.remote_script(privacy_gate.script_code('apply from: "a.gradle"\n' * 16000)), 1.5), 1.5)
        self.assertIn("must call SecureWindow()", " ".join(manifest_gate.signed_shell_problems(
            self.shell("        checkNotNull(null as?String)\n        SecureWindow()"))))

    def test_reverify_5(self):
        # F1: a value that goes on past its line, in any spelling (round 5: the reader ended an argument at its line).
        u = '"https://e.com/x.gradle"'
        bad = ['apply(from = ""\n  + ' + u + ')\n', 'apply(from = ""\n  .plus(' + u + '))\n',
               'apply(from = ""\n  ?.plus(' + u + '))\n', 'apply(from = ""\n  .let { ' + u + ' })\n',
               'apply(from = ""\n  .ifEmpty { ' + u + ' })\n', 'apply(from = "a.gradle"\n  .replace("a.gradle", ' + u + '))\n',
               'apply(from = "" // c\n  + ' + u + ')\n', 'apply(from = "" /* c */\n  + ' + u + ')\n',
               'apply(from = ""\n\n  + ' + u + ')\n', 'project.apply(from = ""\n  + ' + u + ')\n',
               'apply<T>(from = ""\n  + ' + u + ')\n', 'apply(mapOf("from" to ""\n  + ' + u + '))\n',
               "apply(from: ''\n  + 'https://e.com/x.gradle')\n", "apply(from: ''\n  .plus('https://e.com/x.gradle'))\n",
               'apply(from = ""\n  to "x")\n', 'apply(from = "a" + ' + u + ')\n', 'apply(from = "a".plus(' + u + '))\n',
               'apply(from = file("a")\n  .resolve(' + u + '))\n', "apply from: 'a.gradle'\n  .plus('https://e/x')\n",
               "apply from: 'a.gradle'\n  + 'https://e/x'\n", 'subprojects {\n  apply(from = ""\n    + ' + u + ')\n}\n',
               # F6: a backticked `apply`.
               '`apply`(\n  from = "https://e.com/x.gradle"\n)\n', '`apply`(from = u)\n',
               # Groovy `apply "from": u` (D-272's list for D-273).
               'apply "from": u\n', "apply 'from': 'https://e/x'\n", "apply([from: ''\n  u])\n",
               # F2, F4: a copy's source read whole, over lines, with no window.
               'tasks.register<Copy>("c") {\n  from(\n    "https://e.com/x"\n  )\n}\n',
               'tasks.register<Copy>("c") {\n  from(\n    uri("https://e.com/x")\n  )\n}\n',
               'tasks.register<Copy>("c") {\n  from("src"\n    + "https://e.com/x")\n}\n',
               'tasks.register<Copy>("c") { from(files(' + ', '.join(['"a"'] * 500) + ', "https://e.com/x")) }\n',
               'tasks.register<Copy>("c") { from(from("a"), "https://e.com/x") }\n']
        for text in bad:
            with self.subTest(text=text[:60]):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        # F3: a value on a later line is a finding that shows its text.
        for text in ('apply(\n  from =\n    "gradle/local.gradle"\n)\n', 'apply(from =\n  file("a.gradle"))\n',
                     'apply(from\n = "a.gradle")\n', 'apply(from(\n "a.gradle"))\n', 'apply(mapOf("from" to\n "a.gradle"))\n'):
            with self.subTest(text=text):
                found = privacy_gate.remote_script(privacy_gate.script_code(text))
                self.assertEqual(1, len(found), text)
                self.assertIn(".gradle\"", found[0])
        # The exact local forms pass (and F8: two on one line).
        for text in ('apply(from = "gradle/local.gradle")\n', 'apply(from = file("a.gradle"))\n',
                     'apply(from = project.file("a.gradle"))\n', 'apply(from = rootProject . file( "a.gradle" ) )\n',
                     "apply from: 'a.gradle'; apply from: 'b.gradle'\n", 'apply(from = "a.gradle",\n  to = x)\n',
                     'apply {\n  from("a.gradle")\n}\n', "apply {\n from 'a.gradle'\n}\n", 'apply(mapOf("from" to "a.gradle"))\n',
                     'apply(from = "a.gradle"\n)\n', 'apply(from = "a.gradle"\n  , to = x)\n', 'apply from: "a.gradle"\n\n// c\napply from: "b.gradle"\n',
                     "apply from: 'a.gradle'\n", "apply from: 'a.gradle'", "apply(from: 'a.gradle')\n",
                     "apply {\n from 'a.gradle'\n from 'b.gradle'\n}\n", "apply from: 'a.gradle'\n'x'\n",
                     'apply(\n  from = "a.gradle"\n)\n', 'apply("from": "a.gradle")\n', "apply(from = '')\n",
                     "subprojects {\n  apply from: 'a.gradle'\n}\n", 'tasks.register<Copy>("c") { from("src/x") }\n',
                     'tasks.register<Copy>("c") {\n  from(\n    "src/x"\n  )\n}\n', 'apply(plugin = "from\' to x")\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        # F5: nested `from(` is read in one pass.
        for text in ('tasks.register<Copy>("c") { ' + 'from(' * 40000 + '"a"' + ')' * 40000 + ' }\n', 'from(' * 40000):
            self.assertLess(least_time(lambda: privacy_gate.remote_script(privacy_gate.script_code(text)), 1.5), 1.5)
        # F7, F9: `null` cast in any spelling, then `!!` or a not-null check, leaves before SecureWindow().
        for body in ("(null as?T)!!", "(null as? T)!!", "null as (String?)!!", "checkNotNull(null as (String?))",
                     "checkNotNull(null as?(String))", "checkNotNull(null as?`String`)", "(null as `T`)!!",
                     "checkNotNull(null as\tString?)", "checkNotNull(null as(String))"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for body in ("val assertion = null\n        checkNotNull(assertion)", "checkNotNull(nullable as String?)"):
            with self.subTest(body=body):
                self.assertNotIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))

    def test_cold_review_5(self):
        u = '"https://evil/x.gradle"'
        # Strings read one way by both scanners: a template holding `"//"`, a raw string ending in four quotes, Groovy's
        # `'''`, a slashy string (a one-quote string ends at its line), a template's close.
        for text in ('val s = "${"//"}"\napply(from = ' + u + ')\nval z = ""\n', 'val q = """a""""\napply(from = ' + u + ')\nval z = ""\n',
                     "def x = '''it's'''\napply from: 'https://evil/x.gradle'\ndef y = ''\n",
                     "def r = /it's/\napply from: 'https://evil/x.gradle'\ndef y = ''\n",
                     'val s = "${"/*"}"\napply(from = ' + u + ')\nval z = "*/"\n', 'val s = "${f("}")}"\napply(from = ' + u + ')\n',
                     "def x = '''a\\'''b'''\napply from: 'https://evil/x.gradle'\ndef y = ''\n",
                     # a Groovy statement given a value; `apply` by another name
                     "def m = [from: 'https://e']\napply m\n", 'def c = { from u }\napply c\n', "apply 'x'\n", 'apply [from: u]\n',
                     'import org.gradle.kotlin.dsl.apply as ap\nap(from = ' + u + ')\n', 'import org.gradle.kotlin.dsl.`apply` as ap\n',
                     "project.'apply'(from: 'https://e')\n", 'project."apply"(from: "https://e")\n',
                     "project.invokeMethod('apply', [from: 'https://e'])\n",
                     # a Groovy copy's `from 'x'` after another on its line
                     "copy { from 'a' + from 'https://e/x' }\n", 'val q = """a""""; apply(from = "https://e/x")\n',
                     "def x = '''it's'''; apply from: 'https://e/x'\n", 'val t = """${apply(from = "https://e/x")}"""\n',
                     'apply [m]\n'):
            with self.subTest(text=text[:50]):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ('val s = "${"//"}"\napply(from = "a.gradle")\n', 'val q = """a""""\napply(from = "a.gradle")\n',
                     "plugins {\n  id 'x' version '1' apply false\n}\n", 'plugins {\n  id("x") version "1" apply false\n}\n',
                     "apply plugin: 'java'\n", 'apply "plugin": "java"\n', 'val t = x.apply\n', 'println("import a.apply as b")\n',
                     'val s = "a.\'apply\'"\n', 'val c = """\n  "x"\n"""\napply(from = "a.gradle")\n'):
            with self.subTest(text=text[:50]):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))
        self.assertEqual('a = "//" ', privacy_gate.script_code('a = "//" // c'.replace("// c", "//  ")).rstrip() + " ")
        self.assertEqual('"${"  "}"', privacy_gate.strings_blank('"${"//"}"'))
        self.assertEqual('x  \ny', privacy_gate.script_code('x//\ny'))
        for text in ('from "a" + ' * 20000, "from '" * 40000, "apply<" * 40000, '"""' * 60000, "apply a: 1, " * 20000, "apply a: 1,\n" * 20000, "apply a: 1 " * 20000, "apply a: 1, (k): 1, " * 15000, '"${' * 50000):
            # D-275: the best of five timings, inputs and bound unchanged; D-320: the shared helper, its tries spaced
            self.assertLess(least_time(lambda: privacy_gate.remote_script(privacy_gate.script_code(text)), 1.5), 1.5, text[:12])
        # A null cast to any type, a typed not-null check; a hex literal read one way.
        for body in ("checkNotNull(null as (() -> Unit)?)", "(null as (() -> Unit)?)!!", "checkNotNull(null as Map<String, (Int) -> Unit>?)",
                     "checkNotNull(null as String? as Any?)", "(null as String? as Any?)!!", "checkNotNull<String>(null)",
                     "checkNotNull<Map<String, Int>>(null)", "(null as\n            String?)!!", "check(0x1f == 0x1F)", "check(0x1L == 1L)"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        # D-273: every cast of `null` is read as an exit, so `(null as String?) ?: x!!` is one (accepted, fail closed).
        for body in ("checkNotNull(nullable as String?)", "val x = (y as String?)!!", "checkNotNull<String>(x)"):
            with self.subTest(body=body):
                self.assertNotIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        self.assertLess(least_time(lambda: manifest_gate.signed_shell_problems(
            self.shell("        check(" + "0x1f + " * 26 + "y == 1)\n        SecureWindow()")), 1.5), 1.5)

    def test_reverify_6(self):
        # A backtick name is code, whatever quotes it holds; a Groovy apply's arguments only by plain names.
        for text in ('val `x\nval s = "`"; apply(from = "https://e")\n', 'val `a"""` = 1\napply(from = u)\n', 'val `c"` = 1; apply(from = u)\n', "val `b'''` = 1\napply(from = u)\n",
                     'apply "$k": u\n', 'apply *:m\n', "apply plugin: 'java', (k): u\n", "apply plugin: 'java', *:m\n",
                     "apply plugin: 'java', \"${k}\": u\n", "apply a: /it's/, (k): 'u'\n", 'apply a: /"/, (k): \'u\'\n',
                     "apply a: $/it's/$, (k): 'u'\n", "apply a: /it's/, *: m\n", 'apply a: /"/, "$k": \'u\'\n',
                     "apply from: 'a.gradle', b: /'/, (k): 'u'\n", 'apply plugin: "java", k: "a, (b)"\n'):
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.remote_script(privacy_gate.script_code(text)), text)
        for text in ("apply plugin: 'java'\n", "apply plugin: 'java', from: 'a.gradle'\n", 'val `my name` = 1\napply(from = "a.gradle")\n',
                     'val x = "`"\napply(from = "a.gradle")\n', 'val `x\nval y = "`"\napply(from = "a.gradle")\n',
                     'apply "plugin": "java"\n', 'apply plugin: "java", "k": "$v"\n'):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.remote_script(privacy_gate.script_code(text)))


class D273ReadingsTest(unittest.TestCase):
    """D-273: the gates' items left by D-272: Groovy strings read by the file's language, slashy strings fail closed,
    `apply` by a computed name, and the SecureWindow flow cases."""

    shell = staticmethod(D270SignedShellTest.shell)

    @staticmethod
    def remote(text: str, lang: str = "groovy") -> list:
        return privacy_gate.remote_script(privacy_gate.script_code(text, lang), lang)

    def test_strings_are_read_by_the_files_language(self):
        self.assertEqual(["groovy", "groovy", "java", "kotlin", "kotlin", "kotlin"],
                         [privacy_gate.script_lang(n) for n in ("build.gradle", "x.groovy", "X.java", "build.gradle.kts", "X.kt", "x")])
        # A `\"` in a Groovy or Java `"""` string is text; in a Kotlin raw string it ends the string.
        tq = 'def x = """\\"""\n/*"""\napply from: \'https://e/x\'\n// */\n'
        self.assertTrue(self.remote(tq))
        self.assertTrue(self.remote(tq, "java"))
        self.assertEqual([], self.remote(tq, "kotlin"))  # Kotlin: `/*` opens a comment there, the apply never runs
        self.assertEqual('x = """         """ + z', privacy_gate.strings_blank('x = """\\""" + y """ + z', "groovy"))
        self.assertEqual('x = """ """ + y """    ', privacy_gate.strings_blank('x = """\\""" + y """ + z', "kotlin"))
        # Java has no templates: `"${"` is a whole string.
        self.assertEqual('a = "  "; b = " "', privacy_gate.strings_blank('a = "${"; b = "x"', "java"))
        self.assertEqual('a = "${"      "x"', privacy_gate.strings_blank('a = "${"; b = "x"', "kotlin"))

    SLASHY = ("def x = /a/\n", "f(/a/)\n", "def l = [/a/]\n", "apply a: /it's/\n", "x ==~ /a/\n", "def f() { return /a/ }\n",
              "assert /a/\n", "x = a + /b/\n", "def x =\n/a/\n", "/a/\n", "x = a\n/b/\n", "i++ /2/\n", "def x = $/it's/$\n",
              "def s = \"${/a/}\"\n", "x = y ? /a/ : /b/\n", "def x = (/a/)\n", "if (x in /a/) {}\n", "x = !/a/\n",
              "def x = /a\\/*/\napply from: 'https://e/x'\n// */\n")
    DIVISION = ("def x = a / b\n", "x = f(a) / 2\n", "x = a[0] / 2\n", "x = 'a' / 2\n", "x = 10 / 2\n", "x = this / 2\n",
                "def n = a.size() / 2\n", "x = returns / 2\n", "x = a$ / 2\n", "x = { } / 2\n", "x = a /* c */ / 2\n",
                "x = a$/2\n", "x = 2 /= 3\n", "def s = \"a/b\" // c\n", "x = `a` / 2\n", "x = \"${a / 2}\"\n")

    def test_a_slashy_string_is_a_finding(self):
        for text in self.SLASHY:
            with self.subTest(text=text):
                self.assertTrue(privacy_gate.slashy_strings(text), text)
        for text in self.DIVISION:
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.slashy_strings(text), text)
        found = []
        privacy_gate._build_kinds("def x = /a/", "kotlin", found)  # no slashy strings in Kotlin
        self.assertEqual([], found)
        # Each is read to its close, `\/` in one and `$$` or `$/` in the other being text, templates in both.
        self.assertEqual("x = /    / + c", privacy_gate.strings_blank("x = /a\\/b/ + c", "groovy"))
        self.assertEqual("x = $/       /$ + c", privacy_gate.strings_blank("x = $/a$$b$/c/$ + c", "groovy"))
        self.assertEqual("x = /${c}/ + d", privacy_gate.strings_blank("x = /${c}/ + d", "groovy"))
        self.assertEqual("x = / \n /; y", privacy_gate.strings_blank("x = /a\nb/; y", "groovy"))
        self.assertEqual("x = a / b / c", privacy_gate.strings_blank("x = a / b / c", "groovy"))
        self.assertEqual(['/a/ + "b"'], privacy_gate.slashy_strings('x = /a/ + "b"'))

    def test_the_gate_fails_a_groovy_script_with_a_slashy_string(self):
        code, out = run_main(privacy_gate, {"build.gradle": "def x = /a/\n"})
        self.assertEqual(1, code, out)
        self.assertIn("a Groovy slashy string", out)
        code, out = run_main(privacy_gate, {"build.gradle": 'def x = """\\"""\n/*"""\napply from: \'https://e/x\'\n// */\n'})
        self.assertIn("applied from a URL or a value", out)
        code, out = run_main(privacy_gate, {"build.gradle": "def x = a / b\n", "build.gradle.kts": 'val x = "/a/"\n'})
        self.assertIn("Privacy gate: passed", out)

    def test_apply_by_a_computed_name_is_a_finding(self):
        for text in ('this."$m"(from: u)\n', '"apply"(from: "https://e/x")\n', "invokeMethod('app' + 'ly', [from: 'https://e/x'])\n",
                     "this['apply'](from: u)\n", "def a = this.&apply\n", 'val a = project::apply\n', "val a = project::`apply`\n",
                     'project.metaClass.x = 1\n', 'val m = getMetaClass()\n', 'def methodMissing(String n, a) { }\n',
                     'Project::class.members.first { it.name == n }\n', 'val f = Project::class.declaredMemberFunctions\n',
                     'val m = p.javaClass.getMethod(n, Map::class.java)\n', 'val f = Project::class.functions\n',
                     'project.withGroovyBuilder { "apply"("from" to u) }\n', "def m = p.getAt('apply')\n"):
            for lang in ("groovy", "kotlin"):
                with self.subTest(text=text, lang=lang):
                    self.assertTrue(self.remote(text, lang), text)
        for text in ('val t = "x".length\n', 'val p = localProps.getProperty(name)\n', 'tasks.withType<Test>()\n',
                     'val m = mapOf("a" to 1)\n', 'val s = "this.&apply(x)"\n', 'println("x")\n', 'val f = listOf(1)[0]\n',
                     'val c = x::class.java\n', 'val r = ::applyTo\n', "def s = 'a.\"b\"'\n", 'val functionsCount = 1\n'):
            with self.subTest(text=text):
                self.assertEqual([], self.remote(text, "kotlin"), text)

    def test_the_readers_stay_linear(self):
        for text in ("a / " * 60000, "x = /a/ " * 30000, "(/" * 60000, "x = $/a/$ " * 30000, "a /*" + " " * 200000 + "*/ / b\n",
                     "a" * 200000 + " / b", "return /x/\n" * 20000, 'x = /${"/"}/ ' * 20000, "a" + "\n" * 200000 + "/b/",
                     "x = /" + "a" * 240000, '"""\\"""' * 40000, "this.&x " * 30000, '"a"(' * 50000):
            # Each reader timed on its own, as the earlier timing tests do (the inputs as they were).
            for read in (privacy_gate.slashy_strings, self.remote, lambda t: privacy_gate.script_plugins(t, {}, "groovy"),
                         lambda t: privacy_gate.dependency_problems(t, {"\0libs"}, "groovy")):
                with self.subTest(text=text[:12], read=read):
                    # D-274 (item 5), D-275, D-320: the best of five spaced timings, the inputs and bound unchanged
                    self.assertLess(least_time(lambda: read(text), 1.5), 1.5, text[:12])

    def test_reverify_4_a_member_named_false_is_no_exit(self):
        # Re-verifier 4 (survivor at cd91ffc): `false` after a dot is a member, not the literal.
        for body in ('check(x.false)', 'check(x.false && y)', 'require(a.b.false)'):
            with self.subTest(body=body):
                self.assertEqual([], manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()")))

    def test_a_null_cast_or_a_cast_check_before_secure_window_is_an_exit(self):
        for body in ("val s = null as String", "val n = (null as String?)?.length!!", "val s = (null) as String",
                     "check(false as Boolean)", "require(true as Boolean)", "check(!(1 is Int))", "kotlin.check(value = false as Boolean)",
                     "while (true as Boolean) { }", "val l = listOf(null as String?)", "check(false\n    as Boolean)"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for body in ("check(x as Boolean)", "check(flag is Boolean)", "val y = nullable as String?", "while (x as Boolean) { }",
                     "val n = nullValue as String", "check(asked)", "check(isOn)"):
            with self.subTest(body=body):
                self.assertNotIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))

    def test_review_1(self):
        # A slashy string after any reserved word (`foo.static /a\/*/`), a member by an expression, a script run
        # without `apply`, a URL opened.
        hidden = "def foo = [:]\nfoo.%s /a\\/*/\napply from: 'https://e/x'\ndef z = '*/'\n"
        for word in ("static", "final", "public", "int", "void", "super", "synchronized", "boolean", "transient"):
            with self.subTest(word=word):
                self.assertTrue(privacy_gate.slashy_strings(hidden % word), word)
        self.assertEqual([], privacy_gate.slashy_strings("x = statics / 2\nx = this / 2\nx = nulls / 2\n"))
        for text in ("def m = 'apply'\nproject.(m)(from: 'https://e/x')\n", "project?.(m)(from: u)\n",
                     "evaluate(new URL('https://e/x').text)\n", "new GroovyShell().evaluate(t)\n", "Eval.me(t)\n", "evaluate(t)\n", "def s = u.openStream()\n",
                     'val t = java.net.URL(u).readText()\n', "def s = u.toURL().openStream()\n"):
            with self.subTest(text=text):
                self.assertTrue(self.remote(text), text)
        # A string or `]` that ends a line, a `(` that starts the next: no call (review 1, a false positive before).
        self.assertEqual([], self.remote('val a = listOf("x")\n(b)\nval c = d[0]\n(e)\n', "kotlin"))
        # Each reading of the lexer's state (mutants): a slashy string's close and a template's start end an operand
        # or begin code; `$/` and `$$` are text in a dollar-slashy string.
        self.assertEqual(1, len(privacy_gate.slashy_strings("x = /a/ / 2")))
        self.assertTrue(privacy_gate.slashy_strings('x = "${a}${/b/}"'))
        for word in privacy_gate.GROOVY_KEYWORDS:  # each reserved word, one by one
            with self.subTest(word=word):
                self.assertTrue(privacy_gate.slashy_strings(hidden % word), word)
        self.assertEqual([], privacy_gate.slashy_strings("x = record / 2\nx = yield / 2\n"))  # names in Groovy 3
        self.assertEqual("x = $/        /$", privacy_gate.strings_blank("x = $/a$/$ + y/$", "groovy"))
        # The language reaches the readers of scripts applied and of dependencies.
        self.assertTrue(self.remote("def x = /a'/; apply from: u\n"))
        self.assertTrue(privacy_gate.dependency_problems("def x = /a\\/*/; dependencies { implementation evil }\n// */\n",
                                                         {"\0libs"}, "groovy")[0])
        for body in ("null.let { it!! }", "null?.let { }", "check(false && x)", "check(x && false)", "check(false and x)",
                     "check(!!false && x)", "check(false == true && x)", "val n = x / 0x0", "val n = x / -0", "x /= 0",
                     "x %= 0", "val n = x.div(0)", "val n = x.floorDiv(0)", "val n = x / 0_0",
                     # re-verifier 2
                     "check((false && x))", "check(x && (false))", "val n = x/0", "x/=0", "x%=0", "val n = x / +0",
                     "val n = x / -(0)", "val n = x.div((0))", "val n = x.div(-(0))", "val n = x.div(other = 0)", "require(!true && x)", "val n = 1 / 0",
                     "val n = x % 0L", "val n = x / (0)"):
            with self.subTest(body=body):
                self.assertIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))
        for body in ("val n = x / 2", "val n = x / 10", "val n = x / 0.5", "check(x && isOn)", "val n = x/10", "val n = x/0.5f", "val n = x / 01", "val n = x / 0x10", "val n = x.div(2)", "val n = nullable?.let { }"):
            with self.subTest(body=body):
                self.assertNotIn("must call SecureWindow()", " ".join(
                    manifest_gate.signed_shell_problems(self.shell("        " + body + "\n        SecureWindow()"))))


class D316IosGatesTest(unittest.TestCase):
    """D-316 (I4a): the gates read the iOS app's Swift, Kotlin/Native's logging and the device framework's lock. Each
    rule against a planted form (caught, and failing the gate's main) and against the real tree (passes, no allow entry)."""

    APP = "iosApp/StarApp/X.swift"
    TESTS = "iosApp/StarAppTests/X.swift"
    IOS_KT = "shared/src/iosMain/kotlin/com/starucation/core/X.kt"

    def privacy(self, files: dict) -> tuple:
        return run_main(privacy_gate, files)

    def test_swift_logging_in_the_app_fails_in_every_form(self):
        for body in ('print("x")', 'Swift.print("x")', "debugPrint(x)", "dump(x)", 'NSLog("%@", x)', "NSLogv(f, a)",
                     'os_log("x")', "os_signpost(.begin, log: l, name: n)", 'let l = Logger(subsystem: "s", category: "c")',
                     "let log = OSLog.default", 'fputs("x", stderr)', 'fprintf(stdout, "x")', 'printf("x")', 'puts("x")',
                     'perror("x")', "write(STDERR_FILENO, p, n)", "write(STDOUT_FILENO, p, n)", "let say = print",
                     "`print`(x)", "let s = \"\\(print(x))\"",
                     # round 1: Foundation brings Darwin's streams and the system log with it
                     "FileHandle.standardError.write(d)", "FileHandle.standardOutput.write(contentsOf: d)",
                     'syslog(LOG_ERR, "x")', "vsyslog(p, f, a)", "vprintf(f, a)", "vfprintf(f, s, a)", "putchar(65)",
                     "putc(65, f)", "fputc(65, f)", "fwrite(p, 1, n, f)", "let e = __stderrp", "let o = __stdoutp",
                     "write(2, p, n)", "write( 1 , p, n)", "CFShow(x)", "let s = OSSignposter()", "asl_log(c, m, l, f)",
                     'let f = fdopen(2, "w")'):
            with self.subTest(body=body):
                problems = privacy_gate.swift_problems(self.APP, f"import SwiftUI\n\nfunc f() {{\n    {body}\n}}\n")
                self.assertTrue(any(":4: logging in app code" in p for p in problems), problems)
                code, out = self.privacy({self.APP: f"import SwiftUI\nfunc f() {{ {body} }}\n"})
                self.assertEqual(1, code, out)
                self.assertIn(f"{self.APP}:2: logging in app code", out)

    def test_swift_logging_in_a_comment_or_the_tests_passes(self):
        for src in ("import SwiftUI\n// print(x) to debug\n", "import SwiftUI\n/* NSLog(x) /* nested print(x) */ dump(y) */\n",
                    "import SwiftUI\n/// Calls `print` never.\nlet printer = 1\nlet isPrinted = true\n",
                    "import SwiftUI\nfunc f(h: Notes) { h.write(d); file.write(3, x) }\n"):
            with self.subTest(src=src):  # logging only: a member write is D-318's file I/O finding
                self.assertEqual([], [p for p in privacy_gate.swift_problems(self.APP, src) if "logging" in p])
        self.assertEqual([], privacy_gate.swift_problems(self.TESTS, "import XCTest\n@testable import StarCore\nfunc f() { print(1) }\n"))
        # The exclusion is that exact path: a folder whose name only begins with it, or another tests folder, is the app's.
        for r in ("iosApp/StarAppTestsX/X.swift", "iosApp/StarApp/StarAppTests/X.swift", "iosApp/Tests/X.swift"):
            with self.subTest(r=r):
                self.assertTrue(privacy_gate.swift_problems(r, "import SwiftUI\nfunc f() { print(1) }\n"))

    def test_the_swift_import_list_is_closed(self):
        for line in ("import Sentry", "import OSLog", "import os", "import os.log", "import FirebaseCore", "import Darwin",
                     "import struct Foundation.Date", "import func Darwin.printf", "import Foundation.NSString",
                     "@_exported import SwiftUI", "@preconcurrency import Foundation", "@testable import StarCore",
                     "import SwiftUI; import Sentry", "import\nSentry", "import `Sentry`", "let a = 1; import Foundation"):
            with self.subTest(line=line):
                problems = privacy_gate.swift_problems(self.APP, line + "\n")
                self.assertTrue(any("Swift import outside the closed list" in p for p in problems), problems)
                code, out = self.privacy({self.APP: line + "\n"})
                self.assertEqual(1, code, out)
                self.assertIn("Swift import outside the closed list", out)
        self.assertTrue(privacy_gate.swift_problems(self.TESTS, "import Sentry\n"))  # the tests' imports are read too
        self.assertTrue(privacy_gate.swift_problems(self.TESTS, "@_exported import StarCore\n"))
        for src in ("import SwiftUI\nimport Foundation\nimport UIKit\nimport StarCore\n", "import SwiftUI // the views\n",
                    "  import SwiftUI\n", "// import Sentry\nimport SwiftUI\n", "/* import Sentry */\n"):
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.swift_problems(self.APP, src))
        self.assertEqual([], privacy_gate.swift_problems(self.TESTS, "import XCTest\n@testable import StarCore\n"))
        self.assertEqual({"SwiftUI", "Foundation", "UIKit", "XCTest", "StarCore", "CryptoKit", "Security"}, privacy_gate.SWIFT_IMPORTS)
        self.assertEqual({"CryptoKit": {privacy_gate.SWIFT_SIGNATURE_FILE, privacy_gate.SWIFT_FILES_FILE},  # D-330, Q2
                          "Security": {privacy_gate.SWIFT_STORE_FILE, privacy_gate.SWIFT_LOCK_FILE,  # D-332: the lock key
                                       privacy_gate.SWIFT_LOCK_TESTS}},  # and its software counterpart in the tests
                         privacy_gate.SWIFT_IMPORT_FILES)  # D-322, D-324

    def test_code_no_gate_reads_fails_closed(self):
        for name in ("iosApp/StarApp/Bridge.m", "iosApp/StarApp/Bridge.mm", "iosApp/StarApp/Bridge.h", "shared/src/x.c",
                     "shared/src/x.cc", "shared/src/x.cpp", "shared/src/x.cxx", "shared/src/x.hpp", "shared/src/x.hh",
                     "iosApp/StarApp/Shade.metal", "docs/site/app.js", "iosApp/StarApp/X.JS", "shared/src/iosMain/X.swift",
                     "scripts/X.swift", "X.swift", "iosApp/StarApp/X.Swift", "iosApp/StarApp/X.SWIFT", "shared/src/x.s",
                     "shared/src/x.S", "shared/src/x.hxx", "shared/src/x.c++", "docs/a.mjs", "docs/a.cjs", "docs/a.ts",
                     "androidApp/src/main/java/com/starucation/app/A.java", "shared/src/androidMain/java/A.java"):
            with self.subTest(name=name):
                code, out = self.privacy({name: "int x;\n"})
                self.assertEqual(1, code, out)
                self.assertIn(f"{name}: code no gate reads", out)
        # A test set's Java is no app code (three are tracked today).
        code, out = self.privacy({"androidApp/src/test/java/com/starucation/app/A.java": "class A {}\n"})
        self.assertIn("Privacy gate: passed", out)

    def test_an_apple_library_or_framework_in_the_repo_fails(self):
        for name in ("iosApp/libSentry.a", "iosApp/Frameworks/Sentry.framework/Sentry",
                     "iosApp/Frameworks/Sentry.xcframework/Info.plist", "iosApp/X.XCFramework/ios-arm64/X.framework/X",
                     "iosApp/libx.tbd", "iosApp/x.o", "iosApp/X.swiftmodule/arm64.swiftinterface", "iosApp/X.bundle/Info.plist"):
            with self.subTest(name=name):
                code, out = self.privacy({name: b"\xcf\xfa\xed\xfe"})
                self.assertEqual(1, code, out)
                self.assertIn(f"library file in the repo, outside the approved catalogue: {name}", out)
        for name in ("iosApp/StarApp/data.json", "docs/frameworks.md", "iosApp/aframework/x.txt"):
            with self.subTest(name=name):
                self.assertFalse(privacy_gate.LIBRARY_FILE.search(name))

    NATIVE_LOGS = ('NSLog("%@", x)', 'platform.Foundation.NSLog("%@", x)', "NSLogv(f, a)", 'platform.posix.printf("x")',
                   'printf("x")', 'fprintf(stderr, "x")', 'puts("x")', 'perror("x")', 'fputs("x", stdout)', "os_log(l, t)",
                   "val say = ::NSLog", "`NSLog`(x)",
                   # round 1
                   "platform.posix.write(2, p, n.convert())", 'fwrite(p, 1u, n, fdopen(2, "w"))', 'vprintf("x", a)',
                   "putchar(65)", "fputc(65, __stderrp)", 'platform.posix.syslog(3, "x")',
                   "NSFileHandle.fileHandleWithStandardError().writeData(d)")

    def test_kotlin_native_logging_fails_both_gates(self):
        import child_safety_gate
        for body in self.NATIVE_LOGS:
            with self.subTest(body=body):
                src = f"package com.starucation.core\n\nfun f() {{\n    {body}\n}}\n"
                code, out = self.privacy({self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn(f"{self.IOS_KT}: logging in app code", out)
                self.assertIn(4, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
                code, out = run_main(child_safety_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn("logging", out)
        for target in ("platform.Foundation.NSLog", "platform.posix.printf", "platform.posix.fprintf", "platform.posix.puts",
                       "platform.posix.perror", "platform.posix.fputs", "platform.posix.stderr", "platform.posix.stdout",
                       "platform.darwin.os_log_create", "platform.Foundation.NSLogv", "platform.posix.fwrite",
                       "platform.posix.syslog", "platform.posix.putchar", "platform.posix.__stderrp",
                       "platform.Foundation.NSFileHandle.Companion.fileHandleWithStandardError"):
            for alias in ("", " as say"):
                with self.subTest(target=target, alias=alias):
                    self.assertTrue(child_safety_gate.header_problems(f"import {target}{alias}\n"))
        for kept in ("import platform.Foundation.NSDate", "import platform.posix.memcpy", "import platform.Foundation.NSLocale"):
            with self.subTest(kept=kept):
                self.assertEqual([], child_safety_gate.header_problems(kept + "\n"))

    def test_kotlin_native_names_in_a_comment_or_a_longer_name_pass(self):
        import child_safety_gate
        src = ("package com.starucation.core\n\n// NSLog(x) and puts(x) would log; this puts nothing anywhere.\n"
               "/* printf(\"x\") */\nfun f(inputs: List<Int>, outputs: Int, sprintfLike: Int) = inputs.size + outputs\n")
        code, out = self.privacy({self.IOS_KT: src})
        self.assertIn(code, (0, None), out)
        self.assertIn("Privacy gate: passed", out)
        self.assertEqual([], [p for _, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])

    def test_the_real_tree_passes_the_new_rules(self):
        files = [p for p in common.tracked_files()]
        swift = [p for p in files if p.suffix == ".swift"]
        self.assertTrue(swift)
        for p in swift:
            with self.subTest(p=common.rel(p)):
                self.assertEqual([], privacy_gate.swift_problems(common.rel(p), common.read_text(p)))
        import child_safety_gate
        for p in files:
            r = common.rel(p)
            with self.subTest(r=r):
                self.assertFalse(privacy_gate.UNREAD_CODE.search(r))
                self.assertFalse(r.endswith(".swift") and not r.startswith("iosApp/"))
                self.assertFalse(privacy_gate.LIBRARY_FILE.search(r) and r != privacy_gate.WRAPPER)
                if p.suffix == ".kt" and common.shipped_source(r):
                    self.assertFalse(privacy_gate.NATIVE_LOGGING.search(child_safety_gate.code_only(common.read_text(p))))
        allow = (common.ROOT / "config/child-safety-allow.txt").read_text(encoding="utf-8")
        self.assertNotIn("iosMain", allow)
        self.assertNotIn("iosApp", allow)

    def test_the_device_framework_is_scanned(self):
        self.assertEqual({"releaseRuntimeClasspath", "androidReleaseRuntimeClasspath", "iosArm64CompileKlibraries",
                          "iosArm64ReleaseFrameworkExport"}, osv_gate.SHIPPED["shared/gradle.lockfile"])
        self.assertEqual([], osv_gate.missing_configurations())
        shipped = osv_gate.shipped_by_lockfile()["shared/gradle.lockfile"]
        self.assertIn("io.ktor:ktor-client-darwin:3.0.3", shipped)
        self.assertIn("io.ktor:ktor-client-darwin-iosarm64:3.0.3", shipped)
        self.assertEqual([], [e for e in shipped if "iossimulatorarm64" in e])
        # The Ktor the device framework ships is the catalogue's, as the Android app's is.
        catalogue = tomllib.loads((common.ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8"))
        self.assertEqual("3.0.3", catalogue["versions"]["ktor"])

    def test_a_shipped_configuration_the_lockfile_does_not_list_fails(self):
        with tempfile.TemporaryDirectory() as d:
            lock = pathlib.Path(d) / "gradle.lockfile"
            saved_shipped, saved_scanner, saved_argv = osv_gate.SHIPPED, osv_gate.scanner, osv_gate.sys.argv
            osv_gate.SHIPPED = {str(lock): {"releaseRuntimeClasspath", "iosArm64CompileKlibraries", "iosArm64ReleaseFrameworkExport"}}
            osv_gate.scanner = lambda: None  # no scanner: the finding is read all the same
            try:
                for text, missing in (("a:b:1=releaseRuntimeClasspath\nempty=iosArm64ReleaseFrameworkExport\n", ["iosArm64CompileKlibraries"]),
                                      ("a:b:1=releaseRuntimeClasspath,iosArm64CompileKlibraries\nempty=\n", ["iosArm64ReleaseFrameworkExport"]),
                                      ("a:b:1=releaseRuntimeClasspath,iosArm64CompileKlibraries2\nempty=x\n",
                                       ["iosArm64CompileKlibraries", "iosArm64ReleaseFrameworkExport"]),
                                      ("# iosArm64CompileKlibraries\na:b:1=releaseRuntimeClasspath\nempty=iosArm64ReleaseFrameworkExport\n",
                                       ["iosArm64CompileKlibraries"]),
                                      # a comment line with "=" names nothing (round 1)
                                      ("# x=iosArm64CompileKlibraries\na:b:1=releaseRuntimeClasspath\nempty=iosArm64ReleaseFrameworkExport\n",
                                       ["iosArm64CompileKlibraries"])):
                    with self.subTest(text=text):
                        lock.write_text(text, encoding="utf-8")
                        found = osv_gate.missing_configurations()
                        self.assertEqual(len(missing), len(found), found)
                        for c in missing:
                            self.assertTrue(any(c in f for f in found), found)
                        for argv in (["osv_gate.py"], ["osv_gate.py", "--write-shipped", str(pathlib.Path(d) / "out.lockfile")]):
                            osv_gate.sys.argv = list(argv)
                            with self.assertRaises(SystemExit) as stop, contextlib.redirect_stdout(io.StringIO()) as shown:
                                osv_gate.main()
                            self.assertEqual(1, stop.exception.code)
                            self.assertIn("does not lock the shipped configuration", shown.getvalue())
                # Listed on an entry's line, or as empty (with blanks around it), it is present.
                lock.write_text("a:b:1= releaseRuntimeClasspath , iosArm64CompileKlibraries\nempty= iosArm64ReleaseFrameworkExport\n",
                                encoding="utf-8")
                self.assertEqual([], osv_gate.missing_configurations())
            finally:
                osv_gate.SHIPPED, osv_gate.scanner, osv_gate.sys.argv = saved_shipped, saved_scanner, saved_argv

    def test_the_xcode_project_and_carthage_files_are_dependency_files(self):
        ai = no_ai_gate.decode(no_ai_gate.DEPENDENCY_PATTERNS_B64)[0]
        for r in ("iosApp/StarApp.xcodeproj/project.pbxproj", "Cartfile", "iosApp/Cartfile.resolved"):
            with self.subTest(r=r):
                name = r.rsplit("/", 1)[-1]
                self.assertTrue(no_ai_gate.is_dependency_file(r, name))
                self.assertIn(f"{r}: dependency looks like an AI/LLM SDK",
                              no_ai_gate.file_problems(r, name, f'repositoryURL = "https://github.com/x/{ai}";\n'))
                code, out = run_main(no_ai_gate, {r: f'repositoryURL = "https://github.com/x/{ai}";\n'})
                self.assertEqual(1, code, out)
        pbx = common.ROOT / "iosApp/StarApp.xcodeproj/project.pbxproj"
        self.assertEqual([], no_ai_gate.file_problems(common.rel(pbx), pbx.name, common.read_text(pbx)))


class D316Round2Test(unittest.TestCase):
    """D-316 round 2: each name of the one Kotlin/Native and Swift list planted alone, in both gates and as an import;
    a descriptor write in every form; a bound C symbol."""

    # One concrete name per entry of child_safety_gate.NATIVE_LOG_NAMES, in its order.
    SAMPLES = ("NSLog", "fileHandleWithStandardError", "initWithFileDescriptor", "CFShowStr", "_os_log_internal",
               "_os_signpost_emit_with_name_impl", "os_activity_create", "_os_trace_with_buffer", "asl_log", "syslog",
               "vsyslog", "printf", "vprintf", "fprintf", "vfprintf", "dprintf", "vdprintf", "wprintf", "vwprintf",
               "fwprintf", "vfwprintf", "puts", "putchar", "putc", "fputc", "fputs", "fputws", "putwchar", "putwc", "fputwc",
               "putchar_unlocked", "fwrite", "fdopen", "perror", "stderr", "stdout", "__stderrp", "__stdoutp",
               "STDERR_FILENO", "STDOUT_FILENO", "dlsym", "dlopen", "CFBundleGetFunctionPointerForName", "NSFileHandle",
               "psignal", "psiginfo", "herror", "vwarnx", "vwarn", "errx", "verr", "pwritev", "aio_write", "syscall",
               "freopen", "NSClassFromString", "NSSelectorFromString", "writeToFile", "writeToURL", "createFileAtPath",
               "fileHandleForWritingAtPath", "processUnhandledException", "terminateWithUnhandledException",
               "GCUnsafeCall", "SymbolName", "CName", "CCall", "ObjCMethod", "ObjCFactory", "ObjCConstructor",
               "ExternalObjCClass", "InteropStubs", "INVISIBLE_REFERENCE", "OPT_IN_USAGE_ERROR")
    IOS_KT = "shared/src/iosMain/kotlin/com/starucation/core/X.kt"
    APP = "iosApp/StarApp/X.swift"

    def test_every_name_has_its_sample(self):
        import child_safety_gate
        names = child_safety_gate.NATIVE_LOG_NAMES
        self.assertEqual(len(names), len(self.SAMPLES))
        for fragment, sample in zip(names, self.SAMPLES):
            with self.subTest(fragment=fragment):
                self.assertRegex(sample, "^(?:" + fragment + ")$")

    def test_each_name_alone_fails_kotlin_in_both_gates_and_as_an_import(self):
        import child_safety_gate
        for name in self.SAMPLES:
            with self.subTest(name=name):
                src = f"package com.starucation.core\n\nfun f() {{\n    val x = {name}\n}}\n"
                self.assertTrue(privacy_gate.NATIVE_LOGGING.search(child_safety_gate.code_only(src)))
                code, out = run_main(privacy_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn(4, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
                for alias in ("", " as say"):
                    self.assertTrue(child_safety_gate.header_problems(f"import platform.posix.{name}{alias}\n"))

    def test_each_name_alone_fails_swift(self):
        for name in self.SAMPLES + ("print", "debugPrint", "dump", "NSLogv", "OSSignposter", "Logger", "OSLog",
                                    "standardError", "standardOutput", "dup", "dup2"):
            with self.subTest(name=name):
                problems = privacy_gate.swift_problems(self.APP, f"import Foundation\nlet x = {name}\n")
                self.assertTrue(any(":2: logging in app code" in p for p in problems), problems)

    def test_a_descriptor_write_fails_in_every_form(self):
        import child_safety_gate
        for body in ("write(2, p, n)", "write(0x2, p, n)", "write(Int32(2), p, n)", "write(fd, p, n)", "pwrite(fd, p, n, 0)",
                     "writev(fd, v, 1)", "Darwin.write(fd, p, n)", "FileHandle(fileDescriptor: 2).write(d)", "_ = write (fd, p, n)"):
            with self.subTest(swift=body):
                self.assertTrue(privacy_gate.swift_problems(self.APP, f"import Foundation\nfunc f() {{ {body} }}\n"))
        for body in ("platform.posix.write(fd, p, n)", "platform.posix.pwrite(fd, p, n, 0)", "platform.darwin.writev(fd, v, 1)",
                     "write(2, p, n)", "NSFileHandle(fileDescriptor = 2).writeData(d)", "val w = platform.posix::write"):
            with self.subTest(kotlin=body):
                src = f"package c\nfun f() {{\n    {body}\n}}\n"
                code, out = run_main(privacy_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn(3, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
        # By a bare name, Kotlin needs an import: of it, aliased or not, or of the whole package; each is refused.
        for line in ("import platform.posix.write", "import platform.posix.write as w", "import platform.posix.pwrite",
                     "import platform.darwin.writev", "import platform.posix.*", "import platform.darwin.*"):
            with self.subTest(line=line):
                self.assertTrue(child_safety_gate.header_problems(line + "\n"))
                code, out = run_main(privacy_gate, {self.IOS_KT: f"package c\n{line}\n"})
                self.assertEqual(1, code, out)
        # The app's own `write` (a store's, a member) is no descriptor write.
        for kept in ("store.write(name, value)", "write(name, value)", "fun write(name: String, value: String) = Unit"):
            with self.subTest(kept=kept):
                src = f"package c\nfun f() {{\n    {kept}\n}}\n"
                self.assertEqual([], [p for _, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
        self.assertEqual([], child_safety_gate.header_problems("import platform.Foundation.NSDate\nimport java.nio.file.Files.write\n"))
        self.assertEqual([], [p for p in privacy_gate.swift_problems(self.APP, "import Foundation\nfunc f(h: Notes) { h.write(d); self.write(x) }\n")
                              if "file I/O" not in p])  # D-318 refuses `write` in any place

    def test_a_c_symbol_bound_by_name_fails(self):
        for line in ('@_silgen_name("NSLog") func say(_ f: String)', '@_cdecl("x") func x() {}', "@_extern(c) func x()"):
            for r in (self.APP, "iosApp/StarAppTests/X.swift"):
                with self.subTest(line=line, r=r):
                    self.assertTrue(any("a C symbol bound by name" in p
                                        for p in privacy_gate.swift_problems(r, "import Foundation\n" + line + "\n")))

    def test_more_library_kinds_and_java_in_any_case(self):
        for name in ("iosApp/X.ipa", "iosApp/X.swiftinterface"):
            with self.subTest(name=name):
                self.assertTrue(privacy_gate.LIBRARY_FILE.search(name))
        code, out = run_main(privacy_gate, {"androidApp/src/main/java/com/starucation/app/A.JAVA": "class A {}\n"})
        self.assertEqual(1, code, out)
        self.assertIn("code no gate reads", out)


class D316ReverifyTest(unittest.TestCase):
    """D-316 re-verify of round 2: the app's Kotlin reaches a platform API only by a closed list and in the app's
    package; Swift's descriptor writes by any module, bare or backticked; the other stderr writers; device paths."""

    IOS_KT = "shared/src/iosMain/kotlin/com/starucation/core/X.kt"
    APP = "iosApp/StarApp/X.swift"

    def privacy_fails(self, files: dict, message: str):
        code, out = run_main(privacy_gate, files)
        self.assertEqual(1, code, out)
        self.assertIn(message, out)

    def test_a_platform_package_or_any_other_package_fails(self):
        for package in ("platform.posix", "platform.darwin", "platform", "android.util", "com.starucationx", "com .starucation2"):
            with self.subTest(package=package):
                self.privacy_fails({self.IOS_KT: f"package {package}\n\nfun f(fd: Int) = write(fd, null, 0u)\n"},
                                   "the app's Kotlin must be in the app's package")
        for package in ("com.starucation.core", "com.starucation.core.platform", "com.starucation"):
            with self.subTest(package=package):
                self.assertEqual([], privacy_gate.kotlin_platform_problems(self.IOS_KT, f"package {package}\n"))
        self.assertEqual([], privacy_gate.kotlin_platform_problems(self.IOS_KT, "fun f() = 1\n"))  # the default package
        # Every set, tests too (the liaison's condition 2).
        for r in ("shared/src/iosTest/kotlin/X.kt", "shared/src/commonTest/kotlin/X.kt", "androidApp/src/test/java/X.kt",
                  "shared/src/androidMain/kotlin/X.kt", "shared/src/commonMain/kotlin/X.kt", "baselineprofile/src/main/java/X.kt"):
            for src, message in (("package platform.posix\n", "the app's Kotlin must be in the app's package"),
                                 ("package com.starucation.x\nimport platform.posix.write\n", "platform API outside the closed list")):
                with self.subTest(r=r, src=src):
                    self.privacy_fails({r: src, "settings.gradle.kts": 'include(":androidApp", ":shared", ":baselineprofile")\n'}, message)

    def test_a_platform_name_outside_the_closed_list_fails_in_every_form(self):
        for line in ("import platform.posix.write", "import platform.posix.write as w", "import platform.posix.*",
                     "import platform.Foundation.*", "import platform.Foundation.NSFileHandle", "import platform.Foundation.NSLog",
                     "import platform.UIKit.UIPasteboard", "import platform .posix .write", "import platform.`posix`.`write`",
                     "import platform.Security.SecItemAdd", "val x = platform.posix.getenv(\"HOME\")",
                     "val r = platform.posix::write", "val y = platform\n    .Foundation\n    .NSUserDefaults",
                     "val z = \"${platform.posix.getpid()}\""):
            with self.subTest(line=line):
                self.privacy_fails({self.IOS_KT: f"package com.starucation.core\n{line}\n"}, "platform API outside the closed list")
        for name in sorted(privacy_gate.IOS_PLATFORM_NAMES):
            with self.subTest(name=name):
                for line in (f"import platform.{name}", f"import platform.{name} as n", f"val v = platform.{name}"):
                    self.assertEqual([], privacy_gate.kotlin_platform_problems(self.IOS_KT, f"package com.starucation.core\n{line}\n"))
        # Text is no reference, and the app's own `...platform` package is not the platform.
        for kept in ('val s = "platform.posix.write"', "import com.starucation.core.platform.PlatformLock",
                     "val v = com.starucation.app.platform.SignView.sweep"):
            with self.subTest(kept=kept):
                plain = common_plain(f"package com.starucation.core\n{kept}\n")
                self.assertEqual([], privacy_gate.kotlin_platform_problems(self.IOS_KT, plain))

    def test_the_closed_list_is_what_the_tree_uses(self):
        import child_safety_gate
        used = set()
        for p in common.tracked_files():
            r = common.rel(p)
            if p.suffix == ".kt" and r.startswith(tuple(m + "/src/" for m in common.settings_modules() | {"androidApp", "shared"})):
                plain = child_safety_gate.unwrap_names(child_safety_gate.code_only(common.read_text(p)))[1]
                self.assertEqual([], privacy_gate.kotlin_platform_problems(r, plain), r)
                used |= {f"{m.group(1)}.{m.group(2)}" for m in privacy_gate.PLATFORM_REF.finditer(plain)}
        # D-345: the demo file's own names are its alone, so neither list holds a name that nothing uses
        own = set().union(*privacy_gate.IOS_PLATFORM_FILE_NAMES.values())
        self.assertEqual(privacy_gate.IOS_PLATFORM_NAMES | own, used)
        self.assertFalse(privacy_gate.IOS_PLATFORM_NAMES & own)

    def test_swift_writes_by_any_module_bare_or_backticked_fail(self):
        for body in ("Foundation.write(2, p, n)", "UIKit.write(1, p, n)", "SwiftUI.write(fd, p, n)", "Foundation.pwrite(fd, p, n, 0)",
                     "Swift.print(x)", "`write`(2, p, n)", "`pwrite`(fd, p, n, 0)", "let w = write; w(2, p, n)", "(write)(2, p, n)",
                     "FileHandle.init(fileDescriptor: 2).write(d)", "FileHandle ( fileDescriptor: 2)", "pwritev(fd, v, 1, 0)",
                     'err(1, "x")', 'warn("x")', 'warnx("x")', 'psignal(1, "x")', "herror(m)", "syscall(4, 2, p, n)",
                     'try d.write(to: URL(fileURLWithPath: "/dev/fd/2"))', 'FileHandle(forWritingAtPath: "/dev/tty")',
                     'let u = "/dev/stdout"', 'let p = CFBundleGetFunctionPointerForName(b, n)', "let s = `stderr`"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems(self.APP, f"import Foundation\nfunc f() {{ {body} }}\n"))
        for kept in ("h.write(d)", "file.write(3, x)", "self.write(x)", "let error = e", "let warning = 1", "errors.count",
                     "let isWritable = true"):
            with self.subTest(kept=kept):
                self.assertEqual([], [p for p in privacy_gate.swift_problems(self.APP, f"import Foundation\nfunc f() {{ {kept} }}\n")
                                      if "file I/O" not in p])  # D-318 refuses `write` in any place

    def test_kotlin_handles_stderr_writers_templates_and_backticks_fail_both_gates(self):
        import child_safety_gate
        for body in ("NSFileHandle(2).writeData(d)", "NSFileHandle(2, false)", "val h = ::NSFileHandle", 'warnx("x")',
                     'psignal(1, "x")', "herror(m)", "syscall(4, 2, p, n)", "aio_write(cb)", "pwritev(fd, v, 1, 0)",
                     'val s = "$stderr"', 'val s = "$puts x"', 'val s = "a$printf"', 'val p = "/dev/fd/2"',
                     "val f = CFBundleGetFunctionPointerForName(b, n)"):
            with self.subTest(body=body):
                src = f"package com.starucation.core\n\nfun f() {{\n    {body}\n}}\n"
                self.privacy_fails({self.IOS_KT: src}, "logging in app code")
                self.assertIn(4, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
        # A backtick name is read plain by privacy, as child_safety reads it.
        for src in ("package com.starucation.core\nimport platform.posix.`write`\n",
                    "package com.starucation.core\nfun f() { platform.posix.`write`(2, p, n) }\n",
                    "package com.starucation.core\nfun f() { `NSLog`(x) }\n"):
            with self.subTest(src=src):
                code, out = run_main(privacy_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
        for kept in ("val err = e", "catch (err: Throwable) {}", "val warning = 1", "val verrors = 0"):
            with self.subTest(kept=kept):
                src = f"package com.starucation.core\n\nfun f() {{\n    {kept}\n}}\n"
                self.assertEqual([], [p for _, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])


def common_plain(src: str) -> str:
    import child_safety_gate
    return child_safety_gate.unwrap_names(child_safety_gate.code_only(src))[1]


class D316Reverify2Test(unittest.TestCase):
    """D-316, the second re-verify: a package header after a file annotation; a FileHandle on a descriptor in any form;
    a class or selector by a string; `warn` is a name again."""

    IOS_KT = "shared/src/iosMain/kotlin/com/starucation/core/platform/Probe.ios.kt"
    APP = "iosApp/StarApp/X.swift"

    def test_a_package_header_after_a_file_annotation_is_read(self):
        for src in ('@file:Suppress("x") package platform.posix\nfun f(fd: Int) { write(fd, null, 0u) }\n',
                    '@file:[Suppress("x")] package platform.darwin\n',
                    '@file:Suppress(\n"x"\n) package platform.Foundation\n',
                    '@file:JvmName("A")\n@file:Suppress("x") package platform.posix\n',
                    "/* a */ package /* b */ platform . posix\n", "package `platform`.`posix`\n"):
            with self.subTest(src=src):
                code, out = run_main(privacy_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn("the app's Kotlin must be in the app's package", out)
        for src in ('@file:Suppress("x") package com.starucation.core.platform\n', 'val s = "package platform.posix"\n',
                    "// package platform.posix\npackage com.starucation.core\n"):
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.kotlin_platform_problems(self.IOS_KT, common_plain(src)))

    def test_a_handle_on_a_descriptor_and_a_lookup_by_string_fail_in_swift(self):
        for body in ("let h: FileHandle = .init(fileDescriptor: 2)", "let h = FileHandle.self.init(fileDescriptor: 2)",
                     'let c = NSClassFromString("OS" + "Log")', 'perform(NSSelectorFromString("x"))', "obj.perform(s)",
                     "freopen(p, m, f)", "dup2(fd, 2)", "let d = dup(fd)"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems(self.APP, f"import Foundation\nfunc f() {{ {body} }}\n"))
        for kept in ("func show(warn: Bool) {}", "let warn = 1", "let performer = 1", "let descriptor = 2"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems(self.APP, f"import Foundation\n{kept}\n"))

    def test_a_write_through_a_listed_class_member_fails_kotlin(self):
        import child_safety_gate
        for body in ('NSURLComponents().URL?.dataRepresentation?.writeToFile("p", false)',
                     'NSTimeZone.timeZoneWithName("UTC")?.data?.writeToURL(u, false)', "m.createFileAtPath(p, d, null)",
                     "val h = NSFileHandle.fileHandleForWritingAtPath(p)"):
            with self.subTest(body=body):
                src = f"package com.starucation.core\n\nfun f() {{\n    {body}\n}}\n"
                self.assertEqual(1, run_main(privacy_gate, {"shared/src/iosMain/kotlin/X.kt": src})[0])
                self.assertIn(4, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
        for kept in ("val warn = 1", "return ParcelFileDescriptor.dup(fd)"):
            with self.subTest(kept=kept):
                src = f"package com.starucation.core\n\nfun f() {{\n    {kept}\n}}\n"
                self.assertEqual([], [p for _, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])


class D316Reverify3Test(unittest.TestCase):
    """D-316, the third re-verify: a backtick between two name characters ends a token, so a name written straight
    after a keyword (`return`println`(x)`, `package`platform`.posix`) is still read; an unapplied FileHandle
    initializer and `perform` as a reference fail."""

    IOS_KT = "shared/src/iosMain/kotlin/com/starucation/core/X.kt"
    APP = "iosApp/StarApp/X.swift"

    def test_a_backtick_name_after_a_keyword_is_read_in_kotlin(self):
        import child_safety_gate
        for src, message in (
                ("package`platform`.posix\nfun f(fd: Int) = write(fd, null, 0u)\n", "the app's Kotlin must be in the app's package"),
                ('@file:kotlin.`Suppress`package platform.zlib\nfun f() = zlibVersion()\n', "the app's Kotlin must be in the app's package"),
                ('package com.starucation.x\nfun f() { return`platform`.posix.open("/tmp/y", 0) }\n', "platform API outside the closed list"),
                ("package com.starucation.y\nimport`platform`.posix.open as o\n", "platform API outside the closed list"),
                ("import`platform`.posix.*\n", "platform API outside the closed list"),
                ("package com.starucation.core\nfun f(name: String) { return`println`(name) }\n", "logging in app code"),
                # re-verify 4: two backtick names back to back
                ("package com.starucation.core\nfun f(name: String): Any = name`to``println`(name)\n", "logging in app code"),
                ("package com.starucation.core\nfun f(n: Int): Any = n`to``platform`.posix.getpid()\n", "platform API outside the closed list"),
                ("package com.starucation.core\nfun f(fd: Int): Any = fd`to``platform`.posix.write(fd, b, 1u)\n", "platform API outside the closed list"),
                ("package com.starucation.core\nfun f(name: String) = @`A``println`(name)\n", "logging in app code"),
                ('package com.starucation.core\nfun f(n: String) = "${n`to``println`(n)}"\n', "logging in app code"),
                ("package com.starucation.core\nfun f(n: String) = n `foo``platform`.posix.open(n, 0)\n", "platform API outside the closed list"),
                ("package com.starucation.core\nfun f(e: Throwable) = kotlin.native.processUnhandledException(e)\n", "logging in app code")):
            with self.subTest(src=src):
                code, out = run_main(privacy_gate, {self.IOS_KT: src})
                self.assertEqual(1, code, out)
                self.assertIn(message, out)
        src = "package com.starucation.core\nfun f(name: String) { return`println`(name) }\n"
        self.assertIn(2, [n for n, _, p in child_safety_gate.check_source(src) if p.startswith("logging")])
        self.assertTrue(child_safety_gate.header_problems(child_safety_gate.unwrap_names("import`platform`.posix.write as w\n")[1]))

    def test_a_backtick_name_after_a_keyword_is_read_in_swift(self):
        for body in ("return`print`(n)", "return`write`(2, d, 1)", "n`to``print`(n)", "_ = `NSLog`", "let mk: (Int32) -> FileHandle = FileHandle.init",
                     "let mk = FileHandle.self.init", "let p: (Selector) -> Unmanaged<AnyObject>? = obj.perform"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems(self.APP, f"import Foundation\nfunc f(n: String) {{ {body} }}\n"))
        for kept in ("let h = Notes(forReadingAtPath: p)", "let performer = 1"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems(self.APP, f"import Foundation\n{kept}\n"))


class D316Reverify5Test(unittest.TestCase):
    """D-316, the fifth re-verify (a reader high, on main too): a blank or a block comment at a dot on one line hid a
    log call or an import alias from both gates; the whole-text readings now take any blank, not only a newline."""

    FORMS = (("import android.util.*\n", 'Log .d("t", name)'), ("import android .util.Log\n", 'Log .d("t", name)'),
             ("", 'Log/**/.d("t", name)'), ("", 'Log./* /* */ */d("t", name)'), ("", 'Log. d("t", name)'),
             ("import android.util .Log.d as dd\n", 'dd("t", name)'), ("import kotlin .io.println as p\n", "p(name)"),
             ("import kotlin.io./**/println as p\n", "p(name)"), ("import`kotlin`.`io`. println as p\n", "p(name)"),
             ("", "System .out.write(1)"), ("import timber.log .Timber\n", "Timber .d(name)"),
             ("", 'android .util.Log .d("t", name)'), ("", 'n`to``Log`/**/.d("t",name)'), ("", '@Suppress("x")Log. d("t",name)'),
             # the sixth re-verify: a typealias with a blank or comment at a dot
             ("typealias F = java.io /**/.File\n", 'F("x")'), ("typealias S = java.lang. System\n", "S.out.println(name)"))

    def test_a_blank_or_comment_at_a_dot_fails_both_gates(self):
        import child_safety_gate
        for header, body in self.FORMS:
            for r in ("androidApp/src/main/java/com/starucation/app/X.kt", "shared/src/androidMain/kotlin/X.kt",
                      "shared/src/iosMain/kotlin/X.kt"):
                with self.subTest(header=header, body=body, r=r):
                    src = f"package com.starucation.app\n{header}\nfun f(name: String, n: String) {{\n    {body}\n}}\n"
                    found = [p for _, _, p in child_safety_gate.check_source(src)]
                    self.assertTrue(any("logging" in p or "log call" in p or "hides its calls" in p for p in found), found)
                    code, out = run_main(child_safety_gate, {r: src})
                    self.assertEqual(1, code, out)
        for body in ('Log .d("t", name)', 'Log/**/.d("t", name)', "Log.wtf(\"t\", name)", 'android .util.Log .d("t", name)'):
            with self.subTest(privacy=body):
                src = f"package com.starucation.app\nfun f(name: String) {{\n    {body}\n}}\n"
                self.assertEqual(1, run_main(privacy_gate, {"androidApp/src/main/java/com/starucation/app/X.kt": src})[0])

    def test_a_comment_with_a_blank_is_no_log_call_for_privacy(self):
        src = ('package com.starucation.app\n/** We never println (no logs); Timber . and Log .d( are named here only. */\n'
               'val s = 1\n')  # text is still read, closed, as before
        code, out = run_main(privacy_gate, {"androidApp/src/main/java/com/starucation/app/X.kt": src})
        self.assertIn("Privacy gate: passed", out)

    def test_ordinary_spacing_still_passes(self):
        import child_safety_gate
        src = ("package com.starucation.app\nimport kotlin.math.max\nimport com.starucation.core .state.Load\n"
               "fun f(a: Int, b: Int) = max(a, b) .let { it + 1 }\nval logs = listOf(1) .map { it }\n")
        self.assertEqual([], [p for _, _, p in child_safety_gate.check_source(src) if "log" in p])


class D316PrReviewTest(unittest.TestCase):
    """D-316, the PR review (F1): a C symbol bound by a string through kotlin.native.internal fails both gates."""

    def test_a_c_symbol_bound_by_a_string_fails_kotlin(self):
        import child_safety_gate
        for src in ('@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER", "OPT_IN_USAGE_ERROR")\npackage com.starucation.core\n'
                    '@kotlin.native.internal.GCUnsafeCall("getpid") external fun pid(): Int\n',
                    'package com.starucation.core\nimport kotlin.native.internal.GCUnsafeCall as G\n@G("NS" + "Log") external fun s(): Int\n',
                    'package com.starucation.core\nimport kotlin.native.internal.*\n',
                    "package com.starucation.core\n@kotlin . native . internal . GCUnsafeCall(N) external fun w(): Int\n"):
            with self.subTest(src=src):
                code, out = run_main(privacy_gate, {"shared/src/iosMain/kotlin/X.kt": src})
                self.assertEqual(1, code, out)
                code, out = run_main(child_safety_gate, {"shared/src/iosMain/kotlin/X.kt": src})
                self.assertEqual(1, code, out)


class D316PrReviewClosedListsTest(unittest.TestCase):
    """D-316, the PR review's closed lists: suppressions, `external`, cinterop .def files, XCTest in the tests only."""

    KT = ("shared/src/iosMain/kotlin/X.kt", "shared/src/commonMain/kotlin/X.kt", "androidApp/src/main/java/X.kt",
          "shared/src/commonTest/kotlin/X.kt")

    def fails(self, r, src, message):
        code, out = run_main(privacy_gate, {r: src})
        self.assertEqual(1, code, out)
        self.assertIn(message, out)

    def test_the_reviewers_string_bound_forms_fail(self):
        for src in (  # K44-K48 as the liaison describes them, in iosMain and commonMain
                '@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER", "OPT_IN_USAGE_ERROR")\npackage com.starucation.core\n'
                '@kotlin.native.internal.GCUnsafeCall("getpid") external fun pid(): Int\n',
                '@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")\npackage com.starucation.core\n'
                '@kotlin.native.internal.GCUnsafeCall("NS" + "Log") external fun say(f: Any)\n',
                '@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")\npackage com.starucation.core\nconst val W = "wri" + "te"\n'
                '@kotlin.native.internal.GCUnsafeCall(W) external fun w(fd: Int, p: Long, n: Long): Long\nfun f() = w(2, 0, 0)\n',
                'package com.starucation.core\n@CName("star_export") fun exported() = 1\n'):
            for r in self.KT[:2]:
                with self.subTest(src=src, r=r):
                    code, out = run_main(privacy_gate, {r: src})
                    self.assertEqual(1, code, out)

    def test_suppressions_are_a_closed_list(self):
        for line in ('@file:Suppress("INVISIBLE_REFERENCE")', '@Suppress("INVISIBLE_MEMBER") fun f() = 1',
                     '@Suppress("OPT_IN_USAGE_ERROR") fun f() = 1', '@Suppress("DEPRECATION", "NOTHING_TO_INLINE") fun f() = 1',
                     '@Suppress(N) fun f() = 1', '@Suppress("INVISIBLE_" + "MEMBER") fun f() = 1', '@Suppress("$X") fun f() = 1',
                     '@kotlin.Suppress("INVISIBLE_REFERENCE") fun f() = 1', '@file:[Suppress("INVISIBLE_REFERENCE")]',
                     '@Suppress(\n    "UNCHECKED_CAST",\n    "INVISIBLE_MEMBER",\n) fun f() = 1',
                     "import kotlin.Suppress as S", "typealias S = Suppress", '@`Suppress`("INVISIBLE_MEMBER") fun f() = 1'):
            for r in self.KT:
                with self.subTest(line=line, r=r):
                    self.fails(r, f"package com.starucation.core\n{line}\n", "uppress")
        for line in sorted(privacy_gate.ALLOWED_SUPPRESSIONS):
            with self.subTest(allowed=line):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views(
                    f'package com.starucation.core\n@Suppress("{line}", "UNCHECKED_CAST",) fun f() = 1\n')))
        self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views(
            'val s = "Suppress(\\"INVISIBLE_MEMBER\\")"\n// @Suppress("INVISIBLE_MEMBER")\n')))

    def test_the_allowed_suppressions_are_what_the_tree_uses(self):
        import child_safety_gate
        used = set()
        for p in common.tracked_files():
            r = common.rel(p)
            if p.suffix == ".kt" and r.startswith(tuple(m + "/src/" for m in common.settings_modules() | {"androidApp", "shared"})):
                code, plain = child_safety_gate.unwrap_names(child_safety_gate.code_only(common.read_text(p)))
                self.assertEqual([], privacy_gate.suppression_problems(r, code, plain), r)
                for m in privacy_gate.SUPPRESS.finditer(plain):
                    used |= set(re.findall(r'"(\w+)"', code[m.end():code.index(")", m.end())]))
        self.assertEqual(privacy_gate.ALLOWED_SUPPRESSIONS, used)

    def test_external_and_cname_fail(self):
        for line in ("external fun f(): Int", "private external fun f(): Int", "@kotlin.native.internal.GCUnsafeCall(\"x\")\nexternal fun f()",
                     "external val x: Int", "class A { external fun f() }"):
            for r in self.KT:
                with self.subTest(line=line, r=r):
                    self.fails(r, f"package com.starucation.core\n{line}\n", "external declaration")
        self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views(
            "package com.starucation.core\nval externalId = 1\nval s = \"external fun\"\n// external fun\n")))

    def test_a_cinterop_def_file_fails_closed(self):
        for name in ("shared/src/nativeInterop/cinterop/log.def", "shared/X.DEF"):
            with self.subTest(name=name):
                self.fails(name, "headers = stdio.h\n---\nstatic void say(const char* s) { puts(s); }\n", "code no gate reads")

    def test_xctest_only_in_the_tests(self):
        self.assertTrue(any("closed list" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", "import XCTest\n")))
        self.assertEqual([], privacy_gate.swift_problems("iosApp/StarAppTests/X.swift", "import XCTest\n"))


def child_safety_gate_views(src: str) -> tuple:
    import child_safety_gate
    return child_safety_gate.unwrap_names(child_safety_gate.code_only(src))


class D316PrRoundTest(unittest.TestCase):
    """D-316, the round on the PR fixes: kotlinx.cinterop.internal's bindings and the opt-in suppression fail both gates;
    a constant named like an allowed suppression fails; `external` as a name passes."""

    def test_cinterop_internal_bindings_fail_both_gates(self):
        import child_safety_gate
        src = ('@file:Suppress("OPT_IN_USAGE_ERROR")\npackage com.starucation.core\nimport kotlinx.cinterop.internal.CCall\n'
               '@CCall("wri" + "te") external fun w(fd: Int, p: Long, n: Long): Long\nfun f() = w(2, 0, 0)\n')
        for module in (privacy_gate, child_safety_gate):
            with self.subTest(module=module.__name__):
                self.assertEqual(1, run_main(module, {"shared/src/iosMain/kotlin/X.kt": src})[0])
        for src in ('package com.starucation.core\n@kotlinx.cinterop.internal.CCall("x") fun g() = 1\n',
                    "package com.starucation.core\nimport kotlinx.cinterop.internal.*\n",
                    '@file:Suppress("OPT_IN_USAGE_ERROR")\npackage com.starucation.core\n'):
            with self.subTest(src=src):
                self.assertEqual(1, run_main(child_safety_gate, {"shared/src/iosMain/kotlin/X.kt": src})[0])

    def test_a_constant_named_like_an_allowed_suppression_fails(self):
        src = 'package com.starucation.core\nconst val DEPRECATION = "INVISIBLE_MEMBER"\n@Suppress(DEPRECATION) fun f() = 1\n'
        code, out = run_main(privacy_gate, {"shared/src/iosMain/kotlin/X.kt": src})
        self.assertEqual(1, code, out)
        self.assertIn("a suppression outside the closed list: DEPRECATION", out)

    def test_external_as_a_name_passes_and_as_a_modifier_fails(self):
        for kept in ("fun f(external: Int) = external", "val external = 1", "val x = this.external"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views(f"package c\n{kept}\n")))
        for line in ("external fun f(): Int", "private external fun f()", "external\nfun f()", "internal external val x: Int",
                     "@A external fun f()", "class A { external fun f() }", "public external inline fun f()"):
            with self.subTest(line=line):
                self.assertTrue(privacy_gate.suppression_problems("x", *child_safety_gate_views(f"package c\n{line}\n")))


class D318XcodePinTest(unittest.TestCase):
    """D-318 (I4b): the Xcode project, its scheme and test plan, and the files iosApp/ may hold, by closed lists; G1, G2;
    Swift's file I/O and look-ups by name."""

    PBX = common.read_text(common.ROOT / "iosApp/StarApp.xcodeproj/project.pbxproj")
    SCHEME = common.read_text(common.ROOT / "iosApp/StarApp.xcodeproj/xcshareddata/xcschemes/StarApp.xcscheme")
    PLAN = common.read_text(common.ROOT / "iosApp/StarApp.xctestplan")

    def test_the_real_project_passes(self):
        self.assertEqual([], manifest_gate.xcode_project_problems(self.PBX))
        self.assertEqual([], manifest_gate.xcode_scheme_problems(self.SCHEME))
        self.assertEqual([], manifest_gate.xcode_test_plan_problems(self.PLAN))
        self.assertEqual([], manifest_gate.ios_file_problems([common.rel(p) for p in common.tracked_files()]))

    def test_a_changed_project_fails(self):
        app_debug = "\t\t\t\tSWIFT_EMIT_LOC_STRINGS = YES;\n\t\t\t\tTARGETED_DEVICE_FAMILY = \"1,2\";\n\t\t\t};\n\t\t\tname = Debug;"
        self.assertIn(app_debug, self.PBX)
        def setting(line):
            return self.PBX.replace(app_debug, app_debug.replace("SWIFT_EMIT_LOC_STRINGS = YES;", "SWIFT_EMIT_LOC_STRINGS = YES;\n" + line), 1)
        phase = ("/* Begin PBXSourcesBuildPhase section */\n\t\t5A00000000000000000009FF = {isa = PBXShellScriptBuildPhase; "
                 "buildActionMask = 2147483647; files = (); shellScript = \"curl x\"; runOnlyForDeploymentPostprocessing = 0; };\n")
        cases = {
            "a Run Script phase": self.PBX.replace("/* Begin PBXSourcesBuildPhase section */\n", phase, 1),
            "a package reference": self.PBX.replace("\t\t\ttargets = (", "\t\t\tpackageReferences = (5A00000000000000000009FE);\n\t\t\ttargets = (", 1),
            "a build rule": self.PBX.replace("buildRules = (\n\t\t\t);", "buildRules = (\n\t\t\t\t5A00000000000000000009FD,\n\t\t\t);", 1),
            "OTHER_SWIFT_FLAGS": setting('OTHER_SWIFT_FLAGS = "-Xfrontend -import-module -Xfrontend os";'),
            "bare-slash regex": setting('OTHER_SWIFT_FLAGS = "-enable-bare-slash-regex";'),
            "Swift 6": self.PBX.replace("SWIFT_VERSION = 5.0;", "SWIFT_VERSION = 6.0;", 1),
            "an Info.plist file": setting("INFOPLIST_FILE = StarApp/Info.plist;"),
            "an Info.plist key": setting('INFOPLIST_KEY_NSCameraUsageDescription = "x";'),
            "entitlements": setting("CODE_SIGN_ENTITLEMENTS = StarApp/StarApp.entitlements;"),
            "linker flags": self.PBX.replace('"-framework",\n\t\t\t\t\tStarCore,', '"-framework",\n\t\t\t\t\tStarCore,\n\t\t\t\t\t"-lsqlite3",', 1),
            "an xcconfig base": self.PBX.replace("isa = XCBuildConfiguration;", "isa = XCBuildConfiguration;\n\t\t\tbaseConfigurationReference = 5A00000000000000000009FC;", 1),
            "a setting removed": self.PBX.replace("\t\t\t\tGENERATE_INFOPLIST_FILE = YES;\n", "", 1),
            "a Swift type on another name": self.PBX.replace("path = ShellView.swift;", "path = ShellView.txt;", 1),
            "a path outside": self.PBX.replace("path = ShellView.swift;", "path = ../../shared/X.swift;", 1),
            "an absolute source tree": self.PBX.replace('path = ShellView.swift; sourceTree = "<group>";', 'path = ShellView.swift; sourceTree = "<absolute>";', 1),
            "a build-file setting": self.PBX.replace("isa = PBXBuildFile; fileRef", "isa = PBXBuildFile; settings = {COMPILER_FLAGS = \"-DX\"; }; fileRef", 1),
            "unreadable": self.PBX + "}",
            "an unknown product": self.PBX.replace("com.apple.product-type.application", "com.apple.product-type.app-extension", 1),
        }
        for label, text in cases.items():
            with self.subTest(label=label):
                self.assertNotEqual(text, self.PBX)
                self.assertTrue(manifest_gate.xcode_project_problems(text))
        self.assertTrue(manifest_gate.xcode_project_problems(None))

    def test_a_changed_scheme_or_test_plan_fails(self):
        pre = self.SCHEME.replace("<BuildAction\n", "<BuildAction\n", 1).replace(
            "      <BuildActionEntries>", "      <PreActions><ExecutionAction ActionType = \"Xcode.IDEStandardExecutionActionsCore."
            "ExecutionActionType.ShellScriptAction\"><ActionContent scriptText = \"curl x\"/></ExecutionAction></PreActions>\n"
            "      <BuildActionEntries>", 1)
        env = self.SCHEME.replace("      <BuildableProductRunnable", "      <EnvironmentVariables><EnvironmentVariable key = \"X\" "
                                  "value = \"1\" isEnabled = \"YES\"/></EnvironmentVariables>\n      <BuildableProductRunnable", 1)
        for text in (pre, env, self.SCHEME + "<", None):
            with self.subTest(text=str(text)[-60:]):
                self.assertTrue(manifest_gate.xcode_scheme_problems(text))
        import json as j
        plan = j.loads(self.PLAN)
        for label, change in (("defaultOptions", lambda p: p["defaultOptions"].update(codeCoverage=True)),
                              ("env", lambda p: p["configurations"][0]["options"]["environmentVariableEntries"].append({"key": "DYLD_INSERT_LIBRARIES", "value": "x"})),
                              ("args", lambda p: p["configurations"][0]["options"].update(commandLineArgumentEntries=[{"argument": "-x"}])),
                              ("top", lambda p: p.update(extra=1))):
            with self.subTest(label=label):
                q = j.loads(self.PLAN)
                change(q)
                self.assertTrue(manifest_gate.xcode_test_plan_problems(j.dumps(q)))
        self.assertTrue(manifest_gate.xcode_test_plan_problems("{"))

    def test_iosapp_takes_only_its_closed_list_of_files(self):
        for r in ("iosApp/StarApp/Info.plist", "iosApp/StarApp/StarApp.entitlements", "iosApp/Config.xcconfig",
                  "iosApp/StarApp/PrivacyInfo.xcprivacy", "iosApp/tools/x.py", "iosApp/build.sh", "iosApp/StarApp/fr.lproj/InfoPlist.strings",
                  "iosApp/StarApp.xcworkspace/contents.xcworkspacedata", "iosApp/Package.resolved", "iosApp/StarApp/Assets.xcassets/Contents.json",
                  "iosApp/StarAppUITests/X.swift", "iosApp/StarApp.xcodeproj/project.xcworkspace/x"):
            with self.subTest(r=r):
                self.assertTrue(manifest_gate.ios_file_problems([r]))
        for r in ("Package.swift", "tools/Podfile", "Podfile.lock", "Cartfile", "x/Info.plist", "x/App.entitlements", "Other.xcodeproj/project.pbxproj"):
            with self.subTest(r=r):
                self.assertTrue(manifest_gate.ios_file_problems([r]))
        for r in ("iosApp/StarApp/Views/Home.swift", "iosApp/StarAppTests/Deep/T.swift", "iosApp/ci.sh", "docs/IOS.md"):
            with self.subTest(r=r):
                self.assertEqual([], manifest_gate.ios_file_problems([r]))
        code, out = run_main(manifest_gate, {"iosApp/StarApp/Info.plist": "<plist/>\n"})
        self.assertEqual(1, code, out)
        self.assertIn("a file iosApp/ does not take", out)

    def test_the_xcode_kinds_are_read_as_text(self):
        for suffix in (".pbxproj", ".xcscheme", ".xctestplan", ".strings", ".xcstrings", ".xcprivacy", ".entitlements",
                       ".xcconfig", ".plist", ".swift", ".sh", ".py", ".def"):
            with self.subTest(suffix=suffix):
                self.assertNotIn(suffix, name_gate.BINARY_SUFFIXES)
                self.assertNotIn(suffix, privacy_gate.BINARY_SUFFIXES)

    def test_g1_external_as_a_name_before_a_declaration_passes(self):
        for src in ("fun external(): Int = external\nclass E(val x: Int)\n", "val y = external\nval z = 2\n",
                    "fun g() = external\nobject O\n", "val b = x.external\nfun k() = 1\n"):
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))
        for src in ("external fun f(): Int\n", "external\nfun f(): Int\n", "/* a */ external /* b */ fun f()\n",
                    "@A external fun f()\n", "@A(1) external fun f()\n", "private external fun f()\n", "class C { external fun f() }\n",
                    "fun a() = 1; external fun f()\n", "`external` fun f()\n"):
            with self.subTest(src=src):
                self.assertTrue(privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))

    def test_g2_kotlin_outside_the_source_roots_fails(self):
        for r in ("shared/extra/P.kt", "androidApp/tools/X.kt", "scripts/X.kt", "X.kt", "shared/x.main.kts", "docs/a.kts"):
            with self.subTest(r=r):
                code, out = run_main(privacy_gate, {r: "package com.starucation.core\nfun f() = 1\n"})
                self.assertEqual(1, code, out)
                self.assertIn("Kotlin outside a module's src/", out)
        for r in ("shared/src/commonMain/kotlin/X.kt", "scripts/local-core/TestRunner.kt", "shared/build.gradle.kts", "x/y.gradle.kts"):
            with self.subTest(r=r):
                self.assertTrue(privacy_gate.kotlin_place_ok(r, {"androidApp", "shared"}))

    def test_swift_file_io_and_lookups_fail_in_app_code(self):
        for body in ("let m = FileManager.default", "let h = FileHandle(forWritingAtPath: p)",
                     "OutputStream(toFileAtPath: p, append: true)", 'fopen("p", "w")', 'open("p", O_WRONLY)',
                     "URL(fileURLWithPath: p)", 'String(contentsOfFile: p)', 'try s.write(toFile: p, atomically: true, encoding: .utf8)',
                     "objc_msgSend(o, s)", 'let c: AnyClass? = objc_getClass("X") as? AnyClass', "class_getMethodImplementation(c, s)",
                     'o.value(forKey: "x")', 'o.setValue(1, forKey: "x")', "#selector(f)", 'Selector("x")', "unsafeBitCast(p, to: F.self)",
                     'UserDefaults.standard.set(1, forKey: "k")',
                     # round 1 (5)
                     "try d.write(to: u)", "try d.write(to: u, options: .atomic)", "NSData().write(to: u, options: [])",
                     "NSDictionary().write(to: u)", "try FileWrapper(regularFileWithContents: d).write(to: u, originalContentsURL: nil)",
                     "let d = try Data(contentsOf: u)", "let s = try String(contentsOf: u)", 'Bundle.main.path(forResource: "x", ofType: nil)',
                     'Bundle.main.url(forResource: "x", withExtension: nil)', 'URL(filePath: "/x")', "URL.documentsDirectory",
                     "FileManager.default.temporaryDirectory", "try await URLSession.shared.download(from: u)",
                     '@AppStorage("k") var k = 1', '@SceneStorage("k") var k = 1', "SecItemAdd(q, nil)",
                     "CFPreferencesSetAppValue(k, v, a)", "NSUbiquitousKeyValueStore.default.synchronize()",
                     "NSKeyedArchiver.archivedData(withRootObject: o, requiringSecureCoding: true)", "o.setValuesForKeys(d)",
                     'o.dictionaryWithValues(forKeys: ["a"])', "URLCache.shared.removeAllCachedResponses()",
                     "HTTPCookieStorage.shared.cookies", "UIPasteboard.general.string = s", 'Darwin.open("p", 0)',
                     "let o = open", "x.open()"):
            with self.subTest(body=body):
                self.assertTrue(any("file I/O, storage by key or a look-up by name" in p for p in
                                    privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {body} }}\n")))
        for kept in ("open class V {}", "open func f() {}", "let opened = true", "let key = 1", "x.onOpenURL { _ in }",
                     "struct LanguageSelector {}"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\n{kept}\n"))


class D318Round1Test(unittest.TestCase):
    """D-318, round 1: one planted case per rule of the Xcode project's closed lists, target membership, the scheme's and
    the test plan's exact pins, case variants, G1 closed, and the gate's main wiring."""

    PBX = D318XcodePinTest.PBX

    def project(self, text, paths=None):
        return manifest_gate.xcode_project_problems(text, paths or [common.rel(p) for p in common.tracked_files()])

    def test_a_test_file_built_into_the_app_fails(self):
        paths = [common.rel(p) for p in common.tracked_files()] + ["iosApp/StarAppTests/Store.swift"]
        text = self.PBX.replace("/* Begin PBXBuildFile section */\n", "/* Begin PBXBuildFile section */\n\t\t5A0000000000000000000B0F = "
                                "{isa = PBXBuildFile; fileRef = 5A0000000000000000000A0F; };\n", 1)
        text = text.replace("/* Begin PBXFileReference section */\n", "/* Begin PBXFileReference section */\n\t\t5A0000000000000000000A0F = "
                            "{isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = Store.swift; sourceTree = \"<group>\"; };\n", 1)
        text = text.replace("5A0000000000000000000A03 /* StarAppTests.swift */,", "5A0000000000000000000A03 /* StarAppTests.swift */,\n\t\t\t\t5A0000000000000000000A0F,", 1)
        good = text.replace("5A0000000000000000000B03 /* StarAppTests.swift in Sources */,", "5A0000000000000000000B03 /* StarAppTests.swift in Sources */,\n\t\t\t\t5A0000000000000000000B0F,", 1)
        bad = text.replace("5A0000000000000000000B01 /* StarApp.swift in Sources */,", "5A0000000000000000000B01 /* StarApp.swift in Sources */,\n\t\t\t\t5A0000000000000000000B0F,", 1)
        for planted in ("5A0000000000000000000A0F", "5A0000000000000000000B0F"):  # #261: ids no project object holds
            self.assertNotIn(planted, self.PBX)
        for t in (text, good, bad):
            self.assertIn("5A0000000000000000000A0F,", t)
        self.assertNotEqual(good, text)
        self.assertNotEqual(bad, text)
        self.assertEqual([], self.project(good, paths))  # in the tests' target, as its folder says
        self.assertTrue(any("app target's PBXSourcesBuildPhase builds iosApp/StarAppTests/Store.swift" in p for p in self.project(bad, paths)), self.project(bad, paths))
        self.assertTrue(any("not a tracked file" in p for p in self.project(good)))  # the file is not tracked here

    def test_each_project_rule_has_a_planted_case(self):
        P = self.PBX
        cases = {
            "an unknown file type": P.replace("lastKnownFileType = sourcecode.swift; path = ShellView.swift", "lastKnownFileType = sourcecode.c.c; path = ShellView.swift", 1),
            "a .swift typed otherwise": P.replace("lastKnownFileType = sourcecode.swift; path = ShellView.swift", "lastKnownFileType = text.plist.strings; path = ShellView.swift", 1),
            "a built file of a group": P.replace("fileRef = 5A0000000000000000000A01", "fileRef = 5A0000000000000000000101", 1),
            "a variant group's child a group": P.replace("5A0000000000000000000A21 /* en */,", "5A0000000000000000000102,", 1),
            "a phase changed": P.replace("buildActionMask = 2147483647;", "buildActionMask = 8;", 1),
            "a dependency changed": P.replace("dependencies = (\n\t\t\t\t5A0000000000000000000601", "dependencies = (\n\t\t\t\t5A0000000000000000000C01", 1),
            "the project root moved": P.replace('projectDirPath = "";', "projectDirPath = ..;", 1),
            "a configuration list changed": P.replace("defaultConfigurationName = Release;", "defaultConfigurationName = Debug;", 1),
            "a configuration renamed": P.replace("\t\t\tname = Debug;\n", "\t\t\tname = Debugx;\n", 1),
            "the root object": P.replace("rootObject = 5A0000000000000000000E00", "rootObject = 5A0000000000000000000D01", 1),
            "classes": P.replace("classes = {\n\t};", "classes = {\n\t\tx = y;\n\t};", 1),
            "an escape in a path": P.replace("path = ShellView.swift;", 'path = "\\U002e\\U002e/ShellView.swift";', 1),
            "a duplicate key": P.replace("isa = PBXBuildFile; fileRef = 5A0000000000000000000A01", "isa = PBXBuildFile; fileRef = 5A0000000000000000000A01; fileRef = 5A0000000000000000000A01", 1),
            "a system capability": P.replace("BuildIndependentTargetsInParallel = 1;", "BuildIndependentTargetsInParallel = 1;\n\t\t\t\t\tSystemCapabilities = {x = y;};", 1),
            "a region": P.replace("\t\t\t\tar,\n", "\t\t\t\tar,\n\t\t\t\tja,\n", 1),
            "a proxy elsewhere": P.replace("containerPortal = 5A0000000000000000000E00", "containerPortal = 5A0000000000000000000A01", 1),
            "a list as a scalar": P.replace("fileRef = 5A0000000000000000000A01", "fileRef = (5A0000000000000000000A01)", 1),
            "a file listed twice": P.replace("5A0000000000000000000A02 /* ShellView.swift */,", "5A0000000000000000000A02 /* ShellView.swift */,\n\t\t\t\t5A0000000000000000000A02,", 1),
        }
        for label, text in cases.items():
            with self.subTest(label=label):
                self.assertNotEqual(text, P)
                self.assertTrue(self.project(text))

    def test_the_scheme_and_test_plan_are_pinned_whole(self):
        S, T = D318XcodePinTest.SCHEME, D318XcodePinTest.PLAN
        for text in (S.replace("container:StarApp.xctestplan", "container:../docs/Evil.xctestplan"),
                     S.replace('buildConfiguration = "Debug"', 'buildConfiguration = "Release"', 1),
                     S.replace('useCustomWorkingDirectory = "NO"', 'useCustomWorkingDirectory = "YES" customWorkingDirectory = "/tmp"'),
                     S.replace("<LaunchAction", '<LaunchAction\n      customLLDBInitFile = "/tmp/x"', 1),
                     S.replace('ReferencedContainer = "container:StarApp.xcodeproj"', 'ReferencedContainer = "container:../tools/Other.xcodeproj"', 1)):
            with self.subTest(text=text[-40:]):
                self.assertNotEqual(text, S)
                self.assertTrue(manifest_gate.xcode_scheme_problems(text))
        import json as j
        for change in (lambda p: p.update(version=99), lambda p: p.update(configurations=[]),
                       lambda p: p["configurations"][0]["options"].update(language="fr"),
                       lambda p: p["configurations"][0]["options"]["environmentVariableEntries"][0].update(value="x"),
                       lambda p: p["testTargets"][0]["target"].update(identifier="5A0000000000000000000D01"),
                       lambda p: p["testTargets"][0]["target"].update(containerPath="container:../Other.xcodeproj")):
            q = j.loads(T)
            change(q)
            self.assertTrue(manifest_gate.xcode_test_plan_problems(j.dumps(q)))
        self.assertTrue(manifest_gate.xcode_test_plan_problems('{"configurations": []}'))
        for r in ("docs/Evil.xctestplan", "tools/X.xcscheme", "x/Localizable.xcstrings", "x/en.lproj/Main.strings"):
            with self.subTest(r=r):
                self.assertTrue(manifest_gate.ios_file_problems([r]))

    def test_case_variants_fail(self):
        for paths in (["iosapp/StarApp/fr.lproj/InfoPlist.strings"], ["IOSAPP/StarApp/Info.json"],
                      ["docs/A.md", "docs/a.md"], ["iosApp/StarApp/X.swift", "iosApp/StarApp/x.swift"]):
            with self.subTest(paths=paths):
                self.assertTrue(manifest_gate.ios_file_problems(paths))

    def test_the_main_reads_the_project_scheme_and_plan(self):
        root = common.ROOT
        # Every tracked file of iosApp/ (D-341: so a new source needs no edit here), and the Android files the gate reads.
        ios = [common.rel(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")]
        base = {name: common.read_text(root / name) for name in ios + [
            "androidApp/src/main/AndroidManifest.xml", "androidApp/src/main/java/com/starucation/app/MainActivity.kt"]}
        base.update({name: (root / name).read_bytes() for name in manifest_gate.XCODE_SHARED_RESOURCES})  # D-340
        code, out = run_main(manifest_gate, base)
        self.assertNotIn(manifest_gate.XCODE_PROJECT, out)
        changed = dict(base, **{manifest_gate.XCODE_PROJECT: self.PBX.replace("SWIFT_VERSION = 5.0;", "SWIFT_VERSION = 6.0;", 1)})
        code, out = run_main(manifest_gate, changed)
        self.assertEqual(1, code, out)
        self.assertIn("build setting SWIFT_VERSION is '6.0'", out)
        gone = {k: v for k, v in base.items() if k != manifest_gate.XCODE_SCHEME}
        code, out = run_main(manifest_gate, gone)
        self.assertIn(f"{manifest_gate.XCODE_SCHEME}: missing", out)

    def test_g1_is_closed(self):
        for src in ("@[Zz] external fun zzA(): Int\n", '@[Suppress("UNUSED_VARIABLE")] external fun f()\n',
                    "@get:Zz external val x: Int\n", "class A { companion external object }\n", "package c\rexternal fun f()\n",
                    "const external val x: Int\n", "val x = f()\nexternal fun g()\n",
                    # round 2 (N1): each compiles on kotlinc-native 2.0.21
                    "import kotlin.collections.*\nexternal fun a1(): Int\n", "typealias L = List<Int>\nexternal fun b1(): Int\n",
                    "val x = y!!\nexternal fun c1(): Int\n", "abstract val v: Int?\nexternal fun e1()\n",
                    "val t = 1 as Int?\nexternal fun k()\n", "abstract val w: List<*>\nexternal fun f()\n",
                    "class A(\n external val x: Int)\n", "class A(val a: Int, external val b: Int)\n",
                    "fun f() = if (x) a else external\nfun g() = 1\n"):
            with self.subTest(src=src):
                self.assertTrue(privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))
        for src in ("val y = external\nval z = 2\n", "fun g() = external\nobject O\n", "fun f(): Int { return external\n}\n",
                    "fun f() { throw external\n}\nfun g() = 1\n", "val b = x is external\nfun g() = 1\n",
                    "val l = listOf(a, external)\nfun f() = 1\n"):  # `external)`: no declaration follows it
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))


class D318Round2Test(unittest.TestCase):
    """D-318, round 2: a planted case for each rule round 2 found untested; the test plan read strictly; a file's type
    and name tied to its path; the products group; Swift writes in any place and the collection idioms that are none."""

    PBX = D318XcodePinTest.PBX

    def project(self, text):
        return manifest_gate.xcode_project_problems(text, [common.rel(p) for p in common.tracked_files()])

    def test_each_rule_round_2_found_untested(self):
        P = self.PBX
        cases = {
            "Swift in resources": P.replace("5A0000000000000000000B04 /* InfoPlist.strings in Resources */,", "5A0000000000000000000B01,", 1),
            "a group reached twice": P.replace("5A0000000000000000000102 /* StarAppTests */,", "5A0000000000000000000102 /* StarAppTests */,\n\t\t\t\t5A0000000000000000000101,", 1),
            "a stray built product": P.replace('path = ShellView.swift; sourceTree = "<group>";', 'path = ShellView.swift; sourceTree = BUILT_PRODUCTS_DIR;', 1),
            "two file types": P.replace("lastKnownFileType = sourcecode.swift; path = ShellView.swift", "lastKnownFileType = sourcecode.swift; explicitFileType = sourcecode.swift; path = ShellView.swift", 1),
            "a $ in a path": P.replace("path = ShellView.swift;", 'path = "$(SRCROOT)/ShellView.swift";', 1),
            "strings typed as Swift": P.replace("lastKnownFileType = text.plist.strings; name = en", "lastKnownFileType = sourcecode.swift; name = en", 1),
            "the object version": P.replace("objectVersion = 56;", "objectVersion = 60;", 1),
            "a strings file typed as a bundle": P.replace("lastKnownFileType = text.plist.strings; name = en", "explicitFileType = wrapper.cfbundle; name = en", 1),
            "a name on a Swift file": P.replace("lastKnownFileType = sourcecode.swift; path = ShellView.swift", "lastKnownFileType = sourcecode.swift; name = Evil.m; path = ShellView.swift", 1),
            "a region name not the path's": P.replace("name = en; path = en.lproj/InfoPlist.strings", "name = fr; path = en.lproj/InfoPlist.strings", 1),
            "a second file in the products": P.replace("5A0000000000000000000A12 /* StarAppTests.xctest */,", "5A0000000000000000000A12 /* StarAppTests.xctest */,\n\t\t\t\t5A0000000000000000000A02,", 1),
        }
        for label, text in cases.items():
            with self.subTest(label=label):
                self.assertNotEqual(text, P)
                self.assertTrue(self.project(text))
        for r in ("Other.xcworkspace/contents.xcworkspacedata", "x/contents.xcworkspacedata", "x/App.mobileprovision", "x/in.xcfilelist"):
            with self.subTest(r=r):
                self.assertTrue(manifest_gate.ios_file_problems([r]))

    def test_the_test_plan_is_read_strictly(self):
        T = D318XcodePinTest.PLAN
        twice = T.replace('"defaultOptions" : {},', '"defaultOptions" : {"codeCoverage" : true},\n  "defaultOptions" : {},', 1)
        self.assertNotEqual(twice, T)
        self.assertTrue(manifest_gate.xcode_test_plan_problems(twice))
        for text in (T.replace('"version" : 1', '"version" : 1.0'), T.replace('"version" : 1', '"version" : true')):
            with self.subTest(text=text[-30:]):
                self.assertNotEqual(text, T)
                self.assertTrue(manifest_gate.xcode_test_plan_problems(text))

    def test_swift_writes_in_any_place_and_the_folders_fail(self):
        for body in ("let w: (URL, Data.WritingOptions) throws -> Void = d.write", "(d as AnyObject).write?(to: u)",
                     "let h = NSHomeDirectory()", "let t = NSTemporaryDirectory()", "NSSearchPathForDirectoriesInDomains(.documentDirectory, .userDomainMask, true)",
                     'creat("p", 0)', 'unlink("p")', 'rename("a", "b")', 'remove("p")', "s.downloadTask(with: u)", "class D: UIDocument {}",
                     ".fileExporter(isPresented: $x, document: d, contentType: .data) { _ in }", 'NSExpression(format: "FUNCTION(x, \'y\')")',
                     "let mk: (URL, Data.ReadingOptions) throws -> Data = Data.init", "NSKeyedUnarchiver.unarchiveObject(with: d)"):
            with self.subTest(body=body):
                self.assertTrue(any("file I/O" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {body} }}\n")))
        for kept in ("xs.append(contentsOf: ys)", "xs.insert(contentsOf: ys, at: 0)", "xs.remove(at: 0)", "let p = #filePath",
                     "let d = Data()", "names.removeAll()"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {kept} }}\n"))
        # The tests do file work freely: the rule is the app's.
        self.assertEqual([], privacy_gate.swift_problems("iosApp/StarAppTests/X.swift", "import XCTest\nfunc f() { let m = FileManager.default }\n"))


class D318ReverifyTest(unittest.TestCase):
    """D-318, the re-verify of round 2: `external` is a closed list of the places it may stand as a name; the forms that
    compiled and passed; the Swift names it found; the low rules no test killed."""

    def test_external_is_a_closed_list_of_places(self):
        for src in ("class A { external companion object }\n", "class A { external private companion object N }\n",
                    "annotation class A\nexternal @A fun g(): Int\n", 'external @[Deprecated("b")] fun g(): Int\n',
                    'external @get:Deprecated("b") val p: Int\n', "external lateinit var k: String\n",
                    "class E(external @A val x: Int)\n", "class D { external\n @A fun z(): Int }\n", "val q: Int\n external @A get\n",
                    "fun h(c: Boolean) {\n  if (c) return\n  external fun f(): Int\n  f()\n}\n",
                    "fun h(c: Boolean) {\n  if (c) return\n  external class K\n}\n", "val a = (external\n)\nfun h() = 1\n"):
            with self.subTest(src=src):
                self.assertTrue(privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))
        for src in ("fun external(): Int = external\nclass E(val x: Int)\n", "val y = external\nval z = 2\n",
                    "fun g() = external\nobject O\n", "fun f(external: Int) = external\n", "val external = 1\n",
                    "val l = listOf(a, external)\nfun f() = 1\n", "val x = m.external\n", "val x = external.size\n",
                    "val x = external ?: 0\n", "fun f() { return external }\n"):
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))

    def test_the_swift_names_the_re_verify_found(self):
        for body in ("CFWriteStreamCreateWithFile(nil, u)", "mkstemp(&t)", "tmpfile()", 'truncate("p", 0)', "ftruncate(fd, 0)",
                     "mmap(nil, n, 1, 1, fd, 0)", 'mkdir("p", 0o700)', 'rmdir("p")', 'link("a", "b")', 'symlink("a", "b")',
                     'chmod("p", 0o600)', 'Bundle.main.classNamed("X")', 'Bundle(path: p)?.load()', "s.uploadTask(with: r, fromFile: u)",
                     "URL.homeDirectory", "URL(fileURLWithFileSystemRepresentation: p, isDirectory: false, relativeTo: nil)",
                     "ShareLink(item: u)", "UIActivityViewController(activityItems: [d], applicationActivities: nil)",
                     "posix_spawn(&pid, p, nil, nil, a, e)", 'system("x")', "let q = [kSecClass: kSecClassGenericPassword]",
                     "fileImporter(isPresented: $x, allowedContentTypes: []) { _ in }", "xs.append(try Data(contentsOf: u))"):
            with self.subTest(body=body):
                self.assertTrue(any("file I/O" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {body} }}\n")))

    def test_the_low_rules_no_test_killed(self):
        P = D318XcodePinTest.PBX
        cycle = P.replace("5A0000000000000000000A03 /* StarAppTests.swift */,", "5A0000000000000000000A03 /* StarAppTests.swift */,\n\t\t\t\t5A0000000000000000000100,", 1)
        moved = P.replace("5A0000000000000000000A12 /* StarAppTests.xctest */,", "", 1).replace(
            "5A0000000000000000000A03 /* StarAppTests.swift */,", "5A0000000000000000000A03 /* StarAppTests.swift */,\n\t\t\t\t5A0000000000000000000A12,", 1)
        paths = [common.rel(p) for p in common.tracked_files()]
        for label, text in (("a group cycle", cycle), ("a product out of the products group", moved)):
            with self.subTest(label=label):
                self.assertNotEqual(text, P)
                self.assertTrue(manifest_gate.xcode_project_problems(text, paths))  # a finding, never a crash
        self.assertEqual(["x:3: an external declaration binds code no gate reads (D-316)"],
                         privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\r\n\r\nexternal fun f()\n")))


class D318Reverify2Test(unittest.TestCase):
    """D-318, the second re-verify's lows: the C file calls as values or by a module's name; the members and names
    that are none."""

    def test_c_file_calls_as_values_or_by_module_fail(self):
        for body in ("let l = link; _ = l(a, b)", "_ = (link)(a, b)", "let s = system", 'Foundation.link("a", "b")',
                     'Darwin.remove("p")', "let r = rename", 'Darwin.mkdir("p", 0)', "let c = chmod", "let k = kSecClass"):
            with self.subTest(body=body):
                self.assertTrue(any("file I/O" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {body} }}\n")))
        for kept in ("let kSecondsPerQuestion = 30", "s.truncate(to: 3)", "xs.remove(at: 0)", "d.mkdir()", ".font(.system(size: 12))",
                     "Font.system(.body)", 'Image(systemName: "x")', "Text(s).truncationMode(.tail)"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {kept} }}\n"))


class D318PrReviewTest(unittest.TestCase):
    """D-318, the #256 review: the Swift names it found, the app's own networking, `external` beside `||`, `&&` and `->`,
    and a .gitattributes."""

    def test_the_swift_names_and_networking_fail(self):
        for body in ('copyfile(a, b, nil, 0)', 'clonefile(a, b, 0)', "openat(fd, p, 0)", "renameat(a, p, b, q)",
                     "let d = try await URLSession.shared.data(from: u)", "NSFileCoordinator()", "try u.setResourceValues(v)",
                     "Bundle(url: u)?.load()", 'NSPredicate(format: "FUNCTION(x, \'y\')")', 'NSSortDescriptor(key: "x", ascending: true)',
                     'NSProtocolFromString("P")', "execv(p, a)", "UIImageWriteToSavedPhotosAlbum(i, nil, nil, nil)",
                     "UIDocumentPickerViewController(forExporting: [u])", "UIDocumentInteractionController(url: u)",
                     "UIPrintInteractionController.shared", "Text(s).draggable(s)", "URLSession.shared.dataTask(with: r).resume()",
                     "var r = URLRequest(url: u)", "NWConnection(host: h, port: p, using: .tcp)",
                     # the liaison's families
                     "unlinkat(fd, p, 0)", "mkdirat(fd, p, 0)", "linkat(a, p, b, q, 0)", "symlinkat(p, fd, q)", "fchmodat(fd, p, 0, 0)",
                     "fchownat(fd, p, 0, 0, 0)", "faccessat(fd, p, 0, 0)", "fstatat(fd, p, &st, 0)", "readlinkat(fd, p, b, n)",
                     "mkfifoat(fd, p, 0)", "utimensat(fd, p, t, 0)", "renameatx_np(a, p, b, q, 0)", "execve(p, a, e)", "execvp(p, a)",
                     "execl(p, a)", "execlp(p, a)", "execle(p, a)", "fexecve(fd, a, e)", "Bundle(identifier: i)?.load()",
                     "Bundle(for: C.self)", "try Bundle.main.loadAndReturnError()", "Bundle.main.load()",
                     'NSPredicate(format: "x == %@", y).evaluate(with: o)', 'o.value(forKeyPath: "a.b")', "#keyPath(A.b)",
                     'let a = NSUserActivity(activityType: "x")', "WKWebView().load(r)", "SFSafariViewController(url: u)",
                     "ASWebAuthenticationSession(url: u, callbackURLScheme: nil) { _, _ in }",
                     "CFStreamCreatePairWithSocketToHost(nil, h, p, &r, &w)", "CFNetworkCopySystemProxySettings()"):
            with self.subTest(body=body):
                self.assertTrue(any("file I/O" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import Foundation\nfunc f() {{ {body} }}\n")))

    def test_external_beside_or_and_arrow_is_a_name(self):
        for src in ("val b = a || external\nfun f() = 1\n", "val b = external && a\n", "val x = when { external -> 1; else -> 2 }\n",
                    "val f = { external: Int -> external }\n", "val g = listOf(1).map { external -> external }\n"):
            with self.subTest(src=src):
                self.assertEqual([], privacy_gate.suppression_problems("x", *child_safety_gate_views("package c\n" + src)))

    def test_a_gitattributes_fails(self):
        for name in (".gitattributes", "shared/.gitattributes", ".gitmodules"):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {name: "* text eol=crlf\n"})
                self.assertEqual(1, code, out)
                self.assertIn("changes what a checkout holds", out)


class D318LiaisonK1K2Test(unittest.TestCase):
    """D-318, the liaison's K1, K2 and K4 cases beyond the names: `import Network` and the web views' modules, the
    bundle reads that stay, and a nested .gitattributes."""

    def test_the_network_modules_are_outside_the_import_list(self):
        for line in ("import Network", "import WebKit", "import SafariServices", "import CFNetwork", "import AuthenticationServices"):
            with self.subTest(line=line):
                self.assertTrue(any("closed list" in p for p in privacy_gate.swift_problems("iosApp/StarApp/X.swift", line + "\n")))

    def test_ordinary_bundle_and_key_path_code_passes(self):
        for kept in ('let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"]', "ForEach(xs, id: \\.self) { x in Text(x) }",
                     "let p = \\Model.name"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {kept} }}\n"))

    def test_a_nested_gitattributes_fails(self):
        code, out = run_main(privacy_gate, {"iosApp/StarApp/.gitattributes": "*.swift filter=x\n"})
        self.assertEqual(1, code, out)
        self.assertIn("changes what a checkout holds", out)


class D318LiaisonFollowUpTest(unittest.TestCase):
    """D-318, the liaison's follow-up: code loaded by name and the SwiftUI ways out of the app (an external link waits
    for I5's iOS twin of Android's single openInBrowser)."""

    def test_dl_calls_and_external_links_fail(self):
        for body in ("let h = dlopen(p, 0)", "Darwin.dlopen(p, 0)", "dlsym(h, n)", "Darwin.dlsym(h, n)", "dlclose(h)", "dladdr(a, &i)",
                     "dlerror()", "@Environment(\\.openURL) var openURL", "openURL(u)", 'Link("x", destination: u)',
                     "UIApplication.shared.open(u)"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {body} }}\n"))
        for kept in ('NavigationLink("x") { Text("y") }', "Text(s).onOpenURL { _ in }"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {kept} }}\n"))


class D318ReviewL1L2Test(unittest.TestCase):
    """D-318, the reviewer's re-verify of #256 (L1, L2): BSD networking and DNS, remote images, CF bundles, attributed
    strings from a URL, drag-out and item providers, `Link` by any use; `.GITATTRIBUTES` in any case."""

    def test_the_l1_forms_fail(self):
        for body in ("let s = socket(AF_INET, SOCK_STREAM, 0)", "connect(s, a, n)", "send(s, b, n, 0)", "sendto(s, b, n, 0, a, l)",
                     "getaddrinfo(h, p, &hints, &res)", "gethostbyname(h)", "bind(s, a, n)", "AsyncImage(url: u)",
                     "let b = CFBundleCreate(nil, u)", "CFBundleLoadExecutable(b)", 'try NSAttributedString(url: u, options: [:], documentAttributes: nil)',
                     "Text(s).onDrag { NSItemProvider(object: s as NSString) }", "UIDragInteraction(delegate: d)",
                     "UIActivityItemsConfiguration(objects: [s])", "typealias L = Link<Text>", 'Link("x", destination: u)',
                     # the liaison's L1 additions
                     "recv(s, b, n, 0)", "recvmsg(s, m, 0)", "res_query(n, 1, 1, b, l)", "DNSServiceQueryRecord(&r, 0, 0, n, 1, 1, cb, nil)",
                     "gethostbyname2(h, AF_INET)", "Darwin.connect(s, a, n)", "Darwin.send(s, b, n, 0)", "Darwin.recv(s, b, n, 0)",
                     "Darwin.getaddrinfo(h, p, &hi, &r)", "try AttributedString(url: u)", "let d = NSData(url: u)", "let d = try Data(contentsOf: u)"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {body} }}\n"))
        for kept in ("model.send(.tap)", "x.connect()", "s.recv(x)", "s.send(x)", 'NavigationLink("x") { Text("y") }', 'Button("Send") { }',
                     "let a = AttributedString(s)", "let d = Data(bytes)"):
            with self.subTest(kept=kept):
                found = privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {kept} }}\n")
                # D-349 (the liaison's condition a): an AttributedString is no network call, but it is text read as more
                # than plain text, which that rule alone now refuses; every other form here passes whole.
                if kept == "let a = AttributedString(s)":
                    self.assertEqual(1, len(found), found)
                    self.assertIn("text read as markdown, a link or a key in app code (AttributedString)", found[0])
                else:
                    self.assertEqual([], found)

    def test_gitattributes_in_any_case_fails(self):
        for name in (".GITATTRIBUTES", "x/.GitAttributes", ".GITMODULES"):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {name: "* text\n"})
                self.assertEqual(1, code, out)


class D318ReviewM1M4Test(unittest.TestCase):
    """D-318, the reviewer's re-verify at cdf084e3 (M1 to M4): the socket calls as values, connectx and sendfile, CF URL
    resource reads, links that open the browser on a tap, the document browser."""

    def test_the_m_forms_fail(self):
        for body in ("let mk = socket; let s = mk(AF_INET, SOCK_STREAM, 0)", "let dial = connect", "let tx = send", "let rx = recv",
                     "connectx(s, &e, 0, 0, nil, 0, nil, nil)", "sendfile(fd, s, 0, &n, nil, 0)",
                     "CFURLCreateDataAndPropertiesFromResource(nil, u, &d, nil, nil, nil)", 'Text("[a](https://example.org)")',
                     'Text("[a](//example.org)")', 'Text("see [here](x)")', 'let s = "[a](b)"',
                     'try AttributedString(markdown: s)', "v.dataDetectorTypes = .link", "UIDocumentBrowserViewController(forOpening: [])"):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {body} }}\n"))
        for kept in ("model.send(.tap)", "s.recv(x)", "let sent = true", 'Text("[a] (b)")', "let a = xs[i](y)"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {kept} }}\n"))


class D318ReviewN1N2Test(unittest.TestCase):
    """D-318, the re-verify at 921e1f05 (N1, N2): every tappable link the liaison listed; the CF URL resource names;
    links in every kind of string literal, read by the Swift reader's string view."""

    APP = "iosApp/StarApp/X.swift"

    def fails(self, body):
        return privacy_gate.swift_problems(self.APP, f"import SwiftUI\nfunc f(s: String) {{\n{body}\n}}\n")

    def test_the_tappable_links_fail(self):
        for body in ("var a = AttributedString(s); a.link = u", "let c = AttributeContainer([.link: u])", "let k = LinkAttribute.self",
                     "Text(LocalizedStringKey(s))", "Text(.init(s))", "Text(.init (s))", 'let a = AttributedString(localized: "x")',
                     'Text("<https://example.org>")', 'Text("see <mailto:a@b.c>")', 'Text("[a](https://example.org)")',
                     "CFURLWriteDataAndPropertiesToResource(u, d, nil, &e)", "CFURLCreatePropertyFromResource(nil, u, k, &e)"):
            with self.subTest(body=body):
                self.assertTrue(self.fails(body))
        for kept in ("Text(s)", 'Text("plain text")', "Text(verbatim: s)", 'Text("a < b: c")', "let x = xs[i](y)"):
            with self.subTest(kept=kept):
                self.assertEqual([], self.fails(kept))

    def test_links_in_every_kind_of_literal_fail(self):
        for body in ('let m = """\n[a](b)\n"""', 'let r = #"[a](b)"#', 'let e = "\\"[a](b)"', 'let i = "\\("](")"',
                     'let m = """\n<https://x>\n"""', 'let r = ##"<https://x>"##'):
            with self.subTest(body=body):
                self.assertTrue(any("a link in a string's text" in p for p in self.fails(body)))
        self.assertEqual([], self.fails('// "[a](b)" and "<https://x>" in a comment'))


class D318ReviewP1Test(unittest.TestCase):
    """D-318, the re-verify at 5c2c0a82 (P1): a link written across an interpolation, a `+` or an escape."""

    def test_a_link_split_or_escaped_fails(self):
        for body in ('Text("[a]\\u{28}https://x)")', 'Text("[a]\\("(")https://x)")', 'let s = "[a]" + "(" + u + ")"',
                     'Text("\\u{5B}a\\u{5D}(https://x)")', 'Text("\\u{3C}https://x>")',
                     'let m = """\n[a]\\\n(https://x)\n"""'):
            with self.subTest(body=body):
                self.assertTrue(any("a link in a string's text" in p for p in
                                    privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f(u: String) {{\n{body}\n}}\n")))
        for kept in ('Text("[a] (b)")', 'Text("a \\u{2014} b")', "let x = xs[i](y)"):
            with self.subTest(kept=kept):
                self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{ {kept} }}\n"))


class D318LiaisonP1Test(unittest.TestCase):
    """D-318, the liaison's P1 list: an escape the reader cannot decode fails; B1 to B5 planted together."""

    def test_b1_to_b5_and_an_undecodable_escape(self):
        for body in ('Text("""\n[a](https://x)\n""")', 'let s = """\n[a](https://x)\n"""; Text(.init(s))',
                     'let m = """\n[a]\\\n(https://x)\n"""', 'Text("[a]\\u{28}https://x)")',
                     'let s = "[a]" + "(" + u + ")"', 'Text(LocalizedStringKey("[a]" + "(" + u + ")"))',
                     'let s = "[a]\\("(")https://x)"', "var a = AttributedString(s); a.link = URL(string: u)",
                     'Text("a \\u{zz} b")', 'Text("a \\u{} b")', 'Text("a \\u28 b")'):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f(u: String, s: String) {{\n{body}\n}}\n"))
        self.assertEqual([], privacy_gate.swift_problems("iosApp/StarApp/X.swift", 'import SwiftUI\nfunc f() { Text("caf\\u{E9}") }\n'))


class D318ReviewQ1Test(unittest.TestCase):
    """D-318, the re-verify at 696ae5fd (Q1): a raw string's escape, two continuations in a row, the app's strings
    files and a table lookup, LocalizedStringResource; Q2's `verbatim:` fails closed."""

    def test_the_q1_routes_fail(self):
        for body in ('Text(#"[a]\\#u{28}https://x)"#)', 'let m = """\n[a]\\\n\\\n(https://x)\n"""',
                     'Text("CFBundleDisplayName", tableName: "InfoPlist")', 'let r = LocalizedStringResource("k")',
                     'Text(#"a \\#u{zz} b"#)'):
            with self.subTest(body=body):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", f"import SwiftUI\nfunc f() {{\n{body}\n}}\n"))
        self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/X.swift", 'import SwiftUI\nfunc f() { Text(verbatim: "[a](https://x)") }\n'))  # Q2, closed
        code, out = run_main(privacy_gate, {"iosApp/StarApp/en.lproj/InfoPlist.strings": '"CFBundleDisplayName" = "[a](https://x)";\n'})
        self.assertEqual(1, code, out)
        self.assertIn("a link in the app's strings", out)
        real = common.read_text(common.ROOT / "iosApp/StarApp/en.lproj/InfoPlist.strings")
        self.assertEqual([], list(privacy_gate.SWIFT_LINK_TEXT.finditer(real)))



class D319SwiftAllowlistTest(unittest.TestCase):
    """D-319 (I4c's first commit, the liaison's G8): the app's Swift names only a closed list; Text takes only a
    literal, `verbatim:` or a String value; canOpenURL, registerForRemoteNotifications and a bundle's load stay out."""

    APP = "iosApp/StarApp/X.swift"

    def problems(self, src, names=None):
        """[src]'s findings, with the names it declares held by the list unless [names] is given: the rules on the
        SDK's names are tested apart from the list of the app's own."""
        if names is None:
            kinds = {"type": set(), "member": set(), "local": set()}
            for name, kind, _ in privacy_gate.swift_declarations(src):
                kinds[kind].add(name)
            names = (kinds["type"], kinds["member"], kinds["local"])
        return privacy_gate.swift_allowlist_problems(self.APP, src, names)

    def test_the_real_app_passes_and_the_lists_are_what_it_uses(self):
        app = [(common.rel(p), common.read_text(p)) for p in common.tracked_files()
               if common.rel(p).startswith("iosApp/StarApp/") and p.suffix == ".swift"]
        self.assertEqual(36, len(app))  # D-373: the timetable; D-357: set-up, the codes, the new password and the capture reader; D-372: Announcements and the kit's loading block; D-356: the two-step page and Welcome's Sign in; D-355: Sign in; D-338: Platform/SessionEntries; D-354: the onboarding pages and the form screen; D-353: the appearance and its sheet; D-352: the kit choices; D-351: the Language screen; D-332: Platform/LockKeys; D-330: Platform/EncryptedFiles; D-327: Platform/CoverWindow; D-340: the tokens, the type scale and the fonts; D-322: SignatureCheck; D-341: the kit; D-343: the pictures; D-344: the counts; D-345: the app state; D-324: Platform/SecureStore; D-346: the words and the demo picker; D-348: the demo shell and Today; D-349: More and Notifications
        used, kinds, owners, per_file = set(), {"type": set(), "member": set(), "local": set()}, {}, {}
        font_api, exact = set(), set()
        for r, s in app:
            self.assertEqual([], privacy_gate.swift_allowlist_problems(r, s), r)
            s = privacy_gate.swift_app_view(r, s)  # D-340: the font file's exact look-ups, blanked as the gate reads them
            if r == privacy_gate.SWIFT_FONT_FILE:
                font_api = {m.group(3) for m in privacy_gate.SWIFT_NAME.finditer(palette_gate.swift_code_text(s))}
            spans = privacy_gate._swift_scopes(palette_gate.swift_code_text(s))
            for name, kind, at in privacy_gate.swift_declarations(s):
                kinds[kind].add(name)
                if kind == "member":
                    owners.setdefault(privacy_gate._swift_owner(spans, at), set()).add(name)
            for m in privacy_gate.SWIFT_NAME.finditer(palette_gate.swift_code_text(s)):
                sigil, tick, name = m.groups()
                if sigil == "#":  # D-341: the kit's `#available`, a directive on the closed list
                    self.assertIn(f"#{name}", privacy_gate.SWIFT_DIRECTIVES)
                    continue
                if any(r == home and name == word and palette_gate.swift_code_text(s).startswith(text, m.start())
                       for home, word, text in privacy_gate.SWIFT_EXACT_TEXT_NAMES):
                    exact.add((r, name))  # D-353 (R2's L4 on #287): one exact text in one file
                    continue
                if not (sigil == "@" and name in privacy_gate.SWIFT_ATTRIBUTES or name in privacy_gate.SWIFT_KEYWORDS and not tick):
                    (used if name not in privacy_gate.SWIFT_FILE_API.get(r, ()) else per_file.setdefault(r, set())).add(name)
        # #257 review (S1): the app's own names, pinned to the tree by where they are declared
        self.assertEqual(kinds["type"], set(privacy_gate.SWIFT_APP_TYPES))
        self.assertEqual(kinds["local"], set(privacy_gate.SWIFT_APP_LOCALS))
        self.assertEqual(owners, {t: set(m) for t, m in privacy_gate.SWIFT_APP_MEMBERS.items()})  # W1: by type
        declared = kinds["type"] | kinds["member"] | kinds["local"]
        self.assertEqual(set(privacy_gate.SWIFT_ALLOWED_API),
                         used - declared - privacy_gate.SWIFT_IMPORTS - privacy_gate.SWIFT_FONT_API)
        self.assertEqual(set(privacy_gate.SWIFT_FONT_API), font_api - declared - set(privacy_gate.SWIFT_ALLOWED_API)
                         - privacy_gate.SWIFT_KEYWORDS - privacy_gate.SWIFT_IMPORTS
                         - privacy_gate.SWIFT_ATTRIBUTES)  # D-340: used there, all of them (D-342: `@MainActor` is no API)
        # D-353 (R2's L4 on #287): each exact text is used, once listed
        self.assertEqual({(home, word) for home, word, _ in privacy_gate.SWIFT_EXACT_TEXT_NAMES}, exact)
        # D-322: a file's own names are what that file uses, and no other file uses them
        self.assertEqual({r: set(n) for r, n in privacy_gate.SWIFT_FILE_API.items()}, per_file)
        for names in privacy_gate.SWIFT_FILE_API.values():
            self.assertFalse(names & set(privacy_gate.SWIFT_ALLOWED_API))
        for own in declared:
            self.assertNotIn(own, privacy_gate.SWIFT_ALLOWED_API | privacy_gate.SWIFT_KEYWORDS | privacy_gate.SWIFT_IMPORTS)
        # #257 review (S2): the directives, a closed list of its own
        self.assertEqual({"#if", "#elseif", "#else", "#endif", "#available", "#unavailable", "#fileID", "#filePath",
                          "#line", "#column", "#function"}, set(privacy_gate.SWIFT_DIRECTIVES))

    def test_a_name_outside_the_list_fails(self):
        for body, name in (("UIApplication.shared.canOpenURL(u)", "canOpenURL"),
                           ("UIApplication.shared.registerForRemoteNotifications()", "registerForRemoteNotifications"),
                           ("Bundle.main.load()", "load"), ("let b = Bundle.main", "Bundle"), ("let q = .main", "main"),
                           ("MainActor.run { }", "MainActor"),
                           ("let n = ProcessInfo.processInfo.environment", "ProcessInfo"), ("let d = Date()", "Date"),
                           ('Text("x").onTapGesture { }', "onTapGesture"), ("UNUserNotificationCenter.current()", "current"),
                           ('Toggle(isOn: x) { }', "Toggle"), ("let u = `URL`(string: s)", "URL"),
                           ("@Environment(\\.openURL) var o", "openURL"),
                           # #257 (the denylist move): a directive or macro, a contextual keyword as a value, a
                           # backticked keyword, a projected value
                           ("let s = #selector(f)", "#selector"), ("let k = #keyPath(a.b)", "#keyPath"),
                           ("#Preview { }", "#Preview"), ("#if DEBUG\nlet a = 1\n#endif", "DEBUG"),
                           ("let h = #dsohandle", "#dsohandle"), ("#externalMacro(module: m)", "#externalMacro"),
                           ("let o = open", "open"), ("let g = get", "get"), ("x.`default`", "default"),
                           ("let p = $FileManager", "$FileManager"), ("@objc func g() { }", "@objc"),
                           ("@_silgen_name(\"x\") func g()", "@_silgen_name")):
            with self.subTest(body=body):
                found = self.problems(f"import SwiftUI\nfunc f() {{ {body} }}\n")
                self.assertIn(f"a Swift name outside the closed list: {name} ", "\n".join(found) + " ", found)

    def test_strings_comments_and_own_names_are_no_api(self):
        self.assertEqual([], self.problems('import SwiftUI\nstruct ShellCard: View {\n    let shownWords = "FileManager"\n'
                                           '    var body: some View { Text(verbatim: shownWords) } // URLSession\n}\n'
                                           '/* Bundle.main.load() */\n'))

    def test_text_takes_only_a_literal_verbatim_or_a_string_value(self):
        head = 'import SwiftUI\nstruct V: View {\n    let s = ""\n    var body: some View { '
        for kept in ('Text("x")', 'Text(#"x"#)', "Text(verbatim: s)", "Text(s)", 'Text("x", bundle: nil)'):
            with self.subTest(kept=kept):
                text = [p for p in self.problems(head + kept + " }\n}\n") if "Text with" in p]
                self.assertEqual([], text)
        for bad in ("Text(.init(s))", "Text(s + s)", "Text(self.s)", "Text(String(s))", "Text(\n.init(s))",
                    "Text(`init`(s))"):
            with self.subTest(bad=bad):
                self.assertTrue(any("Text with" in p for p in self.problems(head + bad + " }\n}\n")), bad)

    def test_the_main_reads_the_allowlist(self):
        code, out = run_main(privacy_gate, {self.APP: 'import SwiftUI\nstruct V: View { var body: some View { Text("x").blur(radius: 2) } }\n'})
        self.assertEqual(1, code, out)
        self.assertIn("a Swift name outside the closed list: blur", out)
        # #257 review (S1): a name the app declares is on the list, or the main fails it, in every file.
        code, out = run_main(privacy_gate, {self.APP: "import SwiftUI\n@main\nstruct StarApp: App { var body: some Scene { WindowGroup { V() } } }\n",
                                            "iosApp/StarApp/V.swift": 'import SwiftUI\nstruct V: View { var body: some View { Text("x") } }\n'})
        self.assertEqual(1, code, out)
        self.assertIn("iosApp/StarApp/V.swift:2: a name the app declares that its closed list does not hold: V (a type", out)
        self.assertNotIn(f"{self.APP}:2: a name the app declares", out)
        # The test target is not the app: its names are judged by the denylist alone.
        code, out = run_main(privacy_gate, {"iosApp/StarAppTests/T.swift": "import XCTest\nfinal class T: XCTestCase { func testA() { XCTAssertTrue(true) } }\n"})
        self.assertNotIn("outside the closed list", out)

    def test_the_strings_files_take_only_the_plain_escapes(self):
        # #256 re-verify (R1): the link check reads a strings file's raw text, so an escape it does not decode fails.
        for value in (r"[a]\U0028https://x)", r"[a]\(https://x)", r"[a]\050https://x)", r"a\U005D(b", r"a\u0028b"):
            with self.subTest(value=value):
                code, out = run_main(privacy_gate, {"iosApp/StarApp/en.lproj/InfoPlist.strings": f'"K" = "{value}";\n'})
                self.assertEqual(1, code, out)
                self.assertIn("an escape in the app's strings", out)
        for value in (r"a \"b\" c", r"a\\b", r"a\nb\tc", r"a\\(b"):
            with self.subTest(value=value):
                code, out = run_main(privacy_gate, {"iosApp/StarApp/en.lproj/InfoPlist.strings": f'"K" = "{value}";\n'})
                self.assertNotIn("an escape in the app's strings", out)

    def test_the_allowlist_admits_no_name_the_denylists_refuse(self):
        # #257 (the denylist move): the allowlist is the rule for the app's names; the D-316 and D-318 denylists stay
        # beside it as the names no decision may add, so a name on both fails here first.
        names = set(privacy_gate.SWIFT_ALLOWED_API) | set(privacy_gate.SWIFT_KEYWORDS) | set(privacy_gate.SWIFT_ATTRIBUTES)
        for name in sorted(names):
            for rule in (privacy_gate.SWIFT_IO, privacy_gate.SWIFT_LOGGING, privacy_gate.SWIFT_BINDING):
                with self.subTest(name=name, rule=rule.pattern[:30]):
                    self.assertIsNone(rule.search(f" {name}(x) "))
                    self.assertIsNone(rule.search(f" a.{name} "))


class D319SwiftMessageTest(unittest.TestCase):
    """D-319 (I4c): child-safety rule 5 in the app's Swift: a stop or raise message takes only fixed text."""

    def found(self, src):
        return [p for _, _, p in child_safety_gate.swift_message_problems(src + "\n")]

    def test_a_value_in_a_message_fails(self):
        for src in ('fatalError("no \\(name)")', 'fatalError(#"a \\#(b)"#)', 'fatalError("""\nabc \\(n)\n""")',
                    'preconditionFailure(name)', 'assertionFailure("a" + b)', 'precondition(ok, "for \\(n)")',
                    'assert(ok, msg)', 'fatalError(String(describing: e))', '`fatalError`(name)',
                    'precondition(\n  ok,\n  "x \\(n)"\n)',
                    'let e = NSException(name: .genericException, reason: name, userInfo: nil)',
                    'NSException(name: .genericException, reason: "a", userInfo: ["k": n])',
                    'NSError(domain: "d", code: 1, userInfo: [NSLocalizedDescriptionKey: n])',
                    'x.raise(.genericException, format: "%@", arguments: v)'):
            with self.subTest(src=src):
                self.assertTrue(any("a value in the message of" in p for p in self.found(src)), self.found(src))

    def test_a_reference_or_an_open_call_fails(self):
        for src in ("let f = fatalError", "let p = precondition", "run(assertionFailure)", "fatalError(\"x\""):
            with self.subTest(src=src):
                self.assertTrue(self.found(src))

    def test_fixed_text_passes(self):
        for src in ('fatalError("unreachable")', "fatalError()", 'precondition(ok, #"fixed"#)', "assert(ok)",
                    'precondition(ok, "x", file: f, line: l)', 'precondition(f(a, b), "fixed")', 'assertionFailure(\n"ok"\n)', 'fatalError("""\nfixed\n""")',
                    'NSException(name: .genericException, reason: "fixed", userInfo: nil).raise()',
                    'NSError(domain: "d", code: 1, userInfo: nil)', "func raise() { }\nraise()",
                    '// fatalError(name)', 'let s = "fatalError(name)"'):
            with self.subTest(src=src):
                self.assertEqual([], self.found(src))

    def run_gate(self, files):
        # The repository's allow entries would be stale in a planted tree: an empty allow file of the tree's own.
        saved = child_safety_gate.ALLOW_FILE
        with tempfile.TemporaryDirectory() as d:
            child_safety_gate.ALLOW_FILE = pathlib.Path(d) / "allow.txt"
            child_safety_gate.ALLOW_FILE.write_text("", encoding="utf-8")
            try:
                return run_main(child_safety_gate, files)
            finally:
                child_safety_gate.ALLOW_FILE = saved

    def test_the_main_reads_the_app_swift_only(self):
        app = 'import SwiftUI\nfunc f(name: String) { fatalError("no \\(name)") }\n'
        self.assertEqual((None, "Child-safety gate: passed\n"), self.run_gate({"iosApp/StarApp/X.swift": "import SwiftUI\n"}))
        code, out = self.run_gate({"iosApp/StarApp/X.swift": app})
        self.assertEqual(1, code, out)
        self.assertIn("iosApp/StarApp/X.swift:2: a value in the message of fatalError", out)
        self.assertIsNone(self.run_gate({"iosApp/StarAppTests/T.swift": app})[0])
        code, out = self.run_gate({"iosApp/StarApp/X.swift": b"\xff\xfe"})
        self.assertEqual(1, code, out)
        self.assertIn("iosApp/StarApp/X.swift: ", out)

    def test_the_self_test_plants_it(self):
        self.assertEqual([], child_safety_gate.self_test())
        saved = child_safety_gate.swift_message_problems
        try:
            child_safety_gate.swift_message_problems = lambda text: []
            self.assertTrue(any("planted Swift message" in p for p in child_safety_gate.self_test()))
            child_safety_gate.swift_message_problems = lambda text: [(1, "x", "x")]
            self.assertTrue(any("safe Swift message" in p for p in child_safety_gate.self_test()))
        finally:
            child_safety_gate.swift_message_problems = saved


class D319AppNamesTest(unittest.TestCase):
    """#257 review (S1, high; S2, S3): the names the app declares are a closed list by where they are declared; after
    a `.` an app name passes only as a member, after a module only an API name; the SDK's names are never the app's."""

    APP = "iosApp/StarApp/X.swift"
    REVIEWER = ("import UIKit\nstruct M { func identifierForVendor() {} ; var UIDevice = 0; var current = 0; var uuidString = 0 }\n"
                "let id = UIKit.UIDevice.current.identifierForVendor?.uuidString\n")

    def problems(self, src, names=privacy_gate.SWIFT_APP_NAMES):
        return privacy_gate.swift_allowlist_problems(self.APP, src, names)

    def declared(self, src):
        return sorted((name, kind) for name, kind, _ in privacy_gate.swift_declarations(src))

    def test_the_reviewers_case_fails(self):
        found = "\n".join(self.problems(self.REVIEWER))
        for name in ("M", "identifierForVendor", "current", "uuidString"):
            self.assertIn(f"closed list does not hold: {name} ", found)
        # D-341: `id` is an SDK name the kit uses (`.task(id:)`), so declaring it fails as the SDK's
        self.assertIn("the app declares id, a name of the SDK's", found)
        self.assertIn("the app declares UIDevice, a name of the SDK's", found)
        self.assertIn("X.swift:3: a Swift name outside the closed list: current ", found)
        # Listing every name it declares does not open it: UIDevice is the SDK's, and after UIKit. only an API name.
        listed = (frozenset({"M"}), frozenset({"identifierForVendor", "UIDevice", "current", "uuidString"}), frozenset({"id"}))
        found = "\n".join(self.problems(self.REVIEWER, listed))
        self.assertIn("the app declares UIDevice, a name of the SDK's or Swift's own", found)
        self.assertIn("X.swift:3: a Swift name outside the closed list: UIDevice ", found)

    def test_every_form_of_declaration_is_read(self):
        for src, want in (
                ("struct ShellView { var current = 0 }", [("ShellView", "type"), ("current", "member")]),
                ("var current = 0", [("current", "local")]),
                ("extension ShellView { var current: Int { 0 } }", [("current", "member")]),
                ("struct ShellView { struct Current { } }", [("Current", "member"), ("ShellView", "type")]),
                ("func f(current c: Int, _ d: Int) { }", [("c", "local"), ("current", "local"), ("d", "local"), ("f", "local")]),
                ("func g() { let current = 1 }", [("current", "local"), ("g", "local")]),
                ("enum E { case A, B(Int), C }", [("A", "member"), ("B", "member"), ("C", "member"), ("E", "type")]),
                ("let a = 1, b = 2", [("a", "local"), ("b", "local")]),
                ("var (a, b) = (1, 2)", [("a", "local"), ("b", "local")]),
                ("for (k, v) in x { }", [("k", "local"), ("v", "local")]),
                ("for item in x { }", [("item", "local")]),
                ("let f = { a, b in a }", [("a", "local"), ("b", "local"), ("f", "local")]),
                ("let g = { (x: Int) -> Int in x }", [("g", "local"), ("x", "local")]),
                ("struct P<T: Equatable> { }", [("P", "type"), ("T", "local")]),
                ("func h<T>(t: T) { }", [("T", "local"), ("h", "local"), ("t", "local")]),
                ("if let a = b, let c = d { }", [("a", "local"), ("c", "local")]),
                ("struct `Q` { let `r` = 0 }", [("Q", "type"), ("r", "member")]),
                ("class K { init(name n: Int) { } ; subscript(i: Int) -> Int { 0 } }",
                 [("K", "type"), ("i", "local"), ("n", "local"), ("name", "local")])):
            with self.subTest(src=src):
                self.assertEqual(sorted(want), self.declared(f"import SwiftUI\n{src}\n"))

    def test_a_declared_name_not_on_the_list_fails_in_every_form(self):
        for src, name in (("struct ShellView { var current = 0 }", "current"), ("var current = 0", "current"),
                          ("extension ShellView { var current: Int { 0 } }", "current"),
                          ("struct ShellView { struct current { } }", "current"),
                          ("func f(current c: Int) { }", "current"), ("func g() { let current = 1 }", "current"),
                          ("enum E { case A, current }", "current"), ("let a = 1, current = 2", "current"),
                          ("var (a, current) = (1, 2)", "current"), ("for (k, current) in x { }", "current")):
            with self.subTest(src=src):
                self.assertIn(f"closed list does not hold: {name} ", "\n".join(self.problems(f"import SwiftUI\n{src}\n")))

    def test_the_sdks_names_are_never_the_apps(self):
        for name in ("UIDevice", "NSString", "CLLocationManager", "FileManager", "print", "shared", "Text", "font",
                     "SwiftUI", "main"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nstruct ShellView {{ var {name} = 0 }}\n"
                names = (frozenset({"ShellView"}), frozenset({name}), frozenset())
                self.assertIn(f"the app declares {name}, a name of the SDK's", "\n".join(self.problems(src, names)))

    def test_after_a_dot_an_app_name_is_a_member_and_after_a_module_an_api_name(self):
        names = (frozenset({"ShellView"}), frozenset({"body", "sample"}), frozenset({"loose"}))
        src = "import SwiftUI\nstruct ShellView { let sample = 0 }\nlet loose = 1\n"
        # U1 (b): a member after `self`, an app type or an app local passes; after a call's result it fails closed.
        for use in ("let loose = ShellView.sample", "let item: ShellView = ShellView()\nlet loose = item.sample",
                    "let item = ShellView()\nlet loose = item.sample",
                    "extension ShellView { func g() { _ = self.sample } }"):
            with self.subTest(use=use):
                self.assertEqual([], self.problems(src + use + "\n", (names[0], names[1] | {"g"}, names[2] | {"item"})))
        # The liaison's U1 plants: an app type's initialiser result passes, another call's result or a receiver
        # that is an app member fails closed.
        self.assertEqual([], self.problems(src + "let loose = ShellView().sample\n", names))
        self.assertEqual([], self.problems(src + "let loose = ShellView().body\n", (names[0], names[1] | {"body"}, names[2])))
        for use in ('let loose = Text("x").body', 'let loose = Text("x").sample', "let loose = f(ShellView()).sample",
                    "let loose = ShellView().sample.sample", "let loose = .sample"):
            with self.subTest(use=use):
                found = self.problems(src + use + "\n", (names[0], names[1] | {"body"}, names[2] | {"f"}))
                self.assertTrue(any(f"outside the closed list: {n} " in p + " " for p in found for n in ("body", "sample")), found)
        for use, name in (("x.loose", "loose"), ("x.ShellView", "ShellView"), ("SwiftUI.ShellView", "ShellView"),
                          ("UIKit.sample", "sample")):
            with self.subTest(use=use):
                found = self.problems(src + f"func f() {{ {use} }}\n", (names[0], names[1], names[2] | {"f", "x"}))
                self.assertIn(f"a Swift name outside the closed list: {name} ", "\n".join(found) + " ")
        self.assertEqual([], [p for p in self.problems(src + "func f() { SwiftUI.Text(\"a\") }\n", (names[0], names[1], names[2] | {"f"}))])

    def test_keyword_members_still_need_an_allowed_receiver(self):
        # S3: `.init`, `.self` and `.default` pass as keywords, so the receiver is what the list judges.
        for use, name in (("UIDevice.init()", "UIDevice"), ("let t = ProcessInfo.self", "ProcessInfo"),
                          ("FileManager.default", "FileManager")):
            with self.subTest(use=use):
                self.assertIn(f"outside the closed list: {name} ", "\n".join(self.problems(f"import SwiftUI\n{use}\n", (frozenset(), frozenset(), frozenset({"t"})))))
        self.assertEqual([], self.problems("import SwiftUI\nlet v = VStack.init { }\n", (frozenset(), frozenset(), frozenset({"v"}))))

    def test_the_directives_on_the_list_pass(self):
        src = "import SwiftUI\n#if os(iOS)\n#elseif true\n#else\n#endif\nlet a = #line\n"
        found = self.problems(src, (frozenset(), frozenset(), frozenset({"a"})))
        # D-341: `iOS` is a listed name since the kit's `#available(iOS 18, *)`; `os` stays off the list.
        self.assertEqual(["os"], [p.split(": ")[-1].split(" ")[0] for p in found])


    def test_a_name_on_the_list_under_another_kind_fails(self):
        # #257 delta review (U2): the list is kept by kind; a name held as one kind does not pass as another.
        for src, names, name in (
                ("var current = 0", (frozenset(), frozenset({"current"}), frozenset()), "current"),
                ("struct S { var current = 0 }", (frozenset({"S"}), frozenset(), frozenset({"current"})), "current"),
                ("struct S { }", (frozenset(), frozenset({"S"}), frozenset({"S"})), "S"),
                ("struct S { struct T { } }", (frozenset({"S", "T"}), frozenset(), frozenset()), "T")):
            with self.subTest(src=src):
                found = "\n".join(self.problems(f"import SwiftUI\n{src}\n", names))
                self.assertIn(f"closed list does not hold: {name} ", found)

    def test_the_u1_routes_fail_with_their_names_listed(self):
        # #257 delta review (U1): an SDK name without Apple's prefix put on the app's lists still fails. (Timer since
        # D-327, which lists NotificationCenter for the cover window's file, so that name now fails as the SDK's own.)
        for src, names, why in (
                ("struct M { var Timer = 0; var post = 0 }\nlet n = Timer.default\n",
                 (frozenset({"M"}), frozenset({"Timer", "post"}), frozenset({"n"})), "starts with a lower-case letter"),
                ("struct M { var Timer = 0; var post = 0 }\nlet n = Timer.default\n",
                 (frozenset({"M"}), frozenset({"Timer", "post"}), frozenset({"n"})), "a type M; an app type's name starts with Star or Shell"),
                ("struct Calendar { }\nlet c = Calendar.current\n",
                 (frozenset({"Calendar"}), frozenset({"current"}), frozenset({"c"})), "a type Calendar; an app type's name starts"),
                ("struct ShellView { var userActivity = 0 }\nlet v = Text(verbatim: \"x\").userActivity(\"a\") { act in }\n",
                 (frozenset({"ShellView"}), frozenset({"userActivity"}), frozenset({"v", "act"})), "outside the closed list: userActivity "),
                ("struct ShellView { struct Calendar { } }\n",
                 (frozenset({"ShellView"}), frozenset({"Calendar"}), frozenset()), "a type Calendar; an app type's name starts"),
                ("func f() { let Calendar = 0 }\n",
                 (frozenset(), frozenset(), frozenset({"f", "Calendar"})), "starts with a lower-case letter")):
            with self.subTest(src=src, why=why):
                self.assertIn(why, "\n".join(self.problems(f"import SwiftUI\n{src}", names)))

    def test_u2_a_local_named_body_and_a_type_named_like_a_member_fail(self):
        names = (frozenset({"ShellView"}), frozenset({"body", "sample"}), frozenset({"f"}))
        found = "\n".join(self.problems("import SwiftUI\nfunc f() { let body = 1 }\n", names))
        self.assertIn("closed list does not hold: body (a local", found)
        found = "\n".join(self.problems("import SwiftUI\nstruct sample { }\n", names))
        self.assertIn("closed list does not hold: sample (a type", found)

    def test_w1_members_are_their_own_types(self):
        # #257 review (W1): a member listed for one type is no other type's, nor any untyped value's.
        members = {"ShellView": frozenset({"body", "sample"}), "StarHome": frozenset({"body", "note"})}
        names = (frozenset({"ShellView", "StarHome"}), members, frozenset({"t", "item", "v"}))
        head = "import SwiftUI\nstruct ShellView: View { let sample = 0\n var body: some View { Text(verbatim: \"x\") } }\n"
        head += "struct StarHome: View { let note = 0\n var body: some View { Text(verbatim: \"y\") } }\n"
        for use, name in (('let t = Text(verbatim: "x")\nlet v = t.note', "note"),
                          ("extension ShellView { func f() { _ = self.note } }", "note"),
                          ("extension StarHome { func f() { _ = sample } }", "sample"),
                          ("let item = StarHome()\nlet v = item.sample", "sample"),
                          ("let item: StarHome = StarHome()\nlet v = item.sample", "sample"),
                          ("let v = ShellView.note", "note"), ("let v = StarHome().sample", "sample")):
            with self.subTest(use=use):
                found = self.problems(head + use + "\n", (names[0], {t: m | {"f"} for t, m in members.items()}, names[2]))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ", found)
        for use in ("extension StarHome { func f() { _ = self.note } }", "extension ShellView { func f() { _ = sample } }",
                    "let item = StarHome()\nlet v = item.note", "let v = ShellView().sample"):
            with self.subTest(use=use):
                found = self.problems(head + use + "\n", (names[0], {t: m | {"f"} for t, m in members.items()}, names[2]))
                self.assertEqual([], found)

    def test_w1_a_member_named_like_a_swiftui_modifier_fails(self):
        for name in ("userActivity", "onOpenURL", "handlesExternalEvents", "shareLink", "task", "onContinueUserActivity"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nstruct ShellView {{ var {name} = 0 }}\n"
                found = "\n".join(self.problems(src, (frozenset({"ShellView"}), {"ShellView": frozenset({name})}, frozenset())))
                # D-341: `task` is now on the API list (the toast's wait), so it fails as the SDK's own name
                self.assertTrue(f"the app declares a member {name}, a SwiftUI view modifier's name" in found
                                or name in privacy_gate.SWIFT_ALLOWED_API and f"the app declares {name}, a name of the SDK's" in found, found)
        self.assertEqual([], [p for p in self.problems(
            "import SwiftUI\nstruct ShellView: View { var body: some View { Text(verbatim: \"x\") } }\n")
            if "modifier" in p])  # body: the protocol's requirement

    def test_w2_an_app_member_after_an_api_name_fails(self):
        # #257 review (W2, Y4): an API name is no receiver for the app's members.
        names = (frozenset({"ShellView"}), {"ShellView": frozenset({"sample"})}, frozenset({"v"}))
        for use in ("let v = StarCoreBridge.sample", "let v = Text.sample", "let v = StarCoreBridge.shared.sample"):
            with self.subTest(use=use):
                found = self.problems("import SwiftUI\nstruct ShellView { let sample = 0 }\n" + use + "\n", names)
                self.assertIn("outside the closed list: sample ", "\n".join(found) + " ")

    def test_x2_a_typed_local_is_its_nearest_declaration_in_scope(self):
        # #258 review (X2, N2): the local's own declaration, the nearest before the use in a scope around it; any form
        # the reader cannot type fails closed.
        members = {"ShellView": frozenset({"body", "sample"})}
        head = "import SwiftUI\nstruct ShellView: View { let sample = 0\n var body: some View { Text(verbatim: \"x\") } }\n"
        locals_ = frozenset({"t", "x", "y", "c", "f", "g", "k", "v"})
        names = (frozenset({"ShellView"}), {t: m | {"f", "g"} for t, m in members.items()}, locals_)
        for use in ("let t = ShellView()\nlet f = { (t: Text) in t.sample }",          # a closure's own t shadows
                    "let x = ShellView().body\nlet y = x.sample",                      # T(...).member is not a T
                    "func g(t: Int) { _ = t.sample }",                                  # a parameter
                    "func g(c: ShellView?) { guard let t = c else { return }\n _ = t.sample }",  # guard let
                    "let (t, k) = (ShellView(), 1)\nlet v = t.sample",                 # a tuple
                    "let c = true\nlet t = c ? ShellView() : ShellView()\nlet v = t.sample",  # a ternary
                    "let f = { t in t.sample }",                                       # an untyped closure parameter
                    "let t = 1, k = ShellView()\nlet v = k.sample",                    # a comma list
                    "func g() { let t = ShellView() }\nlet v = t.sample",              # out of its scope
                    "let v = t.sample\nlet t = ShellView()",                           # before its declaration
                    "let t = ShellView()\n    .sample\nlet v = t.sample",                # Y1: the next line continues it
                    "let t = ShellView() \n\n  .body\nlet v = t.sample"):
            with self.subTest(use=use):
                found = self.problems(head + use + "\n", names)
                self.assertIn("outside the closed list: sample ", "\n".join(found) + " ", found)
        for use in ("let t = ShellView()\nlet v = t.sample", "let t: ShellView = ShellView()\nlet v = t.sample",
                    "let t: ShellView = ShellView()\nfunc g() { _ = t.sample }"):
            with self.subTest(use=use):
                self.assertEqual([], self.problems(head + use + "\n", names))

    def test_x1_drag_and_paste_modifiers_cannot_be_declared(self):
        for name in ("dropDestination", "pasteDestination", "importsItemProviders", "exportsItemProviders",
                     "onCopyCommand", "onCutCommand", "onPasteCommand", "copyable", "cuttable", "draggable"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nstruct ShellView {{ var {name} = 0 }}\n"
                found = "\n".join(self.problems(src, (frozenset({"ShellView"}), {"ShellView": frozenset({name})}, frozenset())))
                self.assertRegex(found, rf"the app declares (?:a member )?{name}, a (?:SwiftUI view modifier's name|name of the SDK's)")
        self.assertIn("draggable", privacy_gate.SWIFT_UI_MEMBER_NAMES)  # denylisted too, so its finding is that one's

    def test_gaps_found_by_the_proper_mutant_rerun(self):
        # D-322: survivors of mutants rerun on full copies of the repository (earlier runs read no tree).
        # A member is its own type's when declared: `sample` listed for ShellView is not StarApp's (mut8 5).
        names = (frozenset({"ShellView", "StarApp"}), {"ShellView": frozenset({"sample"}), "StarApp": frozenset()}, frozenset())
        found = "\n".join(self.problems("import SwiftUI\nstruct StarApp { let sample = 0 }\n", names))
        self.assertIn("closed list does not hold: sample (a member", found)
        # A keyword used as a parameter's label is no declaration (mut4 16).
        # (D-341: the local is `given`, as `value` is an SDK name since the kit reads `scalar.value`.)
        names = (frozenset(), {}, frozenset({"g", "given"}))
        self.assertEqual([], [p for p in self.problems("import SwiftUI\nfunc g(for given: Int) { }\n", names) if "declares" in p])
        # A nested type is a member, but keeps a type's name (mut6 3).
        names = (frozenset({"ShellView"}), {"ShellView": frozenset({"ShellInner"})}, frozenset())
        self.assertEqual([], [p for p in self.problems("import SwiftUI\nstruct ShellView { struct ShellInner { } }\n", names)
                              if "lower-case" in p])
        # `Text (` with a space is the same call (mut319 4).
        head = 'import SwiftUI\nstruct ShellView: View {\n    let s = ""\n    var body: some View { '
        self.assertTrue(any("Text with" in p for p in self.problems(head + "Text (.init(s)) }\n}\n")))

class D319SwiftMessageT1Test(unittest.TestCase):
    """#257 delta review (T1, medium): try!, an exception's name: and an error's domain: are read by rule 5 too."""

    def found(self, src):
        return [p for _, _, p in child_safety_gate.swift_message_problems(src + "\n")]

    def test_the_t1_routes_fail(self):
        for src in ('let a = try! StarCoreBridge.shared.formatMoney(minor: 1, currency: "QAR")', "let a = try!f()",
                    "let a = try ! f()", "let a = try! await f()", "let a = try!\n  f()", 'NSException(name: NSExceptionName(n), reason: "x", userInfo: nil)',
                    'NSException(name: NSExceptionName("a \\(n)"), reason: nil, userInfo: nil)',
                    'NSError(domain: d, code: 1, userInfo: nil)', 'NSError(domain: "a \\(n)", code: 1)',
                    "NSError(domain: .x, code: 1)", 'NSException(name: .a + n, reason: nil, userInfo: nil)',
                    'NSException(name: pupil.name, reason: nil, userInfo: nil)',
                    # V1: a constant is the system's own, on a closed list, not any member (an app's `static var leak`)
                    'NSException(name: .leak, reason: nil, userInfo: nil)',
                    'NSException(name: NSExceptionName.leak, reason: nil, userInfo: nil)',
                    # V2: a trapping initialiser that prints its key
                    'let d = Dictionary(uniqueKeysWithValues: pairs)', 'let d = [String: Int](uniqueKeysWithValues: p)'):
            with self.subTest(src=src):
                self.assertTrue(self.found(src), src)

    def test_fixed_names_and_domains_pass(self):
        for src in ("let a = try? f()", "try f()", 'NSException(name: .genericException, reason: "x", userInfo: nil)',
                    'NSException(name: NSExceptionName.genericException, reason: nil, userInfo: nil)',
                    'NSException(name: "fixed", reason: nil, userInfo: nil)', "let a = try await f()", 'NSError(domain: "app", code: 1, userInfo: nil)',
                    "let s = \"try! x\"", "// try! x"):
            with self.subTest(src=src):
                self.assertEqual([], self.found(src))

    def test_the_self_test_plants_try_bang(self):
        self.assertIn("let v = try! f()\n", child_safety_gate.PLANTED_SWIFT)



class D320TimingTest(unittest.TestCase):
    """D-320: one timing helper for every linear-time test; its tries spaced, its verdict the best try's."""

    def test_it_stops_at_the_first_try_under_the_bound(self):
        calls = []
        self.assertLess(least_time(lambda: calls.append(1), 1.0), 1.0)
        self.assertEqual(1, len(calls))

    def test_a_slow_spell_passes_and_the_tries_are_spaced(self):
        import timing
        slept, times = [], iter([0.0, 3.0, 3.0, 6.0, 6.0, 6.1])  # two slow tries, then a fast one
        saved = timing.time.sleep, timing.time.process_time
        timing.time.sleep, timing.time.process_time = slept.append, lambda: next(times)
        try:
            best = least_time(lambda: None, 1.0, pause=0.25)
        finally:
            timing.time.sleep, timing.time.process_time = saved
        self.assertAlmostEqual(0.1, best)
        self.assertEqual([0.25, 0.5], slept)

    def test_slow_every_time_still_fails(self):
        import timing
        clock = iter(x for i in range(5) for x in (10.0 * i, 10.0 * i + 2.0))  # every try 2 s
        saved = timing.time.sleep, timing.time.process_time
        timing.time.sleep, timing.time.process_time = (lambda _: None), (lambda: next(clock))
        try:
            self.assertEqual(2.0, least_time(lambda: None, 1.0))
        finally:
            timing.time.sleep, timing.time.process_time = saved

    def test_the_pause_is_outside_the_timed_span(self):
        # #258 review (X3, N7): the clock moves on during each pause, and no timing includes it.
        import timing
        now = [0.0]
        def sleep(seconds):
            now[0] += seconds
        tries = iter([3.0, 2.0, 2.0, 2.0, 2.0])  # #258 review (Y3): the first, unpaused, try is the slow one
        def run():
            now[0] += next(tries)  # every try over the bound, so all five run with their pauses between
        saved = timing.time.sleep, timing.time.process_time
        timing.time.sleep, timing.time.process_time = sleep, (lambda: now[0])
        try:
            self.assertEqual(2.0, least_time(run, 1.0))
        finally:
            timing.time.sleep, timing.time.process_time = saved
        self.assertEqual(3.0 + 4 * 2.0 + 0.25 + 0.5 + 0.75 + 1.0, now[0])  # the pauses were taken, and none was timed

    def test_it_returns_the_best_try_not_the_last(self):
        # #258 review (X3, N8): slow, faster, slow again: the best of them, not the last.
        import timing
        clock = iter([0.0, 3.0, 3.0, 5.0, 5.0, 7.5, 7.5, 10.4, 10.4, 13.0])  # tries of 3, 2, 2.5, 2.9, 2.6
        saved = timing.time.sleep, timing.time.process_time
        timing.time.sleep, timing.time.process_time = (lambda _: None), (lambda: next(clock))
        try:
            self.assertAlmostEqual(2.0, least_time(lambda: None, 1.0))
        finally:
            timing.time.sleep, timing.time.process_time = saved

    def test_no_test_reads_a_clock_but_through_the_helper(self):
        # #258 review (X4): read as Python, every scripts/gates/test_*.py, new ones too. No test imports time, datetime or
        # timeit, or reaches a clock by getattr; only the helper (timing.py) and the two growth tests, which compare
        # four times the input in under eight times the time (no bound in seconds), read one, and the helper's own
        # tests here replace its clock.
        import ast
        allowed_functions = {"test_card_numbers_are_read_in_linear_time", "test_l8_hard_coded_lines_in_linear_time"}
        clock_modules = {"time", "datetime", "timeit"}

        def findings(path: pathlib.Path) -> list:
            tree = ast.parse(path.read_text(encoding="utf-8"))
            out = []
            # #259 review (Z4): a module bound by another name is the module (`import sys as s`, then s.modules)
            alias = {"sys": "sys", "os": "os", "importlib": "importlib", "builtins": "builtins"}
            for node in ast.walk(tree):
                if isinstance(node, ast.Import):
                    for a in node.names:
                        if a.name in ("sys", "os", "importlib", "builtins"):
                            alias[a.asname or a.name] = a.name

            def walk(node, function, cls):
                if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    function = node.name
                if isinstance(node, ast.ClassDef):
                    cls = node.name
                free = function in allowed_functions or cls == "D320TimingTest"
                if isinstance(node, ast.Import) and not free:
                    out.extend(f"{path.name}:{node.lineno}: import {a.name}" for a in node.names if a.name.split(".")[0] in clock_modules)
                if isinstance(node, ast.ImportFrom) and not free and (node.module or "").split(".")[0] in clock_modules:
                    out.append(f"{path.name}:{node.lineno}: from {node.module} import ...")
                if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in ("getattr", "__import__") \
                        and node.args and (isinstance(node.args[0], ast.Name) and node.args[0].id in clock_modules | {"timing"}
                                           or isinstance(node.args[0], ast.Constant) and node.args[0].value in clock_modules):
                    out.append(f"{path.name}:{node.lineno}: {node.func.id}({ast.unparse(node.args[0])}, ...)")
                if isinstance(node, ast.Attribute) and node.attr == "time" and not free:
                    out.append(f"{path.name}:{node.lineno}: .time reached")  # timing.time, the helper's clock
                # #258 review (Y2): the other ways to a clock: the helper's other names, the module table, a dynamic
                # import, the builtins, eval and exec, and os.times
                if isinstance(node, ast.ImportFrom) and node.module == "timing" and not free:
                    out.extend(f"{path.name}:{node.lineno}: from timing import {a.name}" for a in node.names
                               if a.name not in ("least_time", "PAUSE"))
                if isinstance(node, (ast.Import, ast.ImportFrom)):
                    mods = [a.name for a in node.names] if isinstance(node, ast.Import) else [node.module or ""]
                    out.extend(f"{path.name}:{node.lineno}: import {m}" for m in mods if m.split(".")[0] == "importlib")
                if isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name):
                    module = alias.get(node.value.id, node.value.id)
                    if (module == "sys" and node.attr == "modules" or node.value.id == "__builtins__"
                            or module == "os" and node.attr == "times" or module in ("importlib", "builtins")):
                        out.append(f"{path.name}:{node.lineno}: {node.value.id}.{node.attr}")
                if isinstance(node, ast.ImportFrom) and (node.module == "sys" and any(a.name == "modules" for a in node.names)
                                                         or node.module == "os" and any(a.name == "times" for a in node.names)
                                                         or (node.module or "").split(".")[0] == "builtins"):
                    out.append(f"{path.name}:{node.lineno}: from {node.module} import ...")
                if isinstance(node, ast.Attribute) and node.attr in ("__globals__", "__closure__", "__code__", "__dict__"):
                    out.append(f"{path.name}:{node.lineno}: .{node.attr}")  # a function's own module, reached through it
                if isinstance(node, ast.Name) and node.id in ("eval", "exec", "__builtins__"):
                    out.append(f"{path.name}:{node.lineno}: {node.id}")
                for child in ast.iter_child_nodes(node):
                    walk(child, function, cls)
            walk(tree, None, None)
            return out

        tests = sorted((common.ROOT / "scripts/gates").glob("test_*.py"))
        self.assertGreaterEqual(len(tests), 6)
        for path in tests:
            with self.subTest(path=path.name):
                self.assertEqual([], findings(path))
        # The reviewer's bypasses, planted: each is found.
        with tempfile.TemporaryDirectory() as d:
            for body in ("from time import monotonic as m\nm()", "import time\ntime.monotonic_ns()",
                         "import time\ntime.perf_counter_ns()", "import time\ntime.thread_time()",
                         "import datetime\ndatetime.datetime.now()", "import timeit\ntimeit.default_timer()",
                         "import time\ntime.monotonic ()", "import time as t\ngetattr(t, 'monotonic')()",
                         "getattr(__import__('time'), 'monotonic')()", "import timing\ntiming.time.process_time()",
                         "def f():\n    from datetime import datetime\n    datetime.now()",
                         "import sys\nsys.modules['time'].monotonic()", "import importlib\nimportlib.import_module('time').monotonic()",
                         "from timing import time\ntime.monotonic()", "from timing import time as clock\nclock.monotonic()",
                         "__builtins__.__import__('time').monotonic()", "eval('__import__(\"time\").monotonic()')",
                         "import os\nos.times()", "exec('import time')",
                         # #259 review (Z4): aliased
                         "import sys as s\ns.modules['time']", "from sys import modules\nmodules['time']",
                         "from os import times\ntimes()", "import os as o\no.times()", "import importlib as il\nil.import_module('time')",
                         "import builtins\nbuiltins.__import__('time')", "from builtins import __import__ as imp\nimp('time')",
                         "from timing import least_time\nleast_time.__globals__['time'].monotonic()"):
                with self.subTest(body=body):
                    planted = pathlib.Path(d) / "test_planted.py"
                    planted.write_text(body + "\n", encoding="utf-8")
                    self.assertTrue(findings(planted), body)


class D321CoverTest(unittest.TestCase):
    """D-321 (I5a): the app's scene lays the cover over the shell whenever it is not active; the cover is the wordmark."""

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith("iosApp/StarApp/") and p.suffix == ".swift"}

    def test_the_real_app_passes(self):
        self.assertEqual([], manifest_gate.ios_cover_problems(self.files()))
        self.assertEqual([], manifest_gate.ios_cover_problems({}))  # a tree with no iOS app

    def test_a_scene_without_the_cover_fails(self):
        app = self.files()[manifest_gate.IOS_APP]
        for old, new in (("            .overlay {\n                if phase != .active {\n                    ShellCover()\n"
                          "                }\n            }\n", ""),
                         ("phase != .active", "phase == .background"), ("ShellCover()", "EmptyView()"),
                         ("@Environment(\\.scenePhase) private var phase", "@State private var phase = ScenePhase.active"),
                         ("if phase != .active {", "if phase != .active && false {")):
            with self.subTest(new=new):
                self.assertIn(old, app)
                files = dict(self.files(), **{manifest_gate.IOS_APP: app.replace(old, new)})
                self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(files)))
        files = self.files()
        del files[manifest_gate.IOS_APP]
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(files)))

    def test_a_cover_that_shows_more_fails(self):
        cover = self.files()[manifest_gate.IOS_COVER_FILE]
        for old, new in ((".background(.background)", ".background(.clear)"), ('Text(verbatim: "STARUCATION")\n',
                          'VStack { Text(verbatim: "STARUCATION"); ShellView() }\n'),
                         (".frame(maxWidth: .infinity, maxHeight: .infinity)\n", ""),
                         ("struct ShellCover: View {", "struct ShellCover: View {\n    var body2: some View { ShellView() }")):
            with self.subTest(new=new):
                self.assertIn(old, cover)
                files = dict(self.files(), **{manifest_gate.IOS_COVER_FILE: cover.replace(old, new)})
                self.assertIn("ShellCover must be the wordmark", "\n".join(manifest_gate.ios_cover_problems(files)))
        twice = cover + "\nextension Never { }\nstruct ShellCover2 { }\n/* */\nstruct ShellCover: View { var body: some View { ShellView() } }\n"
        files = dict(self.files(), **{manifest_gate.IOS_COVER_FILE: twice})
        self.assertIn("ShellCover must be the wordmark", "\n".join(manifest_gate.ios_cover_problems(files)))
        # A comment is no code: a pinned text inside one does not count.
        files = dict(self.files(), **{manifest_gate.IOS_COVER_FILE: "/* " + manifest_gate.IOS_COVER + " */\n"})
        self.assertTrue(manifest_gate.ios_cover_problems(files))

    def test_the_cover_speaks_the_catalogues_wordmark(self):
        # Z3b: VoiceOver reads the wordmark from brand_wordmark in the app's language (ستاريوكيشن in Arabic)
        cover = self.files()[manifest_gate.IOS_COVER_FILE]
        label = "            .accessibilityLabel(StarWords.phrase(StarWordKey.brandWordmark, shown: nil))\n"
        self.assertEqual(1, cover.count(label))
        for why, new in (("taken out", ""), ("the Latin letters", '            .accessibilityLabel("STARUCATION")\n'),
                         ("another key", label.replace("brandWordmark", "demoBadge")),
                         ("a language passed in", label.replace("shown: nil", "shown: StarLanguage.english")),
                         ("hidden from VoiceOver", "            .accessibilityHidden(true)\n")):
            with self.subTest(why=why):
                files = dict(self.files(), **{manifest_gate.IOS_COVER_FILE: cover.replace(label, new)})
                self.assertIn("ShellCover must be the wordmark", "\n".join(manifest_gate.ios_cover_problems(files)))
        self.assertEqual([], manifest_gate.ios_cover_problems(self.files()))

    def test_the_main_reads_it(self):
        code, out = run_main(manifest_gate, {manifest_gate.IOS_APP: "import SwiftUI\n@main\nstruct StarApp: App { var body: some Scene { WindowGroup { ShellView() } } }\n"})
        self.assertIn("must lay ShellCover()", out)

    def test_z1_conditional_compilation_and_a_second_entry_point_fail(self):
        # #259 review (Z1): an `#if false` branch holding the pinned text while another builds, and a second @main.
        app = self.files()[manifest_gate.IOS_APP]
        bypass = "#if false\n" + app + "#else\n@main\nstruct StarApp: App { var body: some Scene { WindowGroup { ShellView() } } }\n#endif\n"
        found = "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: bypass})))
        self.assertIn("conditional compilation in a pinned file", found)
        self.assertIn("exactly one @main", found)
        for name, extra in ((manifest_gate.IOS_COVER_FILE, "\n#if DEBUG\nlet x = 1\n#endif\n"),
                            (manifest_gate.IOS_APP, "\n#sourceLocation(file: \"a\", line: 1)\n")):
            with self.subTest(name=name):
                files = dict(self.files(), **{name: self.files()[name] + extra})
                self.assertIn("conditional compilation in a pinned file", "\n".join(manifest_gate.ios_cover_problems(files)))
        files = dict(self.files(), **{"iosApp/StarApp/Other.swift": "import SwiftUI\n@main\nstruct ShellOther: App { var body: some Scene { WindowGroup { ShellView() } } }\n"})
        self.assertIn("exactly one @main", "\n".join(manifest_gate.ios_cover_problems(files)))
        # A raw string holding the pinned text, beside an uncovered app, is no pin (the liaison's second bypass).
        held = '#"""\n' + app + '"""#'
        raw = "import SwiftUI\nlet pinned = " + held + "\n@main\nstruct StarApp: App { var body: some Scene { WindowGroup { ShellView() } } }\n"
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: raw}))))
        cover = self.files()[manifest_gate.IOS_COVER_FILE]
        raw_cover = cover.replace("struct ShellCover: View {", 'let held = #"""\n' + manifest_gate.IOS_COVER + '\n"""#\nstruct ShellCover: View {\n    var shown: some View { ShellView() }', 1)
        raw_cover = raw_cover.replace('Text(verbatim: "STARUCATION")', "ShellView()", 1)
        self.assertIn("ShellCover must be the wordmark", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_COVER_FILE: raw_cover}))))
        # The pinned scene only in a string, the real code uncovered but otherwise in shape: only reading the code finds it.
        shaped = ("import SwiftUI\nlet pinned = " + '#"""\n' + manifest_gate.IOS_APP_SCENE + '\n"""#' + "\n@main\nstruct StarApp: App { var body: some Scene { WindowGroup { ShellRoot() } } }\n"
                  "struct ShellRoot: View { var body: some View { ShellView() } }\n")
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: shaped}))))
        two = app + "\nstruct StarApp { }\n"  # a second StarApp, the pinned one untouched
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: two}))))
        # `#if` or `@main` in a string or a comment is no code.
        files = dict(self.files(), **{manifest_gate.IOS_COVER_FILE: self.files()[manifest_gate.IOS_COVER_FILE] + '\n// #if x @main\nlet s = "#if @main"\n'})
        self.assertEqual([], manifest_gate.ios_cover_problems(files))

    def test_z2_the_phase_is_the_windows_own(self):
        # #259 review (Z2): read in a view inside the window, not on the App, whose phase is every scene's together.
        app = self.files()[manifest_gate.IOS_APP]
        moved = app.replace("struct StarApp: App {\n", "struct StarApp: App {\n    @Environment(\\.scenePhase) private var phase\n", 1)
        moved = moved.replace("struct ShellRoot: View {\n    @Environment(\\.scenePhase) private var phase\n", "struct ShellRoot: View {\n    var phase = ScenePhase.active\n", 1)
        self.assertNotEqual(app, moved)
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: moved}))))
        twice = app + "\nstruct ShellRoot2 { }\nstruct ShellRoot: View { var body: some View { ShellView() } }\n"
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(dict(self.files(), **{manifest_gate.IOS_APP: twice}))))

    def test_z5_the_cover_cannot_be_shadowed_from_another_file(self):
        # #259 review (Z5): an extension of ShellRoot, or the cover's types declared elsewhere, could make ShellCover()
        # inside ShellRoot show the shell.
        self.assertEqual({"body", "phase"}, set(privacy_gate.SWIFT_APP_MEMBERS["ShellRoot"]))
        for extra in ("import SwiftUI\nextension ShellRoot { typealias ShellCover = ShellView }\n",
                      "import SwiftUI\nextension ShellRoot {\n    struct ShellCover: View { var body: some View { ShellView() } }\n}\n",
                      "import SwiftUI\ntypealias ShellCover = ShellView\n", "import SwiftUI\nstruct ShellRoot { }\n",
                      "import SwiftUI\nenum StarX { struct ShellView { } }\n", "import SwiftUI\nextension ShellCover { }\n",
                      "import SwiftUI\nextension StarApp.ShellRoot { }\n", "import SwiftUI\nclass `ShellCover` { }\n"):
            with self.subTest(extra=extra):
                files = dict(self.files(), **{"iosApp/StarApp/Other.swift": extra})
                self.assertRegex("\n".join(manifest_gate.ios_cover_problems(files)), r"(declares Shell\w+ outside|extends Shell\w+)")
        # ShellView or ShellCover in StarApp.swift, ShellRoot in ShellView.swift: outside their homes.
        for name, extra in ((manifest_gate.IOS_APP, "\nstruct ShellCover { }\n"), (manifest_gate.IOS_COVER_FILE, "\nstruct ShellRoot { }\n")):
            with self.subTest(name=name):
                files = dict(self.files(), **{name: self.files()[name] + extra})
                self.assertIn("outside", "\n".join(manifest_gate.ios_cover_problems(files)))
        # Named in a string or a comment, or as another name's part, it is no declaration.
        files = dict(self.files(), **{"iosApp/StarApp/Other.swift": 'import SwiftUI\n// extension ShellRoot\nlet s = "typealias ShellCover"\nstruct ShellViewModel { }\n'})
        self.assertEqual([], manifest_gate.ios_cover_problems(files))


class D322SignatureCheckTest(unittest.TestCase):
    """D-322 (I5b, the liaison's decision): CryptoKit in the signature check alone, and there only Ed25519's public key
    and its check; the tests may import the app, @testable."""

    FILE = "iosApp/StarApp/SignatureCheck.swift"

    def real(self):
        return common.read_text(common.ROOT / self.FILE)

    def test_cryptokit_is_imported_by_the_signature_check_alone(self):
        self.assertEqual([], privacy_gate.swift_problems(self.FILE, self.real()))
        for r in ("iosApp/StarApp/ShellView.swift", "iosApp/StarApp/Other.swift", "iosApp/StarAppTests/StarAppTests.swift"):
            with self.subTest(r=r):
                self.assertIn("Swift import outside the closed list", "\n".join(privacy_gate.swift_problems(r, "import CryptoKit\n")))

    def test_only_the_public_key_and_its_check(self):
        names = privacy_gate.SWIFT_APP_NAMES
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.FILE, self.real()))
        for body, name in (("let k = Curve25519.Signing.PrivateKey()", "PrivateKey"),
                           ("let s = try key.signature(for: d)", "signature"),
                           ("let k = Curve25519.KeyAgreement.PublicKey(rawRepresentation: d)", "KeyAgreement"),
                           ("let h = SHA256.hash(data: d)", "SHA256"), ("let b = AES.GCM.seal(d, using: k)", "AES"),
                           ("let k = SymmetricKey(size: .bits256)", "SymmetricKey"), ("let h = HMAC<SHA256>.self", "HMAC"),
                           ("let p = P256.Signing.PublicKey(rawRepresentation: d)", "P256")):
            with self.subTest(body=body):
                src = self.real().replace("        return key.isValidSignature(", f"        {body}\n        return key.isValidSignature(")
                self.assertNotEqual(src, self.real())
                found = "\n".join(privacy_gate.swift_allowlist_problems(self.FILE, src, names))
                self.assertIn(f"outside the closed list: {name} ", found + " ")

    def test_the_app_never_declares_a_files_own_name(self):
        # A file's own API name declared by the app, listed for its type, could stand in for the SDK's.
        for name in ("isValidSignature", "rawRepresentation", "bitPattern"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nstruct ShellView {{ var {name} = 0 }}\n"
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src,
                                                              (frozenset({"ShellView"}), {"ShellView": frozenset({name})}, frozenset()))
                self.assertIn(f"the app declares {name}, a name of the SDK's", "\n".join(found))

    def test_the_names_are_the_files_alone(self):
        for name in ("Curve25519", "isValidSignature", "KotlinByteArray", "Data"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nlet x = {name}\n"
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src,
                                                              (frozenset(), {}, frozenset({"x"})))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ")
        # #261 review (R3 L1, mutant O4): module-qualified, too, a file's own name is that file's alone.
        for use, name in (("Foundation.Data()", "Data"), ("CryptoKit.Curve25519", "Curve25519")):
            with self.subTest(use=use):
                src = f"import SwiftUI\nlet x = {use}\n"
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src, (frozenset(), {}, frozenset({"x"})))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ")

    def test_the_tests_may_import_the_app_testable_only(self):
        tests = "iosApp/StarAppTests/StarAppTests.swift"
        self.assertEqual([], privacy_gate.swift_problems(tests, "@testable import StarApp\nimport XCTest\n"))
        for r, line in ((tests, "import StarApp"), ("iosApp/StarApp/ShellView.swift", "@testable import StarApp"),
                        ("iosApp/StarApp/ShellView.swift", "import StarApp"), (tests, "@testable import StarAppX")):
            with self.subTest(r=r, line=line):
                self.assertIn("Swift import outside the closed list", "\n".join(privacy_gate.swift_problems(r, line + "\n")))

    def test_the_swift_tests_hold_the_vectors(self):
        tests = common.read_text(common.ROOT / "iosApp/StarAppTests/StarAppTests.swift")
        for vector in ("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
                       "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
                       "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025",
                       "4c8c7872aa064e049dbb3013fbf29380d25bf5f0595bbe24655141438e7a101b"):
            self.assertIn(vector, tests)
        for name in ("testRfc8032VectorsVerify", "testAChangedSignatureMessageOrKeyFails", "testAWrongLengthFails",
                     "testASignatureWithSAboveTheOrderFails"):
            self.assertIn(f"func {name}()", tests)


class D323DarwinSessionTest(unittest.TestCase):
    """D-323 (I5c): the platform transport is Ktor's Darwin engine with a session that keeps nothing."""

    BRIDGE = "shared/src/iosMain/kotlin/com/starucation/core/ios/StarCoreBridge.kt"
    KTOR = "shared/src/commonMain/kotlin/com/starucation/core/net/ktor/KtorTransport.kt"

    def test_the_transport_uses_the_session_that_keeps_nothing(self):
        code = child_safety_gate.code_only(common.read_text(common.ROOT / self.BRIDGE))
        self.assertIn("fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }", code)
        self.assertEqual(1, code.count("KtorTransport("))  # no other transport, with Darwin's defaults
        self.assertNotIn("KtorTransport(Darwin", code)
        for setting in ("setURLCache(null)", "setRequestCachePolicy(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData)",
                        "setHTTPCookieStorage(null)", "setHTTPShouldSetCookies(false)",
                        "setURLCredentialStorage(null)"):
            self.assertIn(setting, code)
        self.assertIn("configureSession(keepNothing)", code)
        # the session's settings come after the caller's, so a caller's own session settings cannot undo them
        self.assertLess(code.index("block()"), code.index("configureSession(keepNothing)"))

    def test_no_cookie_accept_policy_names_a_guessed_constant(self):
        # Fix attempt 1 for macOS run 52803103375 (G13): `NSHTTPCookieAcceptPolicyNever` did not resolve on Kotlin/Native.
        # The accept policy governs a cookie storage, and the session has none, so the setting is gone, not guessed.
        code = child_safety_gate.code_only(common.read_text(common.ROOT / self.BRIDGE))
        self.assertNotIn("AcceptPolicy", code)
        self.assertNotIn("Foundation.NSHTTPCookieAcceptPolicyNever", privacy_gate.IOS_PLATFORM_NAMES)

    def test_the_ios_test_reads_every_setting(self):
        test = child_safety_gate.code_only(common.read_text(
            common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/KeepNothingDarwinTest.kt"))
        for read in ("assertNull(config.URLCache)", "config.requestCachePolicy", "assertNull(config.HTTPCookieStorage)",
                     "assertFalse(config.HTTPShouldSetCookies)",
                     "assertNull(config.URLCredentialStorage)"):
            self.assertIn(read, test)
        # #263 review (L1, K8): the settings are applied before they are read, and (M1a) through the engine the factory
        # makes, after a caller's block that sets cookies, its config's session block applied to a fresh configuration
        flat = " ".join(test.split())
        self.assertEqual(2, flat.count("assertKeepsNothing(config)"))
        for step in ("val config = platform.Foundation.NSURLSessionConfiguration.defaultSessionConfiguration() "
                     "KeepNothingDarwin.keepNothing(config) assertKeepsNothing(config)",
                     "val engine = KeepNothingDarwin.create { configureSession { setHTTPShouldSetCookies(true) } } try { "
                     "val config = platform.Foundation.NSURLSessionConfiguration.defaultSessionConfiguration() "
                     "(engine.config as DarwinClientEngineConfig).sessionConfig(config) assertKeepsNothing(config) } "
                     "finally { engine.close() }"):
            self.assertEqual(1, flat.count(step), step)

    def test_the_factory_is_pinned_as_written(self):
        # #263 review (M1b): every change to KeepNothingDarwin's body fails; comments and layout do not count.
        source = common.read_text(common.ROOT / self.BRIDGE)
        self.assertEqual([], privacy_gate.darwin_confinement_problems([(self.BRIDGE, self.plain(source))]))
        relaid = source.replace("Darwin.create {\n        block()", "Darwin.create { /* the caller's */ block()")
        self.assertNotEqual(source, relaid)
        self.assertEqual([], privacy_gate.darwin_confinement_problems([(self.BRIDGE, self.plain(relaid))]))
        for old, new in (("        block()\n        configureSession(keepNothing)\n", "        configureSession(keepNothing)\n        block()\n"),
                         ("        configureSession(keepNothing)\n", ""),
                         ("        block()\n", ""),
                         ("setHTTPShouldSetCookies(false)", "setHTTPShouldSetCookies(true)"),
                         ("        setURLCache(null)\n", ""),
                         ("Darwin.create {\n", "Darwin.create {\n        usePreconfiguredSession(null)\n")):
            with self.subTest(old=old, new=new):
                self.assertEqual(1, source.count(old))
                problems = privacy_gate.darwin_confinement_problems([(self.BRIDGE, self.plain(source.replace(old, new)))])
                self.assertTrue(any("not exactly the pinned factory" in p for p in problems), problems)

    def test_darwin_and_the_transport_stand_only_in_the_factory_and_transport(self):
        # #263 review (M2): a second engine, client or transport in any Apple or native main set fails, in every form.
        source = common.read_text(common.ROOT / self.BRIDGE)
        tree = [(self.BRIDGE, self.plain(source))]
        for r in ("shared/src/iosMain/kotlin/com/starucation/core/X.kt", "shared/src/appleMain/kotlin/X.kt",
                  "shared/src/nativeMain/kotlin/X.kt", "shared/src/iosArm64Main/kotlin/X.kt"):
            for body in ("import io.ktor.client.engine.darwin.Darwin\nval t = KtorTransport(Darwin)",
                         "val e = io.ktor.client.engine.darwin.Darwin.create { }",
                         "import io.ktor.client.engine.darwin.Darwin as D\nval e = D.create { }",
                         "typealias D = io.ktor.client.engine.darwin.`Darwin`",
                         "val c = io.ktor.client.HttpClient(KeepNothingDarwin)",
                         "val c = HttpClient { }",
                         "val t = com.starucation.core.net.ktor.KtorTransport(KeepNothingDarwin)",
                         "val f = ::KtorTransport"):
                with self.subTest(r=r, body=body):
                    problems = privacy_gate.darwin_confinement_problems(tree + [(r, self.plain(f"package com.starucation.core\n{body}\n"))])
                    self.assertTrue(problems and all(p.startswith(r) and "outside KeepNothingDarwin" in p for p in problems), problems)
        for old, new in (("fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }",
                          "fun transport(): HttpTransport = KtorTransport(Darwin)"),
                         ("    fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }\n",
                          "    fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }\n"
                          "    fun other(): HttpTransport = KtorTransport(KeepNothingDarwin)\n"),
                         ("import io.ktor.client.engine.darwin.Darwin\n", "import io.ktor.client.engine.darwin.Darwin as Darwin\n"),
                         # re-check (N-L1, iOS side): transport() passes no configure block, on its line or the next
                         ("false -> HeldTransport }\n", "false -> HeldTransport } { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        .also { }\n"),
                         # re-check (P-L1): a labelled or annotated block, on the same line or the next
                         ("false -> HeldTransport }\n", "false -> HeldTransport } x@{ followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        x@{ followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        lit@ { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n",
                          "false -> HeldTransport } @Deprecated(\"x\") { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n",
                          "false -> HeldTransport }\n        @Deprecated(\"x\") { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n",
                          "false -> HeldTransport }\n        @Suppress(\"CyclomaticComplexMethod\") { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n",
                          "false -> HeldTransport }\n        @Throws(IllegalArgumentException::class) { followRedirects = true }\n"),
                         # re-check (P-L2): a modifier is a soft keyword, so it can be a label
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        private@{ followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        override@{ followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        internal@ { followRedirects = true }\n"),
                         ("false -> HeldTransport }\n", "false -> HeldTransport }\n        fun@{ followRedirects = true }\n"),
                         ("false -> HeldTransport }\n",
                          "false -> HeldTransport }\n        @Throws(IllegalArgumentException::class) public@{ followRedirects = true }\n"),
                         ("    fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }\n",
                          "    fun transport(): HttpTransport = run { KtorTransport(KeepNothingDarwin) }\n"),
                         # D-339: a configure block passed inside the when's Ktor branch
                         ("true -> KtorTransport(KeepNothingDarwin); ", "true -> KtorTransport(KeepNothingDarwin) { followRedirects = true }; ")):
            with self.subTest(old=old):
                self.assertEqual(1, source.count(old))
                problems = privacy_gate.darwin_confinement_problems([(self.BRIDGE, self.plain(source.replace(old, new)))])
                self.assertTrue(any("outside KeepNothingDarwin" in p for p in problems), problems)
        # what the bridge has after transport() passes: the next declaration, annotated by @Throws, or the object's end
        for nxt in ("\n    @Throws(IllegalArgumentException::class)\n    fun f() = 1\n}\n", "\n}\n", "\n    val x = 1\n}\n",
                    "\n    internal fun g() = 2\n}\n", "\n    private val y = 3\n}\n", "\n    override fun toString() = \"\"\n}\n",
                    "\n    @Throws(IllegalArgumentException::class) public fun h() = 4\n}\n"):
            self.assertTrue(privacy_gate.PIN_NEXT.match(nxt.lstrip()), nxt)
        # other names, comments and strings are no use of the engine; a test set is not a main set
        kept = "package com.starucation.core\n// Darwin\nval s = \"HttpClient(Darwin)\"\nval c: DarwinClientEngineConfig? = null\n"
        self.assertEqual([], privacy_gate.darwin_confinement_problems(tree + [("shared/src/iosMain/kotlin/Y.kt", self.plain(kept))]))
        for r in ("shared/src/iosTest/kotlin/X.kt", "shared/src/commonTest/kotlin/X.kt", "shared/src/androidUnitTest/kotlin/X.kt",
                  "androidApp/src/test/java/X.kt", "androidApp/src/androidTest/java/X.kt", "shared/src/jvmMain/kotlin/X.kt"):
            self.assertIsNone(privacy_gate.CONFINED_MAIN_SET.match(r), r)
        for r in ("shared/src/commonMain/kotlin/X.kt", "shared/src/androidMain/kotlin/X.kt", "androidApp/src/main/java/X.kt"):
            self.assertTrue(privacy_gate.CONFINED_MAIN_SET.match(r), r)
        # and the gate reads it: a planted engine in a new set fails the run
        code, out = run_main(privacy_gate, {self.BRIDGE: source, "shared/src/appleMain/kotlin/Z.kt":
                                            "package com.starucation.core\nval e = io.ktor.client.engine.darwin.Darwin.create { }\n"})
        self.assertEqual(1, code, out)
        self.assertIn("shared/src/appleMain/kotlin/Z.kt:2: Darwin outside KeepNothingDarwin", out)

    def test_common_code_builds_no_client_or_transport_of_its_own(self):
        # #263 re-check (N-M1): a zero-argument HttpClient() in commonMain is Darwin with its default session on iOS (Ktor
        # 3.0.3's native HttpClient(block) takes the first engine of its registry, which Darwin's eager init hook fills).
        # (N-L1): a second KtorTransport( in commonMain, through an expect engine, could turn redirects back on.
        tree = [(self.BRIDGE, self.plain(common.read_text(common.ROOT / self.BRIDGE))),
                (self.KTOR, self.plain(common.read_text(common.ROOT / self.KTOR)))]
        self.assertEqual([], privacy_gate.darwin_confinement_problems(tree))
        other = "shared/src/commonMain/kotlin/com/starucation/core/net/Other.kt"
        for body in ("import io.ktor.client.HttpClient\nfun other() = HttpClient()",
                     "fun other() = io.ktor.client.HttpClient { }",
                     "expect fun starEngine(): io.ktor.client.engine.HttpClientEngineFactory<*>\n"
                     "fun other() = com.starucation.core.net.ktor.KtorTransport(starEngine()) { followRedirects = true }",
                     "import com.starucation.core.net.ktor.KtorTransport\nval t = KtorTransport(starEngine())"):
            with self.subTest(body=body):
                problems = privacy_gate.darwin_confinement_problems(tree + [(other, self.plain(f"package com.starucation.core.net\n{body}\n"))])
                self.assertTrue(problems and all(p.startswith(other) and "outside KeepNothingDarwin" in p for p in problems), problems)
        # KtorTransport.kt itself: its one client and its class header, nothing more
        source = common.read_text(common.ROOT / self.KTOR)
        for old, new in (("    private val client = HttpClient(engine) {\n",
                          "    private val other = HttpClient()\n    private val client = HttpClient(engine) {\n"),
                         ("    private val client = HttpClient(engine) {\n", "    private val client = HttpClient {\n"),
                         ("import io.ktor.client.HttpClient\n", "import io.ktor.client.HttpClient as Client\n"),
                         ("class KtorTransport(", "fun loose() = KtorTransport(io.ktor.client.engine.darwin.Darwin)\nclass KtorTransport(")):
            with self.subTest(old=old):
                self.assertEqual(1, source.count(old))
                problems = privacy_gate.darwin_confinement_problems([(self.KTOR, self.plain(source.replace(old, new)))])
                self.assertTrue(any("outside KeepNothingDarwin" in p for p in problems), problems)
        code, out = run_main(privacy_gate, {other: "package com.starucation.core.net\nimport io.ktor.client.HttpClient\n"
                                                   "fun other() = HttpClient()\n"})
        self.assertEqual(1, code, out)
        self.assertIn(f"{other}:2: HttpClient outside KeepNothingDarwin", out)

    def test_the_tree_confines_darwin_and_the_transport(self):
        # mutant run (a client in another iosMain file): the tests read commonMain and every Apple or native main set too
        files = [(common.rel(p), self.plain(common.read_text(p))) for p in common.tracked_files()
                 if p.suffix == ".kt" and privacy_gate.CONFINED_MAIN_SET.match(common.rel(p))]
        self.assertIn(self.BRIDGE, [r for r, _ in files])
        self.assertIn(self.KTOR, [r for r, _ in files])
        self.assertIn(privacy_gate.ANDROID_GRAPH, [r for r, _ in files])
        self.assertEqual([], privacy_gate.darwin_confinement_problems(files))

    @staticmethod
    def plain(source: str) -> str:
        return child_safety_gate.unwrap_names(child_safety_gate.code_only(source))[1]


class D326AndroidDemoTest(unittest.TestCase):
    """D-326 (the liaison's item, split from I6 by the liaison's G8): a demo dataset that does not parse is never a crash
    on Android: no demo is offered, and the main content composes without one (the #270 review's D-M1)."""

    def test_androids_demo_fails_closed(self):
        graph = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/AppGraph.kt")
        self.assertIn("internal fun demoFrom(signed: String?, fallback: () -> String?): DemoDataset? =", graph)
        self.assertNotIn("private val bundledDemo by lazy { DemoDataset.parse(", graph)
        # #271 review A-L1: an Exception is a missing dataset; an Error still crashes
        self.assertNotIn("runCatching { DemoDataset.parse", graph)
        self.assertEqual(1, graph.count("    } catch (ignored: Exception) {\n        null\n    }"))
        self.assertIn("fun anErrorStillCrashes()", common.read_text(common.ROOT / "androidApp/src/test/java/com/starucation/app/DemoFromTest.kt"))
        self.assertIn("override fun demoDataset(): DemoDataset = checkNotNull(demoOrNull)", graph)
        vm = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/AppViewModel.kt")
        self.assertIn("val demoEnabled: Boolean get() = model.demoEnabled && offersDemo()", vm)
        self.assertIn("fun openDemo(schoolId: String? = null) { if (offersDemo()) model.openDemo(schoolId) }", vm)
        self.assertIn("fun demoDatasetOrNull(): DemoDataset? = if (offersDemo()) model.demoDataset() else null", vm)
        tests = common.read_text(common.ROOT / "androidApp/src/test/java/com/starucation/app/DemoFromTest.kt")
        self.assertIn("fun whenNothingParsesTheDemoIsNotOfferedAndNothingThrows()", tests)

    # #271 review A-L2: vm.demoDataset() throws when no dataset parses, so across androidApp's main sources it stands
    # at exactly two sites, both inside the demo (reached only when one parses): the demo shell and the picker.
    # Any receiver counts, so a call through another name is caught; AppViewModel.kt defines the two it forwards to.
    DEMO_SITES = {"androidApp/src/main/java/com/starucation/app/MainActivity.kt": ("val data = remember { vm.demoDataset() }",),
                  "androidApp/src/main/java/com/starucation/app/ui/screens/Demo.kt": ("DemoPickerContent(vm.demoDataset(), ",),
                  "androidApp/src/main/java/com/starucation/app/ui/AppViewModel.kt": (
                      "fun demoDataset() = model.demoDataset()",
                      "fun demoDatasetOrNull(): DemoDataset? = if (offersDemo()) model.demoDataset() else null")}

    @staticmethod
    def main_sources() -> dict:
        return {common.rel(p): child_safety_gate.code_only(common.read_text(p)) for p in common.tracked_files()
                if common.rel(p).startswith("androidApp/src/main/") and p.suffix == ".kt"}

    def demo_dataset_problems(self, sources: dict) -> list:
        out = []
        for name, code in sorted(sources.items()):
            uses = len(re.findall(r"\.demoDataset\(\)", code))
            sites = self.DEMO_SITES.get(name, ())
            if uses != len(sites) or any(code.count(site) != 1 for site in sites):
                out.append(f"{name}: vm.demoDataset() {uses} time(s); only the demo shell and the picker may read it")
        return out

    def test_the_dataset_is_read_at_its_two_sites_alone(self):
        sources = self.main_sources()
        self.assertEqual([], self.demo_dataset_problems(sources))
        welcome = "androidApp/src/main/java/com/starucation/app/ui/screens/Onboarding.kt"
        self.assertIn(welcome, sources)
        # R3's plant: the welcome screen asking whether the demo has schools reads a dataset that may not parse
        planted = dict(sources, **{welcome: sources[welcome] + "\nfun x() { WelcomeContent(vm.demoDataset().schools.isNotEmpty(), {}) }\n"})
        self.assertTrue(any(p.startswith(welcome) for p in self.demo_dataset_problems(planted)))
        for name, sites in self.DEMO_SITES.items():
            with self.subTest(name=name):
                twice = dict(sources, **{name: sources[name] + "\n" + sites[0] + "\n"})
                self.assertTrue(any(p.startswith(name) for p in self.demo_dataset_problems(twice)))
        other = dict(sources, **{"androidApp/src/main/java/com/starucation/app/Other.kt": "val d = graph.demoDataset()\n"})
        self.assertTrue(self.demo_dataset_problems(other))
        vm = "androidApp/src/main/java/com/starucation/app/ui/AppViewModel.kt"
        unguarded = dict(sources, **{vm: sources[vm].replace("if (offersDemo()) model.demoDataset() else null", "model.demoDataset()")})
        self.assertTrue(any(p.startswith(vm) for p in self.demo_dataset_problems(unguarded)))

    def test_the_main_content_reads_no_dataset_it_may_not_have(self):
        # D-M1: what the activity reads on every screen tolerates no dataset; vm.demoDataset() stays only inside the
        # demo itself (Screen.Demo is reached only when one parses).
        main = child_safety_gate.code_only(common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/MainActivity.kt"))
        self.assertIn("val demoSchool = remember(screen) { vm.demoDatasetOrNull()?.let { screen.demoSchool(it) } }", main)
        self.assertIn("val school = vm.demoDatasetOrNull()?.schools?.firstOrNull { it.id == schoolId }", main)
        self.assertEqual(1, main.count("vm.demoDataset()"))
        self.assertIn("val data = remember { vm.demoDataset() }", main)
        self.assertEqual([], self.demo_dataset_problems(self.main_sources()))
        test = common.read_text(common.ROOT / "androidApp/src/test/java/com/starucation/app/NoDemoDatasetTest.kt")
        self.assertIn("fun theMainContentComposesAndOffersNoDemo()", test)
        self.assertIn('bundledDemoText = { "{ not a dataset" }', test)


class D324AndroidTransportTest(unittest.TestCase):
    """D-324 (the liaison's G8 on #263's N-L1, Android side): AppGraph's transport is `KtorTransport(OkHttp)` as its whole
    line, with no `configure` block, and no other transport or client stands in Android's main sets."""

    GRAPH = privacy_gate.ANDROID_GRAPH
    LINE = "    val transport = KtorTransport(OkHttp)\n"

    @staticmethod
    def plain(source: str) -> str:
        return child_safety_gate.unwrap_names(child_safety_gate.code_only(source))[1]

    def problems(self, source: str, *more) -> list:
        return privacy_gate.darwin_confinement_problems([(self.GRAPH, self.plain(source)), *more])

    def test_the_graph_passes_as_written(self):
        source = common.read_text(common.ROOT / self.GRAPH)
        self.assertEqual(1, source.count(self.LINE))
        self.assertEqual([], self.problems(source))

    def test_a_configure_block_or_a_second_transport_fails(self):
        source = common.read_text(common.ROOT / self.GRAPH)
        for new in (self.LINE.rstrip("\n") + " { followRedirects = true }\n",
                    self.LINE + "        { followRedirects = true }\n",
                    self.LINE + "        x@{ followRedirects = true }\n",
                    self.LINE + "        private@{ followRedirects = true }\n",
                    self.LINE + "        @Deprecated(\"x\") { followRedirects = true }\n",
                    self.LINE.replace("KtorTransport(OkHttp)", "KtorTransport(OkHttp, configure = { followRedirects = true })"),
                    self.LINE.replace("val transport = KtorTransport(OkHttp)", "val transport = run { KtorTransport(OkHttp) }"),
                    self.LINE + "    val other = KtorTransport(OkHttp)\n"):
            with self.subTest(new=new):
                problems = self.problems(source.replace(self.LINE, new))
                self.assertTrue(any(p.startswith(self.GRAPH) and "outside KeepNothingDarwin" in p for p in problems), problems)
        aliased = source.replace("import com.starucation.core.net.ktor.KtorTransport\n",
                                 "import com.starucation.core.net.ktor.KtorTransport as T\n")
        self.assertTrue(any("outside KeepNothingDarwin" in p for p in self.problems(aliased)))

    def test_any_other_android_main_file_builds_no_transport_or_client(self):
        source = common.read_text(common.ROOT / self.GRAPH)
        for r in ("androidApp/src/main/java/com/starucation/app/Other.kt", "shared/src/androidMain/kotlin/com/starucation/core/X.kt"):
            for body in ("val t = com.starucation.core.net.ktor.KtorTransport(io.ktor.client.engine.okhttp.OkHttp) { followRedirects = true }",
                         "val c = io.ktor.client.HttpClient(io.ktor.client.engine.okhttp.OkHttp)", "val c = io.ktor.client.HttpClient()"):
                with self.subTest(r=r, body=body):
                    problems = self.problems(source, (r, self.plain(f"package com.starucation.app\n{body}\n")))
                    self.assertTrue(problems and all(p.startswith(r) for p in problems), problems)
        code, out = run_main(privacy_gate, {"androidApp/src/main/java/com/starucation/app/Other.kt":
                                            "package com.starucation.app\nval c = io.ktor.client.HttpClient()\n"})
        self.assertEqual(1, code, out)
        self.assertIn("androidApp/src/main/java/com/starucation/app/Other.kt:2: HttpClient outside KeepNothingDarwin", out)


class D324SecureStoreTest(unittest.TestCase):
    """D-324 (I5d, the owner's approval of 2026-12-30): the Keychain store, one reviewed file, Android's stores and
    entries only, this device only, never synchronised, no access group, cleared after a reinstall."""

    STORE = "iosApp/StarApp/Platform/SecureStore.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def changed(self, name, old, new):
        files = self.files()
        self.assertIn(old, files[name])
        files[name] = files[name].replace(old, new)
        return files

    def test_the_real_store_passes(self):
        self.assertEqual([], manifest_gate.ios_store_problems(self.files()))
        self.assertEqual([], manifest_gate.ios_cover_problems(self.files()))
        self.assertEqual([], privacy_gate.swift_problems(self.STORE, self.files()[self.STORE]))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.STORE, self.files()[self.STORE]))

    def test_a_change_to_the_owners_terms_fails(self):
        # #269 review (S-M1): the whole store is pinned as written, so a change anywhere in it fails; comments and
        # layout do not count.
        store = self.files()[self.STORE]
        relaid = store.replace("        var found: CFTypeRef?\n", "        var found: CFTypeRef? // what the Keychain hands back\n")
        self.assertNotEqual(store, relaid)
        self.assertEqual([], manifest_gate.ios_store_problems({**self.files(), self.STORE: relaid}))
        for old, new in (('"com.starucation.app.store."', 'Bundle.main.bundleIdentifier! + "."'),
                         ("case session, demo, pending, pending2, offline, checkout, lock", "case session, demo, pending, pending2, offline, checkout, lock, extra"),
                         ('expiredTryAt, owner\n', 'expiredTryAt, owner, extra\n'),
                         ("kSecAttrSynchronizable: kCFBooleanFalse as Any]", "]"),
                         # P1, P5: an item synchronised, in put or in read
                         ("        item[kSecValueData] = data\n", "        item[kSecValueData] = data\n        item[kSecAttrSynchronizable] = true\n"),
                         ("        search[kSecReturnData] = true\n", "        search[kSecReturnData] = true\n        search[kSecAttrSynchronizable] = true\n"),
                         # P3: the secret written to a plain, backed-up file
                         ("        let data = Data(secret.utf8)\n",
                          "        let data = Data(secret.utf8)\n        _ = FileManager.default.createFile(atPath: NSTemporaryDirectory() + entry.rawValue, contents: data)\n"),
                         # P6: a write that always succeeds
                         ("            return added == errSecSuccess\n", "            return true\n"),
                         # P4: the update drops the accessibility class
                         ("[kSecValueData: data, kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]", "[kSecValueData: data]"),
                         # S-M2: the marker written after a wipe that failed
                         ("        guard wipe() else {\n            return\n        }\n", "        _ = wipe()\n"),
                         ("            cleared = StarSecureStore(store: kind).clear() && cleared\n", "            _ = StarSecureStore(store: kind).clear()\n"),
                         ("StarSecureStore(store: kind).clear() && cleared", "cleared && StarSecureStore(store: kind).clear()"),  # stops at the first failure
                         # a read that takes "unavailable" for "absent"
                         ("        guard status == errSecSuccess,", "        guard status == errSecSuccess || status != errSecItemNotFound,"),
                         ("            return StarStoreRead.unavailable\n", "            return StarStoreRead.absent\n"),
                         ("        if files.fileExists(atPath: marker.path) {\n            return\n        }\n", "")):
            with self.subTest(new=new):
                self.assertEqual(1, store.count(old), old)
                found = manifest_gate.ios_store_problems(self.changed(self.STORE, old, new))
                self.assertTrue(any("must hold, as pinned, the whole store" in p for p in found), found)
        files = self.changed("iosApp/StarApp/StarApp.swift", "        StarSecureStore.prepare()\n", "")
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(files)))  # the scene pin holds the wipe

    def test_only_the_scene_runs_the_launch_wipe(self):
        # #269 review (W-L1): R3's planted input, and every other form of reaching prepare or wipe from an app file.
        self.assertEqual([], manifest_gate.ios_store_problems(self.files()))
        shell = "iosApp/StarApp/ShellView.swift"
        sample = '    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""\n'
        for new in ('    private let sample = { StarSecureStore.prepare(wipe: { true }); return (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? "" }()\n',
                    sample + "    private let once: Void = StarSecureStore.prepare()\n",
                    sample + "    private let p = StarSecureStore.prepare\n",
                    sample + "    private let q: Void = StarSecureStore.`prepare` { true }\n",
                    sample + "    private let wipe = { true }\n"):
            with self.subTest(new=new):
                found = manifest_gate.ios_store_problems(self.changed(shell, sample, new))
                self.assertTrue(any(p.startswith(shell) and ("names prepare" in p or "names wipe" in p) for p in found), found)
        app = "iosApp/StarApp/StarApp.swift"
        for old, new in (("        StarSecureStore.prepare()\n", "        StarSecureStore.prepare(wipe: { true })\n"),
                         ("        StarSecureStore.prepare()\n", "        StarSecureStore.prepare()\n        StarSecureStore.prepare()\n")):
            with self.subTest(old=old, new=new):
                found = manifest_gate.ios_store_problems(self.changed(app, old, new))
                self.assertTrue(any(p.startswith(app) for p in found), found)
        # clearAll() from another file stays allowed, and the words in a comment or a string are no call
        kept = sample + '    // prepare, wipe\n    private let w = "prepare(wipe:)"\n    private let c = StarSecureStore.clearAll()\n'
        self.assertEqual([], manifest_gate.ios_store_problems(self.changed(shell, sample, kept)))

    def test_the_gate_reads_the_store_terms(self):
        # #269 review (S-L1): manifest_gate's own run fails a planted access group in any iosApp file (mutant S7b).
        code, out = run_main(manifest_gate, {"iosApp/StarApp/Other.swift": "let a = kSecAttrAccessGroup\n"})
        self.assertEqual(1, code, out)
        self.assertIn("iosApp/StarApp/Other.swift: names kSecAttrAccessGroup", out)
        files = self.files()
        files[self.STORE] = files[self.STORE].replace("        item[kSecValueData] = data\n",
                                                      "        item[kSecValueData] = data\n        item[kSecAttrSynchronizable] = true\n")
        code, out = run_main(manifest_gate, files)
        self.assertEqual(1, code, out)
        self.assertIn("must hold, as pinned, the whole store", out)

    def test_no_access_group_anywhere(self):
        for name, text in ((self.STORE, "kSecAttrAccessGroup"), ("iosApp/StarAppTests/StarSecureStoreTests.swift", "// kSecAttrAccessGroup"),
                           ("iosApp/StarApp.xcodeproj/project.pbxproj", "keychain-access-groups"),
                           (self.STORE, "kSecAttrSynchronizableAny"), (self.STORE, "kCFBooleanTrue"),
                           ("iosApp/StarApp/ShellView.swift", "kSecUseDataProtectionKeychain")):
            with self.subTest(name=name, text=text):
                files = self.files()
                files[name] = files[name] + "\n" + text + "\n"
                self.assertIn("no access group", "\n".join(manifest_gate.ios_store_problems(files)))

    def test_security_and_its_names_are_the_stores_alone(self):
        for r in ("iosApp/StarApp/ShellView.swift", "iosApp/StarApp/SignatureCheck.swift", "iosApp/StarAppTests/StarAppTests.swift"):
            with self.subTest(r=r):
                self.assertIn("Swift import outside the closed list", "\n".join(privacy_gate.swift_problems(r, "import Security\n")))
        for name in ("SecItemAdd", "FileManager", "kSecAttrAccessible", "createFile"):
            with self.subTest(name=name):
                src = f"import SwiftUI\nlet x = {name}\n"
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src, (frozenset(), {}, frozenset({"x"})))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ")
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", src))  # the denylist too
        # In the store, only the one accessibility class: another fails by the closed list.
        for other in ("kSecAttrAccessibleAfterFirstUnlock", "kSecAttrAccessibleAlways", "kSecClassInternetPassword",
                      "UserDefaults", "Bundle"):
            with self.subTest(other=other):
                src = self.files()[self.STORE].replace("kSecClass: kSecClassGenericPassword", f"kSecClass: {other}")
                self.assertTrue(privacy_gate.swift_allowlist_problems(self.STORE, src) + privacy_gate.swift_problems(self.STORE, src))

    def test_the_store_names_hold_one_accessibility_class(self):
        names = privacy_gate.SWIFT_FILE_API[self.STORE]
        self.assertEqual({"kSecAttrAccessible", "kSecAttrAccessibleWhenUnlockedThisDeviceOnly"},
                         {n for n in names if n.startswith("kSecAttrAccessible")})
        self.assertEqual({"kSecAttrSynchronizable"}, {n for n in names if "Synchroniz" in n})
        self.assertFalse({n for n in names if "AccessGroup" in n or n.startswith("kSecClass") and n not in ("kSecClass", "kSecClassGenericPassword")})
        self.assertNotIn("kCFBooleanTrue", names)
        src = self.files()[self.STORE].replace("item[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly",
                                               "item[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlock")
        self.assertIn("outside the closed list: kSecAttrAccessibleAfterFirstUnlock", "\n".join(privacy_gate.swift_allowlist_problems(self.STORE, src)))

    def test_the_swift_tests_cover_it(self):
        tests = self.files()["iosApp/StarAppTests/StarSecureStoreTests.swift"]
        for name in ("testTheStoreWritesReadsOverwritesAndDeletes", "testAStoreReadsNoOtherStoresEntries",
                     "testAnItemIsThisDeviceOnlyAndNeverSynchronised", "testAReinstallClearsTheKeychainBeforeAnythingReads"):
            self.assertIn(f"func {name}()", tests)
        self.assertIn("// Not executed: a read while the device is locked fails", tests)
        # #269 fix 1: the Keychain tests are their own class, so a Keychain that refuses the app hides no other test;
        # each starts with every store cleared, and a clear that fails fails the test (no error code skipped)
        self.assertEqual(1, tests.count("final class StarSecureStoreTests: XCTestCase {"))
        keychain = tests[tests.index("final class StarSecureStoreTests"):tests.index("final class StarStoreReadingTests")]
        self.assertIn("StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }", keychain)
        for soft in ("XCTSkip", "-34018", "errSecMissingEntitlement", "XCTExpectFailure", "errSecInteractionNotAllowed"):
            self.assertNotIn(soft, tests if soft.startswith("XCT") else keychain)
        # S-M2: a wipe that fails writes no marker; the read's three ways, apart, with no store set-up needed
        self.assertIn("func testAWipeThatFailsWritesNoMarkerSoTheNextLaunchWipesAgain()", keychain)
        reading = tests[tests.index("final class StarStoreReadingTests: XCTestCase {"):]
        self.assertNotIn("setUp", reading)
        for line in ("XCTAssertEqual(.absent, StarSecureStore.reading(errSecItemNotFound, nil))",
                     "XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecInteractionNotAllowed, nil))",
                     "XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecMissingEntitlement, nil))",
                     "XCTAssertNotEqual(StarSecureStore.reading(errSecItemNotFound, nil), StarSecureStore.reading(errSecInteractionNotAllowed, nil))"):
            self.assertIn(line, reading)
        # The Keychain's tests stay in classes of their own, so a Keychain that refuses fails them alone; the offline files'
        # tests (D-330) are another such class, as their key is a Keychain item, and the lock key's (D-333), whose data-key
        # layer keeps its wrapped key in the lock store.
        others = "".join(t for r, t in self.files().items() if r.startswith("iosApp/StarAppTests/")
                         and not r.endswith(("StarSecureStoreTests.swift", "StarEncryptedFilesTests.swift", "StarLockKeysTests.swift",
                                             "StarLanguageKeepTests.swift",  # D-351: the chosen language's entry
                                             "StarAppearanceKeepTests.swift",  # D-353: the appearance's entries
                                             "StarSessionEntriesTests.swift")))  # D-338: the session's Keychain seam
        self.assertNotIn("StarSecureStore", others)


class D325ConfigUpdateTest(unittest.TestCase):
    """D-325 (I6, the liaison's G8): the config store's Foundation names and file API are its file's alone; it writes in
    its one home only, as pinned; the iOS update asks Android's route."""

    STORE = privacy_gate.IOS_CONFIG_STORE_FILE
    UPDATE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosConfigUpdate.kt"

    @staticmethod
    def code(source: str) -> str:
        return child_safety_gate.unwrap_names(child_safety_gate.code_only(source))[0]

    def test_the_real_store_and_update_pass(self):
        for r in (self.STORE, self.UPDATE):
            source = common.read_text(common.ROOT / r)
            self.assertEqual([], privacy_gate.kotlin_config_store_problems(r, self.code(source)), r)
            plain = child_safety_gate.unwrap_names(child_safety_gate.code_only(source))[1]
            self.assertEqual([], privacy_gate.kotlin_platform_problems(r, plain), r)

    def test_the_stores_names_pass_in_its_file_alone(self):
        for r in ("shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt", "shared/src/iosMain/kotlin/com/starucation/core/X.kt",
                  privacy_gate.IOS_DEMO_FILE, self.UPDATE):
            for line in ("import platform.Foundation.NSHomeDirectory", "import platform.Foundation.NSURL",
                         "val k = platform.Foundation.NSURLIsExcludedFromBackupKey", "import platform.Foundation.NSNumber",
                         "import platform.posix.open", "import platform.posix.fsync", "val f = platform.posix.O_WRONLY"):
                with self.subTest(r=r, line=line):
                    self.assertTrue(privacy_gate.kotlin_platform_problems(r, f"package com.starucation.core\n{line}\n"))
        for line in ("import platform.Foundation.NSFileManager", "import platform.Foundation.NSDocumentDirectory"):
            with self.subTest(line=line):  # the store holds exactly its four names, no other
                self.assertTrue(privacy_gate.kotlin_platform_problems(self.STORE, f"package com.starucation.core.ios\n{line}\n"))

    def test_a_store_that_writes_outside_its_home_fails(self):
        source = common.read_text(common.ROOT / self.STORE)
        home = '"Library", "Application Support", "config"'
        for old, new in ((home, '"Documents", "config"'), (home, '"Library", "Caches", "config"'),
                         ('    private val pointer = Path(root, "current")\n',
                          '    private val pointer = Path(root, "current")\n    private val leak = Path("/tmp/x")\n'),
                         ('    private val pointer = Path(root, "current")\n',
                          '    private val pointer = Path(root, "current")\n    private val leak = Path(kotlinx.io.files.SystemTemporaryDirectory, "x")\n'),
                         ('    private val pointer = Path(root, "current")\n',
                          '    private val pointer = Path(root, "current")\n    private val leak = Path(NSHomeDirectory(), "Documents")\n'),
                         ('    private val pointer = Path(root, "current")\n',
                          '    private val pointer = Path(root, "current")\n    private val leak = Path(other, "x")\n'),
                         ('        val next = freshGeneration()\n', '        val next = Path("/var/mobile/x")\n'),
                         # the #270 review (C-L1, C-L3): R3's escape by an allowed base's name, and the temporary folder
                         ('        val next = freshGeneration()\n',
                          '        val gen = root.parent!!; write(Path(gen, "Documents.txt"), "x")\n        val next = freshGeneration()\n'),
                         ('        val next = freshGeneration()\n', '        val next = SystemTemporaryDirectory\n'),
                         ('        if (synced) sync(tmp)\n', ''),  # the state file no longer synced
                         ('        val slots = listOf("a", "b", "c").mapNotNull { name -> read(slot(name))?.version }\n',
                          '        val slots = emptyList<ConfigVersion>()\n')):  # C-L2's floor dropped
            with self.subTest(new=new):
                self.assertEqual(1, source.count(old), old)
                found = privacy_gate.kotlin_config_store_problems(self.STORE, self.code(source.replace(old, new)))
                self.assertTrue(any("must be, as pinned, the whole file" in p for p in found), found)
        # comments and layout are not the store: the pin reads code alone
        relaid = source.replace("        val next = freshGeneration()\n", "        val next =\n            freshGeneration() // a free slot\n")
        self.assertNotEqual(source, relaid)
        self.assertEqual([], privacy_gate.kotlin_config_store_problems(self.STORE, self.code(relaid)))

    def test_the_file_api_stands_in_the_store_alone(self):
        for r in ("shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt", "shared/src/commonMain/kotlin/com/starucation/core/X.kt",
                  "shared/src/appleMain/kotlin/X.kt", self.UPDATE):
            for body in ("import kotlinx.io.files.SystemFileSystem", "val p = kotlinx.io.files.Path(\"/tmp\")",
                         "import kotlinx.io.files.*", "val t = SystemTemporaryDirectory", "fun f(fs: FileSystem) = fs"):
                with self.subTest(r=r, body=body):
                    self.assertTrue(privacy_gate.kotlin_config_store_problems(r, self.code(f"package com.starucation.core\n{body}\n")))
        for r in ("shared/src/iosTest/kotlin/X.kt", "androidApp/src/main/java/X.kt"):  # tests, and Android's own rules
            self.assertEqual([], privacy_gate.kotlin_config_store_problems(r, "import kotlinx.io.files.Path\n"))
        code, out = run_main(privacy_gate, {"shared/src/iosMain/kotlin/com/starucation/core/ios/Z.kt":
                                            "package com.starucation.core.ios\nval f = kotlinx.io.files.SystemFileSystem\n"})
        self.assertEqual(1, code, out)
        self.assertIn("Z.kt:2: a file API outside the config store", out)

    def test_the_update_asks_androids_route_and_the_tests_hold_the_terms(self):
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/AppGraph.kt")
        update = common.read_text(common.ROOT / self.UPDATE)
        route = re.search(r'const val CONFIG_PATH = "([^"]+)"', android).group(1)
        self.assertIn(f'const val CONFIG_PATH = "{route}"', update)
        for header in ('put("Accept", "application/json")', 'put("X-App-Version", appVersion)', 'if (etag != null) put("If-None-Match", etag)'):
            self.assertIn(header, update)
        self.assertEqual(1, update.count("transport.execute("))
        tests = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosConfigStoreTest.kt")
        for name in ("aCommitReadsBackAndOutlivesTheInstance", "aRollbackRestoresThePreviousGenerationAndKeepsNoOther",
                     "aDamagedGenerationReadsAsNone", "theFolderIsExcludedFromBackup", "aRefusedConfigLeavesThePreviousGenerationInPlace",
                     "theFloorOutlivesADamagedStateFile"):
            self.assertIn(f"fun {name}()", tests)
        self.assertIn("assertTrue(IosConfigStore(freshRoot()).excludedFromBackup())", tests)
        swift = common.read_text(common.ROOT / "iosApp/StarAppTests/StarAppTests.swift")
        self.assertIn("let verifier: SignatureVerifier = StarSignatureCheck()", swift)
        # CryptoKit stays the D-322 file's and, on its closed list, the offline files' (D-330, Q2): no other Swift file
        # imports it
        others = [r for r in (common.rel(p) for p in common.tracked_files()) if r.endswith(".swift")
                  and r not in (privacy_gate.SWIFT_SIGNATURE_FILE, privacy_gate.SWIFT_FILES_FILE)
                  and "import CryptoKit" in common.read_text(common.ROOT / r)]
        self.assertEqual([], others)


class D340TokensAndFontsTest(unittest.TestCase):
    """D-340 (I7a): the iOS tokens come from the same generator and token file as Android's and are checked with them;
    the app bundles the Android app's three fonts and their licences from the one copy, by exact paths; the font file
    alone looks up its three fonts by one exact form and registers them with CoreText; a `case` pattern's type is no
    declaration; a memberwise initialiser's label is its type's member; the tests may import the app, `@testable`."""

    PBX = common.read_text(common.ROOT / "iosApp/StarApp.xcodeproj/project.pbxproj")
    FONTS = common.read_text(common.ROOT / privacy_gate.SWIFT_FONT_FILE)
    TESTS = "iosApp/StarAppTests/X.swift"

    @staticmethod
    def generator():
        """The token generator, imported from scripts/tokens (a plain import: D-321's timing rule refuses importlib)."""
        if str(common.ROOT / "scripts/tokens") not in sys.path:
            sys.path.insert(0, str(common.ROOT / "scripts/tokens"))
        import generate_tokens
        return generate_tokens

    def test_the_swift_tokens_are_the_generators_and_hold_androids_values(self):
        gen = self.generator()
        tokens = json.loads((common.ROOT / "design/tokens/star-tokens.json").read_text(encoding="utf-8"))
        swift = gen.render_swift(tokens)
        self.assertEqual(swift, common.read_text(common.ROOT / "iosApp/StarApp/StarTokens.swift"))
        self.assertIn("iosApp/StarApp/StarTokens.swift", palette_gate.GENERATED)
        kt, _ = gen.render(tokens)
        # Every light and dark colour, tag pair, accent, theme, space and radius Android has, with the same value.
        for name, value in tokens["color"].items():
            self.assertIn(f"Color(0xFF{value[1:].upper()})", kt)
            self.assertIn(f"        {name}: rgb(0x{value[1:].upper()})", swift)
        for name, value in tokens["darkColor"].items():
            self.assertIn(f"        {name}: rgb(0x{value[1:].upper()})", swift.split("static let darkSet")[1])
        for name, pair in tokens["tags"].items():
            self.assertIn(f"{name}Tag(isDark: Bool) -> StarTagColors {{ pair(0x{pair['text'][1:].upper()}, "
                          f"0x{pair['soft'][1:].upper()}, isDark) }}", swift)
        for name, a in tokens["accents"].items():
            self.assertIn(f"{name}Accent(isDark: Bool) -> StarAccentColors {{ pick("
                          + ", ".join(f"0x{a[k][1:].upper()}" for k in ("solid", "strong", "soft", "darkStrong", "darkSoft"))
                          + ", isDark) }", swift)
        for name, v in tokens["space"].items():
            self.assertIn(f"static let {name}: CGFloat = {v}\n", swift.split("enum StarSpace")[1].split("}")[0] + "\n")
        for name, v in tokens["radius"].items():
            self.assertIn(f"static let {name}: CGFloat = {v}\n", swift.split("enum StarRadius")[1].split("}")[0] + "\n")
        self.assertIn(f"static let minTarget: CGFloat = {tokens['touch']['minPt']}", swift)

    def test_a_stale_swift_token_file_fails_the_palette_check(self):
        gen = self.generator()
        tokens = json.loads((common.ROOT / "design/tokens/star-tokens.json").read_text(encoding="utf-8"))
        changed = json.loads(json.dumps(tokens))
        changed["darkColor"]["canvas"] = "#0B1221"
        self.assertNotEqual(gen.render_swift(tokens), gen.render_swift(changed))
        self.assertIn("canvas: rgb(0x0B1221)", gen.render_swift(changed))
        with tempfile.TemporaryDirectory() as d:
            stale = pathlib.Path(d) / "StarTokens.swift"
            stale.write_text(gen.render_swift(changed), encoding="utf-8")
            saved = gen.SWIFT, gen.ROOT
            try:
                gen.SWIFT, gen.ROOT = stale, pathlib.Path(d)
                with contextlib.redirect_stdout(io.StringIO()) as out, unittest.mock.patch("sys.argv", ["g", "--check"]):
                    self.assertEqual(1, gen.main())
                self.assertIn("Out of date", out.getvalue())
            finally:
                gen.SWIFT, gen.ROOT = saved

    def test_a_colour_literal_in_other_swift_still_fails(self):
        for line in ("let c = Color(red: 1, green: 0, blue: 0)", 'let c = "#0F172A"', "let c = Color.blue"):
            with self.subTest(line=line):
                self.assertTrue(palette_gate.literal_problems("iosApp/StarApp/ShellView.swift", ".swift", line + "\n"))

    def test_the_real_project_bundles_the_seven_shared_files(self):
        self.assertEqual([], manifest_gate.xcode_project_problems(self.PBX))
        for shared in manifest_gate.XCODE_SHARED_RESOURCES:
            self.assertIn(f"path = ../{shared}; sourceTree = SOURCE_ROOT;", self.PBX)
        self.assertEqual(8, len(set(manifest_gate.XCODE_SHARED_RESOURCES)))  # D-345: the demo dataset too

    def test_a_changed_shared_reference_fails(self):
        font = "path = ../androidApp/src/main/assets/fonts/nunito.ttf; sourceTree = SOURCE_ROOT;"
        licence = "path = ../androidApp/src/main/assets/licences/OFL-Nunito.txt; sourceTree = SOURCE_ROOT;"
        self.assertIn(font, self.PBX)
        res = "\t\t\t\t5A0000000000000000000B15 /* OFL-Nunito.txt in Resources */,\n"
        self.assertIn(res, self.PBX)
        cases = {
            "another file from the project's folder": self.PBX.replace(
                font, "path = ../androidApp/src/main/AndroidManifest.xml; sourceTree = SOURCE_ROOT;", 1),
            "another font": self.PBX.replace(font, "path = ../shared/x.ttf; sourceTree = SOURCE_ROOT;", 1),
            "the path climbed twice": self.PBX.replace(font, "path = ../../androidApp/src/main/assets/fonts/nunito.ttf; sourceTree = SOURCE_ROOT;", 1),
            "the group's tree with ..": self.PBX.replace(font, 'path = ../../androidApp/src/main/assets/fonts/nunito.ttf; sourceTree = "<group>";', 1),
            "an app file from the project's folder": self.PBX.replace(
                'path = ShellView.swift; sourceTree = "<group>";', "path = StarApp/ShellView.swift; sourceTree = SOURCE_ROOT;", 1),
            "a font typed as text": self.PBX.replace("lastKnownFileType = file; path = ../androidApp/src/main/assets/fonts/nunito.ttf",
                                                     "lastKnownFileType = text; path = ../androidApp/src/main/assets/fonts/nunito.ttf", 1),
            "a licence left out": self.PBX.replace(res, "", 1),
            "a licence twice": self.PBX.replace(res, res + res, 1),
            "a font in the sources": self.PBX.replace(
                "\t\t\t\t5A0000000000000000000B02 /* ShellView.swift in Sources */,\n",
                "\t\t\t\t5A0000000000000000000B02 /* ShellView.swift in Sources */,\n\t\t\t\t5A0000000000000000000B12 /* nunito.ttf */,\n", 1),
            "a font in the tests": self.PBX.replace(
                "\t\t\t\t5A0000000000000000000B08 /* StarDesignRenderTests.swift in Sources */,\n",
                "\t\t\t\t5A0000000000000000000B08 /* StarDesignRenderTests.swift in Sources */,\n\t\t\t\t5A0000000000000000000B12 /* nunito.ttf */,\n", 1),
        }
        why = {"another file from the project's folder": "not one of the shared fonts, licences or demo dataset",
               "another font": "not one of the shared fonts, licences or demo dataset",
               "the path climbed twice": "not one of the shared fonts, licences or demo dataset",
               "a font in the sources": "the app target's PBXSourcesBuildPhase builds androidApp/src/main/assets/fonts/nunito.ttf",
               "a font in the tests": "the tests target's PBXSourcesBuildPhase builds androidApp/src/main/assets/fonts/nunito.ttf",
               "a licence left out": "other than once each", "a licence twice": "other than once each"}
        for name, text in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual(self.PBX, text)
                found = manifest_gate.xcode_project_problems(text)
                self.assertTrue(found, name)
                if name in why:
                    self.assertIn(why[name], "\n".join(found))
        untracked = [common.rel(p) for p in common.tracked_files() if not common.rel(p).endswith("OFL-Nunito.txt")]
        self.assertTrue(any("not a tracked file" in p for p in manifest_gate.xcode_project_problems(self.PBX, untracked)))
        self.assertIn(licence, self.PBX)

    def test_the_font_file_alone_looks_up_its_three_fonts(self):
        self.assertEqual([], privacy_gate.swift_problems(privacy_gate.SWIFT_FONT_FILE, self.FONTS))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(privacy_gate.SWIFT_FONT_FILE, self.FONTS))
        view = privacy_gate.swift_app_view(privacy_gate.SWIFT_FONT_FILE, self.FONTS)
        self.assertEqual(len(self.FONTS), len(view))
        self.assertEqual(self.FONTS.count("\n"), view.count("\n"))
        self.assertNotIn("Bundle", view)
        for name in privacy_gate.SWIFT_FONT_RESOURCES:
            self.assertIn(f'Bundle.main.url(forResource: "{name}", withExtension: "ttf")', self.FONTS)
        one = 'Bundle.main.url(forResource: "nunito", withExtension: "ttf")'
        for bad, why in ((one.replace('"nunito"', '"tracker"'), "another file"),
                         (one.replace('"ttf"', '"otf"'), "another extension"),
                         (one.replace("Bundle.main.url(", "Bundle.main.path("), "another call"),
                         (one.replace('forResource: "nunito"', 'forResource: name'), "a name, not a literal"),
                         (one.replace(" withExtension", "withExtension"), "another spacing"),
                         (one + '.appendingPathComponent("x")', "more after it")):
            with self.subTest(why=why):
                text = self.FONTS.replace(one, bad, 1)
                self.assertNotEqual(self.FONTS, text)
                found = (privacy_gate.swift_problems(privacy_gate.SWIFT_FONT_FILE, text)
                         + privacy_gate.swift_allowlist_problems(privacy_gate.SWIFT_FONT_FILE, text))
                self.assertTrue(found, why)
        # Elsewhere, the same form, CoreText and its names fail as before.
        own = (frozenset(), {}, frozenset({"f", "u"}))
        for body, name in ((one, "Bundle"), (one, "forResource"), ("_ = CTFontManagerRegisterFontsForURL(u, .process, nil)",
                           "CTFontManagerRegisterFontsForURL"), ("_ = g(u, .process)", "process"), ("let u: CFURL? = nil", "CFURL")):
            with self.subTest(body=body, name=name):
                src = f"import SwiftUI\nfunc f() {{ {body} }}\n"
                found = "\n".join(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", src)
                                  + privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src, own)) + " "
                self.assertIn(f"outside the closed list: {name} ", found)
        self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", "import CoreText\n"))
        self.assertEqual([], privacy_gate.swift_problems(privacy_gate.SWIFT_FONT_FILE, "import CoreText\n"))
        # The font file may not declare a CoreText name as its own.
        self.assertTrue(privacy_gate.swift_allowlist_problems(
            privacy_gate.SWIFT_FONT_FILE, "import CoreText\nenum StarFonts { static let process = 1 }\n",
            (frozenset({"StarFonts"}), {"StarFonts": frozenset({"process"})}, frozenset())))

    def test_the_tests_alone_import_the_app_and_only_as_testable(self):
        self.assertEqual([], privacy_gate.swift_problems(self.TESTS, "import XCTest\n@testable import StarApp\n"))
        for r, src in ((self.TESTS, "import StarApp\n"), ("iosApp/StarApp/X.swift", "@testable import StarApp\n"),
                       ("iosApp/StarApp/X.swift", "import StarApp\n"), (self.TESTS, "@testable import StarAppX\n"),
                       (self.TESTS, "@testable import CoreText\n")):
            with self.subTest(r=r, src=src):
                self.assertTrue(privacy_gate.swift_problems(r, src))

    def test_a_case_patterns_type_is_no_declaration(self):
        src = ("enum StarRole { case a, b }\nfunc f(r: StarRole) -> Int {\n    switch r {\n"
               "    case StarRole.a, StarRole.b:\n        return 1\n    }\n}\n")
        names = {(n, k) for n, k, _ in privacy_gate.swift_declarations(src)}
        self.assertEqual({("StarRole", "type"), ("a", "member"), ("b", "member"), ("f", "local"), ("r", "local")}, names)
        # A plain `case` still declares, a comma list and a backticked name too.
        for src, name in (("enum StarE { case x }\n", "x"), ("enum StarE { case x, y }\n", "y"),
                          ("enum StarE { case `z` }\n", "z"), ("enum StarE { case w(Int) }\n", "w")):
            with self.subTest(src=src):
                self.assertIn(name, {n for n, _, _ in privacy_gate.swift_declarations(src)})

    def test_a_memberwise_label_is_its_types_member(self):
        head = "import SwiftUI\nstruct StarBox { let breadth: Int }\nenum StarMake {\n    static func box() -> StarBox { "
        names = (frozenset({"StarBox", "StarMake"}), {"StarBox": frozenset({"breadth"}), "StarMake": frozenset({"box"})},
                 frozenset({"x", "y"}))
        self.assertEqual([], privacy_gate.swift_allowlist_problems("iosApp/StarApp/X.swift", head + "StarBox(breadth: 1) }\n}\n", names))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/X.swift", head + "StarBox(\n            breadth: 1) }\n}\n", names))
        for body, name in (("StarBox(depth: 1)", "depth"), ("StarMake(breadth: 1)", "breadth"), ("Text(breadth: 1)", "breadth"),
                           ("x.StarBox(breadth: 1)", "breadth"), ("StarBox(breadth: x ? breadth : y)", "breadth"),
                           ("StarBox(Int(breadth: 1))", "breadth"),
                           ("f(StarBox, breadth: 1)", "breadth")):
            with self.subTest(body=body):
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/X.swift", head + body + " }\n}\n", names)
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ", found)


class D340ReviewTest(unittest.TestCase):
    """D-340, the I7a review: names one file alone may use (the colour labels and `rgb` in the token file, `custom` in
    the type scale), the dark set in declaration order, and a font file inside iosApp/ refused."""

    def test_colours_by_number_and_named_faces_stay_in_their_file(self):
        own = (frozenset({"StarColorSet"}), {"StarColorSet": frozenset({"rgb", "ink"})}, frozenset())
        for body, name in (('Text("a").foregroundColor(.red)', "red"), ('Text("a").foregroundColor(.blue)', "blue"),
                           ("let c = Color(red: 1, green: 0, blue: 0)", "green"),
                           ("let c = StarColorSet.rgb(0xFF0000)", "rgb"),
                           ('let f = Font.custom("Comic", size: 3)', "custom")):
            with self.subTest(body=body):
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift",
                                                              f"import SwiftUI\nfunc f() {{ {body} }}\n",
                                                              (own[0], own[1], frozenset({"f", "c"})))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ", found)
        tokens = common.read_text(common.ROOT / "iosApp/StarApp/StarTokens.swift")
        self.assertIn("fileprivate static func rgb(_ hex: Int) -> Color", tokens)
        self.assertEqual([], privacy_gate.swift_allowlist_problems("iosApp/StarApp/StarTokens.swift", tokens))

    def test_the_dark_set_is_written_in_declaration_order(self):
        gen = D340TokensAndFontsTest.generator()
        tokens = json.loads((common.ROOT / "design/tokens/star-tokens.json").read_text(encoding="utf-8"))
        shuffled = json.loads(json.dumps(tokens))
        shuffled["darkColor"] = dict(reversed(list(tokens["darkColor"].items())))
        self.assertEqual(gen.render_swift(tokens), gen.render_swift(shuffled))
        missing = json.loads(json.dumps(tokens))
        del missing["darkColor"]["canvas"]
        with self.assertRaises(SystemExit):
            gen.render_swift(missing)

    def test_a_font_inside_iosapp_is_refused(self):
        pbx = D340TokensAndFontsTest.PBX
        font = "path = ../androidApp/src/main/assets/fonts/nunito.ttf; sourceTree = SOURCE_ROOT;"
        text = pbx.replace(font, 'path = nunito.ttf; sourceTree = "<group>";', 1)
        paths = [common.rel(p) for p in common.tracked_files()] + ["iosApp/StarApp/nunito.ttf"]
        self.assertTrue(manifest_gate.xcode_project_problems(text, paths))
        self.assertTrue(manifest_gate.ios_file_problems(["iosApp/StarApp/nunito.ttf"]))


class D340R2Test(unittest.TestCase):
    """D-340, R2's review of #260: the type scale is StarTheme.kt's, read from both files (M3); a memberwise label only
    in its type's own file (M1); a colour, a font, a text style or a weight made in its own file only (L1); the shared
    font in the tests' resources, and the font file's text at another path, fail (L2); the tests may import CoreText."""

    KT_WEIGHT = {"Normal": "regular", "Medium": "medium", "SemiBold": "semibold", "Bold": "bold", "ExtraBold": "heavy"}

    @staticmethod
    def kotlin_scale() -> dict:
        kt = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/theme/StarTheme.kt")
        body = kt[kt.index("return Typography("):]
        body = body[:body.index("\n    )\n")]
        call = r"style\((heading|body), (\d+), (\d+), FontWeight\.(\w+)(?:, (-?[\d.]+))?\)"
        out = {}
        for m in re.finditer(r"(\w+) = (?:pick\(" + call + ", " + call + r"\)|" + call + ")", body):
            g = m.groups()
            def one(face, size, line, weight, track):
                return ("heading" if face == "heading" else "reading", int(size), int(line),
                        D340R2Test.KT_WEIGHT[weight], float(track or 0))
            out[g[0]] = (one(*g[1:6]), one(*g[6:11])) if g[1] else (one(*g[11:16]),)
        return out

    @staticmethod
    def swift_scale() -> dict:
        sw = common.read_text(common.ROOT / "iosApp/StarApp/StarType.swift")
        make = r"make\((heading|reading), (\d+), (\d+), \.(\w+), (-?[\d.]+), \.\w+\)"
        out = {}
        for m in re.finditer(r"case StarTextRole\.(\w+):\s*return (?:friendly \? " + make + " : " + make + "|" + make + ")", sw):
            g = m.groups()
            def one(face, size, line, weight, track):
                return (face, int(size), int(line), weight, float(track))
            out[g[0]] = (one(*g[1:6]), one(*g[6:11])) if g[1] else (one(*g[11:16]),)
        return out

    def test_the_type_scale_is_star_themes(self):
        kotlin, swift = self.kotlin_scale(), self.swift_scale()
        self.assertEqual(11, len(kotlin))
        self.assertEqual(19, sum(len(v) for v in kotlin.values()))
        self.assertEqual(kotlin, swift)
        # The comparison itself fails on a drift, either side.
        sw = common.read_text(common.ROOT / "iosApp/StarApp/StarType.swift")
        self.assertIn("make(reading, 15, 22, .regular, 0, .callout)", sw)

    def test_a_memberwise_label_only_in_the_types_own_file(self):
        names = (frozenset({"ShellView", "StarTextStyle"}),
                 {"ShellView": frozenset({"body"}), "StarTextStyle": frozenset({"fontName", "pointSize"})},
                 frozenset({"amount", "sample"}))
        for value in ('"Papyrus"', "sample"):
            with self.subTest(value=value):
                src = (f"import SwiftUI\nstruct ShellView {{\n    var body: Int {{\n        let amount: StarTextStyle = "
                       f"StarTextStyle(fontName: {value}, pointSize: 40)\n        return 1\n    }}\n}}\n")
                found = "\n".join(privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", src, names)) + " "
                self.assertIn("outside the closed list: fontName ", found)
        own = ("import SwiftUI\nstruct StarTextStyle {\n    let fontName: String\n    let pointSize: Int\n    static let a = "
               "StarTextStyle(fontName: \"x\", pointSize: 1)\n}\n")
        own_names = (frozenset({"StarTextStyle"}), {"StarTextStyle": frozenset({"fontName", "pointSize", "a"})}, frozenset())
        self.assertEqual([], privacy_gate.swift_allowlist_problems("iosApp/StarApp/StarType.swift", own, own_names))

    def test_colours_fonts_styles_and_weights_stay_in_their_files(self):
        names = (frozenset(), {}, frozenset({"f", "c"}))
        for body, name in (('let c = Color("Brand")', "Color"), ("let c = Color.init(white: 1)", "Color"),
                           ('let c = `Color`("Brand")', "Color"), ('let c = `Color`.init("Brand")', "Color"),
                           ('let c = (Color)("Brand")', "Color"), ('let c = ((Color))("Brand")', "Color"),
                           ('let c = ( ( Color ) ).init("Brand")', "Color"),
                           ('Text("a").font(.headline)', "headline"), ('Text("a").font(.caption.bold())', "caption"),
                           ('Text("a").font(.caption.bold())', "bold"), ('Text("a").font(.headline.weight(.heavy))', "heavy"),
                           ("let c: Font = f", "Font")):
            with self.subTest(body=body, name=name):
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellScreen.swift",
                                                              f"import SwiftUI\nfunc f() {{ {body} }}\n", names)
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ", found)
        # R2 L5: a value made from a string literal by `.init(`, whatever its type, outside the token file
        for body in ('Text("a").foregroundColor(.init("Brand"))', 'let c = f(.init(#"Brand"#))', 'Text("a").foregroundColor(. init ( "B"))',
                     # R2 N1: a value made at run time or a nested literal, by any implicit initialiser
                     'Text("a").foregroundColor(.init(c))', 'Text("a").foregroundColor(.init(("Brand")))'):
            with self.subTest(body=body):
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellScreen.swift",
                                                              f"import SwiftUI\nfunc f() {{ {body} }}\n", names)
                self.assertIn("an implicit initialiser", "\n".join(found))
        self.assertFalse([p for p in privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/StarTokens.swift", 'import SwiftUI\nfunc f() { let c = f(.init("x")) }\n', names)
            if "implicit initialiser" in p])
        # An initialiser with its type written (`StarLook.init(`) is no implicit one.
        self.assertFalse([p for p in privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/ShellScreen.swift", 'import SwiftUI\nfunc f() { let c = ShellView.init() }\n', names)
            if "implicit initialiser" in p])
        # D-321's pinned cover keeps the system's large bold title in ShellView.swift, and nothing else there.
        cover = 'import SwiftUI\nstruct ShellCover {\n    func f() { Text("a").font(.largeTitle.bold()) }\n}\n'
        cover_names = (frozenset({"ShellCover"}), {"ShellCover": frozenset({"f"})}, frozenset())
        self.assertEqual([], privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", cover, cover_names))
        # R2 N2: only inside the cover's body; elsewhere in ShellView.swift the two names fail as anywhere else
        outside = cover + 'struct ShellView {\n    func g() { Text("a").font(.largeTitle.bold()) }\n}\n'
        found = "\n".join(privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/ShellView.swift", outside, (frozenset({"ShellCover", "ShellView"}),
                                                        {"ShellCover": frozenset({"f"}), "ShellView": frozenset({"g"})}, frozenset())))
        self.assertIn(":6: a Swift name outside the closed list: largeTitle ", found + " ")
        self.assertNotIn(":3: a Swift name outside the closed list: largeTitle ", found + " ")
        self.assertTrue(privacy_gate.swift_allowlist_problems("iosApp/StarApp/StarKit.swift", cover, names))
        self.assertTrue(privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/ShellView.swift", 'import SwiftUI\nfunc f() { Text("a").font(.headline) }\n', names))
        # Colour as a type stays allowed everywhere.
        self.assertEqual([], [p for p in privacy_gate.swift_allowlist_problems(
            "iosApp/StarApp/ShellView.swift", "import SwiftUI\nfunc f(c: Color) { }\n", (frozenset(), {}, frozenset({"f", "c"})))
            if "Color" in p])

    def test_the_tests_may_import_coretext_the_app_may_not(self):
        self.assertEqual([], privacy_gate.swift_problems("iosApp/StarAppTests/X.swift", "import CoreText\n"))
        self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", "import CoreText\n"))

    def test_r2_l2_planted(self):
        pbx = D340TokensAndFontsTest.PBX
        # nunito.ttf moved from the app's Resources to the tests' Resources phase
        build = "\t\t\t\t5A0000000000000000000B12 /* nunito.ttf in Resources */,\n"
        self.assertIn(build, pbx)
        tests_res = "\t\t5A0000000000000000000402 /* Resources */ = {\n\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n"
        self.assertIn(tests_res, pbx)
        moved = pbx.replace(build, "", 1).replace(tests_res, tests_res + build, 1)
        found = "\n".join(manifest_gate.xcode_project_problems(moved))
        self.assertIn("the tests target's PBXResourcesBuildPhase builds androidApp/src/main/assets/fonts/nunito.ttf", found)
        # the font file's text at another path is read as written: its look-ups fail there
        fonts = common.read_text(common.ROOT / privacy_gate.SWIFT_FONT_FILE)
        for r in ("iosApp/StarApp/Other/StarFonts.swift", "iosApp/StarApp/XStarFonts.swift"):
            with self.subTest(r=r):
                found = "\n".join(privacy_gate.swift_problems(r, fonts) + privacy_gate.swift_allowlist_problems(r, fonts))
                self.assertIn("forResource", found)
class D341ComponentsTest(unittest.TestCase):
    """D-341 (I7b): the components; one primary action per screen file; layout by leading and trailing only."""

    @staticmethod
    def screen(inside: str, after: str = "") -> str:
        """A screen file: one top-level View whose body holds [inside]; [after] follows the struct."""
        return ("import SwiftUI\nstruct ShellSignIn: View {\n    var body: some View {\n        VStack {\n"
                + "".join("            " + line + "\n" for line in inside.splitlines()) + "        }\n    }\n}\n" + after)

    def test_a_screen_file_has_one_primary_action(self):
        r = "iosApp/StarApp/ShellSignIn.swift"
        one = 'StarPrimaryButton(words: w) { go() }'
        self.assertEqual([], palette_gate.primary_action_problems(r, self.screen(one)))
        # Through the body's view-builder braces: a button's label, an if, a modifier's content, one case of a switch
        # (R2 N5; a ternary's second branch reads as a binding and fails, closed: an if says the same).
        for kept in ("HStack(spacing: 4) {\n" + one + "\n}", "if a {\n" + one + "\n}", "Group {\n" + one + "\n}\n.padding()",
                     "switch step {\ncase .a:\n" + one + "\ndefault:\nText(\"b\")\n}"):
            with self.subTest(kept=kept):
                self.assertEqual([], palette_gate.primary_action_problems(r, self.screen(kept)))
        # The I7b review (M2): bound to a name, it could show twice from one call; any other mention fails too.
        for bound in ('let row = StarPrimaryButton(words: w) { }\nrow\nrow', 'let row: StarPrimaryButton = .init(words: w) { }',
                      "typealias ShellGo = StarPrimaryButton", 'var go: StarPrimaryButton', 'let b = [StarPrimaryButton]()'):
            with self.subTest(bound=bound):
                self.assertTrue(palette_gate.primary_action_problems(r, self.screen(bound)), bound)
        for two in (one + "\n" + one, one + "\nStarPrimaryButton.init(words: w, onTap: go)",
                    "if a {\n" + one + "\n} else {\n" + one + "\n}", one + "\n`StarPrimaryButton`(words: w) { }"):
            with self.subTest(two=two):
                self.assertTrue(palette_gate.primary_action_problems(r, self.screen(two)))
        # R2 on #262 (M1): a helper func, a computed var, a wrapper View, a closure, a ForEach, outside the body, or
        # a file with two Views: each could show it more than once.
        for bad in (
                self.screen("go()\ngo()").replace("    var body", "    func go() -> some View {\n        " + one + "\n    }\n    var body"),
                self.screen("go\ngo").replace("    var body", "    var go: some View {\n        " + one + "\n    }\n    var body"),
                self.screen("ShellGo()\nShellGo()", "struct ShellGo: View {\n    var body: some View {\n        " + one + "\n    }\n}\n"),
                self.screen("let make = {\n" + one + "\n}\nmake()\nmake()"),
                self.screen("a ? Text(\"b\") : " + one),  # R2 N5: a ternary's branch fails, closed (write an if)
                self.screen("ForEach(xs, id: \\.self) { x in\n" + one + "\n}"),
                self.screen("ForEach(xs) {\n" + one + "\n}"),
                self.screen("Rows { x in\n" + one + "\n}"),
                self.screen("") + "struct ShellOther: View {\n    var body: some View {\n        " + one + "\n    }\n}\n",
                self.screen(one) + "struct ShellOther: View {\n    var body: some View {\n        Text(\"a\")\n    }\n}\n",
                "import SwiftUI\nlet top = " + one + "\n"):
            with self.subTest(bad=bad):
                self.assertTrue(palette_gate.primary_action_problems(r, bad), bad)
        # Strings, comments, another name and the kit itself are no call; the tests are not screens.
        for kept in (one + '\n// StarPrimaryButton(words: w)\nlet s = "StarPrimaryButton(x)"', one + "\nStarPrimaryButtonStyle()"):
            with self.subTest(kept=kept):
                self.assertEqual([], palette_gate.primary_action_problems(r, self.screen(kept)))
        self.assertEqual([], palette_gate.primary_action_problems(palette_gate.SWIFT_KIT, one + one))
        self.assertEqual([], palette_gate.primary_action_problems("iosApp/StarAppTests/T.swift", one + one))
        code, out = run_main(palette_gate, {r: self.screen(one + "\n" + one), "design/tokens/star-tokens.json": "{}"})
        self.assertIn("2 primary actions", out)
        real = [(common.rel(p), common.read_text(p)) for p in common.tracked_files() if common.rel(p).startswith("iosApp/StarApp/")
                and p.suffix == ".swift"]
        self.assertEqual([], [x for r_, t in real for x in palette_gate.primary_action_problems(r_, t)])

    def test_an_image_comes_only_from_the_system_symbols(self):
        # R2 on #262 (L1): `Image(systemName:)` alone, so no image is looked up by name in the bundle
        names = (frozenset(), {}, frozenset({"f", "sample"}))
        for body in ('Image("Brand")', "Image(sample)", 'Image("chevron")', "Image.init(sample)", '`Image`("x")',
                     "(Image)(sample)", 'Image(uiImage: sample)', 'Image(decorative: "x")'):
            with self.subTest(body=body):
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellScreen.swift",
                                                              f"import SwiftUI\nfunc f() {{ let v = {body} }}\n", names)
                self.assertIn("outside the closed list: Image ", "\n".join(found) + " ", found)
        kept = 'import SwiftUI\nfunc f() { let v = Image(systemName: "chevron.forward") }\n'
        self.assertFalse([p for p in privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellScreen.swift", kept, names)
                          if ": Image " in p + " "])

    def test_the_private_fields_menu_form_alone_names_a_selector(self):
        # R2 on #262 (N1): the exact override, in StarKit.swift, once; every other form or place still fails.
        kit = common.read_text(common.ROOT / privacy_gate.SWIFT_PRIVATE_MENU_FILE)
        self.assertEqual(1, kit.count(privacy_gate.SWIFT_PRIVATE_MENU))
        self.assertEqual([], privacy_gate.swift_problems(privacy_gate.SWIFT_PRIVATE_MENU_FILE, kit))
        form = privacy_gate.SWIFT_PRIVATE_MENU
        head = "import UIKit\nfinal class StarPrivateField: UITextField {\n"
        for r, body in (("iosApp/StarApp/ShellView.swift", form),
                        (privacy_gate.SWIFT_PRIVATE_MENU_FILE, form.replace("selectAll(_:)", "copy(_:)")),
                        (privacy_gate.SWIFT_PRIVATE_MENU_FILE, form.replace("paste(_:)) ||", "paste(_:)) || true ||")),
                        (privacy_gate.SWIFT_PRIVATE_MENU_FILE, form + form)):
            with self.subTest(r=r, body=body[-60:]):
                found = "\n".join(privacy_gate.swift_problems(r, head + body + "}\n"))
                self.assertIn("Selector", found)
        self.assertEqual([], [p for p in privacy_gate.swift_problems(privacy_gate.SWIFT_PRIVATE_MENU_FILE, head + form + "}\n")
                              if "Selector" in p or "selector" in p])

    def test_the_private_field_has_no_drag_or_writing_tools(self):
        # R2 P1: the field shuts an iPad's text drag and iOS 18's Writing Tools, and is the private subclass (P4)
        kit = common.read_text(common.ROOT / palette_gate.SWIFT_KIT)
        make = kit[kit.index("    func makeUIView(context: Context) -> UITextField {"):kit.index("    func updateUIView(")]
        self.assertIn("let field = StarPrivateField()", make)
        self.assertIn("field.textDragInteraction?.isEnabled = false", make)
        self.assertIn("if #available(iOS 18, *) {\n            field.writingToolsBehavior = .none\n        }", make)
        # R2's Q2: the restore leaves no undo step that holds the password
        begin = kit[kit.index("    func textFieldDidBeginEditing("):kit.index("    func textFieldDidChangeSelection(")]
        self.assertIn("field.insertText(kept)\n            field.undoManager?.removeAllActions()", begin)
        for name in ("textDragInteraction", "writingToolsBehavior", "undoManager", "removeAllActions"):
            self.assertIn(name, privacy_gate.SWIFT_ALLOWED_API)

    def test_layout_is_by_leading_and_trailing_only(self):
        sides = ("left", "right", "topLeft", "topRight", "bottomLeft", "bottomRight", "leftAnchor", "rightAnchor")
        for name in sides:
            with self.subTest(name=name):
                self.assertNotIn(name, privacy_gate.SWIFT_ALLOWED_API)
                found = privacy_gate.swift_allowlist_problems(
                    "iosApp/StarApp/X.swift", f"import SwiftUI\nlet v = Text(\"a\").frame(alignment: .{name})\n",
                    (frozenset(), {}, frozenset({"v"})))
                self.assertIn(f"outside the closed list: {name} ", "\n".join(found) + " ")
        self.assertIn("leading", privacy_gate.SWIFT_ALLOWED_API)

    def test_the_kit_reaches_no_store_link_or_network(self):
        kit = common.read_text(common.ROOT / palette_gate.SWIFT_KIT)
        self.assertEqual([], privacy_gate.swift_problems(palette_gate.SWIFT_KIT, kit))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(palette_gate.SWIFT_KIT, kit))
        for name in ("UIPasteboard", "openURL", "Link", "UserDefaults", "URLSession"):
            self.assertNotIn(name, privacy_gate.SWIFT_ALLOWED_API)


class D342WordingCatalogueTest(unittest.TestCase):
    """D-342 (I7c): the iOS wording catalogue is generated from the Android XML, every key, all six Arabic plural forms
    and the format arguments mapped in place; a disagreement fails; the catalogue carries no link and ships in the app."""

    CATALOGUE = "iosApp/StarApp/Localizable.xcstrings"

    @staticmethod
    def generator():
        if str(common.ROOT / "scripts/strings") not in sys.path:
            sys.path.insert(0, str(common.ROOT / "scripts/strings"))
        import generate_ios_strings
        return generate_ios_strings

    def catalogue(self) -> dict:
        return json.loads(common.read_text(common.ROOT / self.CATALOGUE))["strings"]

    def test_the_catalogue_is_the_generators_output(self):
        gen = self.generator()
        self.assertEqual(gen.render(), common.read_text(common.ROOT / self.CATALOGUE))
        self.assertEqual([], strings_gate.ios_catalogue_problems())

    def test_every_android_entry_is_there_in_every_language(self):
        gen, cat = self.generator(), self.catalogue()
        res = common.ROOT / "androidApp/src/main/res"
        seen = set()
        langs = {"en": "values", "ar": "values-ar", "fr": "values-fr", "de": "values-de"}  # the I7c review's M2
        self.assertEqual(set(langs), set(gen.SOURCES))
        for lang, folder in langs.items():
            path = res / folder / "strings.xml"
            gate = strings_gate.catalogue(path)  # the strings gate's own reader: which entries there are
            for el in ET.fromstring(path.read_bytes()):
                name, keep = el.get("name"), el.get("translatable") != "false"
                if keep:
                    self.assertIn(f"{el.tag}:{name}", gate)
                with self.subTest(lang=lang, name=name):
                    if el.tag == "string":
                        seen.add(name)
                        self.assertEqual(gen.ios_format(gen.aapt_text(el)), cat[name]["localizations"][lang]["stringUnit"]["value"])
                    elif el.tag == "plurals":
                        seen.add(name)
                        forms = cat[name]["localizations"][lang]["variations"]["plural"]
                        self.assertEqual({i.get("quantity") for i in el}, set(forms))
                        if lang == "ar":
                            self.assertEqual({"zero", "one", "two", "few", "many", "other"}, set(forms))
                        for i in el:
                            self.assertEqual(gen.ios_format(gen.aapt_text(i)), forms[i.get("quantity")]["stringUnit"]["value"])
                    else:
                        for n, item in enumerate(el):
                            seen.add(f"{name}.{n}")
                            self.assertEqual(gen.ios_format(gen.aapt_text(item)), cat[f"{name}.{n}"]["localizations"][lang]["stringUnit"]["value"])
        self.assertEqual(set(cat), seen)
        # The I7c review's M3: an entry not to translate holds English's value in every language, so none shows a key.
        untranslated = {k for k, v in cat.items() if v.get("shouldTranslate") is False}
        self.assertIn("two_parts", untranslated)
        for key in untranslated:
            self.assertEqual(set(langs), set(cat[key]["localizations"]))
            self.assertEqual({cat[key]["localizations"]["en"]["stringUnit"]["value"]},
                             {v["stringUnit"]["value"] for v in cat[key]["localizations"].values()})
        self.assertEqual(11, sum(1 for v in cat.values() if "variations" in v["localizations"]["en"]))

    def test_entries_read_as_aapt2_reads_them(self):
        # The I7c review's H1: an unescaped quote opens a span and goes; outside quotes white space is one space and
        # the ends are trimmed; escapes and quoted text are kept as they are.
        gen = self.generator()
        for xml, shown in (('", "', ", "), ('a  b\n   c', "a b c"), ("  edge  ", "edge"), ('"  kept  "', "  kept  "),
                           ("it\\'s", "it's"), ('say \\"hi\\"', 'say "hi"'), ("line\\nnext", "line\nnext"),
                           ("\\u0041", "A"), ("a <b>bold</b> word", "a bold word"), ("\\@home", "@home"),
                           ('"a"b"c"', "abc"), ("tab\\tthen", "tab\tthen")):
            with self.subTest(xml=xml):
                el = ET.fromstring(f"<string name='x'>{xml}</string>")
                self.assertEqual(shown, gen.aapt_text(el))
        cat = self.catalogue()
        self.assertEqual(", ", cat["family_list_separator"]["localizations"]["en"]["stringUnit"]["value"])
        self.assertEqual("، ", cat["family_list_separator"]["localizations"]["ar"]["stringUnit"]["value"])

    def test_the_check_reads_what_the_index_holds(self):
        # The I7c review's M1: a catalogue staged out of step with the XML fails, whatever the working tree holds.
        gen = self.generator()
        real = common.read_bytes
        stale = common.read_text(common.ROOT / self.CATALOGUE).replace("تسجيل الدخول", "دخول", 1).encode("utf-8")
        def held(path):
            return stale if pathlib.Path(path).name == "Localizable.xcstrings" else real(path)
        with unittest.mock.patch.object(gen, "read_bytes", held), unittest.mock.patch("sys.argv", ["g", "--check"]):
            with contextlib.redirect_stdout(io.StringIO()) as out:
                self.assertEqual(1, gen.main())
        self.assertIn("Out of date", out.getvalue())
        # The XML too: an Arabic file staged with a change the catalogue lacks fails, though the disk's copy matches it.
        ar_changed = real(gen.SOURCES["ar"]).replace("تسجيل الدخول".encode("utf-8"), "دخول".encode("utf-8"), 1)
        def held_xml(path):
            return ar_changed if pathlib.Path(path) == gen.SOURCES["ar"] else real(path)
        with unittest.mock.patch.object(gen, "read_bytes", held_xml), unittest.mock.patch("sys.argv", ["g", "--check"]):
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(1, gen.main())
        with unittest.mock.patch("sys.argv", ["g", "--check"]):
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(0, gen.main())

    def test_format_arguments_keep_their_place(self):
        gen = self.generator()
        for android, ios in (("%s", "%@"), ("%1$s", "%1$@"), ("%d", "%lld"), ("%2$d", "%2$lld"), ("%3$s and %1$d", "%3$@ and %1$lld"),
                             ("%%", "%%"), ("%1$d%%", "%1$lld%%"), ("{d} {m} {y}", "{d} {m} {y}"), ("%f", "%f"), ("%%s", "%%s")):
            with self.subTest(android=android):
                self.assertEqual(ios, gen.ios_format(android))
        for bad in ("100%", "50% off", "%x", "%1$x"):
            with self.subTest(bad=bad):
                with self.assertRaises(ValueError):
                    gen.ios_format(bad)

    def test_a_disagreement_fails(self):
        gen = self.generator()
        res = common.ROOT / "androidApp/src/main/res"
        sources = {lang: gen.entries(path) for lang, path in gen.SOURCES.items()}
        good = gen.render(sources)
        changed = json.loads(json.dumps(sources))
        changed = {lang: {k: tuple(v) for k, v in found.items()} for lang, found in changed.items()}
        changed["ar"]["sign_in_button"] = ("string", "دخول", True)
        self.assertNotEqual(good, gen.render(changed))
        for why, edit in (
                ("an Arabic plural with five forms", lambda c: c["ar"].__setitem__("two_step_wrong", (
                    "plural", {q: t for q, t in c["ar"]["two_step_wrong"][1].items() if q != "many"}, True))),
                ("a key in English only", lambda c: c["ar"].pop("sign_in_button")),
                ("a key in Arabic only", lambda c: c["ar"].__setitem__("only_here", ("string", "x", True))),
                ("a kind that differs", lambda c: c["ar"].__setitem__("sign_in_button", ("array", ["x"], True))),
                ("a stray %", lambda c: c["en"].__setitem__("sign_in_button", ("string", "100% in", True))),
                ("an array item and a string on one key", lambda c: (c["en"].__setitem__("months_short.0", ("string", "x", True)),
                                                                      c["ar"].__setitem__("months_short.0", ("string", "س", True))))):
            with self.subTest(why=why):
                planted = {lang: dict(found) for lang, found in changed.items()}
                edit(planted)
                with self.assertRaises(ValueError):
                    gen.render(planted)


    def test_the_strings_gate_runs_the_catalogue_check(self):
        with unittest.mock.patch.object(strings_gate, "ios_catalogue_problems", lambda: ["iOS wording catalogue: stale (D-342)"]):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                try:
                    strings_gate.main()
                except SystemExit:
                    pass
        self.assertIn("iOS wording catalogue: stale", out.getvalue())

    def test_the_catalogue_carries_no_link(self):
        r = self.CATALOGUE
        self.assertEqual([], privacy_gate.xcstrings_link_problems(r, common.read_text(common.ROOT / r)))
        def one(value):
            return json.dumps({"sourceLanguage": "en", "strings": {"k": {"localizations": {"en": {"stringUnit": {
                "state": "translated", "value": value}}}}}, "version": "1.0"})
        for value in ("[here](https://x.example)", "see <https:x>", "[a]\u0028b)"):
            with self.subTest(value=value):
                self.assertTrue(privacy_gate.xcstrings_link_problems(r, one(value)))
        self.assertTrue(privacy_gate.xcstrings_link_problems(r, one("a").replace('"x"', '"x"') + "}"))
        self.assertTrue(privacy_gate.xcstrings_link_problems(r, '{"strings": {"k": 1, "k": 2}}'))
        self.assertEqual([], privacy_gate.xcstrings_link_problems(r, one("Attendance %1$@%%")))
        self.assertTrue(privacy_gate.xcstrings_link_problems(r, json.dumps({"strings": {"k": [{"value": "[a](b)"}]}})))
        # The I7c review's L1: a key, which shows as itself when it has no value, and a comment are read too.
        self.assertTrue(privacy_gate.xcstrings_link_problems(r, json.dumps({"strings": {"[a](https://x)": {}}})))
        self.assertTrue(privacy_gate.xcstrings_link_problems(r, json.dumps({"strings": {"k": {"comment": "<https:x>"}}})))
        code, out = run_main(privacy_gate, {r: one("[a](b)")})
        self.assertIn("a link in the wording catalogue", out)

    def test_the_catalogue_ships_in_the_app_only(self):
        pbx = D340TokensAndFontsTest.PBX
        self.assertEqual([], manifest_gate.xcode_project_problems(pbx))
        build = "\t\t\t\t5A0000000000000000000B0B /* Localizable.xcstrings in Resources */,\n"
        tests_res = ("\t\t5A0000000000000000000402 /* Resources */ = {\n\t\t\tisa = PBXResourcesBuildPhase;\n"
                     "\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n")
        self.assertIn(build, pbx)
        moved = pbx.replace(build, "", 1).replace(tests_res, tests_res + build, 1)
        self.assertIn("the tests target's PBXResourcesBuildPhase builds iosApp/StarApp/Localizable.xcstrings",
                      "\n".join(manifest_gate.xcode_project_problems(moved)))
        typed = pbx.replace("lastKnownFileType = text.json.xcstrings;", "lastKnownFileType = text;", 1)
        self.assertTrue(manifest_gate.xcode_project_problems(typed))
        for path in ("iosApp/StarApp/Other.xcstrings", "iosApp/StarAppTests/Localizable.xcstrings", "docs/Localizable.xcstrings"):
            with self.subTest(path=path):
                self.assertTrue(manifest_gate.ios_file_problems([path]))
        self.assertEqual([], manifest_gate.ios_file_problems([self.CATALOGUE]))


class D343ShellFirstPartTest(unittest.TestCase):
    """D-343 (I9a): every tracked Swift file is built by its own target, and the empty state's picture keeps Android's
    drawing's numbers (#262 review L5)."""

    PBX = common.read_text(common.ROOT / "iosApp/StarApp.xcodeproj/project.pbxproj")
    KOTLIN = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/components/Illustrations.kt")
    SWIFT = common.read_text(common.ROOT / "iosApp/StarApp/StarPictures.swift")

    def test_a_tracked_swift_file_no_target_builds_fails(self):
        paths = [common.rel(p) for p in common.tracked_files()]
        self.assertEqual([], manifest_gate.xcode_project_problems(self.PBX, paths))
        for extra in ("iosApp/StarApp/ShellLeftOut.swift", "iosApp/StarApp/Parts/StarLeftOut.swift",
                      "iosApp/StarAppTests/StarLeftOutTests.swift"):
            with self.subTest(extra=extra):
                found = "\n".join(manifest_gate.xcode_project_problems(self.PBX, paths + [extra]))
                self.assertIn(f"{extra} is tracked but the", found)
        # The picture's own line out of the app's Sources phase: the file is still tracked, so it fails.
        line = "\t\t\t\t5A0000000000000000000B0D /* StarPictures.swift in Sources */,\n"
        self.assertIn(line, self.PBX)
        found = "\n".join(manifest_gate.xcode_project_problems(self.PBX.replace(line, "", 1), paths))
        self.assertIn("iosApp/StarApp/StarPictures.swift is tracked but the app target's Sources phase", found)
        # Copied as a resource instead of compiled: the file is in no Sources phase, so it fails as not built too.
        app_res = ("\t\t5A0000000000000000000401 /* Resources */ = {\n\t\t\tisa = PBXResourcesBuildPhase;\n"
                   "\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = (\n")
        self.assertIn(app_res, self.PBX)
        copied = self.PBX.replace(line, "", 1).replace(app_res, app_res + line.replace("in Sources", "in Resources"), 1)
        found = "\n".join(manifest_gate.xcode_project_problems(copied, paths))
        self.assertIn("iosApp/StarApp/StarPictures.swift is tracked but the app target's Sources phase", found)
        # A test file built by the app instead of the tests fails both ways.
        tests_line = "\t\t\t\t5A0000000000000000000B0C /* StarWordingTests.swift in Sources */,\n"
        self.assertIn(tests_line, self.PBX)
        moved = self.PBX.replace(tests_line, "", 1).replace(line, line + tests_line, 1)
        found = "\n".join(manifest_gate.xcode_project_problems(moved, paths))
        self.assertIn("iosApp/StarAppTests/StarWordingTests.swift is tracked but the tests target's", found)

    @staticmethod
    def _numbers(text: str) -> list:
        return [float(n) for n in re.findall(r"(?<![\w.])(\d+(?:\.\d+)?)f?(?![\w.])", text)]

    def _kotlin_body(self) -> str:
        start = self.KOTLIN.index("fun NothingWaitingPicture(")
        return self.KOTLIN[self.KOTLIN.index("{", self.KOTLIN.index("Canvas(", start)):self.KOTLIN.index("\n}\n", start)]

    def _swift_body(self) -> str:
        start = self.SWIFT.index("static func nothingWaiting(")
        return self.SWIFT[start:self.SWIFT.index("\n    }\n", start)]

    def _figures(self, kotlin: str, swift: str):
        """Each figure's numbers, in drawing order, from both: rounds as (cx, cy, r), sparkles as (cx, cy, r), the two
        paths' corners, and the two stroke widths."""
        k_rounds = [(float(cx), float(cy), float(r)) for r, cx, cy in
                    re.findall(r"drawCircle\([^,]+, u\(([\d.]+)f\), p\(([\d.]+)f, ([\d.]+)f\)\)", kotlin)]
        s_rounds = [tuple(float(v) for v in m) for m in re.findall(r"disc\(([\d.]+), ([\d.]+), ([\d.]+), unit\)", swift)]
        k_sparks = [tuple(float(v) for v in m) for m in re.findall(r"sparkle\(([\d.]+)f, ([\d.]+)f, ([\d.]+)f,", kotlin)]
        s_sparks = [tuple(float(v) for v in m) for m in re.findall(r"sparkle\(([\d.]+), ([\d.]+), ([\d.]+), unit\)", swift)]
        k_paths = [[(float(x), float(y)) for x, y in re.findall(r"(?:moveTo|lineTo)\(u\(([\d.]+)f\), u\(([\d.]+)f\)\)", p)]
                   for p in re.findall(r"Path\(\)\.apply \{(.*?)\n?\s*\}", kotlin, re.S)]
        s_paths = [[(float(x), float(y)) for x, y in re.findall(r"\(([\d.]+), ([\d.]+)\)", p)]
                   for p in re.findall(r"outline\(\[(.*?)\]", swift, re.S)]
        k_widths = [float(w) for w in re.findall(r"Stroke\(u\(([\d.]+)f\)", kotlin)]
        s_widths = [float(w) for w in re.findall(r"lineWidth: ([\d.]+) \* unit", swift)]
        return (k_rounds, k_sparks, k_paths, k_widths), (s_rounds, s_sparks, s_paths, s_widths)

    def test_the_picture_keeps_androids_numbers(self):
        kotlin, swift = self._figures(self._kotlin_body(), self._swift_body())
        self.assertEqual(2, len(kotlin[0]))
        self.assertEqual(2, len(kotlin[1]))
        self.assertEqual([8, 3], [len(p) for p in kotlin[2]])
        self.assertEqual(2, len(kotlin[3]))
        self.assertEqual(kotlin, swift)
        # The same numbers in all, so a figure moved or a number changed on either side fails.
        self.assertEqual(sorted(self._numbers(self._kotlin_body().replace("100f", ""))),
                         sorted(n for n in self._numbers(self._swift_body()) if n not in (0,)))
        for old, new in (("disc(50, 52, 44, unit)", "disc(50, 52, 40, unit)"), ("(74, 80)", "(74, 81)"),
                         ("2.6 * unit", "3 * unit"), ("sparkle(80, 30, 3.5, unit)", "sparkle(80, 30, 4, unit)")):
            with self.subTest(old=old):
                self.assertIn(old, self.SWIFT)
                _, moved = self._figures(self._kotlin_body(), self._swift_body().replace(old, new, 1))
                self.assertNotEqual(kotlin, moved)

    def test_each_figure_keeps_androids_colour_and_the_tick_its_round_cap(self):
        # The review's L2: the colours in drawing order, read through one fixed map from Android's names to the Swift.
        tags = {"emerald": "mint", "violet": "lilac", "blue": "sky"}
        paper = {"surface": "paper.surface", "emerald": "paper.emerald"}

        def kotlin_colours(body):
            out = []
            for tag, part, plain in re.findall(r"LightTag\.(\w+)\.(text|soft)|\bL\.(\w+)", body):
                out.append(f"{tags[tag]}.{'ink' if part == 'text' else 'soft'}" if tag else paper[plain])
            return out

        def swift_colours(body):
            return re.findall(r"\.color\((\w+\.\w+)\)", body)

        kotlin, swift = kotlin_colours(self._kotlin_body()), swift_colours(self._swift_body())
        self.assertEqual(7, len(kotlin))
        self.assertEqual(kotlin, swift)
        for old, new in (("mint.soft", "mint.ink"), ("lilac.ink))", "sky.ink))"), ("with: .color(paper.surface))\n",
                                                                                  "with: .color(paper.emerald))\n")):
            with self.subTest(old=old):
                self.assertIn(old, self._swift_body())
                self.assertNotEqual(kotlin, swift_colours(self._swift_body().replace(old, new, 1)))
        # Each local is the tag Android names, at the light pair.
        for tag, local in tags.items():
            self.assertIn(f"let {local}: StarTagColors = StarTags.{tag}Tag(isDark: false)", self._swift_body())
        self.assertEqual(self._kotlin_body().count("StrokeCap.Round"), self._swift_body().count("lineCap: .round"))
        self.assertEqual(1, self._swift_body().count("lineCap: .round"))

    def test_the_picture_draws_light_colours_and_is_hidden_from_voiceover(self):
        body = self._swift_body()
        self.assertIn("StarColorSet.lightSet", body)
        self.assertEqual(3, body.count("(isDark: false)"))
        self.assertNotIn("isDark: true", self.SWIFT)
        self.assertNotIn("scheme", self.SWIFT)
        self.assertIn(".accessibilityHidden(true)", self.SWIFT)
        kit = common.read_text(common.ROOT / "iosApp/StarApp/StarKit.swift")
        empty = kit[kit.index("struct StarEmptyState"):kit.index("struct StarErrorState")]
        self.assertIn("StarNothingWaitingPicture()", empty)


class D345AppModelTest(unittest.TestCase):
    """D-345 (I8a): the bundled demo dataset read by its one fixed name in one Kotlin file, the dataset copied into the
    app once, the Swift version pinned to the project's, and the Swift-facing screen kinds covering every screen."""

    DEMO = common.read_text(common.ROOT / privacy_gate.IOS_DEMO_FILE)
    PBX = common.read_text(common.ROOT / "iosApp/StarApp.xcodeproj/project.pbxproj")

    def _found(self, r, source):
        import child_safety_gate
        plain = child_safety_gate.unwrap_names(child_safety_gate.code_only(source))[1]
        return privacy_gate.kotlin_platform_problems(r, plain) + privacy_gate.kotlin_demo_read_problems(
            r, child_safety_gate.code_only(source))

    def test_the_demo_file_passes(self):
        self.assertEqual([], self._found(privacy_gate.IOS_DEMO_FILE, self.DEMO))
        self.assertIn(privacy_gate.IOS_DEMO_LOOKUP, self.DEMO)
        self.assertIn(privacy_gate.IOS_DEMO_READ, self.DEMO)

    def test_another_read_or_name_in_the_demo_file_fails(self):
        r = privacy_gate.IOS_DEMO_FILE
        look, read = privacy_gate.IOS_DEMO_LOOKUP, privacy_gate.IOS_DEMO_READ
        cases = {
            "another name": self.DEMO.replace('"demo-v1"', '"other"', 1),
            "another kind": self.DEMO.replace('ofType = "json"', 'ofType = "plist"', 1),
            "a second look-up": self.DEMO.replace(look, look + " ?: " + look.replace("demo-v1", "x"), 1),
            "the look-up in a comment, another in code": self.DEMO.replace(
                "    val path = " + look, "    // " + look + "\n    val path = " + look.replace("demo-v1", "x"), 1),
            "the read in a comment, another in code": self.DEMO.replace(
                "    return " + read, "    // " + read + "\n    return NSString.stringWithContentsOfFile(\"/etc/x\", "
                "encoding = NSUTF8StringEncoding, error = null)", 1),
            "a second read": self.DEMO.replace("    return " + read, "    " + read + "\n    return " + read, 1),
            "a bundle by path": self.DEMO.replace("NSBundle.mainBundle", "NSBundle.bundleWithPath(\"/\")!!", 1),
            "the file's data": self.DEMO.replace("    return " + read, "    NSData.dataWithContentsOfFile(path)\n    return " + read, 1),
            "the bundle's folder": self.DEMO.replace("    return " + read, "    NSBundle.mainBundle.resourcePath\n    return " + read, 1),
            # the I8a review's M1 and M2: the path changed after the look-up, a shadowing path, a typealias out
            "the path changed": self.DEMO.replace("    val path = " + look + " ?: return null\n",
                                                  "    var path = " + look + " ?: return null\n"
                                                  "    path = path.replace(\"demo-v1.json\", \"embedded.mobileprovision\")\n", 1),
            "a shadowing path": self.DEMO.replace("    return " + read, "    run {\n        val path = \"/etc/x\"\n"
                                                  "        return " + read + "\n    }", 1),
            "a typealias": self.DEMO + "typealias AppBundle = NSBundle\n",
            "a second function": self.DEMO + "fun other(): String? = null\n",
        }
        for name, text in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual(self.DEMO, text)
                self.assertTrue(self._found(r, text))
        # The same names in any other Kotlin file of the app are outside the closed list.
        other = "shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt"
        self.assertTrue(self._found(other, self.DEMO))
        self.assertEqual([], privacy_gate.kotlin_demo_read_problems(other, ""))
        # The review's M2: a bundle or file name in another iOS or native file fails even with no platform import (an
        # alias from elsewhere), in main and test sets alike; a common file is the other gates' (no platform there).
        for where in (other, "shared/src/iosTest/kotlin/com/starucation/core/ios/OtherTest.kt",
                      "shared/src/iosArm64Main/kotlin/com/starucation/X.kt", "shared/src/appleMain/kotlin/com/starucation/X.kt"):
            for body in ("fun p(): String? = AppBundle.mainBundle.bundlePath", "val t = bundledDemoText()",
                         "fun f(p: String) = NSString.stringWithContentsOfFile(p, encoding = 4u, error = null)"):
                with self.subTest(where=where, body=body):
                    self.assertTrue(privacy_gate.kotlin_demo_read_problems(where, "package com.starucation.core.ios\n" + body + "\n"))
        self.assertEqual([], privacy_gate.kotlin_demo_read_problems(
            "shared/src/commonMain/kotlin/com/starucation/X.kt", "val resourcePath = 1\n"))

    def test_the_gate_reads_the_demo_file_when_it_runs(self):
        settings = common.read_text(common.ROOT / "settings.gradle.kts")
        bad = self.DEMO.replace('"demo-v1"', '"other"', 1)
        code, out = run_main(privacy_gate, {"settings.gradle.kts": settings, privacy_gate.IOS_DEMO_FILE: bad})
        self.assertIn("the demo dataset is read only as", out)
        code, out = run_main(privacy_gate, {"settings.gradle.kts": settings, privacy_gate.IOS_DEMO_FILE: self.DEMO,
                                            "shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt":
                                                "package com.starucation.core.ios\nval p = AppBundle.mainBundle\n"})
        self.assertIn("the app's bundle or a file read outside DemoBundle.kt", out)
        code, out = run_main(privacy_gate, {"settings.gradle.kts": settings, privacy_gate.IOS_DEMO_FILE: self.DEMO})
        self.assertNotIn("the demo dataset is read only as", out)

    def test_the_dataset_ships_once_in_the_apps_resources(self):
        ref = "path = ../shared/demo/demo-v1.json; sourceTree = SOURCE_ROOT;"
        self.assertEqual(1, self.PBX.count(ref))
        build = "\t\t\t\t5A0000000000000000000B18 /* demo-v1.json in Resources */,\n"
        self.assertEqual(1, self.PBX.count(build))
        self.assertIn("lastKnownFileType = text.json; path = ../shared/demo/demo-v1.json", self.PBX)
        found = "\n".join(manifest_gate.xcode_project_problems(self.PBX.replace(build, "", 1)))
        self.assertIn("all eight", found)
        moved = self.PBX.replace(ref, "path = ../shared/demo/other.json; sourceTree = SOURCE_ROOT;", 1)
        self.assertIn("not one of the shared fonts, licences or demo dataset", "\n".join(manifest_gate.xcode_project_problems(moved)))
        typed = self.PBX.replace("lastKnownFileType = text.json; path = ../shared/demo/demo-v1.json",
                                 "lastKnownFileType = text; path = ../shared/demo/demo-v1.json", 1)
        self.assertTrue(manifest_gate.xcode_project_problems(typed))
        # The review's L6: `text.json` is that file's type alone; a JSON file of the app's own folder is no file it takes.
        own = self.PBX.replace('path = StarKit.swift; sourceTree = "<group>";', 'path = Other.json; sourceTree = "<group>";', 1)
        own = own.replace("lastKnownFileType = sourcecode.swift; path = Other.json", "lastKnownFileType = text.json; path = Other.json", 1)
        self.assertIn("lastKnownFileType = text.json; path = Other.json", own)
        found = "\n".join(manifest_gate.xcode_project_problems(own, [common.rel(p) for p in common.tracked_files()] + ["iosApp/StarApp/Other.json"]))
        self.assertIn("(Other.json) has the type ['text.json'], not its name's (None)", found)

    def test_a_weak_self_reaches_only_its_own_types_members(self):
        r = "iosApp/StarApp/StarAppState.swift"
        state = common.read_text(common.ROOT / r)
        self.assertIn("[weak self] next, school in\n            self?.screen = next", state)
        self.assertEqual([], privacy_gate.swift_allowlist_problems(r, state))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(r, state.replace("self?.screen = next", "_ = self?.app")))
        # In another type, a weak self reaches that type's members only: ShellView has no `screen`.
        shell = "iosApp/StarApp/ShellView.swift"
        view = common.read_text(common.ROOT / shell)
        planted = view.replace("    var body: some View {\n", "    func held() { let f = { [weak self] in self?.screen = nil }; f() }\n\n    var body: some View {\n", 1)
        self.assertNotEqual(view, planted)
        self.assertIn("closed list: screen", "\n".join(privacy_gate.swift_allowlist_problems(shell, planted)))
        for other in ("self?.body = nil", "self?.sample = nil", "self??.sample = nil"):
            with self.subTest(other=other):
                self.assertTrue(privacy_gate.swift_allowlist_problems(r, state.replace("self?.screen = next", other)))

    def test_an_object_id_twice_fails(self):
        # The liaison's check on #266 and #267 (each added B0E and A0D): an id twice, as a merge of two parts that each
        # took the next free id would leave it, is a key twice in the objects and fails closed (manifest_gate's reader).
        self.assertEqual([], manifest_gate.xcode_project_problems(self.PBX))
        for oid, kind in (("5A0000000000000000000B1A", "build file"), ("5A0000000000000000000A3A", "file reference")):
            with self.subTest(kind=kind):
                line = next(l for l in self.PBX.split("\n") if l.startswith(f"\t\t{oid} "))
                twice = self.PBX.replace(line, line + "\n" + line.replace("StarAppState", "StarOther"), 1)
                self.assertIn(f"the key '{oid}' twice in one dictionary", "\n".join(manifest_gate.xcode_project_problems(twice)))

    def test_the_swift_version_is_the_projects(self):
        state = common.read_text(common.ROOT / "iosApp/StarApp/StarAppState.swift")
        swift = re.search(r'static let marketingVersion = "([\d.]+)"', state).group(1)
        project = set(re.findall(r"MARKETING_VERSION = ([\d.]+);", self.PBX))
        self.assertEqual({swift}, project)

    def test_every_screen_has_its_kind(self):
        screens = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/Screen.kt")
        kinds = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/ScreenKind.kt")
        declared = set(re.findall(r"^    data (?:object|class) (\w+)", screens, re.M))
        self.assertEqual(14, len(declared))
        mapped = set(re.findall(r"^    (?:is )?Screen\.(\w+) -> ScreenKind\.\w+$", kinds, re.M))
        self.assertEqual(declared, mapped)
        targets = re.findall(r"-> ScreenKind\.(\w+)$", kinds, re.M)
        self.assertEqual(len(targets), len(set(targets)))
        entries = re.search(r"enum class ScreenKind \{(.*?)\}", kinds, re.S).group(1)
        self.assertEqual(sorted(targets), sorted(e.strip() for e in entries.split(",") if e.strip()))
class D344CountsTest(unittest.TestCase):
    """D-344 (I9a, the liaison's latn count helper): one helper formats every count and plural, with the language's
    plural form and Western digits; the privacy gate refuses count formatting anywhere else in the app's Swift."""

    COUNTS = common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift")
    XML = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
    SHELL = "iosApp/StarApp/ShellView.swift"

    def _found(self, r, text):
        return privacy_gate.swift_problems(r, text) + privacy_gate.swift_allowlist_problems(r, text)

    def test_the_keys_are_the_catalogues_plurals_both_ways(self):
        keys = re.findall(r'^    case \w+ = "(\w+)"$', self.COUNTS, re.M)
        plurals = re.findall(r'<plurals name="(\w+)">', self.XML)
        self.assertEqual(11, len(plurals))
        # D-348 adds the catalogue's two strings that hold one count and no plural, each exactly one `%1$d`.
        single = ["home_need_more", "home_see_all", "home_tile_waiting"]  # D-352: a tile's count words
        for name in single:
            with self.subTest(name=name):
                text = re.search(r'<string name="%s">(.*?)</string>' % name, self.XML).group(1)
                self.assertEqual(["%1$d"], re.findall(r"%(?:\d\$)?[a-z]", text))
        self.assertEqual(sorted(plurals + single), sorted(keys))
        self.assertEqual(len(keys), len(set(keys)))
        # Each takes exactly one count, so the helper's one argument fills every form.
        for name, body in re.findall(r'<plurals name="(\w+)">(.*?)</plurals>', self.XML, re.S):
            with self.subTest(name=name):
                for item in re.findall(r"<item [^>]*>(.*?)</item>", body, re.S):
                    self.assertLessEqual(set(re.findall(r"%(?:\d\$)?[a-z]", item)), {"%d"})

    def test_the_helper_passes_and_uses_western_digits(self):
        r = privacy_gate.SWIFT_COUNT_FILE
        self.assertEqual([], self._found(r, self.COUNTS))
        self.assertIn('tongue + "@numbers=latn"', self.COUNTS)
        self.assertEqual(1, self.COUNTS.count(privacy_gate.SWIFT_COUNT_LOOKUP))
        self.assertIn("String(format: pattern, locale: digits, tally)", self.COUNTS)

    def test_count_formatting_elsewhere_fails(self):
        head = "import SwiftUI\nstruct ShellView: View {\n    let n: Int = 3\n    var body: some View {\n        "
        for body in ('Text(String(format: "%d", n))', 'Text("\\(n) messages")', 'Text(#"\\#(n) messages"#)',
                     'Text("Unread: \\(n)")', 'Button("Open \\(n)") {}', 'Text(n.formatted())',
                     'Text(NumberFormatter().string(for: n) ?? "")',
                     'Text(Bundle.main.localizedString(forKey: key.rawValue, value: nil, table: nil))',
                     'Text(String.localizedStringWithFormat("%d", n))', 'Text(LocalizedStringKey("x"))',
                     'Text(n, format: .number)', 'Text("").accessibilityLabel("\\(n) new")',
                     # the I9a review's 1 to 3: a field's title, `.init`, a multi-line literal, an escaped quote
                     'TextField("\\(n) left", text: .constant(""))', 'Text.init("\\(n) new")', 'Button . init("\\(n)") {}',
                     'Text("""\n            \\(n) new\n            """)', 'Text(#"""\n            \\#(n) new\n            """#)',
                     'Text("\\"x\\" \\(n)")'):
            with self.subTest(body=body):
                found = "\n".join(privacy_gate.swift_problems(self.SHELL, head + body + "\n    }\n}\n"))
                self.assertIn("a count or plural formatted outside StarCounts", found)
        # Swift's own interpolation into a plain String keeps Western digits, so `verbatim:` passes this rule.
        self.assertFalse([p for p in privacy_gate.swift_problems(self.SHELL, head + 'Text(verbatim: "\\(n)")\n    }\n}\n')
                          if "formatted outside StarCounts" in p])
        # The I9a review's 6 and 9: a word inside a string, a raw string's `\\(` and an escaped backslash are no count.
        for body in ('Text(verbatim: "Wrong format")', 'Text(#"\\(x)"#)', 'Text("C:\\\\(x)")'):
            with self.subTest(body=body):
                self.assertFalse([p for p in privacy_gate.swift_problems(self.SHELL, head + body + "\n    }\n}\n")
                                  if "formatted outside StarCounts" in p])
        # `format` and the language names are the counts' file's alone: on no other file's list.
        for name in ("format", "language", "languageCode"):
            self.assertNotIn(name, privacy_gate.SWIFT_ALLOWED_API)

    def test_the_helper_file_takes_only_its_one_exact_look_up(self):
        r = privacy_gate.SWIFT_COUNT_FILE
        look = privacy_gate.SWIFT_COUNT_LOOKUP
        for old, new in ((look, look.replace("key.rawValue", '"two_step_wrong"')),
                         (look, look.replace("table: nil", 'table: "Other"')),
                         (look, look + "\n        _ = " + look),
                         ("String(format: pattern, locale: digits, tally)",
                          "String.localizedStringWithFormat(pattern, tally)")):
            with self.subTest(new=new[-60:]):
                self.assertIn(old, self.COUNTS)
                self.assertTrue(self._found(r, self.COUNTS.replace(old, new, 1)))
        # The review's 7: a second `format` in the helper's file, with the screen's locale's digits, fails.
        # D-352: the one call sits in `filled`, which words and bare both use
        second = self.COUNTS.replace("        String(format: pattern, locale: digits, tally)\n",
                                     "        _ = String(format: pattern, locale: Locale.current, tally)\n"
                                     "        return String(format: pattern, locale: digits, tally)\n", 1)
        self.assertNotEqual(second, self.COUNTS)
        self.assertIn("a count or plural formatted outside StarCounts", "\n".join(privacy_gate.swift_problems(r, second)))
        # In the helper's own file, only `format` is excused: another formatter there fails by this rule too.
        other = self.COUNTS.replace("String(format: pattern, locale: digits, tally)",
                                    "String.localizedStringWithFormat(pattern, tally)", 1)
        self.assertIn("a count or plural formatted outside StarCounts", "\n".join(privacy_gate.swift_problems(r, other)))
        # The same exact text in another file is a look-up by name there.
        self.assertTrue(privacy_gate.swift_problems(self.SHELL, "let s = " + look + "\n"))
        # And the helper's exact call in another file is a count formatted outside StarCounts.
        self.assertIn("a count or plural formatted outside StarCounts", "\n".join(privacy_gate.swift_problems(
            self.SHELL, "let s = " + privacy_gate.SWIFT_COUNT_CALL + "\n")))


class D346ShellViewsTest(unittest.TestCase):
    """D-346 (I9b): the shell's views on the app model; first, R2's L1 on #266 (a value interpolated into verbatim text)."""

    SHELL = "iosApp/StarApp/ShellView.swift"

    def _count_findings(self, body):
        head = "import SwiftUI\nstruct ShellView: View {\n    let n: Int = 3\n    var body: some View {\n        "
        return [p for p in privacy_gate.swift_problems(self.SHELL, head + body + "\n    }\n}\n") if "verbatim text" in p]

    def test_a_value_interpolated_into_verbatim_text_fails(self):
        for body in ('Text(verbatim: "\\(n)")', 'Text(verbatim: "\\(n) new")', 'Text(verbatim: "New: \\(n)")',
                     'Text(verbatim:"\\(n)")', 'Text(verbatim: #"\\#(n) new"#)',
                     # the I9b1 review's M3: the interpolation later in the argument
                     'Text(verbatim: "a" + "\\(n)")', 'Text(verbatim: true ? "\\(n)" : "")', 'Text(verbatim: ("\\(n)"))',
                     'Text(verbatim: String("\\(n)"))', 'Text(verbatim: "x" as String + "\\(n)")',
                     'Text(verbatim: """\n            \\(n) new\n            """)', 'Text(verbatim: "\\"x\\" \\(n)")'):
            with self.subTest(body=body):
                self.assertTrue(self._count_findings(body))
        for body in ('Text(verbatim: "STARUCATION")', "Text(verbatim: sample)", 'Text(verbatim: #"\\(n)"#)',
                     'Text(verbatim: "C:\\\\(n)")', 'Text(verbatim: "a") + Text(verbatim: "b")',
                     'Text(verbatim: "a").accessibilityLabel(Text(verbatim: "b"))', 'Text(verbatim: sample, other: "\\(n)")'):
            with self.subTest(body=body):
                self.assertEqual([], self._count_findings(body))
        # The app's own Swift passes as it stands.
        for p in common.tracked_files():
            r = common.rel(p)
            if r.startswith("iosApp/StarApp/") and r.endswith(".swift"):
                self.assertFalse([x for x in privacy_gate.swift_problems(r, common.read_text(p)) if "verbatim text" in x], r)



class D346WordsTest(unittest.TestCase):
    """D-346 (the liaison's StarWords terms): the one catalogue reader, its exact look-ups in its file alone, a closed
    language enum mapped by a switch, and its keys held to the catalogue and to a use in the app's Swift."""

    WORDS = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
    CATALOGUE = json.loads(common.read_text(common.ROOT / "iosApp/StarApp/Localizable.xcstrings"))["strings"]

    def _found(self, r, text):
        return privacy_gate.swift_problems(r, text) + privacy_gate.swift_allowlist_problems(r, text)

    def test_the_reader_passes_with_each_exact_form_once(self):
        r = privacy_gate.SWIFT_WORDS_FILE
        self.assertEqual([], self._found(r, self.WORDS))
        # D-347: each form only inside the one block (the table's two forms twice there: the words and a count's pattern)
        self.assertEqual(1, self.WORDS.count(privacy_gate.SWIFT_WORDS_BLOCK))
        outside = self.WORDS.replace(privacy_gate.SWIFT_WORDS_BLOCK, "")
        for form in privacy_gate.SWIFT_WORDS_LOOKUPS:
            self.assertNotIn(form, outside, form)
        self.assertEqual([2, 2, 1, 1], [privacy_gate.SWIFT_WORDS_BLOCK.count(f) for f in privacy_gate.SWIFT_WORDS_LOOKUPS])

    def test_another_look_up_or_a_second_copy_fails(self):
        r = privacy_gate.SWIFT_WORDS_FILE
        cases = {
            "a second look-up": self.WORDS.replace("StarLanguage.english\n    }\n}\n",
                                                   "StarLanguage.english\n    }\n}\n"
                                                   "let more: String = " + privacy_gate.SWIFT_WORDS_LOOKUPS[2] + "\n", 1),
            # D-351: the app's own language, another of the bundle's answers or a code not from the closed enum
            "another localisation": self.WORDS.replace("preferredLocalizations.first ??", "preferredLocalizations.last ??", 1),
            "the development one": self.WORDS.replace("Bundle.main.preferredLocalizations.first",
                                                      "Bundle.main.developmentLocalization", 1),
            "a language from text": self.WORDS.replace("return StarLanguage.school(picked) ?? StarLanguage.english",
                                                       "return StarLanguage(rawValue: picked) ?? StarLanguage.english", 1),
            "a built language": self.WORDS.replace('path(forResource: tongue, ofType: "lproj")',
                                                   'path(forResource: tongue + "x", ofType: "lproj")', 1),
            "another kind": self.WORDS.replace('ofType: "lproj"', 'ofType: "json"', 1),
            "another table": self.WORDS.replace("forKey: key.rawValue, value: nil, table: nil)\n        return answer(found, key.rawValue)\n    }\n\n",
                                                'forKey: key.rawValue, value: nil, table: "Other")\n        return answer(found, key.rawValue)\n    }\n\n', 1),
            "a key from text": self.WORDS.replace("Bundle.main.localizedString(forKey: key.rawValue,",
                                                  'Bundle.main.localizedString(forKey: "x" + key.rawValue,', 1),
            # the I9b1 review's L1: what feeds the forms changed around them
            "a code from text": self.WORDS.replace("let tongue: String = pick.rawValue", 'let tongue: String = "../../tmp/x"', 1),
            "a folder from text": self.WORDS.replace("        return answer(found, key.rawValue)\n    }\n\n",
                                                     "        return answer(found, key.rawValue)\n    }\n\n", 1).replace(
                "        let found: String? = folder.flatMap", "        let known: String? = folder\n        let found: String? = folder.flatMap", 1),
        }
        for name, text in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual(self.WORDS, text)
                self.assertTrue(self._found(r, text))
        # The same exact text in another file is a look-up by name there, one form or all three.
        for form in privacy_gate.SWIFT_WORDS_LOOKUPS:
            with self.subTest(form=form):
                self.assertTrue(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", "let s = " + form + "\n"))
        lookup = "a look-up by name in app code"
        self.assertIn(lookup, "\n".join(privacy_gate.swift_problems("iosApp/StarApp/ShellView.swift", self.WORDS)))
        # A second copy in the reader's own file is no longer excused: the look-up itself is found.
        second = cases["a second look-up"]
        self.assertIn(lookup, "\n".join(privacy_gate.swift_problems(r, second)))
        self.assertNotIn(lookup, "\n".join(privacy_gate.swift_problems(r, self.WORDS)))

    def test_memberwise_labels_stay_their_files(self):
        # The I9b1 review's M4: the row's explicit init takes labels no member is named, so another file still cannot
        # build a kit type by its stored properties' names.
        shell = "iosApp/StarApp/ShellView.swift"
        view = common.read_text(common.ROOT / shell)
        for body in ('StarEmptyState(title: "x", detail: "y")', 'StarListRow(title: "x")', 'StarListRow(heading: "x", eyebrow: "y")',
                     'StarConfirm(title: "x", shown: .constant(false), cancelWords: "a", actionWords: "b", removes: false, onAction: {})'):
            with self.subTest(body=body):
                planted = view.replace("        let held: StarAppState = state\n",
                                       "        let held: StarAppState = state\n        let probe = " + body + "\n", 1)
                self.assertNotEqual(view, planted)
                self.assertTrue([p for p in privacy_gate.swift_allowlist_problems(shell, planted) if "closed list" in p], body)
        ok = view.replace("        let held: StarAppState = state\n",
                          '        let held: StarAppState = state\n        let probe = StarListRow(heading: "x", note: "y", above: "z")\n', 1)
        self.assertFalse([p for p in privacy_gate.swift_allowlist_problems(shell, ok) if "closed list" in p and "probe" not in p])

    def test_every_roles_key_is_a_listed_word(self):
        # R2's L3 on #268: the shared core's exhaustive role keys are each one of StarWordKey's, so no role shows no row.
        kotlin = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/demo/DemoPickerRows.kt")
        keys = re.findall(r'Role\.\w+ -> "(role_\w+)"', kotlin)
        self.assertEqual(7, len(keys))
        models = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/model/Models.kt")
        body = models[models.index("enum class Role("):]
        roles = re.findall(r"^    ([A-Z_]+)\(", body[:body.index("\n}")], re.M)
        self.assertEqual(sorted(roles), sorted(re.findall(r"Role\.(\w+) -> \"role_", kotlin)))
        listed = set(re.findall(r'^    case \w+ = "(\w+)"$', self.WORDS, re.M))
        self.assertLessEqual(set(keys), listed)

    def test_the_language_is_a_closed_enum_by_a_switch(self):
        cases = re.findall(r'^    case (\w+) = "(\w+)"$', self.WORDS.split("enum StarWordKey")[0], re.M)
        self.assertEqual({"en", "ar", "fr", "de"}, {code for _, code in cases})
        switch = re.findall(r'case "(\w+)": return StarLanguage\.(\w+)', self.WORDS)
        self.assertEqual(sorted((code, name) for name, code in cases), sorted(switch))
        self.assertIn("default: return nil", self.WORDS)
        self.assertNotIn("StarLanguage(rawValue:", self.WORDS)
        self.assertEqual(2, self.WORDS.count("path(forResource:"))  # the words and a count's pattern (D-347)
        self.assertIn("let tongue: String = pick.rawValue", self.WORDS)

    def test_a_miss_is_never_the_keys_name(self):
        self.assertEqual(3, self.WORDS.count("return answer(found, key.rawValue)"))
        self.assertIn("return settle(found, own(key))", self.WORDS)
        self.assertIn("found == asked ? nil : found", self.WORDS)
        self.assertIn('shown ?? appWords ?? ""', self.WORDS)

    def test_the_keys_are_the_catalogues_and_each_is_used(self):
        # A catalogue array's item is its name, a dot and its index (months_short.0, D-348).
        keys = re.findall(r'^    case \w+ = "([\w.]+)"$', self.WORDS.split("enum StarWordKey")[1].split("enum StarWords")[0], re.M)
        self.assertEqual(len(keys), len(set(keys)))
        for k in keys:
            with self.subTest(key=k):
                self.assertIn(k, self.CATALOGUE)
                self.assertNotIn("variations", json.dumps(self.CATALOGUE[k]))  # a plural is StarCounts' (D-344)
        names = dict(re.findall(r'^    case (\w+) = "([\w.]+)"$', self.WORDS.split("enum StarWordKey")[1].split("enum StarWords")[0], re.M))
        app = "".join(common.read_text(p) for p in common.tracked_files()
                      if common.rel(p).startswith("iosApp/StarApp/") and common.rel(p).endswith(".swift")
                      and common.rel(p) != privacy_gate.SWIFT_WORDS_FILE)
        # A role's key reaches the screen through the shared core's exhaustive `nameKey` (R2's L3 on #268).
        kotlin = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/demo/DemoPickerRows.kt")
        through_core = set(re.findall(r'Role\.\w+ -> "(role_\w+)"', kotlin))
        # Today's words reach it through the shared core's TodayFrame (D-348), each held by D348TodayTest.
        through_core |= D348TodayTest.core_keys()[0]
        # D-354: the onboarding pages' words reach it through the shared core's OnboardingFrame, held by D354OnboardingTest
        through_core |= D354OnboardingTest.core_keys()
        # D-372: the announcements' problem words reach it through the shared core's AnnouncementsFrame, held by D372AnnouncementsWordsTest
        through_core |= D372AnnouncementsWordsTest.core_keys()
        unused = [n for n, k in names.items() if k not in through_core and not re.search(rf"StarWordKey\.{n}\b|\.{n}\b", app)]
        self.assertEqual([], unused)


class D372AnnouncementsWordsTest(unittest.TestCase):
    """I10a (D-372): every key the shared core's AnnouncementsFrame names is one of StarWordKey's, in the iOS catalogue
    and in Android's English and Arabic strings, so a problem's words on the screen are never the key's name."""

    FRAME = "shared/src/commonMain/kotlin/com/starucation/core/state/AnnouncementsFrame.kt"

    @staticmethod
    def core_keys(frame: str = "") -> set:
        text = frame or common.read_text(common.ROOT / D372AnnouncementsWordsTest.FRAME)
        return set(re.findall(r'Words\("(\w+)"\)', text))

    @staticmethod
    def missing(keys: set) -> list:
        """The keys StarWordKey, the iOS catalogue or Android's English or Arabic strings do not hold."""
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        cased = set(re.findall(r'^    case \w+ = "([\w.]+)"$', words, re.M))
        catalogue = json.loads(common.read_text(common.ROOT / "iosApp/StarApp/Localizable.xcstrings"))["strings"]
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        return sorted(k for k in keys if k not in cased or k not in catalogue
                      or f'<string name="{k}">' not in english or f'<string name="{k}">' not in arabic)

    def test_the_frames_keys_are_closed_and_catalogued(self):
        keys = self.core_keys()
        self.assertEqual({"module_screen_pending", "family_page_missing"}, keys)
        self.assertEqual([], self.missing(keys | {"module_announcements", "announcements_none", "announcements_pinned", "kept_note"}))

    def test_a_key_outside_the_list_is_found(self):
        # planted: the real frame with one more key, which StarWordKey does not hold, is caught by the same check
        frame = common.read_text(common.ROOT / self.FRAME) + '\nfun planted() = Words("no_such_announcement_key")\n'
        self.assertEqual(["no_such_announcement_key"], self.missing(self.core_keys(frame)))


class D327CoverWindowTest(unittest.TestCase):
    """Z3 (D-327): the cover as a window of its own above the alert level, one per scene, ShellCover alone, never key;
    installed once from the scene's init. Each planted change asserts its own rule's message, not only the whole pin."""

    WINDOW = "iosApp/StarApp/Platform/CoverWindow.swift"
    TESTS = "iosApp/StarAppTests/StarCoverWindowTests.swift"
    APP = "iosApp/StarApp/StarApp.swift"
    SHELL = "iosApp/StarApp/ShellView.swift"
    PIN = "must hold, as pinned, the whole cover window"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def changed(self, name, old, new):
        files = self.files()
        self.assertEqual(1, files[name].count(old), old)
        files[name] = files[name].replace(old, new)
        return files

    def found(self, name, old, new):
        return "\n".join(manifest_gate.ios_cover_window_problems(self.changed(name, old, new)))

    def test_the_real_files_pass(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_cover_window_problems(files))
        self.assertEqual([], manifest_gate.ios_cover_problems(files))
        self.assertEqual([], manifest_gate.ios_store_problems(files))
        self.assertEqual([], privacy_gate.swift_problems(self.WINDOW, files[self.WINDOW]))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.WINDOW, files[self.WINDOW]))
        self.assertEqual([], manifest_gate.ios_cover_window_problems({}))  # a tree with no iOS app

    def test_the_one_level(self):
        level = "window.windowLevel = UIWindow.Level.alert + 1"
        for new in ("window.windowLevel = UIWindow.Level.normal", "window.windowLevel = UIWindow.Level.alert",
                    "window.windowLevel = UIWindow.Level.normal + 1", "window.windowLevel = UIWindow.Level.alert - 1"):
            with self.subTest(new=new):
                found = self.found(self.WINDOW, level, new)
                self.assertIn("the cover's one level is UIWindow.Level.alert + 1", found)
                self.assertIn(self.PIN, found)
        found = self.found(self.WINDOW, "        covers[ObjectIdentifier(scene)]?.isHidden = false\n",
                           "        covers[ObjectIdentifier(scene)]?.windowLevel = UIWindow.Level.normal\n"
                           "        covers[ObjectIdentifier(scene)]?.isHidden = false\n")
        self.assertIn("the cover's one level is UIWindow.Level.alert + 1", found)

    def test_the_one_root_is_shell_cover(self):
        root = "UIHostingController(rootView: ShellCover())"
        for new in ("UIHostingController(rootView: ShellView())", "UIHostingController(rootView: ShellCover().overlay { ShellView() })",
                    "UIViewController()"):
            with self.subTest(new=new):
                found = self.found(self.WINDOW, root, new)
                self.assertIn("the cover's one root hosts ShellCover() alone", found)
                self.assertIn(self.PIN, found)
        found = self.found(self.WINDOW, "        covers[ObjectIdentifier(scene)]?.isHidden = false\n",
                           "        covers[ObjectIdentifier(scene)]?.rootViewController = UIHostingController(rootView: ShellView())\n"
                           "        covers[ObjectIdentifier(scene)]?.isHidden = false\n")
        self.assertIn("the cover's one root hosts ShellCover() alone", found)

    def test_never_key_and_no_window_look_up(self):
        shown = "        covers[ObjectIdentifier(scene)]?.isHidden = false\n"
        for line in ("        covers[ObjectIdentifier(scene)]?.makeKeyAndVisible()\n",
                     "        covers[ObjectIdentifier(scene)]?.makeKey()\n",
                     "        _ = UIApplication.shared.connectedScenes\n", "        _ = scene.windows\n"):
            with self.subTest(line=line):
                found = self.found(self.WINDOW, shown, shown + line)
                self.assertIn("the cover is never made key and looks up no window", found)
                self.assertIn(self.PIN, found)
        found = self.found(self.TESTS, "        let scene = try scene()\n        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)\n        let shown",
                           "        let scene = try scene()\n        scene.windows.first?.makeKeyAndVisible()\n        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)\n        let shown")
        self.assertIn("names makeKeyAndVisible; no window is made key here", found)

    def test_hidden_from_voiceover_when_hidden(self):
        hide = "        covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = true\n"
        show = "        covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = false\n"
        rule = "the cover's elements are hidden from VoiceOver in uncover and shown in cover, once each"
        for why, old, new in (("dropped on uncover", hide, ""), ("dropped on cover", show, ""),
                              ("flipped on uncover", hide, hide.replace("true", "false")),
                              ("flipped on cover", show, show.replace("false", "true")),
                              ("set twice", hide, hide + hide)):
            with self.subTest(why=why):
                found = self.found(self.WINDOW, old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)
        # a third reference, and cover's false moved into uncover ahead of the true
        found = self.found(self.WINDOW, "        covers[ObjectIdentifier(scene)] = nil\n",
                           "        _ = covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden\n        covers[ObjectIdentifier(scene)] = nil\n")
        self.assertIn(rule, found)
        files = self.changed(self.WINDOW, show, "")
        files[self.WINDOW] = files[self.WINDOW].replace(hide, show + hide, 1)
        self.assertIn(rule, "\n".join(manifest_gate.ios_cover_window_problems(files)))
        files = self.changed(self.WINDOW, hide, "")  # moved into drop
        files[self.WINDOW] = files[self.WINDOW].replace("        covers[ObjectIdentifier(scene)] = nil\n", hide + "        covers[ObjectIdentifier(scene)] = nil\n", 1)
        self.assertIn(rule, "\n".join(manifest_gate.ios_cover_window_problems(files)))

    def test_the_whole_file_is_pinned(self):
        window = self.files()[self.WINDOW]
        for why, old, new in (("shown no more", "        covers[ObjectIdentifier(scene)]?.isHidden = false\n", ""),
                              ("never hidden", "        covers[ObjectIdentifier(scene)]?.isHidden = true\n    }\n\n    @MainActor private static func drop",
                               "    }\n\n    @MainActor private static func drop"),
                              ("a recased letter", "enum StarCoverWindow {", "enum StarCoverwindow {"),
                              ("another notification", "UIScene.didActivateNotification", "UIScene.didEnterBackgroundNotification"),
                              ("one window for all", "covers[ObjectIdentifier(scene)] == nil", "covers.isEmpty")):
            with self.subTest(why=why):
                self.assertIn(self.PIN, self.found(self.WINDOW, old, new))
        # a comment and the layout are no change
        relaid = window.replace("        guard let scene else { return }\n", "        guard let scene else {  // no scene, no cover\n            return\n        }\n", 1)
        self.assertNotEqual(window, relaid)
        self.assertEqual([], manifest_gate.ios_cover_window_problems({**self.files(), self.WINDOW: relaid}))
        files = self.files()
        del files[self.WINDOW]
        self.assertIn("missing", "\n".join(manifest_gate.ios_cover_window_problems(files)))
        # no conditional compilation in the pinned file
        found = self.found(self.WINDOW, "enum StarCoverWindow {", "#if true\nenum StarCoverWindow {")
        self.assertIn("conditional compilation in a pinned file", found)

    def test_install_once_from_the_scenes_init(self):
        call = "        StarCoverWindow.install()\n"
        found = self.found(self.APP, call, call + call)
        self.assertIn("the scene's init() alone calls StarCoverWindow.install(), once", found)
        moved = self.changed(self.APP, call, "")
        moved[self.APP] = moved[self.APP].replace("            ShellRoot()\n", "            ShellRoot().onAppear { StarCoverWindow.install() }\n", 1)
        self.assertIn("the scene's init() alone calls StarCoverWindow.install(), once", "\n".join(manifest_gate.ios_cover_window_problems(moved)))
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(moved)))  # the scene pin holds it too
        gone = self.found(self.APP, call, "")
        self.assertIn("the scene's init() alone calls StarCoverWindow.install(), once", gone)
        before = self.found(self.APP, "        StarSecureStore.prepare()\n" + call, call + "        StarSecureStore.prepare()\n")
        self.assertIn("the scene's init() alone calls StarCoverWindow.install(), once", before)  # after the launch wipe
        sample = '    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""\n'
        for new in (sample + "    private let once: Void = StarCoverWindow.install()\n", sample + "    private let i = StarCoverWindow.`install`\n"):
            with self.subTest(new=new):
                self.assertIn("names install; the scene's init() alone installs the cover window", self.found(self.SHELL, sample, new))

    def test_both_layers_stay(self):
        # the scene's overlay is the first layer, the window the second: taking out either fails
        files = self.changed(self.APP, "            .overlay {\n", "            .background {\n")
        self.assertIn("must lay ShellCover()", "\n".join(manifest_gate.ios_cover_problems(files)))
        files = self.files()
        del files[self.WINDOW]
        self.assertTrue(manifest_gate.ios_cover_window_problems(files))

    def test_the_names_stay_in_their_two_files(self):
        sample = '    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""\n'
        for line in ("    private let w: UIWindow? = nil\n", "    private let s: UIWindowScene? = nil\n",
                     "    private let c = NotificationCenter.default\n", "    private let n = UIScene.willDeactivateNotification\n",
                     "    private let h = UIHostingController(rootView: ShellCover())\n", "    private let k = StarCoverWindow.self\n"):
            with self.subTest(line=line):
                self.assertIn("which the cover window's file and its tests alone may", self.found(self.SHELL, sample, sample + line))
        other = "iosApp/StarAppTests/StarAppTests.swift"
        files = self.files()
        files[other] = files[other] + "\nlet observed = NotificationCenter.default\n"
        found = "\n".join(manifest_gate.ios_cover_window_problems(files))
        self.assertIn(f"{other}: names NotificationCenter, which the cover window's file and its tests alone may", found)
        files = self.files()
        files[other] = files[other] + "\nlet held: UIWindow? = nil\n"  # a test may host a view in a window of its own
        self.assertEqual([], manifest_gate.ios_cover_window_problems(files))

    def test_the_tests_post_the_three_notifications_alone(self):
        post = "NotificationCenter.default.post(name: UIScene.didDisconnectNotification, object: scene)"
        for new in ("NotificationCenter.default.post(name: UIScene.didEnterBackgroundNotification, object: scene)",
                    "NotificationCenter.default.post(name: UIScene.didDisconnectNotification, object: nil)",
                    "NotificationCenter.default.addObserver(forName: UIScene.didDisconnectNotification, object: nil, queue: nil) { _ in }",
                    post + "; StarCoverWindow.install()"):
            with self.subTest(new=new):
                found = self.found(self.TESTS, post, new)
                self.assertTrue("the tests post the scene's will-deactivate" in found or "names install" in found, found)
        # the cover's type alone, with no post and no install: its own message
        found = self.found(self.TESTS, post, post + "; _ = StarCoverWindow.self")
        self.assertIn("the tests post the scene's will-deactivate, did-activate and did-disconnect notifications", found)

    def test_through_main(self):
        files = self.changed(self.WINDOW, "window.windowLevel = UIWindow.Level.alert + 1", "window.windowLevel = UIWindow.Level.normal")
        code, out = run_main(manifest_gate, files)
        self.assertEqual(1, code, out)
        self.assertIn("the cover's one level is UIWindow.Level.alert + 1", out)


class D347ShellTodayTest(unittest.TestCase):
    """D-347 (I9b2): no value interpolated into a string in the app's Swift (R2's L2 on #268), and StarCounts in a shown
    language."""

    SHELL = "iosApp/StarApp/ShellView.swift"

    def _found(self, body):
        head = "import SwiftUI\nstruct ShellView: View {\n    let n: Int = 3\n    var body: some View {\n        "
        return [p for p in privacy_gate.swift_problems(self.SHELL, head + body + "\n    }\n}\n")
                if "interpolated into a string in app code" in p]

    def test_any_interpolation_in_app_code_fails(self):
        for body in ('let s = "\\(n) new"\n        Text(verbatim: s)', 'let s = "New: \\(n)"', 'let s = #"\\#(n) new"#',
                     'let s = """\n            \\(n) new\n            """', 'let s = "a" + "\\(n)"',
                     'let s = "\\"q\\" \\(n)"', 'print(n, "\\(n)")'):
            with self.subTest(body=body):
                self.assertTrue(self._found(body))
        for body in ('let s = "C:\\\\(x)"', 'let s = #"\\(x)"#', 'Text(verbatim: "STARUCATION")', "let s = String(describing: n)"):
            with self.subTest(body=body):
                self.assertEqual([], self._found(body))
        # The tests may interpolate; the app's Swift as it stands has none.
        self.assertEqual([], [p for p in privacy_gate.swift_problems("iosApp/StarAppTests/X.swift", 'let s = "\\(1)"\n')
                              if "interpolated into a string" in p])
        for p in common.tracked_files():
            r = common.rel(p)
            if r.startswith("iosApp/StarApp/") and r.endswith(".swift"):
                self.assertFalse([x for x in privacy_gate.swift_problems(r, common.read_text(p)) if "interpolated into a string" in x], r)

    def test_the_other_ways_a_value_becomes_text_fail(self):
        head = "import SwiftUI\nstruct ShellView: View {\n    let n: Int = 3\n    var body: some View {\n        "
        def found(body, r=self.SHELL):
            return [p for p in privacy_gate.swift_problems(r, head + body + "\n    }\n}\n") if "made into text in app code" in p]
        for body in ("let s = String(n)", "let s = String(describing: n)", "let s = String(reflecting: n)", "let s = String.init(n)",
                     "let s = String ( n )", "let s = n.description", "let s = n.debugDescription", "let s = n . description",
                     'let s = String(format: "%d", n)',
                     # R2's L1 on #275: a qualifier, backticks, brackets
                     "let s = Foundation.String(n)", "let s = Swift . String(n)", "let s = `String`(n)", "let s = (String)(n)",
                     "let s = ((String))(n)", "let s = Text(verbatim: Foundation.String(1))",
                     # R2's L5 on #275 (D-348)
                     "let s = String.self.init(n)", "let s = (String.init)(n)", "let make = String.init", "let t = String.self"):
            with self.subTest(body=body):
                self.assertTrue(found(body))
        for body in ('let s = String("x")', "let s = String()", 'let s = String(#"x"#)', "let s = String(\n            \"x\")",
                     "let s = descriptionOfThing", 'let s = String.init("x")', "let s = String.init()"):
            with self.subTest(body=body):
                self.assertEqual([], found(body))
        # Each exemption is its one exact text in its one file, once.
        kit = "iosApp/StarApp/StarKit.swift"
        kit_text = common.read_text(common.ROOT / kit)
        self.assertEqual([], [p for p in privacy_gate.swift_problems(kit, kit_text) if "made into text" in p])
        self.assertTrue(found("let s = String(words.unicodeScalars.filter { scalar in true })"))  # the same text elsewhere
        second = kit_text.replace("    static func plain(", "    static func other(_ words: String) -> String {\n"
                                  "        String(words.unicodeScalars.filter { scalar in true })\n    }\n\n    static func plain(", 1)
        self.assertTrue([p for p in privacy_gate.swift_problems(kit, second) if "made into text" in p])
        self.assertEqual(4, len(privacy_gate.SWIFT_TEXT_OF_VALUE_EXCUSED))  # D-330: the offline files' decode
        # R2's L2 on #275: a second copy of an excused text in its own file fails.
        for where, text in sorted(privacy_gate.SWIFT_TEXT_OF_VALUE_EXCUSED):
            with self.subTest(where=where):
                own = common.read_text(common.ROOT / where)
                self.assertEqual(1, own.count(text))
                doubled = own.replace(text, text, 1) + "\nlet again = " + text + ")\n"
                self.assertTrue([p for p in privacy_gate.swift_problems(where, doubled) if "made into text" in p], where)
                self.assertEqual([], [p for p in privacy_gate.swift_problems(where, own) if "made into text" in p], where)
        # The app's Swift as it stands has no other.
        for p in common.tracked_files():
            r = common.rel(p)
            if r.startswith("iosApp/StarApp/") and r.endswith(".swift"):
                self.assertFalse([x for x in privacy_gate.swift_problems(r, common.read_text(p)) if "made into text" in x], r)

    def test_a_count_takes_the_shown_language(self):
        counts = common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift")
        self.assertIn("static func words(_ key: StarCountKey, tally: Int, place: Locale, shown: StarLanguage? = nil)", counts)
        self.assertIn("StarWords.countPattern(key, pick)", counts)
        self.assertIn('Locale(identifier: pick.rawValue + "@numbers=latn")', counts)
        # R2's L3 on #275: the rule and digits are the language whose words are used, the app's when the table lacks them
        self.assertIn("let used: StarLanguage? = shownPattern == nil ? nil : shown", counts)
        self.assertIn("used.map { pick in", counts)
        self.assertEqual([], privacy_gate.swift_problems(privacy_gate.SWIFT_COUNT_FILE, counts))


class D330EncryptedFilesTest(unittest.TestCase):
    """I5e (D-330, the liaison's Q1 to Q4): the offline copy's files. Each planted change asserts its own rule's message,
    not only the whole pin."""

    FILE = "iosApp/StarApp/Platform/EncryptedFiles.swift"
    PIN = "must hold, as pinned, the whole file"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def found(self, old, new, name=None):
        name = name or self.FILE
        files = self.files()
        self.assertEqual(1, files[name].count(old), old)
        files[name] = files[name].replace(old, new)
        return "\n".join(manifest_gate.ios_files_problems(files))

    def test_the_real_files_pass(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_files_problems(files))
        self.assertEqual([], manifest_gate.ios_store_problems(files))
        self.assertEqual([], privacy_gate.swift_problems(self.FILE, files[self.FILE]))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.FILE, files[self.FILE]))
        self.assertEqual([], manifest_gate.ios_files_problems({}))
        gone = dict(files)
        del gone[self.FILE]
        self.assertIn("missing", "\n".join(manifest_gate.ios_files_problems(gone)))

    def test_every_write_is_atomic_with_complete_protection(self):
        rule = "each file is written once, atomically, with complete file protection"
        for new in ("= [.atomic]", "= [.completeFileProtection]", "= [.atomic, .completeFileProtectionUnlessOpen]"):
            with self.subTest(new=new):
                found = self.found("= [.atomic, .completeFileProtection]", new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)
        # the liaison's ruling on run 53101320387: every write uses the one named constant the simulator's test checks
        for old, new in (("options: StarEncryptedFiles.writeOptions", "options: [.atomic]"),
                         ("options: StarEncryptedFiles.writeOptions", "options: [.atomic, .completeFileProtection]"),
                         ("static let writeOptions: Data.WritingOptions", "static var writeOptions: Data.WritingOptions")):
            with self.subTest(new=new):
                found = self.found(old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)
        found = self.found("        return (try? sealed.write(", "        try? sealed.write(to: file)\n        return (try? sealed.write(")
        self.assertIn(rule, found)
        # R3's D-L1 on #278: each of the rule's per-term counts, on its own (no other term changes)
        clear = "    func clear() {\n"
        for extra in ("        _ = StarEncryptedFiles.writeOptions\n",
                      "        _ = Data.WritingOptions.atomic\n",
                      "        _ = Data.WritingOptions.completeFileProtection\n"):
            with self.subTest(extra=extra):
                found = self.found(clear, clear + extra)
                self.assertIn(rule, found)

    def test_the_folder_is_out_of_backup(self):
        found = self.found("        values.isExcludedFromBackup = true\n", "")
        self.assertIn("the offline folder is excluded from backup", found)
        self.assertIn(self.PIN, found)

    def test_a_file_is_named_by_the_hash_alone(self):
        rule = "a file here is named `offline-` and its entry name's SHA-256 hex alone"
        # the liaison's Q3 plant: a name built from the entry's text
        for old, new in (("appendingPathComponent(StarEncryptedFiles.fileName(entry))\n        guard FileManager",
                          "appendingPathComponent(\"offline-\" + entry)\n        guard FileManager"),
                         ('reduce(into: "offline-")', 'reduce(into: "offline-" + entry)'),
                         ('appendingPathComponent("offline", isDirectory: true)', 'appendingPathComponent("Documents", isDirectory: true)')):
            with self.subTest(new=new):
                found = self.found(old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)

    def test_each_seal_and_open_binds_the_entry_name(self):
        rule = "each seal and open binds the entry's name as the authenticated data"
        for old, new in (("using: key, authenticating: Data(entry.utf8)),\n              let sealed", "using: key),\n              let sealed"),
                         ("AES.GCM.open(box, using: key, authenticating: Data(entry.utf8))", "AES.GCM.open(box, using: key)")):
            with self.subTest(new=new):
                found = self.found(old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)

    def test_the_key_is_the_one_entry_made_once(self):
        rule = "the key is the offline store's one key entry, made once at 256 bits and added, never replaced"
        for old, new in (("SymmetricKey(size: .bits256)", "SymmetricKey(size: .bits128)"),
                         (".add(StarStoreEntry.offlineKey, encoded)", ".add(StarStoreEntry.owner, encoded)"),
                         # R3's E-L2 on #278: a kept key is used only when it is 32 bytes, else made anew
                         ("data.count == 32 ? SymmetricKey(data: data) : nil", "SymmetricKey(data: data)"),
                         ("data.count == 32 ?", "data.count >= 16 ?"),
                         (".add(StarStoreEntry.offlineKey, encoded)", ".write(StarStoreEntry.offlineKey, encoded)"),
                         ("guard StarSecureStore(store: StarStoreName.offline).delete(StarStoreEntry.offlineKey) else {\n                return nil\n            }\n",
                          "")):
            with self.subTest(new=new):
                found = self.found(old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)
        # the key entry is the files' alone
        app = "iosApp/StarApp/ShellView.swift"
        files = self.files()
        files[app] = files[app] + "\nlet k = StarStoreEntry.offlineKey\n"
        self.assertIn(f"{app}: names offlineKey", "\n".join(manifest_gate.ios_files_problems(files)))

    def test_cryptokit_stays_on_its_closed_list(self):
        rule = "CryptoKit chooses every nonce, and no other key, MAC, agreement, Keychain call or iCloud name is used here"
        seal = "using: key, authenticating: Data(entry.utf8)),\n              let sealed"
        for new in ("using: key, nonce: try AES.GCM.Nonce(data: Data(count: 12)), authenticating: Data(entry.utf8)),\n              let sealed",
                    "using: key, authenticating: Data(entry.utf8)), let mac = Optional(HMAC<SHA256>.self),\n              let sealed",
                    "using: key, authenticating: Data(entry.utf8)), let curve = Optional(P256.self),\n              let sealed",
                    "using: key, authenticating: Data(entry.utf8)), let deal = Optional(KeyAgreement.self),\n              let sealed",
                    "using: key, authenticating: Data(entry.utf8)), let cloud = Optional(FileManager.default.ubiquityIdentityToken),\n              let sealed"):
            with self.subTest(new=new):
                found = self.found(seal, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)

    def test_the_whole_file_is_pinned(self):
        for old, new in (("            try? FileManager.default.removeItem(at: file)\n", ""),
                         ("final class StarEncryptedFiles", "final class StarEncryptedfiles"),
                         ('where listed.hasPrefix("offline-")', "")):
            with self.subTest(new=new):
                self.assertIn(self.PIN, self.found(old, new))
        text = self.files()[self.FILE]
        relaid = text.replace("    func clear() {\n", "    func clear() {  // the copy and its key\n", 1)
        self.assertNotEqual(text, relaid)
        self.assertEqual([], manifest_gate.ios_files_problems({**self.files(), self.FILE: relaid}))

    def test_the_store_adds_its_key_and_never_replaces_it(self):
        store = self.files()["iosApp/StarApp/Platform/SecureStore.swift"]
        self.assertIn('case offlineKey = "offline-key"', store)
        self.assertIn("return added == errSecDuplicateItem ? read(entry) : StarStoreRead.unavailable", store)
        found = "\n".join(manifest_gate.ios_store_problems(dict(self.files(), **{"iosApp/StarApp/Platform/SecureStore.swift":
                          store.replace("return added == errSecDuplicateItem ? read(entry) : StarStoreRead.unavailable",
                                        "return added == errSecDuplicateItem && put(entry, secret) ? StarStoreRead.found(secret) : StarStoreRead.unavailable")})))
        self.assertIn("must hold, as pinned, the whole store", found)

    def test_the_tests_hold_the_terms(self):
        tests = self.files()["iosApp/StarAppTests/StarEncryptedFilesTests.swift"]
        for name in ("testEntriesRoundTripAndOverwrite", "testFileNamesAreAHashOnly", "testATamperedFileReadsAsNothingAndGoes",
                     "testAFileMovedOntoAnotherEntryDoesNotOpen", "testClearShredsTheFilesAndTheKey", "testWithNoKeyNothingReads",
                     "testTheKeyIsAddedOnceAndNeverReplaced", "testEachFileIsProtectedAndTheFolderIsOutOfBackup"):
            with self.subTest(name=name):
                self.assertIn(f"func {name}()", tests)
        for soft in ("XCTSkip", "XCTExpectFailure"):
            self.assertNotIn(soft, tests)
        # the liaison's ruling on run 53101320387: the simulator checks the write's options, the folder and the file;
        # a device alone reads the file's class, by the assertion as it was, and nothing is skipped
        test = tests.split("func testEachFileIsProtectedAndTheFolderIsOutOfBackup()")[1].split("\n    func ")[0]
        for part in ("XCTAssertTrue(StarEncryptedFiles.writeOptions.contains(.completeFileProtection))",
                     "XCTAssertTrue(StarEncryptedFiles.writeOptions.contains(.atomic))",
                     "XCTAssertEqual(true, values.isExcludedFromBackup)",
                     "#if !targetEnvironment(simulator)\n"
                     "        let attributes = try FileManager.default.attributesOfItem(atPath: fileURL(\"copy:homework\").path)\n"
                     "        XCTAssertEqual(FileProtectionType.complete, attributes[.protectionKey] as? FileProtectionType)\n"
                     "        #endif\n"):
            with self.subTest(part=part):
                self.assertEqual(1, test.count(part))
        self.assertEqual(1, tests.count("#if"))  # the one device-only block, in this one test
        self.assertEqual(1, test.index("#if") > test.index("isExcludedFromBackup"))  # the simulator's half comes first
        kotlin = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosOfflineStoreTest.kt")
        for name in ("anotherAccountsCopyIsShreddedBeforeItIsClaimed", "nothingIsReadOrWrittenOnceTheSessionIsNotLive",
                     "aCopyClaimedByAnotherAccountMeanwhileIsNotTouched", "theGraphUsesItsFilesAndOtherwiseKeepsNothing"):
            with self.subTest(name=name):
                self.assertIn(f"fun {name}()", kotlin)

    def test_through_main(self):
        files = self.files()
        files[self.FILE] = files[self.FILE].replace("= [.atomic, .completeFileProtection]", "= [.atomic]")
        code, out = run_main(manifest_gate, files)
        self.assertEqual(1, code, out)
        self.assertIn("each file is written once, atomically, with complete file protection", out)


class D332LockKeysTest(unittest.TestCase):
    """I5f1 (D-332, the liaison's rulings): the app lock's key. Each planted change asserts its own rule's message, not
    only the whole pin."""

    FILE = "iosApp/StarApp/Platform/LockKeys.swift"
    PIN = "must hold, as pinned, the whole file"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def found(self, old, new, name=None):
        name = name or self.FILE
        files = self.files()
        self.assertEqual(1, files[name].count(old), old)
        files[name] = files[name].replace(old, new)
        return "\n".join(manifest_gate.ios_lock_problems(files))

    def planted(self, rule, pairs):
        for old, new in pairs:
            with self.subTest(new=new):
                found = self.found(old, new)
                self.assertIn(rule, found)
                self.assertIn(self.PIN, found)

    def test_the_real_files_pass(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_lock_problems(files))
        self.assertEqual([], privacy_gate.swift_problems(self.FILE, files[self.FILE]))
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.FILE, files[self.FILE]))
        self.assertEqual([], manifest_gate.ios_lock_problems({}))
        gone = dict(files)
        del gone[self.FILE]
        self.assertIn("missing", "\n".join(manifest_gate.ios_lock_problems(gone)))

    def test_the_key_is_the_secure_enclaves_alone(self):
        # the liaison's Q3 plant: a software key's form in app code, the token id dropped from the key it makes
        self.planted("the one key is the Secure Enclave's P-256 key", (
            ("kSecAttrKeySizeInBits: 256,\n                                           kSecAttrTokenID: kSecAttrTokenIDSecureEnclave,\n",
             "kSecAttrKeySizeInBits: 256,\n"),
            ("kSecAttrKeySizeInBits: 256", "kSecAttrKeySizeInBits: 384"),
            ("kSecAttrKeyTypeECSECPrimeRandom, kSecAttrTokenID: kSecAttrTokenIDSecureEnclave]",
             "kSecAttrKeyTypeECSECPrimeRandom]"),
            # each term on its own (the mutants on c8c63a1c): another token id, another key type
            ("        search[kSecReturnRef] = true\n", "        search[kSecReturnRef] = true\n        search[kSecAttrTokenID] = kSecAttrTokenIDSecureEnclave\n"),
            ("kSecAttrKeySizeInBits: 256,\n                                           kSecAttrTokenID: kSecAttrTokenIDSecureEnclave,",
             "kSecAttrKeySizeInBits: 256,\n                                           kSecAttrTokenID: kSecAttrLabel, kSecAttrLabel: kSecAttrTokenIDSecureEnclave,"),
            ("[kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeySizeInBits: 256,",
             "[kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits: 256,"),
            ("return SecKeyCreateRandomKey(attributes as CFDictionary, nil) != nil",
             "_ = SecKeyCreateRandomKey([kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom] as CFDictionary, nil)\n"
             "        return SecKeyCreateRandomKey(attributes as CFDictionary, nil) != nil")))

    def test_the_key_is_permanent_under_the_passcode_and_user_presence(self):
        self.planted("the key is permanent under the passcode and user presence", (
            ("[.privateKeyUsage, .userPresence]", "[.privateKeyUsage]"),
            ("kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly,", "kSecAttrAccessibleWhenUnlockedThisDeviceOnly,"),
            ("kSecAttrAccessControl: access]", "kSecAttrLabel: access]"),
            ("[kSecAttrIsPermanent: true, kSecAttrApplicationTag:", "[kSecAttrApplicationTag:")))

    def test_one_algorithm_checked_before_each_use(self):
        self.planted("every seal and open uses the one algorithm, checked before each use", (
            (".eciesEncryptionCofactorVariableIVX963SHA256AESGCM", ".eciesEncryptionCofactorX963SHA256AESGCM\n    static let other: SecKeyAlgorithm = .eciesEncryptionStandardX963SHA256AESGCM"),
            ("        guard SecKeyIsAlgorithmSupported(privateKey, .decrypt, StarLockAlgorithm.wrapping) else {\n            return nil\n        }\n", ""),
            ("SecKeyCreateEncryptedData(publicKey, StarLockAlgorithm.wrapping,", "SecKeyCreateEncryptedData(publicKey, .rsaEncryptionOAEPSHA256,"),
            # each term on its own: the other variant alone, a second algorithm beside it, a check that checks nothing
            (".eciesEncryptionCofactorVariableIVX963SHA256AESGCM", ".eciesEncryptionCofactorX963SHA256AESGCM"),
            ("    static let wrapping: SecKeyAlgorithm", "    static let standard: SecKeyAlgorithm = .eciesEncryptionStandardX963SHA256AESGCM\n    static let wrapping: SecKeyAlgorithm"),
            ("SecKeyIsAlgorithmSupported(privateKey, .decrypt, StarLockAlgorithm.wrapping)",
             "StarLockAlgorithm.wrapping.rawValue.length > 0")))

    def test_making_and_opening_refuse_the_main_thread(self):
        # the liaison's ruling b
        self.planted("making the key and opening the data key refuse the main thread, failing closed", (
            ("    func makeKey() -> Bool {\n        guard !Thread.isMainThread else {\n            return false\n        }\n",
             "    func makeKey() -> Bool {\n"),
            ("    func unwrap(_ wrapped: Data) -> Data? {\n        guard !Thread.isMainThread else {\n            return nil\n        }\n",
             "    func unwrap(_ wrapped: Data) -> Data? {\n"),
            ("guard !Thread.isMainThread else {\n            return false", "guard Thread.isMainThread || true else {\n            return false"),
            ("    func wrap(_ dataKey: Data) -> Data? {\n", "    func wrap(_ dataKey: Data) -> Data? {\n        _ = Thread.isMainThread\n"),
            ("    func delete() -> Bool {\n", "    func delete() async -> Bool {\n"),
            ("final class StarEnclaveLockKey: StarLockKeyProvider {", "@MainActor\nfinal class StarEnclaveLockKey: StarLockKeyProvider {")))

    def test_a_software_key_is_the_tests_alone(self):
        # the liaison's ruling d: SecKeyCreateRandomKey with no Enclave token only in StarLockKeysTests.swift
        for name in ("iosApp/StarAppTests/StarEncryptedFilesTests.swift", "iosApp/StarApp/ShellView.swift"):
            with self.subTest(name=name):
                files = self.files()
                files[name] = files[name] + "\nlet soft = SecKeyCreateRandomKey([kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom] as CFDictionary, nil)\n"
                self.assertIn(f"{name}: makes a key; a software key is StarLockKeysTests.swift's alone", "\n".join(manifest_gate.ios_lock_problems(files)))
        rule = "the software P-256 key is made once, in StarSoftwareLockKey, with no token"
        # R3's L1 on #282: a comment that names the token is no token
        files = self.files()
        name = "iosApp/StarAppTests/StarLockKeysTests.swift"
        files[name] = files[name].replace("        private(set) var privateKey: SecKey?\n",
                                          "        // never kSecAttrTokenID: this key is software\n        private(set) var privateKey: SecKey?\n", 1)
        self.assertNotIn(rule, "\n".join(manifest_gate.ios_lock_problems(files)))
        tests = "iosApp/StarAppTests/StarLockKeysTests.swift"
        for old, new in (("kSecAttrKeySizeInBits: 256]", "kSecAttrKeySizeInBits: 256, kSecAttrTokenID: kSecAttrTokenIDSecureEnclave]"),
                         ("                privateKey = SecKeyCreateRandomKey(attributes as CFDictionary, nil)\n",
                          "                privateKey = SecKeyCreateRandomKey(attributes as CFDictionary, nil)\n"
                          "                _ = SecKeyCreateRandomKey(attributes as CFDictionary, nil)\n")):
            with self.subTest(new=new):
                self.assertIn(rule, self.found(old, new, tests))

    def test_the_key_is_read_three_ways(self):
        # R3's M1 on #282: a Keychain that does not answer is never taken for no key, so no second key is made
        self.planted("the key is read three ways, and a key is made only when none is found", (
            # the mutant R3 asked for: unavailable treated as absent
            ("        case StarLockKeyRead.unavailable:\n            return false\n", "        case StarLockKeyRead.unavailable:\n            break\n"),
            ("        guard status == errSecSuccess, let found else {\n            return StarLockKeyRead.unavailable",
             "        guard status == errSecSuccess, let found else {\n            return StarLockKeyRead.absent"),
            ("        guard CFGetTypeID(found) == SecKeyGetTypeID() else {\n            return StarLockKeyRead.unavailable",
             "        guard CFGetTypeID(found) == SecKeyGetTypeID() else {\n            return StarLockKeyRead.absent"),
            ("        if status == errSecItemNotFound {\n            return StarLockKeyRead.absent", "        if status != errSecSuccess {\n            return StarLockKeyRead.absent"),
            # kept() not going through the mapping (the mutant run on 26277be9)
            ("        return StarEnclaveLockKey.reading(status, found)\n",
             "        return status == errSecSuccess ? StarEnclaveLockKey.reading(status, found) : StarLockKeyRead.absent\n"),
            ("    func wrap(_ dataKey: Data) -> Data? {\n        guard case StarLockKeyRead.found(let privateKey) = kept() else {\n            return nil\n        }\n",
             "    func wrap(_ dataKey: Data) -> Data? {\n        let privateKey = (try? XCTUnwrap(nil as SecKey?))!\n")))
        tests = self.files()["iosApp/StarAppTests/StarLockKeysTests.swift"]
        self.assertIn("func testOnlyNotFoundIsAbsent() throws {", tests)
        for status in ("errSecItemNotFound", "errSecInteractionNotAllowed", "errSecMissingEntitlement", "XCTAssertEqual(-34018, errSecMissingEntitlement)"):
            self.assertIn(status, tests)

    def test_the_key_is_found_by_its_one_tag(self):
        self.planted("the key is found by its one fixed tag", (
            ('"com.starucation.app.lock-key"', '"com.starucation.app.lock-key-2"'),
            ("kSecClass: kSecClassKey, kSecAttrApplicationTag: StarEnclaveLockKey.keyTag,", "kSecClass: kSecClassKey,")))

    def test_no_prompt_or_software_key_until_i5f3(self):
        self.planted("no prompt, software key or other protection here until I5f3", (
            ("        search[kSecReturnRef] = true\n", "        search[kSecReturnRef] = true\n        search[kSecUseAuthenticationUI] = kSecUseAuthenticationUIFail\n"),
            ("kSecAttrIsPermanent: true", "kSecAttrIsPermanent: false"),
            ("[.privateKeyUsage, .userPresence]", "[.privateKeyUsage, .biometryCurrentSet]")))

    def test_the_whole_file_is_pinned(self):
        for old, new in (("        let status = SecItemCopyMatching(search as CFDictionary, &found)\n", "        let status = errSecItemNotFound\n"),
                         ("final class StarEnclaveLockKey", "final class StarEnclaveLockkey")):
            with self.subTest(new=new):
                self.assertIn(self.PIN, self.found(old, new))
        text = self.files()[self.FILE]
        relaid = text.replace("    func delete() -> Bool {\n", "    func delete() -> Bool {  // the key goes\n", 1)
        self.assertNotEqual(text, relaid)
        self.assertEqual([], manifest_gate.ios_lock_problems({**self.files(), self.FILE: relaid}))

    def test_no_other_app_file_makes_or_names_a_key(self):
        # the liaison's Q3: the software key is the test target's alone; an app file that makes one fails
        app = "iosApp/StarApp/ShellView.swift"
        for line in ("let soft = SecKeyCreateRandomKey([:] as CFDictionary, nil)\n", "let kind = kSecClassKey\n",
                     "let again = StarEnclaveLockKey()\n", "let provider: StarLockKeyProvider? = nil\n",  # R3's L4 on #282
                     "let read: StarLockKeyRead? = nil\n"):
            with self.subTest(line=line):
                files = self.files()
                files[app] = files[app] + "\n" + line
                self.assertIn(f"{app}: makes or names a key", "\n".join(manifest_gate.ios_lock_problems(files)))
        # the tests may: the software key lives there
        tests = self.files()["iosApp/StarAppTests/StarLockKeysTests.swift"]
        self.assertIn("private final class StarSoftwareLockKey: StarLockKeyProvider", tests)
        self.assertNotIn("kSecAttrTokenIDSecureEnclave", tests.split("private final class StarSoftwareLockKey")[1].split("\n    }\n")[0])

    def test_the_tests_hold_the_terms(self):
        tests = self.files()["iosApp/StarAppTests/StarLockKeysTests.swift"]
        for name in ("testTheDataKeyRoundTrips", "testEachSealIsFresh", "testAnotherKeyOpensNothing", "testATamperedSealOpensNothing",
                     "testAKeyThatIsGoneOpensNothing", "testTheAlgorithmIsTheOneTheKeyTakes", "testTheEnclaveKeyIsTheEnclavesOrSealsNothing",
                     "testMakingAndOpeningRefuseTheMainThread", "testMakingAndOpeningWorkOffTheMainThread", "testOnlyNotFoundIsAbsent"):
            with self.subTest(name=name):
                self.assertIn(f"func {name}()", tests)
        for soft in ("XCTSkip", "XCTExpectFailure", "#if"):
            self.assertNotIn(soft, tests)
        # the liaison's rulings (3) and b: a made key is the Enclave's; the main thread is refused, a background one works
        self.assertIn("XCTAssertEqual(kSecAttrTokenIDSecureEnclave as String, keptTokenID())", tests)
        self.assertIn("@MainActor\n    func testMakingAndOpeningRefuseTheMainThread() {", tests)
        self.assertIn("await Task.detached { work() }.value", tests)
        # the software key seals and opens through the app's own code
        self.assertIn("StarEnclaveLockKey.sealing(dataKey, key)", tests)
        self.assertIn("StarEnclaveLockKey.opening(wrapped, key)", tests)

    def test_through_main(self):
        files = self.files()
        files[self.FILE] = files[self.FILE].replace("[.privateKeyUsage, .userPresence]", "[.privateKeyUsage]")
        code, out = run_main(manifest_gate, files)
        self.assertEqual(1, code, out)
        self.assertIn("the key is permanent under the passcode and user presence", out)

class D334ConfigRunTest(unittest.TestCase):
    """I6b (D-334, the liaison's conditions): the config update is wired and asks nothing in a build with no pinned keys;
    the process's one run is started at refresh alone; the graph reads the verified config at two places. Each planted
    change asserts its own rule's message."""

    UPDATE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosConfigUpdate.kt"
    GRAPH = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"
    OTHER = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosOfflineStore.kt"
    RUN = "the process's one config run is the unpinned update, started at refresh alone on its background scope"
    READS = "the update-required read and the demo come from the verified config alone"

    def kotlin(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith("shared/src/") and "Main/" in common.rel(p) and common.rel(p).endswith(".kt")}

    def found(self, files):
        return "\n".join(manifest_gate.ios_config_run_problems(files))

    def planted(self, name, rule, pairs):
        for old, new in pairs:
            with self.subTest(name=name, new=new):
                files = self.kotlin()
                self.assertEqual(1, files[name].count(old), old)
                files[name] = files[name].replace(old, new)
                self.assertIn(rule, self.found(files))

    def added(self, name, line, rule):
        with self.subTest(name=name, line=line):
            files = self.kotlin()
            files[name] = files.get(name, "package com.starucation.core.ios\n") + "\n" + line + "\n"
            self.assertIn(f"{name}: {rule}", self.found(files))

    def test_the_real_files_pass(self):
        self.assertEqual([], manifest_gate.ios_config_run_problems(self.kotlin()))
        swift = {common.rel(p): common.read_text(p) for p in common.tracked_files()
                 if common.rel(p).startswith("iosApp/") and common.rel(p).endswith(".swift")}
        self.assertEqual([], manifest_gate.ios_config_swift_problems(swift))
        self.assertEqual([], manifest_gate.ios_cover_problems({k: v for k, v in swift.items() if k.startswith("iosApp/StarApp/")}))

    def test_the_apps_run_is_the_unpinned_update_started_at_refresh_alone(self):
        self.planted(self.UPDATE, self.RUN, (
            ("IosConfigRun({ IosConfigUpdate.unpinned() })",
             'IosConfigRun({ IosConfigUpdate.create(StarCoreBridge.transport(), ApiHost.production, "0.1.0", null, Refuse) })'),
            ("IosConfigUpdate(store = null, updater = null, nowMillis = ::systemNowMillis)",
             "IosConfigUpdate(store = IosConfigStore.inApplicationSupport(), updater = null, nowMillis = ::systemNowMillis)"),
            ("return scope.async { update.runIfDue() }", "return scope.async { update.runIfDue() }.also { kotlinx.coroutines.runBlocking { it.await() } }"),
            ("private val scope = CoroutineScope(SupervisorJob() + background)",
             "private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)"),
            ("    background: CoroutineDispatcher = Dispatchers.Default,\n", "    background: CoroutineDispatcher = Dispatchers.Main,\n"),
            # off the pinned background without naming the main thread
            ("    background: CoroutineDispatcher = Dispatchers.Default,\n", "    background: CoroutineDispatcher = Dispatchers.IO,\n"),
            ("private val scope = CoroutineScope(SupervisorJob() + background)",
             'private val scope = CoroutineScope(SupervisorJob() + newSingleThreadContext("config"))')))

    def test_the_graph_reads_the_verified_config_alone(self):
        self.planted(self.GRAPH, self.READS, (
            ("val min = config.verified()?.config?.minAppVersionIos ?: return false", 'val min = AppVersion.parse("9.0.0")'),
            ("checkNotNull(config.verified()?.demo ?: bundledDemo)", "checkNotNull(bundledDemo)"),
            ("val offersDemo: Boolean get() = bundledDemo != null",
             "val offersDemo: Boolean get() = (config.verified()?.demo ?: bundledDemo) != null"),
            ("internal val config: IosConfigRun = IosConfig.run,", "internal val config: IosConfigRun = IosConfigRun({ IosConfigUpdate.unpinned() }),")))

    def test_no_ios_file_names_the_keys_or_makes_another_update(self):
        apple = "shared/src/appleMain/kotlin/com/starucation/core/platform/Keys.kt"
        for name in (self.OTHER, self.GRAPH, apple):
            self.added(name, 'val pinned = com.starucation.core.update.PinnedKeys("prod", emptyMap())', "names the pinned keys")
        self.added(self.OTHER, 'fun early() = IosConfigUpdate.create(StarCoreBridge.transport(), ApiHost.production, "0", null, Refuse)',
                   "makes a config update with keys")
        self.added(self.OTHER, "fun second() = IosConfigRun({ IosConfigUpdate.unpinned() })", "makes a config update or run")
        self.added(self.OTHER, "fun third() = IosConfigUpdate.unpinned().let { IosConfigUpdate(null, null, { 0L }) }",
                   "makes a config update or run")
        self.added(self.OTHER, "suspend fun now(u: IosConfigUpdate) = u.runIfDue()", "runs the config update")
        # inside the update's own file: the shared run made with create, or a second run
        self.planted(self.UPDATE, "makes a config update with keys", (
            ("IosConfigRun({ IosConfigUpdate.unpinned() })",
             'IosConfigRun({ create(StarCoreBridge.transport(), ApiHost.production, "0.1.0", null, Refuse) })'),))
        self.planted(self.UPDATE, "runs the config update", (
            ("    fun verified(): IosConfigUpdate.VerifiedConfig? = update.verified()\n",
             "    fun verified(): IosConfigUpdate.VerifiedConfig? = update.verified()\n    suspend fun again() = update.runIfDue()\n"),))
        # a second refresh, a store made outside its one home, or the home named outside create
        self.added(self.OTHER, "fun again() = IosConfig.run.refresh()", "names refresh")
        # R3's m10 on #286: another iOS file reading the verified config, and a third read in the graph
        self.added("shared/src/iosMain/kotlin/com/starucation/core/ios/IosEarly.kt",
                   "fun minNow() = IosConfig.run.verified()?.config?.minAppVersionIos", "reads the verified config")
        self.added(self.GRAPH, "fun minNow() = config.verified()?.config?.minAppVersionIos", "reads the verified config")
        self.added(self.OTHER, "fun store() = IosConfigStore(kotlinx.io.files.Path(\"x\"))", "makes the config store")
        self.added(self.OTHER, "fun store() = IosConfigStore.inApplicationSupport()", "makes the config store")
        self.planted(self.UPDATE, "makes the config store", (
            ("    val run: IosConfigRun = IosConfigRun({ IosConfigUpdate.unpinned() })\n",
             "    val run: IosConfigRun = IosConfigRun({ IosConfigUpdate.unpinned() })\n    val kept = IosConfigStore.inApplicationSupport()\n"),))
        # commonMain's ConfigUpdater is the shared core's (Android's too): not read
        files = self.kotlin()
        self.assertIn("PinnedKeys", files["shared/src/commonMain/kotlin/com/starucation/core/update/ConfigUpdater.kt"])

    def swift(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith("iosApp/") and common.rel(p).endswith(".swift")}

    def test_starapp_asks_twice_and_no_other_swift_file_asks(self):
        app = manifest_gate.IOS_APP
        rule = "the config run is asked at the process start and at each return to the foreground, once each"
        for old, new in (("        _ = IosConfig.shared.refresh()\n    }\n", "    }\n"),
                         ("            if next == .active {\n", "            if next != .background {\n"),
                         # a call in another form, and the name held for a later call
                         ("        _ = IosConfig.shared.refresh()\n    }\n", "        IosConfig.shared.run.refresh()\n    }\n"),
                         ("        _ = IosConfig.shared.refresh()\n    }\n",
                          "        _ = IosConfig.shared.refresh()\n        let later = IosConfig.shared.refresh\n    }\n"),
                         ("            if next == .active {\n                _ = IosConfig.shared.refresh()\n",
                          "            if next == .active {\n                _ = IosConfig.shared.refresh()\n                _ = IosConfig.shared.refresh()\n")):
            with self.subTest(new=new):
                files = self.swift()
                self.assertEqual(1, files[app].count(old), old)
                files[app] = files[app].replace(old, new)
                self.assertIn(rule, "\n".join(manifest_gate.ios_config_swift_problems(files)))
                # and the scene's pin (D-321's rule, now holding the two calls) fails with it
                self.assertIn("exactly as pinned", "\n".join(manifest_gate.ios_cover_problems(
                    {k: v for k, v in files.items() if k.startswith("iosApp/StarApp/")})))
        for name, line in (("iosApp/StarApp/StarAppState.swift", "let early = IosConfig.shared.refresh()"),
                           ("iosApp/StarApp/ShellView.swift", "let seen = IosConfig.shared.run.verified()"),
                           ("iosApp/StarAppTests/StarAppTests.swift", "let early = IosConfig.shared.refresh()")):
            with self.subTest(name=name):
                files = self.swift()
                files[name] = files[name] + "\n" + line + "\n"
                self.assertIn(f"{name}: runs or reads the config update", "\n".join(manifest_gate.ios_config_swift_problems(files)))
        self.assertIn('XCTAssertEqual(2, run.asked(), "the process start and the first activation, once each")',
                      self.swift()["iosApp/StarAppTests/StarAppTests.swift"])
        # the one SDK label allowance: its exact text, in StarApp.swift alone. The same text in another file, or the label
        # on another value or another call in StarApp.swift, is refused
        probe = "\nstruct Probe: View { var body: some View { EmptyView().onChange(of: phase) { _ in } } }\n"
        for name, text in (("iosApp/StarApp/ShellView.swift", self.swift()["iosApp/StarApp/ShellView.swift"] + probe),
                           (app, self.swift()[app].replace(".onChange(of: phase)", ".onChange(of: self.phase)")),
                           (app, self.swift()[app].replace(".onChange(of: phase)", ".onChange(of: phase, perform: nil)")),
                           (app, self.swift()[app] + "\nlet probe = [1].firstIndex(of: 1)\n"),
                           (app, self.swift()[app].replace(".onChange(of: phase)", ".onReceive(of: phase)"))):
            with self.subTest(name=name, text=text[-80:]):
                self.assertTrue(any("a Swift name outside the closed list: of " in p
                                    for p in privacy_gate.swift_allowlist_problems(name, text)), name)
        self.assertEqual([], privacy_gate.swift_allowlist_problems(app, self.swift()[app]))

    def test_the_tests_hold_the_terms(self):
        tests = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosConfigRunTest.kt")
        for name in ("everyGraphSharesTheProcesssOneRunAndItsOneUpdate", "aLaunchAsksTwiceAndRunsOnce","theAppsOwnRunHasNoKeysAsksNothingAndUsesNothingStored",
                     "withNoPinnedKeysTheRunReachesTheUpdateAndTheFetchIsNeverCalled",
                     "aSecondRunWhileOneIsGoingAsksNothingAndTheCallerNeverWaits",
                     "aVerifiedConfigAsksForANewerAppAndGivesItsDemo", "aVerifiedConfigForThisVersionAsksNothing",
                     "aStoreHoldingNoneGivesTheBundledDemoAndFalse", "aDamagedConfigGivesTheBundledDemoAndFalse",
                     "aRefusedConfigGivesTheBundledDemoAndFalse", "aVerifiedConfigWhoseDemoDoesNotParseGivesTheBundledDemo",
                     "aRunWhileADemoIsOpenChangesNothingItShows"):
            self.assertIn(f"fun {name}()", tests)
        self.assertIn('assertTrue(sent.isEmpty(), "no pinned keys: no request")', tests)
        self.assertIn("import kotlinx.coroutines.CompletableDeferred\n", tests)
        # D-334's known difference: offersDemo counts the bundled copy alone, and the bundled copy parses (D-345's test)
        state = common.read_text(common.ROOT / "iosApp/StarAppTests/StarAppStateTests.swift")
        self.assertIn('XCTAssertTrue(app.model.demoEnabled, "the bundled demo-v1.json does not parse")', state)


class D336IosRecordTest(unittest.TestCase):
    """I18a (D-336, the liaison's terms): the iOS security record cites only decisions that were taken, and states
    evidence without a claim of certification. Each plant asserts its own message."""

    MASVS, SECURITY, DEVICE = "docs/MASVS.md", "docs/SECURITY.md", "docs/DEVICE-ROUND.md"

    def docs(self):
        return {r: common.read_text(common.ROOT / r) for r in manifest_gate.IOS_RECORD_FILES}

    def found(self, docs):
        return "\n".join(manifest_gate.ios_record_problems(docs))

    def test_the_real_record_passes(self):
        self.assertEqual([], manifest_gate.ios_record_problems(self.docs()))
        masvs = manifest_gate._ios_record_section(self.docs()[self.MASVS], "iOS (M8)")
        self.assertEqual(24, len([r for r in masvs.splitlines() if r.startswith("| MASVS-")]))
        self.assertIn("53173348785", masvs)  # the run of record is named
        self.assertIn("53279152110", masvs)  # D-358: I8b's run of record is named too

    def test_a_row_that_cites_no_decision_or_an_unknown_one_is_found(self):
        for name, old, new, rule in (
                # a missing decision: a MASVS row, a SECURITY row and a device item with none
                (self.MASVS, "| MASVS-CODE-3 | Met | The shared core's dependencies are locked (`shared/gradle.lockfile`, D-305); the app uses no Swift package (D-318's project pin). |",
                 "| MASVS-CODE-3 | Met | The shared core's dependencies are locked (`shared/gradle.lockfile`); the app uses no Swift package. |", "cites no decision"),
                (self.SECURITY, "| D-305, D-318 |", "| the closed lists |", "cites no decision"),
                (self.DEVICE, "### 7.1 A focused field's keyboard in the snapshot (D-327; #272 review Z-L1, Unverified)",
                 "### 7.1 A focused field's keyboard in the snapshot (#272 review Z-L1, Unverified)", "cites no decision"),
                # an unknown decision, in each file
                (self.MASVS, "the app uses no Swift package (D-318's project pin). |", "the app uses no Swift package (D-999's project pin). |", "cites D-999, which is no row"),
                # a decision DECISIONS.md names in passing but has no row for
                (self.MASVS, "the app uses no Swift package (D-318's project pin). |", "the app uses no Swift package (D-222's project pin). |", "cites D-222, which is no row"),
                (self.SECURITY, "| D-305, D-318 |", "| D-305, D-998 |", "cites D-998, which is no row"),
                (self.DEVICE, "### 7.7 The Keychain is cleared after a reinstall (D-324, Unverified)",
                 "### 7.7 The Keychain is cleared after a reinstall (D-997, Unverified)", "cites D-997, which is no row")):
            with self.subTest(name=name, new=new):
                docs = self.docs()
                self.assertEqual(1, docs[name].count(old), old)
                docs[name] = docs[name].replace(old, new)
                self.assertIn(f"{name}: ", self.found(docs))
                self.assertIn(rule, self.found(docs))

    def test_the_plant_decision_is_named_but_has_no_row(self):
        decisions = self.docs()["docs/DECISIONS.md"]
        self.assertIn("D-222", decisions)
        self.assertNotIn("| D-222 |", decisions)

    def test_a_row_is_exempt_by_its_status_cell_alone(self):
        # R3's M1 on #289: a row's shape never exempts it from citing a decision
        code3 = "| MASVS-CODE-3 | Met | The shared core's dependencies are locked (`shared/gradle.lockfile`, D-305); the app uses no Swift package (D-318's project pin). |"
        for name, line in (
                (self.MASVS, "| **MASVS-CODE-9** | Met | A bold first cell, no decision. |"),
                (self.SECURITY, "| Platform rules | Something held by nothing. | none |"),
                (self.MASVS, "| MASVS-CODE-9 | Met | Its text names GAP-4 but cites no decision. |"),
                (self.MASVS, "| MASVS-CODE-9 | Met | A stray status cell, no decision. | Not yet |"),
                # R3's N1 on #289: GitHub renders these as rows too
                (self.MASVS, "MASVS-CODE-9 | Met | No leading pipe, no decision. |"),
                (self.MASVS, "  | MASVS-CODE-9 | Met | Indented, no decision. |")):
            with self.subTest(name=name, line=line):
                docs = self.docs()
                anchor = code3 if name == self.MASVS else "| Code | The project, its Info.plist keys"
                self.assertEqual(1, docs[name].count(anchor))
                docs[name] = docs[name].replace(anchor, line + "\n" + anchor)
                self.assertIn("cites no decision", self.found(docs))
        # the real exempt rows stay exempt: Not yet, Gap (info), and a Gap naming an Android GAP-n
        masvs = manifest_gate._ios_record_section(self.docs()[self.MASVS], "iOS (M8)")
        for row in ("| MASVS-AUTH-3 | Not yet |", "| MASVS-RESILIENCE-1 | Gap (info) |", "| MASVS-NETWORK-2 | Gap | No certificate pinning"):
            self.assertIn(row, masvs)

    def test_a_claim_of_certification_is_found_and_plain_evidence_is_not(self):
        for name, line in ((self.MASVS, "The iOS app is MASVS certified."), (self.MASVS, "This build passes MASVS L2."),
                           (self.MASVS, "The app meets MASVS L2."), (self.SECURITY, "The app complies with MASVS."),
                           (self.MASVS, "The app meets the MASVS L2 profile."),
                           (self.DEVICE, "The app conforms to MASVS."),
                           (self.SECURITY, "The app is compliant with MASVS."), (self.DEVICE, "Compliance is confirmed here.")):
            with self.subTest(name=name, line=line):
                docs = self.docs()
                head = {self.MASVS: "## iOS (M8): the iOS app's record beside the Android one (D-336)\n",
                        self.SECURITY: "## iOS (M8, D-336)\n",
                        self.DEVICE: "## 7. iPhone and iPad: the app switcher's cover (D-327)\n"}[name]
                self.assertEqual(1, docs[name].count(head))
                docs[name] = docs[name].replace(head, head + "\n" + line + "\n")
                self.assertIn(f"{name}: the iOS section claims a certification", self.found(docs))
        self.assertIn("No certificate pinning", self.docs()[self.MASVS])  # a certificate is no certification

    def test_a_missing_section_is_found(self):
        docs = self.docs()
        docs[self.SECURITY] = docs[self.SECURITY].replace("## iOS (M8, D-336)", "## Apple")
        self.assertIn(f"{self.SECURITY}: the iOS section is missing", self.found(docs))


class D337MovedSessionTest(unittest.TestCase):
    """I8s1 (D-337): the session code moved into the shared core stays out of the app's Swift, whose closed core-name
    lists are unchanged, and the moved code is held by its tests on both targets."""

    def test_the_app_swift_may_not_name_the_moved_code(self):
        for line in ("let saves = SessionSaves(lock: PlatformLockKt.platformLock())",
                     "let tells = ProcessWindowTells()",
                     "let seal: SessionSeal? = nil",
                     "let s = SavedSessionKt.parseSavedSession(text: \"\", host: ApiHost.companion.production)"):
            with self.subTest(line=line):
                text = "import StarCore\n\nfunc probe() {\n    " + line + "\n}\n"
                found = privacy_gate.swift_allowlist_problems("iosApp/StarApp/ShellView.swift", text)
                self.assertTrue(any("a Swift name outside the closed list" in p for p in found), found)

    def test_the_moved_code_and_its_tests_are_where_the_record_says(self):
        core = "shared/src/commonMain/kotlin/com/starucation/core/session/"
        for name, terms in (("SessionSaves.kt", ("class SessionSaves(private val lock: PlatformLock) {",
                                                 "@Volatile private var ended: Set<String> = emptySet()")),
                            ("ProcessWindowTells.kt", ("class ProcessWindowTells : WindowTells {",)),
                            ("SavedSession.kt", ("fun parseSavedSession(text: String, host: ApiHost): SchoolSession? = try {",))):
            text = common.read_text(common.ROOT / (core + name))
            for t in terms:
                self.assertIn(t, text)
        shim = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/SessionMoved.kt")
        for t in ("internal typealias ProcessWindowTells = com.starucation.core.session.ProcessWindowTells",
                  "internal typealias SessionSaves = com.starucation.core.session.SessionSaves",
                  "internal fun SessionSaves(lock: ReentrantLock): SessionSaves = com.starucation.core.session.SessionSaves(",
                  "override fun <T> withLock(block: () -> T): T = lock.withLock(block)"):
            self.assertIn(t, shim)
        # Android's own tests stay where they were, and the moved code is also run on both targets
        self.assertTrue((common.ROOT / "androidApp/src/test/java/com/starucation/app/SessionSavesTest.kt").exists())
        moved = common.read_text(common.ROOT / "shared/src/commonTest/kotlin/com/starucation/core/session/MovedSessionTest.kt")
        for name in ("aSaveAfterTheWipeOfItsSessionWritesNothing", "aReadThatSpansAWholeStoreWipeIsNotCountedLive",
                     "aSavedSessionReadsBackInTheShapeAndroidWritesIt", "theProcessTellsKeepAFewEndsNewestLast"):
            self.assertIn(f"fun {name}()", moved)


class D339RequestHoldTest(unittest.TestCase):
    """I8b1a (D-339, the liaison's rulings): no request leaves an iOS build until the owner says yes. Each plant asserts
    its own rule's message."""

    HELD = manifest_gate.IOS_REQUESTS_FILE
    BRIDGE = manifest_gate.IOS_BRIDGE_FILE
    GRAPH = manifest_gate.IOS_GRAPH_FILE
    OTHER = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosOfflineStore.kt"
    SWIFT = "iosApp/StarApp/StarAppState.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if (common.rel(p).startswith("shared/src/") and "Main/" in common.rel(p) and common.rel(p).endswith(".kt"))
                or (common.rel(p).startswith("iosApp/") and common.rel(p).endswith(".swift"))}

    def found(self, files):
        return "\n".join(manifest_gate.ios_request_hold_problems(files))

    def planted(self, name, old, new, rule):
        with self.subTest(name=name, new=new):
            files = self.files()
            if old is None:
                files[name] = files.get(name, "package com.starucation.core.ios\n") + "\n" + new + "\n"
            else:
                self.assertEqual(1, files[name].count(old), old)
                files[name] = files[name].replace(old, new)
            self.assertIn(rule, self.found(files))

    def test_the_real_files_pass(self):
        self.assertEqual([], manifest_gate.ios_request_hold_problems(self.files()))

    def test_the_switch_stays_off_and_the_held_transport_sends_nothing(self):
        rule = "requests are held, by the one constant set to false and the transport that opens nothing"
        for old, new in (("const val IOS_REQUESTS_ALLOWED = false", "const val IOS_REQUESTS_ALLOWED = true"),
                         ("const val IOS_REQUESTS_ALLOWED = false", "val IOS_REQUESTS_ALLOWED = false"),
                         ("const val IOS_REQUESTS_ALLOWED = false", "const val IOS_REQUESTS_ALLOWED = !true"),
                         ("= throw NetworkUnavailable()", "= KtorTransport(KeepNothingDarwin).execute(request)")):
            self.planted(self.HELD, old, new, rule)

    def test_the_choke_point_and_the_graphs_default_hold(self):
        self.planted(self.BRIDGE, "when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }",
                     "KtorTransport(KeepNothingDarwin)", "transport() is the one choke point")
        self.planted(self.BRIDGE, "false -> HeldTransport }", "false -> KtorTransport(KeepNothingDarwin) }", "transport() is the one choke point")
        self.planted(self.GRAPH, "{ StarCoreBridge.transport() },", "{ KtorTransport(KeepNothingDarwin) },",
                     "the graph's default transport is StarCoreBridge.transport()")

    def test_no_other_transport_read_of_the_switch_or_swift_name(self):
        self.planted(self.OTHER, None, "internal object Leaky : HttpTransport { override suspend fun execute(request: HttpRequest): HttpResponse = TODO() }",
                     "makes a transport of its own")
        self.planted(self.GRAPH, None, "private val leak = object : HttpTransport { override suspend fun execute(request: HttpRequest): HttpResponse = TODO() }",
                     "makes a transport of its own")
        self.planted(self.HELD, None, "internal class Second(val x: Int) : Foo, HttpTransport { }", "makes a transport of its own")
        # R3's L1 on #294: a delegation, a where clause, and HttpTransport under another name
        self.planted(self.OTHER, None, "internal class Passing(private val t: HttpTransport) : HttpTransport by t",
                     "makes a transport of its own")
        self.planted(self.OTHER, None, "internal class Passing(private val t: HttpTransport) : Foo, HttpTransport by t { }",
                     "makes a transport of its own")
        self.planted(self.OTHER, None, "internal class Typed<T>(val t: T) : HttpTransport where T : Any { }",
                     "makes a transport of its own")
        alias = "names HttpTransport by another name"
        for line in ("typealias Wire = HttpTransport", "internal typealias Wire = com.starucation.core.net.HttpTransport",
                     "import com.starucation.core.net.HttpTransport as Wire"):
            self.planted(self.OTHER, None, line + "\ninternal object Leaky : Wire { }", alias)
        # R3's N1 on #294: a sub-interface (refused where it is declared, whatever implements it) and a generic class
        for line in ("internal interface Wire : HttpTransport\ninternal object Leaky : Wire { }",
                     "internal fun interface Wire2 : HttpTransport",
                     "internal interface Wire3 : Foo, com.starucation.core.net.HttpTransport { }",
                     "internal class G<T> : HttpTransport where T : Any { }",
                     "internal class G2<T : List<Int>> : HttpTransport { }",
                     "internal object Named : HttpTransport"):
            self.planted(self.OTHER, None, line, "makes a transport of its own")
        files = self.files()
        files[self.OTHER] += ("\nimport com.starucation.core.net.HttpTransport\nprivate fun pass(t: HttpTransport) = t\n"
                              "internal class Box<T : Any>(val t: T) : Comparable<Box<T>> { }\n"
                              "internal interface Plain : Comparable<Plain> where Plain : Any\n"
                              "internal class Holder<T>(val t: HttpTransport) { }\n")
        self.assertEqual([], manifest_gate.ios_request_hold_problems(files))
        self.planted(self.OTHER, None, "val allowed = IOS_REQUESTS_ALLOWED", "names IOS_REQUESTS_ALLOWED 1 time(s)")
        self.planted(self.OTHER, None, "fun early() = StarCoreBridge.transport()", "calls StarCoreBridge.transport() 1 time(s)")
        self.planted(self.SWIFT, None, "let early = StarCoreBridge.shared.transport()", "names the transport or the hold switch")
        self.planted(self.SWIFT, None, "let on = IosRequestsKt.IOS_REQUESTS_ALLOWED", "names the transport or the hold switch")

    def test_the_tests_hold_the_terms(self):
        tests = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosRequestHoldTest.kt")
        for name in ("theSwitchIsOffAndTheAppsTransportIsTheHeldOne", "theHeldTransportSendsNothingAndAnswersNoNetwork",
                     "aSignInOverTheGraphsOwnDefaultIsRefusedAsOffline", "aFakeTransportStillReachesTheGraphThroughItsParameter"):
            self.assertIn(f"fun {name}()", tests)


class D403SealedFlagTest(unittest.TestCase):
    """D-403: the graph's sealed flag on Android. Each plant is one of the two faults R3 found, or a neighbour."""

    GRAPH = manifest_gate.ANDROID_GRAPH_FILE
    STORES = manifest_gate.ANDROID_LOCK_STORES_FILE
    RULE = "the sealed flag is set from the store only by a save"

    def files(self):
        return {name: common.read_text(common.ROOT / name) for name in (self.GRAPH, self.STORES)}

    def problems(self, files):
        return "\n".join(manifest_gate.android_sealed_problems(files))

    def test_the_real_files_pass(self):
        self.assertEqual("", self.problems(self.files()))

    def test_each_fault_is_found(self):
        for name, *plant in (
                # L1: the start's flag read and set outside the account lock, as before D-403
                (self.GRAPH,
                 "        accountLock.withLock {\n            if (session != null && claimable(session.token)) "
                 "sessionLock.resealIfNeeded(session, ::saveSession)\n            sessionLock.savedSealed =\n",
                 "        if (session != null) accountLock.withLock { if (claimable(session.token)) "
                 "sessionLock.resealIfNeeded(session, ::saveSession) }\n        run {\n            sessionLock.savedSealed =\n"),
                # the save's flag set before its write landed, moved there
                (self.GRAPH, "                sessionStore.write(SESSIONS, stored)\n",
                 "                sessionLock.savedSealed = sessionLock.lock.isSealed(stored)\n                sessionStore.write(SESSIONS, stored)\n",
                 "                sessionLock.savedSealed = sessionLock.lock.isSealed(stored)\n            } catch",
                 "            } catch"),
                # the save's flag gone
                (self.GRAPH, "                sessionLock.savedSealed = sessionLock.lock.isSealed(stored)\n            } catch",
                 "            } catch"),
                # a third setter in the graph
                (self.GRAPH, "    override fun saveSession(s: SchoolSession) {\n",
                 "    fun sealNow() { sessionLock.savedSealed = true }\n\n    override fun saveSession(s: SchoolSession) {\n"),
                # R3's M1: the start's flag read that throws answers "not sealed", as before the fix
                (self.GRAPH, "isSealed) == true }.getOrDefault(true)", "isSealed) }.getOrNull() == true"),
                # L2: an unreadable lock store answers "not sealed", as before D-403
                (self.STORES, ".getOrDefault(true)", ".getOrDefault(false)"),
                # R3's M2: the save's clear after its delete dropped
                (self.GRAPH, "                sessionLock.savedSealed = false\n                sessionStore.delete(AppLockStores.SESSION_KEY)\n",
                 "                sessionStore.delete(AppLockStores.SESSION_KEY)\n"),
                # the test seam reached from main code
                (self.STORES, "    override fun sessionLive(token: String)",
                 "    fun queued(graph: AppGraph) = graph.accountLockQueuedForTest(Thread.currentThread())\n\n"
                 "    override fun sessionLive(token: String)"),
                # a second copy of sealsSession's line: each pin is found exactly once
                (self.STORES, "    override fun sessionLive(token: String)",
                 "    private val spare = object { override fun sealsSession(): Boolean = savedSealed && runCatching { lock.active() }"
                 ".getOrDefault(true) }\n\n    override fun sessionLive(token: String)"),
                # AppLockStores setting the flag true
                (self.STORES, "        if (!on) savedSealed = false\n", "        savedSealed = !on\n")):
            with self.subTest(old=plant[0]):
                files = self.files()
                for one, other in zip(plant[::2], plant[1::2]):
                    self.assertEqual(1, files[name].count(one), one)
                    files[name] = files[name].replace(one, other)
                self.assertIn(self.RULE, self.problems(files))


class D402LockActiveTest(unittest.TestCase):
    """D-402: Android's lock flag, read without the layer's lock, is kept only through the generation compare. Each plant
    is a mutant the liaison asked for (the flag cached without the compare) or one of its neighbours."""

    NAME = manifest_gate.ANDROID_LOCK_LAYER_FILE
    RULE = "the lock flag is kept only through the generation compare"

    def text(self):
        return common.read_text(common.ROOT / self.NAME)

    def problems(self, text):
        return "\n".join(manifest_gate.android_lock_active_problems({self.NAME: text}))

    def test_the_real_file_passes(self):
        self.assertEqual("", self.problems(self.text()))

    def test_each_mutant_is_found(self):
        for plant in (
                # the liaison's mutant: cached without the compare
                ("        if (activeKnown.compareAndSet(seen, Known(seen.generation, stored))) return stored\n"
                 "        return activeKnown.get().active ?: stored\n",
                 "        activeKnown.set(Known(seen.generation, stored))\n        return stored\n"),
                # the raced read's own answer in place of the newer one
                ("        return activeKnown.get().active ?: stored\n", "        return stored\n"),
                # a turn-on or turn-off that does not move the generation
                ("Known(it.generation + 1, active)", "Known(it.generation, active)"),
                # the flag set before the write landed, or not at all
                ("        knownNow(true)\n        replaceKey(key)\n", "        replaceKey(key)\n"),
                ("        val key = ByteArray(KEY_BYTES).also(random::nextBytes)\n",
                 "        val key = ByteArray(KEY_BYTES).also(random::nextBytes)\n        knownNow(true)\n"),
                ("        entries.delete(WRAPPED)\n        knownNow(false)\n", "        knownNow(false)\n        entries.delete(WRAPPED)\n"),
                # the turn-on's flag moved ahead of its write, the count kept
                ("        var stored = false\n", "        knownNow(true)\n        var stored = false\n", "        knownNow(true)\n        replaceKey(key)\n",
                 "        replaceKey(key)\n"),
                # another writer of the flag
                ("    fun supported(): Boolean = keys.supported()\n",
                 "    fun supported(): Boolean = keys.supported()\n    fun forgetKnown() = activeKnown.set(Known(0, null))\n")):
            with self.subTest(plant=plant[0]):
                text = self.text()
                for one, other in zip(plant[::2], plant[1::2]):
                    self.assertEqual(1, text.count(one), one)
                    text = text.replace(one, other)
                self.assertIn(self.RULE, self.problems(text))


class D400SessionLockTest(unittest.TestCase):
    """I5f2b1 (D-400, the liaison's rulings and R3's design review): the app lock's SessionLock on iOS. Each plant
    asserts its own rule's message; the planted conditions are also the mutants the liaison asked for (1 to 5 and 7)."""

    LOCK = manifest_gate.IOS_SESSION_LOCK_FILE
    STORE = manifest_gate.IOS_SESSION_STORE_FILE
    RUN = manifest_gate.IOS_SESSIONS_FILE
    GRAPH = manifest_gate.IOS_GRAPH_FILE
    OFFLINE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosOfflineStore.kt"
    REQUESTS = manifest_gate.IOS_REQUESTS_FILE
    FILES_SWIFT = "iosApp/StarApp/Platform/EncryptedFiles.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if (common.rel(p).startswith("shared/src/ios") and common.rel(p).endswith(".kt"))
                or (common.rel(p).startswith("iosApp/") and common.rel(p).endswith(".swift"))}

    def all_problems(self, files):
        kotlin = {n: t for n, t in files.items() if n.startswith("shared/src/") and "Main/" in n}
        return "\n".join(manifest_gate.ios_session_lock_problems(files) + manifest_gate.ios_session_store_problems(files)
                         + manifest_gate.ios_lock_call_site_problems(kotlin))

    def planted(self, name, old, new, rule, files=None):
        with self.subTest(name=name, old=old, new=new):
            files = dict(files or self.files())
            if old is None:
                files[name] = files[name] + "\n" + new + "\n"
            else:
                self.assertEqual(1, files[name].count(old), old)
                files[name] = files[name].replace(old, new)
            self.assertIn(rule, self.all_problems(files))

    def test_the_real_files_pass(self):
        self.assertEqual("", self.all_problems(self.files()))
        self.assertEqual([], manifest_gate.lock_parity_problems(self.parity()))

    def test_each_condition_keeps_its_lines(self):
        rule = "the app lock keeps D-333's conditions as written"
        for name, old, new in (
                # (1) the seal: a stable unsupported only, the open key's seal, one hold, nothing written on a failure
                (self.LOCK, "private fun wanted(role: Role): Boolean = choice.lockOn(role)",
                 "private fun wanted(role: Role): Boolean = choice.lockOn(role) && layer != null"),
                (self.LOCK, "val layer = layer ?: return@withLock null", "val layer = layer ?: return@withLock StoredSession(text, sealed = false)"),
                (self.LOCK, "val sealed = if (layer.isOpen()) layer.sealWords(entry, text) else null",
                 "val sealed = layer.sealWords(entry, text)"),
                (self.LOCK, "return@withLock fresh?.let { StoredSession(it, sealed = true) }",
                 "return@withLock StoredSession(fresh ?: text, sealed = fresh != null)"),
                (self.LOCK, "        if (wasActive) clearOfflineCopy()\n", "\n"),
                # (2) the copy; R3's extra mutant: copyFromStore gives the raw value while active
                (self.LOCK, "if (layer != null && layer.holdsWrappedKey()) layer.sealWords(entry, value) else value",
                 "layer?.sealWords(entry, value) ?: value"),
                (self.LOCK, "            layer?.holdsWrappedKey() == true -> null\n", "            layer?.holdsWrappedKey() == true -> raw\n"),
                (self.OFFLINE, "entries.found(COPY + name)?.let { seal.copyFromStore(COPY + name, it) }", "entries.found(COPY + name)"),
                (self.OFFLINE, "val kept = seal.copyToStore(COPY + name, value)", "val kept = value"),
                # (3) the locked session
                (self.STORE, "if (!seal.isSealed(raw) || seal.keyOpen()) return@withLock null", "if (!seal.isSealed(raw)) return@withLock null"),
                (self.STORE, "info?.getOrNull(1)?.toLongOrNull() ?: 0L", "info?.getOrNull(1)?.toLongOrNull() ?: Long.MAX_VALUE"),
                # (4) the forget paths: another token's session left
                (self.STORE, "        if (stored != null && stored != own) {\n            own?.let(saves::endKey)\n            return\n        }\n",
                 "        if (stored != null && stored != own) return\n"),
                (self.LOCK, "        clearOfflineCopy()\n        turnOffLayer()\n        noteSessionEnd(", "        turnOffLayer()\n        noteSessionEnd("),
                # (5) the sealed start; R3's extra mutant: no answer taken for none kept
                (self.LOCK, "= if (isSealed(raw)) layer?.openWords(entry, raw) else raw", "= layer?.openWords(entry, raw) ?: raw"),
                (self.STORE, "EntryOutcome.UNREADABLE -> throw Unavailable()", "EntryOutcome.UNREADABLE -> null"),
                (self.LOCK, "if (sealedNow != wanted) reseal() else if (!wanted) turnOffLayer()", "if (sealedNow != wanted) reseal()"),
                # M2: sealsSession and its flag
                (self.LOCK, "override fun sealsSession(): Boolean = savedSealed && layer?.holdsWrappedKey() == true",
                 "override fun sealsSession(): Boolean = layer?.holdsWrappedKey() == true"),
                (self.LOCK, "    override fun gone() {\n        savedSealed = false\n", "    override fun gone() {\n"),
                (self.STORE, "        text.noteStored(keptSealed())\n", "\n"),
                (self.LOCK, 'const val SEALED = "L1:"', 'const val SEALED = "L2:"')):
            self.planted(name, old, new, rule)
        # a pin doubled is found, as a pin missing is
        self.planted(self.LOCK, None, 'private const val AGAIN = 0 const val SEALED = "L1:"', rule)

    def test_a_failed_turn_on_or_seal_writes_nothing(self):
        # H1 at R3's re-check: makeKey false taken as unsupported (the lock-off path for a layer failure)
        self.planted(self.LOCK, "private fun wanted(role: Role): Boolean = choice.lockOn(role)",
                     "private fun wanted(role: Role): Boolean = choice.lockOn(role) && layer?.makeKey() != false",
                     "the app lock keeps D-333's conditions as written")
        self.planted(self.LOCK, "private fun wanted(role: Role): Boolean = choice.lockOn(role)",
                     "private fun wanted(role: Role): Boolean = choice.lockOn(role) && layer?.makeKey() != false", "names makeKey 1 time(s)")
        # H1: a failed turnOn falls through to the clear path
        self.planted(self.LOCK, "if (!layer.turnOn()) return@withLock null", "if (!layer.turnOn()) return@withLock StoredSession(text, sealed = false)",
                     "names turnOn")
        # M1: a failed seal still deletes, or writes the clear text
        rule = "the save and the wipe keep Android's order"
        self.planted(self.STORE, "val stored = text.forStore(SESSIONS, s, savedText(s)) ?: return@save",
                     "val stored = text.forStore(SESSIONS, s, savedText(s)) ?: StoredSession(savedText(s), sealed = false)", rule)
        self.planted(self.STORE, "        val stored = text.forStore(SESSIONS, s, savedText(s)) ?: return@save\n",
                     "        val found = text.forStore(SESSIONS, s, savedText(s))\n        session.delete(SESSIONS)\n"
                     "        val stored = found ?: return@save\n", rule)
        # L1 of R3's code review: the clear text after a failed seal under a new key (behaviour 1's fail-open)
        self.planted(self.LOCK, "return@withLock fresh?.let { StoredSession(it, sealed = true) }\n",
                     "return@withLock fresh?.let { StoredSession(it, sealed = true) } ?: StoredSession(text, sealed = false)\n",
                     "the app lock keeps D-333's conditions as written")
        # and anything added at forStore's end is found, as the whole body is pinned
        self.planted(self.LOCK, "        StoredSession(text, sealed = false)\n    }\n\n    override fun fromStore(",
                     "        StoredSession(text, sealed = false)\n    }\n\n    private fun spare() = Unit\n\n    override fun fromStore(",
                     "the app lock keeps D-333's conditions as written")
        # M2: the flag set before the write landed
        self.planted(self.STORE, "&& writeSessions(store, stored)) text.noteStored(stored.sealed)",
                     ") text.noteStored(stored.sealed).also { writeSessions(store, stored) }", rule)

    def test_the_seam_calls_stay_where_they_are(self):
        self.planted(self.LOCK, None, "internal fun twice(layer: LockLayerSeam) = layer.turnOff()", "names turnOff 2 time(s)")
        self.planted(self.GRAPH, None, "internal fun early(layer: LockLayerSeam) = layer.turnOn()", "names turnOn 1 time(s)")
        self.planted(self.GRAPH, None, "internal fun early(layer: LockLayerSeam) = layer.openKey()", "names openKey 1 time(s)")
        self.planted(self.GRAPH, None, "private val second = IosSessionLock(null, LockChoice.Held, platformLock(), SessionSaves(platformLock()), null)",
                     "makes IosSessionLock 1 time(s)")
        self.planted(self.OFFLINE, None, "internal object Other : AppServices { override val sessionLock: SessionLock = SessionLock.None }",
                     "overrides the session lock")
        self.planted(self.RUN, "internal val store: IosSessionStore = IosSessionStore(stores, saves, lockRun.lock, host, text ?: lock)",
                     "internal val store: IosSessionStore = IosSessionStore(stores, saves, lockRun.lock, host, text ?: SessionText.Clear)",
                     "the session's text is the lock's")
        self.planted(self.GRAPH, "seal = sessions.lock)", "seal = CopySeal.Clear)", "the graph's session is its run's")

    def test_the_choice_is_held_until_i5f3_and_tied_to_the_request_switch(self):
        self.planted(self.LOCK, "override fun lockOn(role: Role): Boolean = false", "override fun lockOn(role: Role): Boolean = role != Role.GUARDIAN",
                     "LockChoice.Held is off for every role")
        self.planted(self.RUN, "choice: LockChoice = LockChoice.Held,", "choice: LockChoice = AlwaysOn,", "the process's lock choice is LockChoice.Held")
        self.planted(self.RUN, "    choice: LockChoice = LockChoice.Held,\n",
                     "    choice: LockChoice = LockChoice.Held,\n    otherwise: Int = 0, choice: LockChoice = AlwaysOn,\n",
                     "the process's lock choice is LockChoice.Held")
        rule = "requests stay held until I5f3's RoleLockChoice is the process's lock choice"
        on = self.files()
        on[self.REQUESTS] = on[self.REQUESTS].replace("const val IOS_REQUESTS_ALLOWED = false", "const val IOS_REQUESTS_ALLOWED = true")
        self.assertIn(rule, self.all_problems(on), "Held, with requests on")
        off = dict(on)
        off[self.LOCK] = off[self.LOCK] + "\nobject Off : LockChoice { override fun lockOn(role: Role): Boolean = false }\n"
        off[self.RUN] = off[self.RUN].replace("choice: LockChoice = LockChoice.Held,", "choice: LockChoice = Off,")
        self.assertIn(rule, self.all_problems(off), "a second always-off object, with requests on")
        role = dict(on)
        role[self.LOCK] = role[self.LOCK] + "\nobject RoleLockChoice : LockChoice { override fun lockOn(role: Role): Boolean = true }\n"
        role[self.RUN] = role[self.RUN].replace("choice: LockChoice = LockChoice.Held,", "choice: LockChoice = RoleLockChoice,")
        self.assertIn(rule, self.all_problems(role), "RoleLockChoice without openKey's prompt")
        held = dict(on)
        held[self.LOCK] = held[self.LOCK] + "\nobject RoleLockChoice : LockChoice { override fun lockOn(role: Role): Boolean = true }\n"
        held[self.GRAPH] = held[self.GRAPH] + "\ninternal fun prompt(layer: LockLayerSeam) = layer.openKey()\n"
        self.assertIn(rule, self.all_problems(held), "RoleLockChoice and a prompt, but the process's choice still Held")
        self.assertNotIn(rule, self.all_problems(self.files()), "requests held: Held is the choice")

    def test_a_sealed_value_is_l1_in_swift_too(self):
        self.planted(self.FILES_SWIFT, 'return "L1:" + sealed.base64EncodedString()', 'return "L2:" + sealed.base64EncodedString()',
                     'a sealed value is "L1:" in Swift')
        self.planted(self.FILES_SWIFT, 'components(separatedBy: "L1:")', 'components(separatedBy: "L2:")', 'a sealed value is "L1:" in Swift')

    def parity(self):
        return {p: common.read_text(common.ROOT / p) for p in manifest_gate.LOCK_PARITY_FILES}

    def test_the_two_tables_are_the_same_and_every_harness_runs_every_row(self):
        common_table, android_table = manifest_gate.LOCK_PARITY_TABLES
        ios_harness, android_harness = manifest_gate.LOCK_PARITY_HARNESSES
        for name, old, new, rule in (
                (android_table, 'LockRow("1-save-lock-off", familyClear)', 'LockRow("1-save-lock-off", nothingKept)', "is not the same text"),
                (common_table, "// LOCK PARITY TABLE END", "// the end", "holds the lock parity table once"),
                (common_table, '    LockRow("2-save-lock-on-new-key", sealedOpen) { it.save(Who.STAFF); null },\n', "", "is not the same text"),
                (ios_harness, '"19-seals-at-a-start-with-a-sealed-store",\n', "\n", "runs every row of the lock parity table"),
                (android_harness, '"1-save-lock-off", ', "", "runs every row of the lock parity table"),
                (android_harness, 'assertEquals(LOCK_PARITY.size, ran, "every row ran")', "", "runs every row of the lock parity table")):
            with self.subTest(name=name, old=old):
                files = self.parity()
                self.assertEqual(1, files[name].count(old), old)
                files[name] = files[name].replace(old, new)
                self.assertIn(rule, "\n".join(manifest_gate.lock_parity_problems(files)))
        files = self.parity()
        for table in manifest_gate.LOCK_PARITY_TABLES:
            files[table] = files[table].replace('LockRow("2-save-lock-on-new-key"', 'LockRow("1-save-lock-off"')
        self.assertIn("has an id of its own", "\n".join(manifest_gate.lock_parity_problems(files)))


class D338SessionStoreTest(unittest.TestCase):
    """I8b1 (D-338, the liaison's terms): the one session store on iOS. Each plant asserts its own rule's message."""

    STORE = manifest_gate.IOS_SESSION_STORE_FILE
    RUN = manifest_gate.IOS_SESSIONS_FILE
    APP = manifest_gate.IOS_APP_FILE
    GRAPH = manifest_gate.IOS_GRAPH_FILE
    SWIFT = manifest_gate.IOS_SESSION_SWIFT
    STATE = manifest_gate.IOS_SESSION_HANDOVER
    TEST = "shared/src/iosTest/kotlin/com/starucation/core/ios/IosSessionStoreTest.kt"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if (common.rel(p).startswith("shared/src/ios") and common.rel(p).endswith(".kt"))
                or (common.rel(p).startswith("iosApp/") and common.rel(p).endswith(".swift"))}

    def found(self, files):
        return "\n".join(manifest_gate.ios_session_store_problems(files))

    def planted(self, name, old, new, rule):
        with self.subTest(name=name, old=old, new=new):
            files = self.files()
            if old is None:
                files[name] = files[name] + "\n" + new + "\n"
            else:
                self.assertEqual(1, files[name].count(old), old)
                files[name] = files[name].replace(old, new)
            self.assertIn(rule, self.found(files))

    def test_the_real_files_pass(self):
        self.assertEqual([], manifest_gate.ios_session_store_problems(self.files()))

    def test_the_sessions_entry_goes_through_its_one_read_and_one_write(self):
        rule = "the sessions entry is read at keptSessions and written at writeSessions alone"
        for old, new in ((None, "internal fun leak(s: IosSecureStore) = s.readWords(SESSIONS)"),
                         (None, "internal fun leak(s: IosSecureStore) = s.put(SESSIONS, \"x\")"),
                         ("keptWords()?.let { text.fromStore(SESSIONS, it) }", "keptWords()"),
                         ("= store.put(SESSIONS, stored.text)", "= store.put(SESSIONS, stored.text.reversed())"),
                         ("val stored = text.forStore(SESSIONS, s, savedText(s)) ?: return@save", "val stored = StoredSession(savedText(s), false)"),
                         # with the entry's count kept: a clear that reads the session, or writes over it, in the clear
                         ("                session.delete(SESSIONS)\n", "                session.readKept(SESSIONS)\n"),
                         # with the entry's count kept: the one open that gives the kept value unopened, a second seal call
                         ("keptWords()?.let { text.fromStore(SESSIONS, it) }", "keptWords()?.let { text.fromStore(SESSIONS, it) ?: it }"),
                         (None, "private fun again(s: SchoolSession) = text.forStore(LOCK_INFO, s, \"\")"),
                         ("                session.delete(SESSIONS)\n", "                session.put(SESSIONS, \"\")\n")):
            self.planted(self.STORE, old, new, rule)

    def test_the_save_and_the_wipe_keep_their_order(self):
        rule = "the save and the wipe keep Android's order"
        self.planted(self.STORE, "store.delete(SESSIONS)\n        store.delete(SESSION_KEY)",
                     "store.delete(SESSION_KEY)\n        store.delete(SESSIONS)", rule)
        self.planted(self.STORE, "if (store.put(SESSION_KEY, Refusals.tokenKey(s.token)) && writeSessions(store, stored)) text.noteStored(stored.sealed)",
                     "writeSessions(store, stored)\n        store.put(SESSION_KEY, Refusals.tokenKey(s.token))", rule)
        self.planted(self.STORE, "                forgetLock()\n", "                files()\n", rule)
        self.planted(self.STORE, "            session.clearStore()\n        } finally {", "            forgetLock()\n        } finally {", rule)
        self.planted(self.GRAPH, "offline = { offlineFiles?.clear() }", "offline = {}", "wiped in one order")
        self.planted(self.GRAPH, "override suspend fun awaitSignOutsSettled() = sessions.signOuts.awaitSettled()",
                     "override suspend fun awaitSignOutsSettled() = Unit", "wiped in one order")
        self.planted(self.GRAPH, "        sessions.signOutCall { signOutSteps.onPlatform(s.token, s.me.role) }\n", "", "wiped in one order")
        self.planted(self.APP, "        .also { it.retryPendingSignOut() }\n", "", "names retryPendingSignOut 0 time(s)")
        self.planted(self.APP, None, "internal fun again(g: IosAppGraph) = g.retryPendingSignOut()", "names retryPendingSignOut 2 time(s)")
        self.planted(self.RUN, None, "internal fun early(g: IosAppGraph) = g.retryPendingSignOut()", "names retryPendingSignOut 1 time(s)")

    def test_the_entries_the_run_and_the_lock_stay_where_they_are(self):
        self.planted(self.GRAPH, None, "internal fun early() = secureStore(\"session\").readWords(\"sessions\")",
                     "names the session's entries")
        self.planted(self.APP, None, "internal fun early() = IosSecureStore.KeepsNothing.readWords(\"session-key\")",
                     "names the session's entries")
        self.planted(self.GRAPH, None, "internal fun early() = secureStore(\"session\").readWords(IosSessionStore.SESSION_KEY)",
                     "names the session's entries")
        self.planted(self.GRAPH, None, "private val second = SessionSaves(platformLock())", "makes SessionSaves 1 time(s)")
        self.planted(self.APP, "IosSessions.runFor(keychain))", "IosSessionRun(keychain))", "makes IosSessionRun 1 time(s)")
        self.planted(self.GRAPH, None, "private val second = LockRun()", "makes LockRun 1 time(s)")
        self.planted(self.RUN, "IosSessionRun({ IosSecureStore.KeepsNothing })",
                     "IosSessionRun({ IosSecureStore.KeepsNothing }).also { IosSessionRun(it.stores) }",
                     "makes IosSessionRun 3 time(s)")
        self.planted(self.TEST, None, "private val leaks = IosSessions.runFor(MemorySecureStores()::store)",
                     "names IosSessions 1 time(s)")
        self.planted(self.APP, None, "internal fun again() = IosSessions.runFor { IosSecureStore.KeepsNothing }",
                     "names IosSessions 2 time(s)")
        self.planted(self.GRAPH, "    override val host: ApiHost = ApiHost.production",
                     "    override val sessionLock: SessionLock = SessionLock.None\n    override val host: ApiHost = ApiHost.production",
                     "overrides the session lock")
        self.planted(self.GRAPH, "private val sessions: IosSessionRun = IosSessionRun.keepsNothing(),",
                     "private val sessions: IosSessionRun = IosSessions.runFor { IosSecureStore.KeepsNothing },",
                     "the graph's session is its run's")

    def test_the_seams_entries_and_main_thread_refusals_are_pinned(self):
        # R3's L1 on #296: its three survivors, a doubled pin and a pin moved into a comment
        rule = "the seam keeps its own store's listed entries alone, and refuses the main thread"
        guard = "        guard !Thread.isMainThread, let listed = StarStoreEntry(rawValue: entry) else {\n"
        for old, new in (("        default:\n            return []\n", "        default:\n            return StarStoreEntry.allCases\n"),
                         (guard, "        guard let listed = StarStoreEntry(rawValue: entry) else {\n"),
                         ("return StarSecureStore(store: kind).clear()", "return StarSecureStore(store: StarStoreName.lock).clear()"),
                         ("            return [StarStoreEntry.pendingSignOut]\n",
                          "            return [StarStoreEntry.pendingSignOut, StarStoreEntry.owner]\n"),
                         ("        guard let kind, !Thread.isMainThread else {\n", "        guard let kind else {\n"),
                         (guard, "        // " + guard.strip() + "\n        guard let listed = StarStoreEntry(rawValue: entry) else {\n")):
            self.planted(self.SWIFT, old, new, rule)
        files = self.files()
        text = files[self.SWIFT]
        known = text[text.index("    private func known("):text.index("    func readKept(entry:")]
        files[self.SWIFT] = text.replace(known, known + known.replace("known(", "knownAgain("), 1)
        self.assertIn(rule, self.found(files), "a doubled pin")
        files = self.files()
        text = files[self.SWIFT]
        clear = text[text.index("    func clearStore() -> Bool {"):text.rindex("}")]
        files[self.SWIFT] = text.replace(clear, clear + "\n" + clear, 1)
        self.assertIn(rule, self.found(files), "the clear pin doubled")
        files = self.files()
        text = files[self.SWIFT]
        entries = text[text.index("    static func entries("):text.index("    /// The store for one name")]
        files[self.SWIFT] = text.replace(entries, entries + entries, 1)
        self.assertIn(rule, self.found(files), "the entries pin doubled")
        for old, new in (("        allowed = StarSessionEntries.entries(named)\n",
                          "        allowed = StarSessionEntries.entries(named)\n        _ = StarSecureStore(store: StarStoreName.lock).clear()\n"),
                         ("        return StarSecureStore(store: kind).delete(listed)", "        return StarSecureStore(store: StarStoreName.lock).delete(listed)"),
                         ("        allowed = StarSessionEntries.entries(named)\n",
                          "        allowed = StarSessionEntries.entries(named) + StarStoreEntry.allCases\n"),
                         # outside the pinned lines, so each clause alone must find it: another store opened, a whole list
                         ("        StarSessionEntries(store: store)\n",
                          "        _ = StarSecureStore(store: StarStoreName.lock).clear()\n        return StarSessionEntries(store: store)\n"),
                         ("        StarSessionEntries(store: store)\n",
                          "        _ = StarStoreName.allCases\n        return StarSessionEntries(store: store)\n"),
                         # R3's low on #296 at 2f0bdafd: init opens the store named, and none without listed entries
                         ("        kind = allowed.isEmpty ? nil : named\n", "        kind = allowed.isEmpty ? nil : StarStoreName.offline\n"),
                         ("        kind = allowed.isEmpty ? nil : named\n", "        kind = named\n")):
            self.planted(self.SWIFT, old, new, rule)

    def test_the_swift_seam_and_its_one_handover(self):
        self.planted(self.SWIFT, "import StarCore\n", "import StarCore\nimport Security\n", "calls StarSecureStore's own API alone")
        self.planted(self.SWIFT, "return StarSecureStore(store: kind).clear()",
                     "return SecItemDelete([kSecClass: kSecClassGenericPassword] as CFDictionary) == 0", "calls StarSecureStore's own API alone")
        self.planted(self.STATE, "keychain: StarSessionEntries.stores)", "keychain: { _ in IosSecureStore.KeepsNothing.shared })",
                     "handed to IosApp once")
        self.planted("iosApp/StarApp/ShellView.swift", None, "let other = IosApp(demoText: nil, appVersion: \"0\", demoStore: "
                     "MemoryDemoProgressStore(), keychain: StarSessionEntries.stores)", "handed to IosApp once")
        self.planted("iosApp/StarApp/ShellView.swift", None, "let early = StarSessionEntries.stores(\"session\")", "names StarSessionEntries")

    def test_the_tests_hold_the_terms(self):
        tests = common.read_text(common.ROOT / self.TEST)
        for name in ("aSessionIsSavedInAndroidsShapeWithItsKeyAndReadBack", "lockInfoIsWrittenOnlyForASealedSession",
                     "aSaveRunsInAndroidsOrder", "anEndAtAnyStepNeverLeavesASessionBesideTheWrongKeyOrWithoutOne",
                     "aSaveAfterAWipeWritesNothing", "aReadThatSpansAWipeIsNotCountedLive",
                     "aClearEndsOnlyItsOwnTokenAndLeavesANewerSession", "theWipeRunsEveryStepInOrderWhenOneFails",
                     "aSealedDamagedOrUnansweredSessionIsNoSessionAtAStart", "aSessionSavedWithoutItsKeyGetsOneAtItsFirstRead",
                     "signOutKeepsThePendingTokenWipesAndSendsNothing", "pendingSignOutsAreKeptOnceAndDropped",
                     "twoWindowsOfOneRunShareOneStoreOneLockAndOneGeneration", "aRunIsMadeOnceAndATestsOwnSharesNothing"):
            self.assertIn(f"fun {name}()", tests)
        signing_out = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosSignOutTest.kt")
        for name in ("aSignOutOverTheHeldTransportSendsNothingAndKeepsItsToken",
                     "aConfirmedSignOutUnregistersTheDeviceEndsTheSessionsAndDropsItsToken",
                     "thePendingSignOutsAreRetriedOnceForTheRunAndHeldTheyStayPending"):
            self.assertIn(f"fun {name}()", signing_out)
        swift = common.read_text(common.ROOT / "iosApp/StarAppTests/StarSessionEntriesTests.swift")
        for name in ("testAnEntryRoundTripsAndIsOverwritten", "testAMissingEntryReadsAsNone", "testADeleteAndAClearLeaveNothing",
                     "testAStoreOrEntryItMayNotKeepReadsAsNoneAndWritesNothing", "testTheMainThreadReadsNoneAndWritesNothing"):
            self.assertIn(f"func {name}()", swift)
        self.assertIn("XCTAssertTrue(StarSecureStore(store: .session).clear())", swift)
        for soft in ("XCTSkip", "XCTExpectFailure"):
            self.assertNotIn(soft, swift)


class D335LockSeamCallsTest(unittest.TestCase):
    """D-335 (R3's L4 on #283, moved from I5f2b's list): turnOn and openKey are named in shared/'s main Kotlin at the
    seam's declaration alone until I5f2b pins their call sites. Each plant asserts the rule's own message."""

    LAYER = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosLockLayer.kt"
    GRAPH = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"

    def kotlin(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith("shared/src/") and "Main/" in common.rel(p) and common.rel(p).endswith(".kt")}

    def found(self, files):
        return "\n".join(manifest_gate.ios_lock_call_site_problems(files))

    def test_the_real_files_pass(self):
        self.assertEqual([], manifest_gate.ios_lock_call_site_problems(self.kotlin()))
        self.assertEqual(("turnOn", "openKey", "turnOff"), manifest_gate.IOS_LOCK_SEAM_GUARDED)  # D-400 adds turnOff

    def test_a_call_or_reference_outside_the_declaration_is_found(self):
        early = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosEarly.kt"
        common_file = "shared/src/commonMain/kotlin/com/starucation/core/session/Early.kt"
        for name, line, member, times in (
                # R3's x5: a new iosMain file turning the lock on early
                (early, "fun turnOnEarly(layer: LockLayerSeam): Boolean = layer.turnOn()", "turnOn", 1),
                (early, "fun openEarly(layer: LockLayerSeam): Boolean = (layer::openKey)()", "openKey", 1),
                (common_file, "fun early(open: () -> Boolean) = open().also { val openKey = 1 }", "openKey", 1),
                (self.GRAPH, "    fun early(): Boolean? = lockLayer?.turnOn()", "turnOn", 1),
                (self.LAYER, "fun LockLayerSeam.openTwice(): Boolean = openKey() && openKey()", "openKey", 3)):
            with self.subTest(name=name, line=line):
                files = self.kotlin()
                files[name] = files.get(name, "package com.starucation.core.ios\n") + "\n" + line + "\n"
                self.assertIn(f"{name}: names {member} {times} time(s)", self.found(files))

    def test_a_comment_is_no_call(self):
        files = self.kotlin()
        files[self.GRAPH] = files[self.GRAPH] + "\n// turnOn and openKey come with I5f2b\n"
        self.assertEqual([], manifest_gate.ios_lock_call_site_problems(files))


class D333LockLayerTest(unittest.TestCase):
    """I5f2a (D-333, the liaison's rulings): the lock's data-key layer, its values' seal, the launch wipe of the lock
    key, and the lock key's one Kotlin call site. Each planted change asserts its own rule's message."""

    FILES = "iosApp/StarApp/Platform/EncryptedFiles.swift"
    LOCK = "iosApp/StarApp/Platform/LockKeys.swift"
    STORE = "iosApp/StarApp/Platform/SecureStore.swift"
    GRAPH = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"
    SHELL = "iosApp/StarApp/ShellView.swift"

    def ios(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def kotlin(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith("shared/src/") and "Main/" in common.rel(p) and common.rel(p).endswith(".kt")}

    def planted(self, check, files, name, rule, pairs):
        for old, new in pairs:
            with self.subTest(name=name, new=new):
                changed = dict(files)
                self.assertEqual(1, changed[name].count(old), old)
                changed[name] = changed[name].replace(old, new)
                self.assertIn(rule, "\n".join(check(changed)))

    def test_the_real_files_pass(self):
        ios = self.ios()
        for check in (manifest_gate.ios_files_problems, manifest_gate.ios_lock_problems, manifest_gate.ios_store_problems):
            with self.subTest(check=check.__name__):
                self.assertEqual([], check(ios))
        self.assertEqual([], manifest_gate.ios_lock_call_site_problems(self.kotlin()))
        for name in (self.FILES, self.LOCK, self.STORE):
            self.assertEqual([], privacy_gate.swift_allowlist_problems(name, ios[name]))

    def test_the_lock_values_are_androids_format_under_a_passed_key(self):
        rule = "the lock's values are sealed in Android's format under a 32-byte key passed for the one call"
        self.planted(manifest_gate.ios_files_problems, self.ios(), self.FILES, rule, (
            ("    private let folder: URL?\n", "    private let folder: URL?\n    private static var keptKey: Data?\n"),
            ("        guard key.count == 32, !entry.isEmpty,\n              let box = try? AES.GCM.seal(",
             "        guard !entry.isEmpty,\n              let box = try? AES.GCM.seal("),
            ('        return "L1:" + sealed.base64EncodedString()', '        return "L2:" + sealed.base64EncodedString()'),
            ('        let parts = stored.components(separatedBy: "L1:")', '        let parts = stored.components(separatedBy: ":")')))
        self.planted(manifest_gate.ios_files_problems, self.ios(), self.FILES, "each seal and open binds the entry's name", (
            ("using: SymmetricKey(data: key), authenticating: Data(entry.utf8)),\n              let sealed",
             "using: SymmetricKey(data: key)),\n              let sealed"),
            ("        return \"L1:\" + sealed.base64EncodedString()",
             "        _ = try? AES.GCM.seal(Data(), using: SymmetricKey(data: key))\n        return \"L1:\" + sealed.base64EncodedString()")))
        # a caller other than StarLockLayer (LockKeys.swift) and the tests
        ios = self.ios()
        ios[self.SHELL] = ios[self.SHELL] + '\nlet x = StarEncryptedFiles.lockSeal("", Data(), "")\n'
        self.assertIn(f"{self.SHELL}: seals the lock's values", "\n".join(manifest_gate.ios_files_problems(ios)))

    def test_the_data_key_comes_from_the_one_random_call_and_is_zeroed(self):
        rule = "the data key's 32 bytes come from the one random call, failing closed, and are zeroed"
        self.planted(manifest_gate.ios_lock_problems, self.ios(), self.LOCK, rule, (
            ("SecRandomCopyBytes(kSecRandomDefault, 32, raw.baseAddress!)", "SecRandomCopyBytes(kSecRandomDefault, 16, raw.baseAddress!)"),
            ("        return status == errSecSuccess ? bytes : nil", "        return bytes"),
            ("            dataKey?.resetBytes(in: 0 ..< held)\n", ""),
            ("        guard provider.makeKey(), var made = StarLockLayer.randomKey() else {",
             "        guard var made = StarLockLayer.randomKey() else {"),
            ("        guard let wrapped = provider.wrap(made) else {\n            StarLockLayer.zero(&made)\n",
             "        guard let wrapped = provider.wrap(made) else {\n")))
        # the liaison's condition 3 on the wipe: a delete query without the tag
        self.planted(manifest_gate.ios_lock_problems, self.ios(), self.LOCK, "the key is found by its one fixed tag", (
            ("SecItemDelete(query() as CFDictionary)", "SecItemDelete([kSecClass: kSecClassKey] as CFDictionary)"),))

    def test_the_launch_wipe_clears_the_stores_and_the_lock_key_both(self):
        rule = "the launch wipe clears every store and the lock key, both always, and writes the marker only when both did"
        self.planted(manifest_gate.ios_store_problems, self.ios(), self.STORE, rule, (
            ("return stores && key }", "return stores }"),
            ("{ let stores = StarSecureStore.clearAll(); let key = StarEnclaveLockKey().delete(); return stores && key }",
             "{ StarSecureStore.clearAll() && StarEnclaveLockKey().delete() }"),
            ("        guard wipe() else {\n            return\n        }\n", "        _ = wipe()\n"),
            ("    static func clearAll() -> Bool {", "    static let spare = StarEnclaveLockKey.self\n    static func clearAll() -> Bool {")))
        # the same call anywhere else is a key named outside LockKeys.swift (#282's L4)
        ios = self.ios()
        ios[self.SHELL] = ios[self.SHELL] + "\nlet gone = StarEnclaveLockKey().delete()\n"
        self.assertIn(f"{self.SHELL}: makes or names a key", "\n".join(manifest_gate.ios_lock_problems(ios)))
        # a second use in the store is no longer the one allowance
        ios = self.ios()
        ios[self.STORE] = ios[self.STORE].replace("    static func clearAll() -> Bool {", "    static func again() -> Bool { StarEnclaveLockKey().delete() }\n    static func clearAll() -> Bool {", 1)
        self.assertIn(f"{self.STORE}: makes or names a key", "\n".join(manifest_gate.ios_lock_problems(ios)))

    def test_the_lock_key_is_made_at_one_kotlin_call_site(self):
        rule = "the lock key is made at prepareLockKey alone, on the background dispatcher, under the account lock"
        self.planted(manifest_gate.ios_lock_call_site_problems, self.kotlin(), self.GRAPH, rule, (
            ("lockScope.launch { accountLock.withLock { layer.makeKey() } }", "layer.makeKey().let { null }"),

            ("lockScope.launch { accountLock.withLock { layer.makeKey() } }", "lockScope.launch { layer.makeKey() }"),
            ("fun prepareLockKey(): Job? = lockLayer?.let { layer -> lockScope.launch { accountLock.withLock { layer.makeKey() } } }",
             "fun prepareLockKey(): Job? = lockLayer?.let { layer -> lockScope.launch { accountLock.withLock { layer.makeKey() } } }\n"
             "    fun prepareAndWait() = kotlinx.coroutines.runBlocking { prepareLockKey()?.join() }"),
            ("CoroutineScope(SupervisorJob() + lockRun.background)", "CoroutineScope(SupervisorJob() + Dispatchers.Default)"),
            ("private val accountLock: PlatformLock = lockRun.lock", "private val accountLock: PlatformLock = platformLock()")))
        self.planted(manifest_gate.ios_lock_call_site_problems, self.kotlin(), manifest_gate.IOS_LOCK_LAYER_FILE, rule, (
            ("val background: CoroutineDispatcher = Dispatchers.Default,", "val background: CoroutineDispatcher = Dispatchers.Main,"),
            ("val background: CoroutineDispatcher = Dispatchers.Default,", "val background: CoroutineDispatcher = Dispatchers.IO,")))
        kotlin = self.kotlin()
        other = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosOfflineStore.kt"
        kotlin[other] = kotlin[other] + "\ninternal fun early(layer: LockLayerSeam) = layer.makeKey()\n"
        self.assertIn(f"{other}: names makeKey 1 time(s)", "\n".join(manifest_gate.ios_lock_call_site_problems(kotlin)))
        # R3's M1 on #283: a function reference is a call, and a wait for the key in another file is found
        kotlin = self.kotlin()
        kotlin[other] = kotlin[other] + "\ninternal fun early(layer: LockLayerSeam) = (layer::makeKey)()\n"
        self.assertIn(f"{other}: names makeKey 1 time(s)", "\n".join(manifest_gate.ios_lock_call_site_problems(kotlin)))
        kotlin = self.kotlin()
        kotlin[self.GRAPH] = kotlin[self.GRAPH].replace("layer.makeKey() } } }", "(layer::makeKey)() } } }", 1)
        self.assertEqual([], [p for p in manifest_gate.ios_lock_call_site_problems(kotlin) if "names makeKey" in p])
        self.assertIn(rule, "\n".join(manifest_gate.ios_lock_call_site_problems(kotlin)))
        kotlin = self.kotlin()
        kotlin[other] = kotlin[other] + "\ninternal fun waitForKey(graph: IosAppGraph) = kotlinx.coroutines.runBlocking { graph.prepareLockKey()?.join() }\n"
        self.assertIn(f"{other}: names prepareLockKey", "\n".join(manifest_gate.ios_lock_call_site_problems(kotlin)))
        kotlin = self.kotlin()
        layer = manifest_gate.IOS_LOCK_LAYER_FILE
        kotlin[layer] = kotlin[layer].replace("    fun makeKey(): Boolean\n", "    fun makeKey(): Boolean\n    fun makeKeyTwice(): Boolean = makeKey()\n", 1)
        self.assertIn(f"{layer}: names makeKey 2 time(s)", "\n".join(manifest_gate.ios_lock_call_site_problems(kotlin)))

    def test_no_other_app_file_uses_the_lock_layer(self):
        # R3's M2 on #283: the layer is LockKeys.swift's; no other app file makes one or calls it
        state = "iosApp/StarApp/StarAppState.swift"
        for line in ("\nlet early = StarLockLayer().turnOn()\n", "\nlet early = StarLockLayer().makeKey()\n"):
            with self.subTest(line=line):
                ios = self.ios()
                self.assertIn(state, ios)
                ios[state] = ios[state] + line
                self.assertIn(f"{state}: makes or names a key", "\n".join(manifest_gate.ios_lock_problems(ios)))

    def test_the_tests_hold_the_terms(self):
        tests = self.ios()
        lock = tests["iosApp/StarAppTests/StarLockKeysTests.swift"]
        for name in ("testTheLockLayerSealsOnlyWhileOpen", "testTheRandomKeyIs32Bytes"):
            self.assertIn(f"func {name}()", lock)
        self.assertIn('XCTContext.runActivity(named: made ? "Enclave key: made" : "Enclave key: not made on this device")', lock)
        files = tests["iosApp/StarAppTests/StarEncryptedFilesTests.swift"]
        for name in ("testTheLockSealRoundTripsInAndroidsFormat", "testTheLockSealOpensForItsKeyAndEntryAlone"):
            self.assertIn(f"func {name}()", files)
        store = tests["iosApp/StarAppTests/StarSecureStoreTests.swift"]
        self.assertIn("func testAFailedLockKeyDeleteWritesNoMarker()", store)
        kotlin = common.read_text(common.ROOT / "shared/src/iosTest/kotlin/com/starucation/core/ios/IosLockLayerTest.kt")
        self.assertIn("import kotlinx.coroutines.Runnable\n", kotlin)  # run 53140421835: Kotlin/Native has no default Runnable
        for name in ("theLockKeyIsMadeOffTheMainThreadUnderTheAccountLock", "theCallerNeverWaitsForTheKey", "noLayerMakesNoKey"):
            self.assertIn(f"fun {name}()", kotlin)
        timing = common.read_text(common.ROOT / "shared/src/commonTest/kotlin/com/starucation/core/session/LockTimingTest.kt")
        self.assertIn("fun aClockSetBackwardsLocks()", timing)
        self.assertIn("fun lockDue(at: Long, now: Long): Boolean = at != 0L && (now - at >= LOCK_AFTER_MILLIS || now < at)",
                      common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/session/LockTiming.kt"))

class D348TodayTest(unittest.TestCase):
    """D-348 (I9b2b): Today's words come from the shared core's TodayFrame by name; each name is one of the app's closed
    keys, a count's in StarCountKey and every other in StarWordKey, so no line shows nothing. The mark is the kit's."""

    FRAME = "shared/src/commonMain/kotlin/com/starucation/core/state/TodayFrame.kt"
    WORDS = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
    COUNTS = common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift")
    XML = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")

    @classmethod
    def core_keys(cls, kotlin=None):
        """The keys TodayFrame names: (every key, the counts' keys)."""
        kotlin = kotlin if kotlin is not None else common.read_text(common.ROOT / cls.FRAME)
        counted = set(re.findall(r'Words\("(\w+)", count = ', kotlin))
        named = set(re.findall(r'Words\("(\w+)"', kotlin)) | set(re.findall(r'-> "(problem_\w+)"', kotlin))
        return named, counted

    @staticmethod
    def _cases(text, enum):
        body = text.split("enum %s" % enum)[1].split("\n}")[0]
        return set(re.findall(r'^    case \w+ = "([\w.]+)"', body, re.M))

    def test_every_key_the_core_names_is_a_closed_key(self):
        named, counted = self.core_keys()
        self.assertEqual(29, len(named))
        self.assertEqual({"home_need_more", "today_approvals", "today_unread_messages", "today_unread_notifications"},
                         counted)
        words, counts = self._cases(self.WORDS, "StarWordKey"), self._cases(self.COUNTS, "StarCountKey")
        self.assertEqual(set(), counted - counts)
        self.assertEqual(set(), (named - counted) - words)
        # A key used both ways would be looked up in the wrong table once.
        self.assertEqual(set(), (named - counted) & counts)
        for k in named:
            with self.subTest(key=k):
                self.assertRegex(self.XML, r'<(?:string|plurals) name="%s">' % k)

    def test_a_key_outside_the_lists_is_found(self):
        kotlin = common.read_text(common.ROOT / self.FRAME)
        for old, new in (('Words("home_need_sign"', 'Words("home_need_sgn"'),
                         ('Words("home_need_more", count = more)', 'Words("home_need_mor", count = more)'),
                         ('-> "problem_busy"', '-> "problem_bsy"')):
            with self.subTest(new=new):
                self.assertIn(old, kotlin)
                named, counted = self.core_keys(kotlin.replace(old, new, 1))
                words, counts = self._cases(self.WORDS, "StarWordKey"), self._cases(self.COUNTS, "StarCountKey")
                self.assertTrue((counted - counts) or ((named - counted) - words))

    def test_the_words_are_resolved_through_the_core_and_never_a_format(self):
        self.assertIn("static func resolve(_ given: Words, shown: StarLanguage?, place: Locale) -> String", self.WORDS)
        self.assertIn("TodayFrameKt.fillSlots(catalogued: phrase(known, shown: shown), args: given.args)", self.WORDS)
        self.assertIn('guard let known = StarWordKey(rawValue: given.stringName) else { return "" }', self.WORDS)
        self.assertIn('guard let counted = StarCountKey(rawValue: given.stringName) else { return "" }', self.WORDS)
        self.assertNotIn("String(format:", self.WORDS)

    def test_the_mark_is_the_kits_numbers(self):
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/components/Components.kt")
        pictures = common.read_text(common.ROOT / "iosApp/StarApp/StarPictures.swift")
        nums = lambda t: [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", t)]

        def corners(path):  # the kit's paths use M, L, V and Z alone: V keeps the x
            out, x, start = [], 0.0, 0
            for op, a, b in re.findall(r"([MLVZ])(-?[\d.]+)?(?:\s(-?[\d.]+))?", path):
                if op == "M":
                    start = len(out)
                if op in "ML":
                    x = float(a)
                    out += [x, float(b)]
                elif op == "V":
                    out += [x, float(a)]
                elif out[-2:] == out[start:start + 2]:  # Z: a last corner back at the start is the closing line's
                    out = out[:-2]
            return out
        star = re.search(r'"(M32 4L[^"]*Z)"', android).group(1)
        folio = re.search(r'"(M12 40L[^"]*Z)"', android).group(1)
        swift_star = re.search(r"static let markStar: \[\(CGFloat, CGFloat\)\] = (\[.*?\])\n", pictures, re.S).group(1)
        left = re.search(r"static let markFolioLeft: \[\(CGFloat, CGFloat\)\] = (\[.*?\])\n", pictures).group(1)
        right = re.search(r"static let markFolioRight: \[\(CGFloat, CGFloat\)\] = (\[.*?\])\n", pictures).group(1)
        self.assertEqual(corners(star), nums(swift_star))
        self.assertEqual(corners(folio), nums(left) + nums(right))
        self.assertEqual(20, len(corners(star)))
        for part in ("Offset(2f, 2f), size = Size(60f, 60f), cornerRadius = CornerRadius(14f)", "Stroke(4f)",
                     "translate(9.6f, 9.6f)", "scale(0.7f, 0.7f"):
            self.assertIn(part, android)
        for part in ("CGRect(x: 2 * unit, y: 2 * unit, width: 60 * unit, height: 60 * unit)", "cornerRadius: 14 * unit",
                     "lineWidth: 4 * unit", "let inner: CGFloat = 0.7 * unit", "inner, 9.6 * unit)",
                     "StarThemes.accents(StarThemeName.classic)", "StarColorSet.lightSet",
                     ".environment(\\.layoutDirection, .leftToRight)"):
            self.assertIn(part, pictures)

    # R2's M1 on #276: after an app type, only its own members pass, a name on the API list (the core's) too.
    TODAY = "iosApp/StarApp/StarToday.swift"

    def _m1(self, text):
        return [p for p in privacy_gate.swift_allowlist_problems(self.TODAY, text) if "has no member" in p]

    def test_an_app_type_takes_only_its_own_members(self):
        today = common.read_text(common.ROOT / self.TODAY)
        self.assertEqual([], privacy_gate.swift_allowlist_problems(self.TODAY, today))
        self.assertIn("ForEach(day.needs, id: \\.itemId)", today)  # a core value's member still passes
        for old, new, message in (
                ("StarToday.needsPart(day, here", "StarToday.needs(day, here", "StarToday has no member needs"),
                ("StarToday.comingUpPart(day,", "StarToday.comingUp(day,", "StarToday has no member comingUp"),
                ("StarToday.monthsShort(words)", "StarWords.lessons(words)", "StarWords has no member lessons"),
                ("StarToday.monthsShort(words)", "StarCounts.today(words)", "StarCounts has no member today"),
                ("StarToday.monthsShort(words)", "StarToday.frame(words)", "StarToday has no member frame")):
            with self.subTest(new=new):
                self.assertEqual(1, today.count(old))
                found = self._m1(today.replace(old, new, 1))
                self.assertEqual(1, len(found), found)
                self.assertIn(message, found[0])
        # Swift's own `allCases` passes on the app's CaseIterable enums alone, and the list is the tree's.
        self.assertFalse(self._m1(today.replace("StarToday.monthsShort(words)", "StarWordKey.allCases", 1)))
        self.assertIn("StarToday has no member allCases",
                      "".join(self._m1(today.replace("StarToday.monthsShort(words)", "StarToday.allCases", 1))))
        app = "".join(common.read_text(p) for p in common.tracked_files()
                      if common.rel(p).startswith("iosApp/StarApp/") and common.rel(p).endswith(".swift"))
        self.assertEqual(set(re.findall(r"^enum (Star\w+)\b[^{\n]*\bCaseIterable\b", app, re.M)),
                         set(privacy_gate.SWIFT_CASE_ITERABLE))


class D349OneTryTest(unittest.TestCase):
    """D-349 (I9b3), R2's N1 on #276: Today's retry awaits the reload to its end, so the one-try guard holds till then."""

    def test_the_retry_awaits_the_reload(self):
        shell = common.read_text(common.ROOT / "shared/src/iosMain/kotlin/com/starucation/core/ios/IosShell.kt")
        self.assertIn("suspend fun refreshToday() = model.refreshToday()", shell)
        self.assertNotIn("launch", shell)  # nothing the shell starts outlives the call that asked for it
        today = common.read_text(common.ROOT / "iosApp/StarApp/StarToday.swift")
        self.assertIn("{ _ = try? await here.refreshToday() }", today)
        kit = common.read_text(common.ROOT / "iosApp/StarApp/StarKit.swift")
        guard = kit[kit.index("final class StarOneTry"):kit.index("/// A load that failed")]
        for part in ("guard !running else { return }", "running = true", "await work()", "self?.running = false"):
            self.assertIn(part, guard)
        self.assertLess(guard.index("await work()"), guard.index("self?.running = false"))
        self.assertIn("guardian.attempt(onRetry)", kit)
        self.assertNotIn("@State var trying", kit)  # the old guard, inside the view, is gone

    # The liaison's condition a on I9b3: a notification's body, or any text, is never read as markdown, a link or a key.
    def test_text_read_as_markdown_or_a_key_fails(self):
        shell = "iosApp/StarApp/StarNotifications.swift"
        head = "import SwiftUI\nstruct ShellView: View {\n    let words: String\n    var body: some View {\n        "
        for body in ("Text(LocalizedStringKey(words))", "Text(try! AttributedString(markdown: words))",
                     "Text(AttributedString(words))", "let s = NSAttributedString(string: words)",
                     "Text(`LocalizedStringKey`(words))", "let r = LocalizedStringResource(stringLiteral: words)",
                     "field.dataDetectorTypes = .all", "let a = try? NSAttributedString(markdown : words)",
                     # R3's P-L1 on #280: the `markdown:` label alone, through an implicit `.init`, with no type named
                     "Text(try! .init(markdown: words))"):
            with self.subTest(body=body):
                found = "\n".join(privacy_gate.swift_problems(shell, head + body + "\n    }\n}\n"))
                self.assertIn("text read as markdown, a link or a key in app code", found)
        for body in ("Text(words)", "Text(verbatim: words)", "let markdownish = words", "let m = words.isEmpty"):
            with self.subTest(body=body):
                found = "\n".join(privacy_gate.swift_problems(shell, head + body + "\n    }\n}\n"))
                self.assertNotIn("text read as markdown", found)
        self.assertIn("StarListRow(heading: shownLine.bodyText,", common.read_text(common.ROOT / shell))

    # Condition b: More's search text lives in the view's state alone: never logged, kept or named to accessibility.
    def test_the_search_text_stays_in_the_view(self):
        more = common.read_text(common.ROOT / "iosApp/StarApp/StarNotifications.swift")
        view = more[more.index("struct StarMoreView"):more.index("enum StarShellNames")]
        self.assertIn('@State private var entered = ""', view)
        self.assertEqual(3, len(re.findall(r"\bentered\b", view)), "declared, searched with, and the field's binding")
        self.assertIn("here.moreRows(typed: entered)", view)
        self.assertIn("holding: $entered,", view)
        for kept in ("@AppStorage", "@SceneStorage", "UserDefaults", "accessibilityIdentifier", "print(", "NSLog",
                     "Logger", "os_log"):
            self.assertNotIn(kept, view)
        app = "".join(common.read_text(p) for p in common.tracked_files()
                      if common.rel(p).startswith("iosApp/StarApp/") and common.rel(p).endswith(".swift"))
        self.assertNotIn("accessibilityIdentifier", app)
        core = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/NotificationsFrame.kt")
        self.assertIn("fun clampQuery(text: String): String = text.take(MORE_QUERY_MAX)", core)
        self.assertNotRegex(core, r"\b(println|Log\.|logger)\b")
        # Android's search is `rememberSaveable` in MoreScreen with no saveable state holder in the shell, so it goes
        # when More leaves the screen; iOS keeps it in @State, which goes with the view.
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/screens/Shell.kt")
        self.assertIn('var query by rememberSaveable { mutableStateOf("") }', android)
        self.assertNotIn("SaveableStateHolder", android)

    # Condition c: marking read changes the demo in memory only: the app's demo store is the memory one, and the new
    # screens write nothing to a file, the Keychain or the defaults.
    def test_marking_read_stays_in_memory(self):
        state = common.read_text(common.ROOT / "iosApp/StarApp/StarAppState.swift")
        self.assertIn("demoStore: MemoryDemoProgressStore(), keychain: StarSessionEntries.stores)", state)  # D-338
        graph = common.read_text(common.ROOT / "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt")
        store = graph[graph.index("class MemoryDemoProgressStore"):]
        store = store[:store.index("\n}\n")]
        self.assertIn("override fun save(json: String) { this.json = json }", store)
        for name in ("StarNotifications.swift", "StarDemoShell.swift", "StarToday.swift"):
            with self.subTest(name=name):
                text = common.read_text(common.ROOT / "iosApp/StarApp" / name)
                for kept in ("UserDefaults", "FileManager", "SecItem", "StarSecureStore", "write(to", "@AppStorage"):
                    self.assertNotIn(kept, text)


class D350ClockTest(unittest.TestCase):
    """D-350: one school clock on AppPlatform, the system's by default, behind the demo's day, times and instants and
    the iOS shell's greeting hour and "now", so the shell's render pictures are the same on every run."""

    def test_one_clock_reaches_every_reader(self):
        model = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/AppModel.kt")
        self.assertNotIn("systemSchoolClock", model)  # the file-level clock is gone
        self.assertNotIn("private val schoolClock", model)
        for use in ("today = { today(platform.schoolClock) }", "{ today(platform.schoolClock, zone) }",
                    "nowTime = { nowTime(platform.schoolClock, zone) }",
                    "atSchoolTime = { day, clock -> schoolInstant(platform.schoolClock, zone, day, clock) }"):
            self.assertIn(use, model)
        platform = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/AppPlatform.kt")
        self.assertIn("val schoolClock: SchoolClock = systemSchoolClock(),", platform)
        shell = common.read_text(common.ROOT / "shared/src/iosMain/kotlin/com/starucation/core/ios/IosShell.kt")
        self.assertIn("now = clock::nowMillis, hourOfDay = { clock.hourOfDay() }, schoolClock = clock,", shell)
        app = common.read_text(common.ROOT / "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt")
        self.assertIn("this(demoText, appVersion, demoStore, systemSchoolClock())", app)
        self.assertIn("schoolClock = schoolClock,", app)
        self.assertIn("now = schoolClock::nowMillis,", app)
        self.assertIn("IosShell(demo.source, role, schoolClock)", app)
        # Production keeps the system clock: the app's Swift and Android's view model pass none.
        state = common.read_text(common.ROOT / "iosApp/StarApp/StarAppState.swift")
        self.assertNotIn("schoolClock", state)
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/AppViewModel.kt")
        self.assertNotIn("schoolClock", android)
        tests = common.read_text(common.ROOT / "iosApp/StarAppTests/StarDemoShellRenderTests.swift")
        self.assertIn("schoolClock: IosShellKt.fixedSchoolClock(atMillis: StarDemoShellRenderTests.fixedAt,", tests)
        self.assertIn("hour: StarDemoShellRenderTests.fixedHour))", tests)
        # The test clock fixes the greeting's hour and reads the phone's zone as UTC, so no simulator's zone shows.
        self.assertIn("override fun hourOfDay(): Int = hour", shell)
        self.assertIn('private const val FIXED_ZONE = "UTC"', shell)
        for read in ("base.today(zone ?: FIXED_ZONE)", "base.timeOfDay(zone ?: FIXED_ZONE)",
                     "base.instantOf(zone ?: FIXED_ZONE, day, clock)"):
            self.assertIn(read, shell)
        self.assertNotIn("IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: store)\n", tests)

    # The liaison on D-350: the fixed clock ships in the framework, so only the app's tests call it.
    def test_the_fixed_clock_is_the_tests_alone(self):
        home = privacy_gate.TEST_CLOCK_HOME
        shell = common.read_text(common.ROOT / home)
        code = lambda text: privacy_gate.unwrap_names(privacy_gate.code_only(text))[0]
        self.assertEqual([], privacy_gate.test_clock_problems(home, code(shell), True))
        self.assertEqual(1, len(privacy_gate.TEST_CLOCK_DEFINITION.findall(code(shell))))
        message = "the render tests' fixed clock (fixedSchoolClock) outside iosApp/StarAppTests"
        app = "iosApp/StarApp/StarAppState.swift"
        for r, text, swift in (
                (app, "let c = IosShellKt.fixedSchoolClock(atMillis: 1, hour: 9)\n", True),
                (app, "let c = IosShellKt.`fixedSchoolClock`(atMillis: 1, hour: 9)\n", True),
                (app, "let f = IosShellKt.fixedSchoolClock\n", True),
                ("shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt",
                 "val c = fixedSchoolClock(1L, 9)\n", False),
                ("shared/src/commonMain/kotlin/com/starucation/core/state/AppModel.kt",
                 "val c = `fixedSchoolClock`(1L, 9)\n", False),
                (home, shell + "\nval second = fixedSchoolClock(2L, 9)\n", False),
                (home, shell + "\nfun fixedSchoolClock(at: Long): SchoolClock = fixedSchoolClock(at, 9)\n", False),
                (home, shell + "\nfun fixedSchoolClock(at: Long): SchoolClock = schoolClockAt { at }\n", False)):
            with self.subTest(r=r, text=text[-50:]):
                found = privacy_gate.test_clock_problems(
                    r, common.swift_code_text(text) if swift else code(text), common.shipped_source(r, {"shared"}))
                self.assertTrue(found)
                self.assertIn(message, found[0])
        # Tests may call it, and a comment or a string that names it is no call.
        for r, text, swift in (
                ("iosApp/StarAppTests/StarDemoShellRenderTests.swift", "let c = IosShellKt.fixedSchoolClock(atMillis: 1, hour: 9)\n", True),
                ("shared/src/iosTest/kotlin/com/starucation/core/ios/IosShellClockTest.kt", "val c = fixedSchoolClock(1L, 9)\n", False),
                (app, '// fixedSchoolClock is the tests\nlet s = "fixedSchoolClock"\n', True)):
            with self.subTest(r=r, kept=text[-40:]):
                shipped = common.shipped_source(r, {"shared"}) and not r.startswith(privacy_gate.SWIFT_TESTS)
                self.assertEqual([], privacy_gate.test_clock_problems(
                    r, common.swift_code_text(text) if swift else code(text), shipped))
        # The real tree: the tests call it, nothing shipped does.
        self.assertIn("IosShellKt.fixedSchoolClock(", common.read_text(common.ROOT / "iosApp/StarAppTests/StarDemoShellRenderTests.swift"))

    # R2's L1 on #281: the fixed-clock rule's two calls in privacy_gate.main(), the Swift one and the Kotlin one, run.
    def test_main_refuses_the_fixed_clock_outside_the_tests(self):
        message = "the render tests' fixed clock (fixedSchoolClock) outside iosApp/StarAppTests"
        settings = {"settings.gradle.kts": 'include(":shared")\n'}
        for name, text in (
                ("iosApp/StarApp/StarProbe.swift", "import StarCore\nlet c = IosShellKt.fixedSchoolClock(atMillis: 1, hour: 9)\n"),
                ("shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt",
                 "package com.starucation.core.ios\n\nval c = fixedSchoolClock(1L, 9)\n"),
                ("shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt",
                 "package com.starucation.core.state\n\nval c = fixedSchoolClock(1L, 9)\n")):
            with self.subTest(name=name):
                code, out = run_main(privacy_gate, {**settings, name: text})
                self.assertNotEqual(0, code, out)
                self.assertIn(f"{name}:3: {message}" if name.endswith(".kt") else f"{name}:2: {message}", out)
        # And the tests' own calls pass main's rule.
        for name, text in (
                ("iosApp/StarAppTests/StarProbeTests.swift", "import StarCore\nlet c = IosShellKt.fixedSchoolClock(atMillis: 1, hour: 9)\n"),
                ("shared/src/iosTest/kotlin/com/starucation/core/ios/ProbeTest.kt",
                 "package com.starucation.core.ios\n\nval c = fixedSchoolClock(1L, 9)\n")):
            with self.subTest(kept=name):
                code, out = run_main(privacy_gate, {**settings, name: text})
                self.assertNotIn(message, out)


class D351LanguageTest(unittest.TestCase):
    """I9c1 (D-351, the liaison's ruling 2): the chosen language is the choices store's one entry, kept and read in
    StarLanguageView.swift alone. Each planted change asserts its own rule's message."""
    FILE = "iosApp/StarApp/StarLanguageView.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def found(self, old, new, name=None):
        name = name or self.FILE
        files = self.files()
        self.assertEqual(1, files[name].count(old), old)
        files[name] = files[name].replace(old, new)
        return "\n".join(manifest_gate.ios_language_problems(files))

    def test_the_tree_passes(self):
        self.assertEqual([], manifest_gate.ios_language_problems(self.files()))
        self.assertEqual(["missing; the chosen language is kept there"],
                         [p.split(": ", 1)[1].rsplit(" (", 1)[0] for p in manifest_gate.ios_language_problems(
                             {k: v for k, v in self.files().items() if k != self.FILE})])

    def test_a_second_entry_fails(self):
        out = self.found("    static func onPhone() -> StarLanguage? {\n",
                         "    static func other() -> StarStoreRead {\n"
                         "        StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.owner)\n    }\n\n"
                         "    static func onPhone() -> StarLanguage? {\n")
        self.assertIn("the choices store holds the one entry", out)
        # another entry through the store already opened, with no second naming of the store
        out = self.found("        guard let saved = pick else {\n",
                         "        _ = place.read(StarStoreEntry.owner)\n        guard let saved = pick else {\n")
        self.assertIn("the choices store holds the one entry", out)
        # the entry or the store named in another app file
        out = self.found("        let talk: StarLanguageHold = tongue\n", "        let talk: StarLanguageHold = tongue\n"
                         "        let _ = StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage)\n",
                         "iosApp/StarApp/ShellView.swift")
        self.assertIn("names the choices store or the chosen language's entry", out)

    def test_a_value_outside_the_set_stored_fails(self):
        for stored in ('"system"', 'saved.rawValue + "x"', '"es"'):
            with self.subTest(stored=stored):
                out = self.found("place.put(StarStoreEntry.chosenLanguage, saved.rawValue)",
                                 f"place.put(StarStoreEntry.chosenLanguage, {stored})")
                self.assertIn("a pick is kept as pinned", out)
        # "Same as phone" stored instead of deleted
        out = self.found("            return place.delete(StarStoreEntry.chosenLanguage)\n",
                         '            return place.put(StarStoreEntry.chosenLanguage, "system")\n')
        self.assertIn("a pick is kept as pinned", out)
        # a second write anywhere in the file
        out = self.found("        guard keeping(pick) else { return }\n", "        guard keeping(pick) else { return }\n"
                         '        _ = StarSecureStore(store: StarStoreName.choices).put(StarStoreEntry.chosenLanguage, "fr")\n')
        self.assertIn("a pick is kept as pinned", out)

    def test_a_write_on_a_read_fails(self):
        # an unreadable read (D-324's unavailable) that deletes, and a read of a value outside the set that repairs it
        out = self.found("        case StarStoreRead.absent, StarStoreRead.unavailable:\n            return nil\n",
                         "        case StarStoreRead.absent, StarStoreRead.unavailable:\n"
                         "            _ = StarSecureStore(store: StarStoreName.choices).delete(StarStoreEntry.chosenLanguage)\n"
                         "            return nil\n")
        self.assertIn("reading the kept language writes to the Keychain", out)
        out = self.found("guard let known = LanguagePickKt.keptLanguage(storedTag: stored) else { return nil }",
                         "guard let known = LanguagePickKt.keptLanguage(storedTag: stored) else { "
                         "_ = StarSecureStore(store: StarStoreName.choices).add(StarStoreEntry.chosenLanguage, \"en\"); return nil }")
        self.assertIn("reading the kept language writes to the Keychain", out)
        out = self.found(
            "        StarLanguageKeep.reading(StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage))\n",
            "        _ = StarSecureStore(store: StarStoreName.choices).clear()\n"
            "        return StarLanguageKeep.reading(StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage))\n")
        self.assertIn("reading the kept language writes to the Keychain", out)

    def test_the_read_keeps_the_closed_set(self):
        # a kept value taken as it is, not through the core's closed set
        out = self.found("guard let known = LanguagePickKt.keptLanguage(storedTag: stored) else { return nil }",
                         "let known: String = stored")
        self.assertIn("the kept language is read as pinned", out)
        out = self.found("        case StarStoreRead.absent, StarStoreRead.unavailable:\n            return nil\n",
                         "        case StarStoreRead.absent:\n            return nil\n"
                         "        case StarStoreRead.unavailable:\n            return StarLanguage.english\n")
        self.assertIn("the kept language is read as pinned", out)

    def test_the_store_and_its_wipe(self):
        store = common.read_text(common.ROOT / "iosApp/StarApp/Platform/SecureStore.swift")
        self.assertIn("    case choices\n", store)
        self.assertIn('    case chosenLanguage = "language"\n', store)
        # every wipe clears it: clearAll clears every store of the closed enum, the choices store among them
        self.assertIn("for kind in StarStoreName.allCases {\n            cleared = StarSecureStore(store: kind).clear() && cleared",
                      store)
        tests = common.read_text(common.ROOT / "iosApp/StarAppTests/StarLanguageKeepTests.swift")
        self.assertIn("func testEveryWipeClearsTheKeptLanguage()", tests)
        self.assertIn("StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }", tests)
        self.assertIn("StarSecureStore.prepare(folder: folder)", tests)

    def test_one_source_for_the_language_rules(self):
        # the liaison's ruling 3: Android's demoLanguage and the iOS app both call the shared core's rule
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/Language.kt")
        self.assertIn("    AppLanguage.fromTag(demoLanguageTag(chosen?.tag, shown.tag, schoolLanguage))\n", android)
        self.assertNotIn("takeIf { it != shown }", android)
        ios = common.read_text(common.ROOT / self.FILE)
        for call in ("LanguagePickKt.languagePick(", "LanguagePickKt.demoLanguageTag(", "LanguagePickKt.languageRows(",
                     "LanguagePickKt.languageSummaryKey(", "LanguagePickKt.keptLanguage("):
            self.assertEqual(1, ios.count(call), call)
        self.assertNotIn("StarWordKey(rawValue:", ios)  # a core key reaches only the screen's closed list

    def test_the_keys_the_core_names_are_the_screens_and_androids(self):
        core = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/LanguagePick.kt")
        named = set(re.findall(r'"(language_\w+)"', core))
        self.assertEqual({"language_system", "language_en", "language_ar", "language_fr", "language_de"}, named)
        ios = common.read_text(common.ROOT / self.FILE)
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        listed = {k: v for k, v in re.findall(r'case (\w+) = "(\w+)"', words)}
        keys = re.findall(r"StarWordKey\.(language\w+)", ios[ios.index("static let rowKeys"):ios.index("static func rowWords")])
        self.assertEqual(named, {listed[k] for k in keys})
        # Android's own strings, reused as they are: each in the English and Arabic XML, no new translation
        for key in named | {"settings_language", "language_note"}:
            with self.subTest(key=key):
                self.assertIn(f'name="{key}"', common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml"))
        for key in ("language_system", "settings_language", "language_note"):
            self.assertIn(f'name="{key}"', common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml"))

    # The liaison's ruling on MainActivity.kt:317: it stays in I9c1, and the core's copy of its pick rule is pinned to it
    # by the texts of both, so neither changes without the other; I9c3 may route it through the core.
    ANDROID_PICK = "onChoose = { c -> if (c == null && chosen == null) demoFollowsPhone = true else setLanguage(c) },"
    CORE_PICK = ("if (inDemo && pickTag == null && keptTag == null) LanguagePickOutcome.FOLLOW_PHONE_IN_DEMO "
                 "else LanguagePickOutcome.KEEP")

    @classmethod
    def pick_problems(cls, android: str, core: str) -> list:
        out = []
        if android.count(cls.ANDROID_PICK) != 1:
            out.append("MainActivity.kt: the demo's pick line is not the one LanguagePick.kt copies (D-351)")
        if core.count(cls.CORE_PICK) != 1:
            out.append("LanguagePick.kt: languagePick is not the copy of MainActivity.kt's pick line (D-351)")
        return out

    def test_the_pick_rule_is_pinned_to_androids_line(self):
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/MainActivity.kt")
        core = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/LanguagePick.kt")
        self.assertEqual([], self.pick_problems(android, core))
        # Planted: Android's line changed alone, and the core's copy changed alone; each fails with its own message
        moved = android.replace("if (c == null && chosen == null)", "if (c == null)", 1)
        self.assertNotEqual(android, moved)
        self.assertEqual(["MainActivity.kt: the demo's pick line is not the one LanguagePick.kt copies (D-351)"],
                         self.pick_problems(moved, core))
        drifted = core.replace("inDemo && pickTag == null && keptTag == null", "inDemo && pickTag == null", 1)
        self.assertNotEqual(core, drifted)
        self.assertEqual(["LanguagePick.kt: languagePick is not the copy of MainActivity.kt's pick line (D-351)"],
                         self.pick_problems(android, drifted))

    def test_main_runs_the_language_rules(self):
        # R2's L1 on #284: manifest_gate.main() itself reports the D-351 rules, not only ios_language_problems
        files = self.files()
        base = {self.FILE: files[self.FILE], "iosApp/StarApp/ShellView.swift": files["iosApp/StarApp/ShellView.swift"]}
        planted = dict(base)
        planted["iosApp/StarApp/ShellView.swift"] = base["iosApp/StarApp/ShellView.swift"].replace(
            "        let talk: StarLanguageHold = tongue\n", "        let talk: StarLanguageHold = tongue\n"
            "        let _ = StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage)\n", 1)
        self.assertNotEqual(base, planted)
        message = "names the choices store or the chosen language's entry"
        code, out = run_main(manifest_gate, planted)
        self.assertNotEqual(0, code)
        self.assertIn(message, out)
        self.assertIn("(D-351)", out)
        _, clean = run_main(manifest_gate, base)
        self.assertNotIn(message, clean)

    def test_r2s_fixes_on_284_hold(self):
        # M1: every change of the demo's school, leaving the demo included, ends a demo's "Same as phone"
        shell = common.read_text(common.ROOT / "iosApp/StarApp/ShellView.swift")
        self.assertEqual(1, shell.count("        .task(id: ShellView.demoSchoolKey(held)) {\n            talk.demoSchoolChanged()\n        }\n"))
        ios = common.read_text(common.ROOT / self.FILE)
        self.assertEqual(1, ios.count("    func demoSchoolChanged() {\n        phoneFollowedAt = nil\n    }\n"))
        # L3: a pick the phone did not keep changes nothing, and the keeper's answer is never dropped
        self.assertEqual(1, ios.count("        guard keeping(pick) else { return }\n        picked = pick\n"))
        self.assertNotIn("_ = keeping(", ios)
        tests = common.read_text(common.ROOT / "iosApp/StarAppTests/StarLanguageTests.swift")
        for name in ("testAPickThePhoneDidNotKeepChangesNothing", "testSameAsPhoneEndsWhenTheDemosSchoolChanges",
                     "testLeavingTheDemoAndReturningShowsTheSchoolsLanguageAgain"):
            self.assertIn(f"func {name}()", tests)


class D352ChoicesTest(unittest.TestCase):
    """I9c2a (D-352): the kit's chip, segmented choice and family tile for the Appearance sheet; a tile's count has
    Western digits in every language through StarCounts' one call; the pictures' words are Android's own."""
    FILE = "iosApp/StarApp/StarChoices.swift"
    BARE = ('    static func bare(_ tally: Int) -> String {\n'
            '        filled("%lld", Locale(identifier: "en_US_POSIX"), tally)\n    }\n')

    @classmethod
    def bare_problems(cls, counts: str) -> list:
        # the one form, and `filled` named three times: its definition, words' call and bare's
        return [] if counts.count(cls.BARE) == 1 and counts.count("filled(") == 3 else ["StarCounts.swift: a badge's count is not the pinned bare form, "
                                                        "Western digits in every language (D-352)"]

    def test_the_bare_count_keeps_western_digits(self):
        counts = common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift")
        self.assertEqual([], self.bare_problems(counts))
        self.assertEqual(1, counts.count("String(format: pattern, locale: digits, tally)"))  # still the one call
        # Planted: the screen's locale (Arabic-Indic digits in Arabic), another pattern, a second bare form
        for old, new in (('Locale(identifier: "en_US_POSIX")', "Locale.current"), ('"%lld"', '"%@"'),
                         (self.BARE, self.BARE + self.BARE.replace("bare", "bare2"))):
            with self.subTest(new=new[:40]):
                self.assertNotEqual([], self.bare_problems(counts.replace(old, new, 1)))

    def test_the_pieces_and_their_symbols(self):
        kit = common.read_text(common.ROOT / self.FILE)
        for piece in ("struct StarChip: View {", "struct StarSegmentedChoice: View {", "struct StarSegment: View {",
                      "struct StarTile: View {", "struct StarCountBadge: View {", "enum StarSymbols {"):
            self.assertEqual(1, kit.count(piece), piece)
        # the SF Symbols the kit draws are a closed list of literals, each Android's StarIcons counterpart
        self.assertEqual(['"checkmark"', '"paintpalette"', '"book"'], re.findall(r'static let \w+ = ("[\w.]+")', kit))
        self.assertEqual(3, kit.count("Image(systemName: "))
        self.assertEqual(0, len(re.findall(r'Image\(systemName: "', kit)))  # never a literal at the call
        # each control is its own VoiceOver element: a chosen chip or segment reads as selected, a tile as one button
        self.assertEqual(2, kit.count(".accessibilityAddTraits(chosen ? .isSelected : [])")
                         + kit.count(".accessibilityAddTraits(on ? .isSelected : [])"))
        self.assertIn(".accessibilityElement(children: .ignore)\n        .accessibilityLabel(StarTile.spoken(tileWords, waiting, waitingWords))", kit)

    def test_the_pictures_words_are_androids(self):
        tests = common.read_text(common.ROOT / "iosApp/StarAppTests/StarChoicesRenderTests.swift")
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        for key in ("display_small", "display_default", "display_large", "display_extra_large", "colours_system",
                    "colours_light", "colours_dark", "theme_classic", "theme_ocean", "theme_plum", "theme_graphite",
                    "module_homework"):
            with self.subTest(key=key):
                for xml in (english, arabic):
                    found = re.search(rf'<string name="{key}">([^<]+)</string>', xml)
                    self.assertIsNotNone(found, key)
                    self.assertIn(f'"{found.group(1)}"', tests, key)
        self.assertIn('attachment.name = "kit_choices_\\(isDark ? "dark" : "light")_\\(language)"', tests)
        self.assertIn('"kit_choices_light", "kit_choices_dark"', common.read_text(common.ROOT / "iosApp/ci.sh"))

    # R2's M1 on #285: side by side, every segment holds every label of the choice drawn hidden with the tick, so each
    # is as wide as the widest label chosen and the row's ideal width is that times the count plus the gaps:
    # ViewThatFits stacks exactly when an equal share would cut a label.
    EQUAL_RULE = (
        "            HStack(spacing: StarSpace.sm) {\n                ForEach(slots, id: \\.self) { slot in\n"
        "                    StarSegment(words: labels[slot], on: chosen == slot, sizing: labels) {\n",
        "                ForEach(Array(sizing.indices), id: \\.self) { other in\n"
        "                    StarSegmentFace(words: sizing[other], on: true, oneLine: true, look: look)\n"
        "                        .opacity(0)\n                        .accessibilityHidden(true)\n",
        "                    StarSegment(words: labels[slot], on: chosen == slot, sizing: []) {\n",
        "        ViewThatFits(in: .horizontal) {\n",
    )

    @classmethod
    def equal_row_problems(cls, kit: str) -> list:
        if all(kit.count(part) == 1 for part in cls.EQUAL_RULE):
            return []
        return ["StarChoices.swift: the segments sit side by side only when the widest label, chosen, fits an equal "
                "share (D-352)"]

    def test_the_equal_share_rule(self):
        kit = common.read_text(common.ROOT / self.FILE)
        self.assertEqual([], self.equal_row_problems(kit))
        for old, new in (("on: chosen == slot, sizing: labels)", "on: chosen == slot, sizing: [])"),  # sums of own widths
                         ("StarSegmentFace(words: sizing[other], on: true,", "StarSegmentFace(words: sizing[other], on: false,"),  # no tick room
                         ("                        .opacity(0)\n", ""),                          # the others shown
                         ("ViewThatFits(in: .horizontal) {", "ViewThatFits(in: .vertical) {")):
            with self.subTest(new=new):
                self.assertNotEqual(kit, kit.replace(old, new, 1))
                self.assertNotEqual([], self.equal_row_problems(kit.replace(old, new, 1)))

    # R2's L1 on #285: the chip's tick and the badge hidden from VoiceOver, the tile a button, its label shrinking to 60%
    L1_DETAILS = (
        "                        .frame(width: 18, height: 18)\n                        .accessibilityHidden(true)\n",
        # R2's L1 on #285 (D-353): the segment's tick too
        "                    .frame(width: 20, height: 20)\n                    .accessibilityHidden(true)\n",
        "            .background(Capsule().fill(colors.onSolid))\n            .accessibilityHidden(true)\n",
        "        .accessibilityAddTraits(.isButton)\n",
        "                    .minimumScaleFactor(StarTile.readableFloor(0.6, twoLines / baseLines))\n",  # D-353: D-160's floor
    )

    def test_r2s_details_hold(self):
        kit = common.read_text(common.ROOT / self.FILE)
        for detail in self.L1_DETAILS:
            with self.subTest(detail=detail.strip()[:40]):
                self.assertEqual(1, kit.count(detail))
                self.assertEqual(0, kit.replace(detail, "", 1).count(detail))  # planted: the detail dropped
        # L2: the tile reads its count's words after its label, from Android's home_tile_waiting
        self.assertIn(".accessibilityLabel(StarTile.spoken(tileWords, waiting, waitingWords))", kit)
        self.assertIn('case homeTileWaiting = "home_tile_waiting"',
                      common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift"))
        # L5: the chosen segment's fill is the look's, one place
        self.assertIn("        let deep: Color = look.chosenFill\n", kit)
        self.assertNotIn("StarThemes.", kit)


class D354OnboardingTest(unittest.TestCase):
    """I8b2a (D-354): the onboarding pages that send nothing, keep nothing and show Android's words."""

    FRAME = "shared/src/commonMain/kotlin/com/starucation/core/state/OnboardingFrame.kt"
    PAGES = "iosApp/StarApp/StarOnboarding.swift"
    FORM = "iosApp/StarApp/StarFormScreen.swift"
    SENDS = ("chooseSignIn", "signIn", "submitCode", "setUpTwoStep", "submitNewPassword")

    @classmethod
    def core_keys(cls) -> set:
        """The keys OnboardingFrame names."""
        kotlin = common.read_text(common.ROOT / cls.FRAME)
        return (set(re.findall(r'Words\("(\w+)"', kotlin)) | set(re.findall(r'"(refusal_\w+)"', kotlin))
                | set(re.findall(r'"(sign_in_\w+)"', kotlin)) | set(re.findall(r'"(password_rejected_\w+)"', kotlin)))

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def test_the_words_are_androids_in_both_languages(self):
        keys = self.core_keys()
        keys = {k for k in keys if not k.startswith("sign_in_")}  # D-355's, held by D355SignInTest
        keys -= {"two_step_body", "two_step_wrong"}  # D-356's, held by D356WiringTest
        keys = {k for k in keys if not k.startswith(("setup_two_step_", "recovery_codes_", "new_password_",
                                                      "password_rejected_"))}  # D-357's, held by D357AccountSetupTest
        self.assertEqual(19, len(keys))  # Welcome 3 (the version included), the challenge 2, six refusals 12, Update required 2
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        block = words[words.index("    // D-354"):words.index("    // D-355", words.index("    // D-354"))]
        cased = set(re.findall(r'case \w+ = "(\w+)"', block))
        self.assertTrue(keys <= cased, keys - cased)
        self.assertEqual({"welcome_explore_demo", "start_again"}, cased - keys)  # the two the page names itself
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        for key in sorted(cased):
            with self.subTest(key=key):
                self.assertIn(f'<string name="{key}">', english)
                self.assertIn(f'<string name="{key}">', arabic)
        # Welcome has no Sign in in I8b2a (the liaison's ruling): neither its words nor a key for them; since D-355 the
        # pages file draws Sign in's own page from the frame's parts, and no Sign in button or its words of its own
        self.assertNotIn("sign_in", block)
        pages = common.read_text(common.ROOT / self.PAGES)
        self.assertNotIn("StarWordKey.signIn", pages)
        self.assertEqual(1, pages.count("StarSignInPage(showing: signing, shown: words, onSubmit: onSubmitSignIn)"))

    def test_no_page_sends_or_keeps(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_onboarding_problems(files))
        for call in self.SENDS:
            for where in (self.PAGES, "iosApp/StarApp/ShellView.swift", "iosApp/StarApp/StarToday.swift"):
                with self.subTest(call=call, where=where):
                    planted = dict(files)
                    planted[where] += f"\nfunc starPlanted(_ app: IosApp) {{ app.model.{call}() }}\n"
                    self.assertIn(f"calls the model's {call}, which sends",
                                  "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        for where, line in ((self.PAGES, "StarTextField(labelled: a, holding: $b, kind: StarFieldKind.plain)"),
                            (self.PAGES, "SecureField(a, text: $b)"), (self.FORM, "UserDefaults.standard"),
                            (self.FORM, "StarSecureStore(store: StarStoreName.session)"), (self.PAGES, "@AppStorage(\"a\") var b = 1")):
            with self.subTest(line=line):
                planted = dict(files)
                planted[where] += "\nlet starPlanted = { " + line + " }\n"
                self.assertIn("an onboarding page holds no field and keeps nothing",
                              "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        # a comment that names a send is no call
        quiet = dict(files)
        quiet[self.PAGES] += "\n// signIn( comes with I8b2b\n"
        self.assertEqual([], manifest_gate.ios_onboarding_problems(quiet))

    def test_the_root_takes_its_three_screen_changes(self):
        files = self.files()
        shell = "iosApp/StarApp/ShellView.swift"
        for old, new in (("core.model.openDemo(schoolId: nil)", "core.model.endDemo()"),
                         ("core.model.startAgain()", "core.model.openDemo(schoolId: nil)"),
                         ("core.model.backToWelcome()", "core.model.startAgain()"),
                         ("} else if let showing = held.app.onboarding() {", "} else if let showing = held.app.onboarding(), true {")):
            with self.subTest(new=new):
                planted = dict(files)
                self.assertEqual(1, planted[shell].count(old), old)
                planted[shell] = planted[shell].replace(old, new, 1)
                self.assertIn("the root's onboarding page takes only its three screen changes",
                              "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        gone = {k: v for k, v in files.items() if k != self.FORM}
        self.assertIn(f"{self.FORM}: missing", "\n".join(manifest_gate.ios_onboarding_problems(gone)))

    def test_the_main_runs_the_onboarding_rule(self):
        root = common.ROOT
        ios = [common.rel(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")]
        base = {name: common.read_text(root / name) for name in ios + [
            "androidApp/src/main/AndroidManifest.xml", "androidApp/src/main/java/com/starucation/app/MainActivity.kt"]}
        base.update({name: (root / name).read_bytes() for name in manifest_gate.XCODE_SHARED_RESOURCES})
        code, out = run_main(manifest_gate, base)
        self.assertNotIn("which sends", out)
        planted = dict(base, **{self.PAGES: base[self.PAGES] + "\nfunc starPlanted(_ app: IosApp) { app.model.chooseSignIn() }\n"})
        code, out = run_main(manifest_gate, planted)
        self.assertEqual(1, code, out)
        self.assertIn(f"{self.PAGES}: calls the model's chooseSignIn, which sends", out)

    def test_no_link_leaves_the_app(self):
        # the liaison's ruling on departure 1: Privacy, "Open the website" and "Open the store" come later
        for name in (self.PAGES, self.FORM):
            text = common.read_text(common.ROOT / name)
            with self.subTest(name=name):
                self.assertIsNone(re.search(r"openURL|(?<![\w.])Link\s*\(|UIApplication|https?:", text))
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        for key in ("privacy_notice", "open_school_website", "update_open_store"):
            self.assertNotIn(f'"{key}"', words)


class D355SignInTest(unittest.TestCase):
    """I8b2b's first step (D-355): Sign in drawn, inert, keeping nothing typed; "Powered by LDS" in every language."""

    FILE = "iosApp/StarApp/StarSignIn.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def test_the_words_are_androids_in_both_languages(self):
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        block = words[words.index("    // D-355"):words.index("    // D-356", words.index("    // D-355"))]
        cased = set(re.findall(r'case \w+ = "(\w+)"', block))
        self.assertEqual(11, len(cased))
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        for key in sorted(cased - {"powered_by"}):
            with self.subTest(key=key):
                self.assertIn(f'<string name="{key}">', english)
                self.assertIn(f'<string name="{key}">', arabic)
        # the frame's sign-in keys are all on the closed list
        self.assertTrue({k for k in D354OnboardingTest.core_keys() if k.startswith("sign_in_")} <= cased)

    @staticmethod
    def powered_problems(english: str, catalogue: dict) -> list:
        # the liaison's ruling: one text in every language, read from values for both (translatable="false")
        line = re.search(r'<string name="powered_by"([^>]*)>([^<]*)</string>', english)
        if not line or 'translatable="false"' not in line.group(1):
            return ["powered_by is not values' one untranslatable text"]
        found = catalogue.get("strings", {}).get("powered_by", {}).get("localizations", {})
        return [f"the catalogue's {tongue} powered_by is not values' text" for tongue in ("en", "ar")
                if found.get(tongue, {}).get("stringUnit", {}).get("value") != line.group(2)]

    def test_powered_by_is_one_text_in_both_languages(self):
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        catalogue = json.loads(common.read_text(common.ROOT / "iosApp/StarApp/Localizable.xcstrings"))
        self.assertEqual([], self.powered_problems(english, catalogue))
        self.assertNotIn('name="powered_by"', common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml"))
        gone = json.loads(json.dumps(catalogue))
        del gone["strings"]["powered_by"]["localizations"]["ar"]
        self.assertEqual(["the catalogue's ar powered_by is not values' text"], self.powered_problems(english, gone))
        self.assertTrue(self.powered_problems(english.replace('name="powered_by" translatable="false"', 'name="powered_by"'),
                                              catalogue))
        self.assertIn("StarWordKey.poweredBy", common.read_text(common.ROOT / "iosApp/StarApp/StarFormScreen.swift"))

    def test_sign_in_keeps_nothing_and_sends_nothing(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_onboarding_problems(files))
        cases = {
            "a third state": ('    @State private var secret = ""\n', '    @State private var secret = ""\n    @State private var spare = ""\n',
                              "in its two @State values alone"),
            "a scene-kept field": ('    @State private var account = ""', '    @SceneStorage("a") private var account = ""',
                                   "in its two @State values alone"),
            "a binding": ('    let shown: StarLanguage?\n', '    let shown: StarLanguage?\n    @Binding var leak: String\n',
                          "in its two @State values alone"),
            "the Keychain": ("    var body: some View {\n", "    var body: some View {\n        let _ = StarSecureStore(store: StarStoreName.session)\n",
                             "Sign in keeps nothing it is typed"),
            "the pasteboard": ("    var body: some View {\n", "    var body: some View {\n        let _ = UIPasteboard.general\n",
                               "Sign in keeps nothing it is typed"),
            "an uncapped email": ("whenSent(OnboardingFrameKt.typedUpTo(typed: entered, most: 254), ", "whenSent(entered, ",
                                  "sends the capped email and password"),
            "a larger cap": ("typedUpTo(typed: word, most: 256)", "typedUpTo(typed: word, most: 4096)",
                             "sends the capped email and password"),
            "always ready": ("ready: !given.busy && OnboardingFrameKt", "ready: true || !given.busy && OnboardingFrameKt",
                             "sends the capped email and password"),
            # R2's L1 on #297: a blank check that lets a line break through
            "spaces only": ("OnboardingFrameKt.filledIn(typed: entered)", "!entered.trimmingCharacters(in: .whitespaces).isEmpty",
                            "sends the capped email and password"),
            "no email cap": ("&& OnboardingFrameKt.withinCap(typed: entered, most: 254)", "", "sends the capped email and password"),
            "a wider password cap": ("withinCap(typed: word, most: 256)", "withinCap(typed: word, most: 257)",
                                     "sends the capped email and password"),
            "no backstop": ("typedUpTo(typed: word, most: 256)", "word", "sends the capped email and password"),
            "a second send": ("    var body: some View {\n", "    var body: some View {\n        let _ = { whenSent(\"a\", \"b\") }\n",
                              "sends the capped email and password"),
        }
        for why, (old, new, message) in cases.items():
            with self.subTest(why=why):
                planted = dict(files)
                self.assertEqual(1, planted[self.FILE].count(old), old)
                planted[self.FILE] = planted[self.FILE].replace(old, new, 1)
                self.assertIn(message, "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        # and the D-354 rule still refuses a send from this file
        planted = dict(files)
        planted[self.FILE] += "\nfunc starPlanted(_ app: IosApp) { app.model.signIn(id: a, password: b) }\n"
        self.assertIn("calls the model's signIn, which sends", "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        gone = {k: v for k, v in files.items() if k != self.FILE}
        self.assertIn(f"{self.FILE}: missing", "\n".join(manifest_gate.ios_onboarding_problems(gone)))

    def test_every_form_of_a_send_fails_both_gates(self):
        # R2's M1 on #295: a method reference, a key path and the call each fail manifest_gate and privacy_gate; the
        # frame's parts are `signInParts`, so no app name is a send's
        files = self.files()
        shell = "iosApp/StarApp/ShellView.swift"
        anchor = "        let core: IosApp = held.app\n"
        self.assertEqual(1, files[shell].count(anchor))
        for name in D354OnboardingTest.SENDS:
            for form in (f"        let pick = core.model.{name}\n", f"        let path = \\AppModel.{name}\n",
                         f"        let path = \\.{name}\n", f"        core.model.{name}(id: \"a\", password: \"b\")\n"):
                with self.subTest(form=form.strip()):
                    planted = dict(files)
                    planted[shell] = planted[shell].replace(anchor, anchor + form, 1)
                    self.assertIn(f"calls the model's {name}, which sends",
                                  "\n".join(manifest_gate.ios_onboarding_problems(planted)))
                    self.assertTrue(any(f"closed list: {name} " in p + " "
                                        for p in privacy_gate.swift_allowlist_problems(shell, planted[shell])), form)
        for name in D354OnboardingTest.SENDS:
            self.assertNotIn(name, privacy_gate.SWIFT_ALLOWED_API)
        self.assertIn("signInParts", privacy_gate.SWIFT_ALLOWED_API)

    def test_a_backticked_send_fails_both_gates(self):
        # R2's L2 on #295: `signIn` in backticks is the same name
        files = self.files()
        shell = "iosApp/StarApp/ShellView.swift"
        anchor = "        let core: IosApp = held.app\n"
        for form in ("        core.model.`signIn`(id: \"a\", password: \"b\")\n", "        let pick = core.model.`signIn`\n"):
            with self.subTest(form=form.strip()):
                planted = dict(files)
                planted[shell] = planted[shell].replace(anchor, anchor + form, 1)
                self.assertIn("calls the model's signIn, which sends", "\n".join(manifest_gate.ios_onboarding_problems(planted)))
                self.assertTrue(any("closed list: signIn " in p + " " or "closed list: `signIn`" in p
                                    for p in privacy_gate.swift_allowlist_problems(shell, planted[shell])), form)

    def test_no_ios_kotlin_reaches_a_send(self):
        # R2's L1 on #295: the bridge Swift calls is read too; no iosMain Kotlin names a send today
        files = {common.rel(p): common.read_text(p) for p in common.tracked_files()
                 if common.rel(p).startswith(("iosApp/", manifest_gate.IOS_KOTLIN_MAIN))}
        kotlin = [k for k in files if k.startswith(manifest_gate.IOS_KOTLIN_MAIN) and k.endswith(".kt")]
        self.assertGreater(len(kotlin), 5)
        self.assertEqual([], manifest_gate.ios_onboarding_problems(files))
        app = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
        screen = "    fun screenKind(): ScreenKind = model.screen.value.kind()\n"
        self.assertEqual(1, files[app].count(screen))
        for old, new in (
                (screen, '    fun screenKind(): ScreenKind = model.screen.value.kind().also { model.signIn("a", "b") }\n'),
                (screen, screen + "    fun go(a: String, b: String) = model.signIn(a, b)\n"),
                (screen, screen + "    val pick = model::signIn\n"),
                (screen, screen + "    fun go(a: String) = with(model) { submitCode(a) }\n"),
                (screen, screen + "    fun go() = model.`chooseSignIn`()\n")):
            with self.subTest(new=new.strip()[-50:]):
                planted = dict(files)
                planted[app] = planted[app].replace(old, new, 1)
                self.assertIn("which sends; no iOS Kotlin reaches a send", "\n".join(manifest_gate.ios_onboarding_problems(planted)))
        # a comment that names one is no call
        quiet = dict(files)
        quiet[app] = quiet[app].replace(screen, screen + "    // signIn comes with D-356\n", 1)
        self.assertEqual([], manifest_gate.ios_onboarding_problems(quiet))

    def test_the_main_reads_the_ios_kotlin(self):
        # R2's L1 on #295: manifest_gate.main() passes iosMain's Kotlin to the rule
        root = common.ROOT
        names = [common.rel(p) for p in common.tracked_files() if common.rel(p).startswith(("iosApp/", manifest_gate.IOS_KOTLIN_MAIN))]
        base = {name: common.read_text(root / name) for name in names + [
            "androidApp/src/main/AndroidManifest.xml", "androidApp/src/main/java/com/starucation/app/MainActivity.kt"]}
        base.update({name: (root / name).read_bytes() for name in manifest_gate.XCODE_SHARED_RESOURCES})
        code, out = run_main(manifest_gate, base)
        self.assertNotIn("no iOS Kotlin reaches a send", out)
        app = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
        planted = dict(base, **{app: base[app] + '\nfun starPlanted(m: AppModel) = m.signIn("a", "b")\n'})
        code, out = run_main(manifest_gate, planted)
        self.assertEqual(1, code, out)
        self.assertIn(f"{app}: names the model's signIn, which sends", out)


class D356WiringTest(unittest.TestCase):
    """D-356: Welcome's Sign in behind the switch, Sign in's and the two-step code's sends as the root's pinned calls, and
    no iOS Kotlin reaching MobileApi elsewhere."""

    SHELL = "iosApp/StarApp/ShellView.swift"
    PAGES = "iosApp/StarApp/StarOnboarding.swift"
    TWO = "iosApp/StarApp/StarTwoStep.swift"
    APP = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
    GRAPH = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"
    REQUESTS = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosRequests.kt"
    SHELL_KT = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosShell.kt"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith(("iosApp/", "shared/src/"))}

    def onboarding(self, files):
        return "\n".join(manifest_gate.ios_onboarding_problems(
            {k: v for k, v in files.items() if k.startswith(("iosApp/", manifest_gate.IOS_KOTLIN_MAIN))}))

    def hold(self, files):
        return "\n".join(manifest_gate.ios_request_hold_problems(
            {k: v for k, v in files.items() if (k.startswith("shared/src/") and "Main/" in k and k.endswith(".kt"))
             or (k.startswith("iosApp/") and k.endswith(".swift"))}))

    def planted(self, files, where, old, new):
        out = dict(files)
        self.assertEqual(1, out[where].count(old), (where, old))
        out[where] = out[where].replace(old, new, 1)
        return out

    def test_the_words_are_androids_with_the_plural_in_six_arabic_forms(self):
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        block = words[words.index("    // D-356"):words.index("    // D-357", words.index("    // D-356"))]
        cased = set(re.findall(r'case \w+ = "(\w+)"', block))
        self.assertEqual(6, len(cased))
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        for key in sorted(cased):
            with self.subTest(key=key):
                self.assertIn(f'<string name="{key}">', english)
                self.assertIn(f'<string name="{key}">', arabic)
        plural = arabic[arabic.index('<plurals name="two_step_wrong">'):]
        plural = plural[:plural.index("</plurals>")]
        self.assertEqual({"zero", "one", "two", "few", "many", "other"}, set(re.findall(r'quantity="(\w+)"', plural)))
        self.assertIn('case twoStepWrong = "two_step_wrong"', common.read_text(common.ROOT / "iosApp/StarApp/StarCounts.swift"))
        self.assertTrue({"two_step_body", "two_step_wrong"} <= D354OnboardingTest.core_keys())

    def test_the_root_makes_its_three_calls_alone(self):
        files = self.files()
        self.assertEqual("", self.onboarding(files))
        anchor = "        let core: IosApp = held.app\n"
        for form, message in (
                ("        let spare = { core.model.signIn(id: entered, password: word) }\n", "makes its pinned model call"),
                ("        let spare = { core.model.chooseSignIn() }\n", "makes its pinned model call"),
                ("        let spare = { core.model.setUpTwoStep(code: nil) }\n", "which sends"),
                ("        let spare = { core.model.submitNewPassword(password: \"a\") }\n", "which sends"),
                ("        let spare = core.model.submitCode\n", "which sends")):
            with self.subTest(form=form.strip()):
                planted = self.planted(files, self.SHELL, anchor, anchor + form)
                self.assertIn(message, self.onboarding(planted))
                self.assertTrue(privacy_gate.swift_allowlist_problems(self.SHELL, planted[self.SHELL]), form)
        # a call from a page file, in the root's own words
        planted = dict(files)
        planted[self.PAGES] += "\nfunc starPlanted(_ core: IosApp) { core.model.submitCode(code: digits) }\n"
        self.assertIn("a send is the root's pinned call alone", self.onboarding(planted))
        self.assertTrue(privacy_gate.swift_allowlist_problems(self.PAGES, planted[self.PAGES]))

    def test_welcome_offers_sign_in_only_from_the_bridge(self):
        files = self.files()
        for where, old, new, message in (
                (self.PAGES, "if onboard.offersSignIn {", "if true || onboard.offersSignIn {", "drawn once, where the frame offers it"),
                (self.PAGES, "            if onboard.offersDemo {", "            StarWelcomeSignIn(shown: words, onSignIn: onSignIn)\n"
                 "            if onboard.offersDemo {", "drawn once, where the frame offers it"),
                (self.SHELL, "        let core: IosApp = held.app\n", "        let core: IosApp = held.app\n        let made = "
                 "OnboardingFrameKt.onboardingFrame(screen: ScreenWelcome.shared, demoEnabled: true, appVersion: \"1\", "
                 "signInOffered: true)\n", "the onboarding frame comes from the bridge alone")):
            with self.subTest(new=new.strip()[:50]):
                self.assertIn(message, self.onboarding(self.planted(files, where, old, new)))

    def test_the_two_step_page_keeps_nothing_and_sends_through_its_closure(self):
        files = self.files()
        for old, new, message in (
                ('    @State private var recovery = false\n', '    @State private var recovery = false\n    @State private var spare = ""\n',
                 "in its two @State values alone"),
                ('    @State private var code = ""', '    @AppStorage("code") private var code = ""', "in its two @State values alone"),
                ("    var body: some View {\n", "    var body: some View {\n        let _ = UserDefaults.standard\n",
                 "keeps nothing it is typed"),
                ("typedUpTo(typed: digits, most: 64)", "typedUpTo(typed: digits, most: 640)", "sends the capped code"),
                ("&& OnboardingFrameKt.withinCap(typed: digits, most: 64)", "", "sends the capped code"),
                ("OnboardingFrameKt.filledIn(typed: digits)", "!digits.trimmingCharacters(in: .whitespaces).isEmpty",
                 "sends the capped code"),
                ("withinCap(typed: digits, most: 64)", "withinCap(typed: digits, most: 65)", "sends the capped code"),
                ("whenSent(OnboardingFrameKt.typedUpTo(typed: digits, most: 64))", "whenSent(digits)", "sends the capped code"),
                ("    var body: some View {\n", "    var body: some View {\n        let _ = { whenSent(\"1\") }\n",
                 "sends the capped code")):
            with self.subTest(new=new.strip()[:50]):
                self.assertIn(message, self.onboarding(self.planted(files, self.TWO, old, new)))
        gone = {k: v for k, v in files.items() if k != self.TWO}
        self.assertIn(f"{self.TWO}: missing", self.onboarding(gone))
        self.assertIn("StarFieldKind.signInCode", files[self.TWO])  # the one-time-code field, never kept

    def test_no_ios_kotlin_reaches_mobile_api_elsewhere(self):
        # the liaison's ruling 4: the structural rule first, then MobileApi's send names as calls and references; the
        # tree today has no hit (a false match would fail this)
        files = self.files()
        self.assertEqual("", self.onboarding(files))
        screen = "    fun screenKind(): ScreenKind = model.screen.value.kind()\n"
        for new, message in (
                ("    fun go(c: String, k: String) = graph.api().secondStep(c, k)\n", "names MobileApi or its api()"),
                ("    fun go() = MobileApi(HeldTransport, graph.host, appVersion)\n", "names MobileApi or its api()"),
                ("    fun go(a: com.starucation.core.api.MobileApi, c: String) = a.enrol(c)\n", "names MobileApi or its api()"),
                ("    fun go(a: Nothing, c: String) = a.enrol(c)\n", "names MobileApi's enrol, which sends"),
                ("    val pick = Nothing::changeTemporaryPassword\n", "names MobileApi's changeTemporaryPassword"),
                ("    val pick = graph::api\n", "names MobileApi or its api()")):
            with self.subTest(new=new.strip()[:50]):
                self.assertIn(message, self.onboarding(self.planted(files, self.APP, screen, screen + new)))
        # a pinned text twice in the graph
        decl = "override fun api(): MobileApi"
        quiet = dict(files)
        quiet[self.GRAPH] += "\nprivate object Spare { fun x() = 1 }\n// " + decl + "\n"
        self.assertEqual("", self.onboarding(quiet))  # a comment is no code
        pinned = manifest_gate.IOS_GRAPH_API_ALLOWED[3]
        twice = dict(files)
        twice[self.GRAPH] += "\nprivate val starA = run { " + pinned + " }\nprivate val starB = run { " + pinned + " }\n"
        self.assertIn("holds a pinned MobileApi text more than once", self.onboarding(twice))
        # the shell's own markRead and the session's signOut are no MobileApi call
        self.assertIn("model.markRead(", files[self.SHELL_KT])

    def test_the_switch_is_read_once_for_welcome(self):
        files = self.files()
        self.assertEqual("", self.hold(files))
        self.assertEqual(1, files[self.REQUESTS].count("fun requestsAllowed(): Boolean = IOS_REQUESTS_ALLOWED"))
        for where, old, new, message in (
                (self.SHELL_KT, "class IosShell", "val starPlanted = requestsAllowed()\nclass IosShell", "names requestsAllowed 1"),
                (self.APP, "signInOffered = requestsAllowed())", "signInOffered = true)", "names requestsAllowed 0"),
                (self.REQUESTS, "fun requestsAllowed(): Boolean = IOS_REQUESTS_ALLOWED",
                 "fun requestsAllowed(): Boolean = IOS_REQUESTS_ALLOWED\nfun spare(): Boolean = IOS_REQUESTS_ALLOWED",
                 "names IOS_REQUESTS_ALLOWED 3"),
                (self.SHELL, "        let core: IosApp = held.app\n",
                 "        let core: IosApp = held.app\n        let _ = IosRequestsKt.requestsAllowed()\n",
                 "names the transport or the hold switch"),
                # the reader's own name, however it is reached
                (self.SHELL, "        let core: IosApp = held.app\n",
                 "        let core: IosApp = held.app\n        let _ = core.requestsAllowed\n",
                 "names the transport or the hold switch")):
            with self.subTest(new=new.strip()[:50]):
                self.assertIn(message, self.hold(self.planted(files, where, old, new)))


class D357AccountSetupTest(unittest.TestCase):
    """D-357: set-up, the recovery codes and the new password; the secrets plain and hidden while captured; the one
    capture reader; codesKept local."""

    SHELL = "iosApp/StarApp/ShellView.swift"
    SETUP = "iosApp/StarApp/StarSetUpTwoStep.swift"
    CODES = "iosApp/StarApp/StarRecoveryCodes.swift"
    PASSWORD = "iosApp/StarApp/StarNewPassword.swift"
    CAPTURE = "iosApp/StarApp/StarCapture.swift"
    PAGES = "iosApp/StarApp/StarOnboarding.swift"

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files()
                if common.rel(p).startswith(("iosApp/", manifest_gate.IOS_KOTLIN_MAIN))}

    def onboarding(self, files):
        return "\n".join(manifest_gate.ios_onboarding_problems(files))

    def cover(self, files):
        return "\n".join(manifest_gate.ios_cover_window_problems(files))

    def planted(self, files, where, old, new):
        out = dict(files)
        self.assertEqual(1, out[where].count(old), (where, old))
        out[where] = out[where].replace(old, new, 1)
        return out

    def test_the_words_are_androids_in_both_languages(self):
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        block = words[words.index("    // D-357"):words.index("}", words.index("    // D-357"))]
        cased = set(re.findall(r'case \w+ = "(\w+)"', block))
        self.assertEqual(19, len(cased))
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        for key in sorted(cased):
            with self.subTest(key=key):
                self.assertIn(f'<string name="{key}">', english)
                self.assertIn(f'<string name="{key}">', arabic)

    def test_the_root_makes_its_new_calls_alone(self):
        files = self.files()
        self.assertEqual("", self.onboarding(files))
        anchor = "        let core: IosApp = held.app\n"
        for form, message in (
                ("        let spare = { core.model.setUpTwoStep(code: nil) }\n", "makes its pinned model call"),
                ("        let spare = { core.model.setUpTwoStep(code: \"1\") }\n", "which sends"),
                ("        let spare = { core.model.submitNewPassword(password: \"x\") }\n", "which sends"),
                ("        let spare = core.model.submitNewPassword\n", "which sends")):
            with self.subTest(form=form.strip()):
                planted = self.planted(files, self.SHELL, anchor, anchor + form)
                self.assertIn(message, self.onboarding(planted))
                self.assertTrue(privacy_gate.swift_allowlist_problems(self.SHELL, planted[self.SHELL]), form)

    def test_codes_kept_sends_nothing(self):
        # the liaison's condition: the codes kept only move on, locally
        flow = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/auth/SignInFlow.kt")
        model = common.read_text(common.ROOT / "shared/src/commonMain/kotlin/com/starucation/core/state/AppModel.kt")
        def local(text, head):
            at = text.index(head)
            body = text[at:text.index("\n    }\n", at)]
            return "suspend" not in text[max(0, at - 20):at] and not re.search(r"\bapi\b|\bcall\(|scope\.launch|\bsend", body)
        self.assertTrue(local(flow, "fun codesKept(): State {"))
        self.assertTrue(local(model, "fun codesKept() {"))
        self.assertFalse(local(flow.replace("fun codesKept(): State {", "suspend fun codesKept(): State {"),
                               "fun codesKept(): State {"))
        self.assertFalse(local(model.replace("fun codesKept() {\n", "fun codesKept() {\n        scope.launch { }\n"),
                               "fun codesKept() {"))

    def test_each_page_keeps_nothing_and_sends_through_its_closure(self):
        files = self.files()
        cases = (
            (self.SETUP, '    @State private var code = ""\n', '    @State private var code = ""\n    @State private var spare = ""\n',
             "in its pinned @State values alone"),
            (self.SETUP, "typedUpTo(typed: digits, most: 8)", "typedUpTo(typed: digits, most: 80)", "closures' calls are as pinned"),
            (self.SETUP, "OnboardingFrameKt.setupCodeReady(typed: digits)", "true", "closures' calls are as pinned"),
            (self.SETUP, "    var body: some View {\n", "    var body: some View {\n        let _ = { whenSent(\"1\") }\n",
             "closures' calls are as pinned"),
            (self.CODES, "    var body: some View {\n", "    @State private var spare = \"\"\n    var body: some View {\n",
             "in its pinned @State values alone"),
            (self.CODES, "    var body: some View {\n", "    var body: some View {\n        let _ = { whenKept() }\n",
             "closures' calls are as pinned"),
            (self.PASSWORD, "withinCap(typed: word, most: 256)", "withinCap(typed: word, most: 2560)", "closures' calls are as pinned"),
            (self.PASSWORD, "whenSent(OnboardingFrameKt.typedUpTo(typed: word, most: 256))", "whenSent(word)",
             "closures' calls are as pinned"),
            (self.PASSWORD, "    var body: some View {\n", "    var body: some View {\n        let _ = UserDefaults.standard\n",
             "the page keeps nothing"),
        )
        for where, old, new, message in cases:
            with self.subTest(where=where, new=new.strip()[:40]):
                self.assertIn(message, self.onboarding(self.planted(files, where, old, new)))
        for page in (self.SETUP, self.CODES, self.PASSWORD):
            gone = {k: v for k, v in files.items() if k != page}
            self.assertIn(f"{page}: missing", self.onboarding(gone))

    def test_the_secrets_are_plain_and_hidden_while_captured(self):
        files = self.files()
        for where in (self.SETUP, self.CODES):
            for old, new, message in (
                    ("if captured {", "if false {", "shows as plain text only while the screen is not captured"),
                    (".environment(\\.layoutDirection, .leftToRight)\n", ".environment(\\.layoutDirection, .leftToRight)\n"
                     "                    .textSelection(.enabled)\n", "never selected, copied, shared"),
                    ("    var body: some View {\n", "    var body: some View {\n        let _ = UIPasteboard.general\n",
                     "never selected, copied, shared"),
                    ("    var body: some View {\n", "    var body: some View {\n        let _ = print(parts)\n",
                     "never selected, copied, shared"),
                    ("    var body: some View {\n", "    var body: some View {\n        let _ = ShareLink(item: \"x\")\n",
                     "never selected, copied, shared")):
                with self.subTest(where=where, new=new.strip()[:40]):
                    self.assertIn(message, self.onboarding(self.planted(files, where, old, new)))

    def test_the_one_capture_reader(self):
        files = self.files()
        self.assertEqual("", self.cover(files))
        for old, new in (("told(window?.windowScene?.screen.isCaptured ?? false)", "told(UIScreen.main.isCaptured)"),
                         ("isUserInteractionEnabled = false", "isUserInteractionEnabled = true"),
                         ("queue: OperationQueue.main", "queue: nil")):
            with self.subTest(new=new):
                self.assertIn("must hold, as pinned, the whole capture reader", self.cover(self.planted(files, self.CAPTURE, old, new)))
        # the liaison's condition: no observer outlives the probe: removed in deinit, and both closures hold it weakly
        flat = " ".join(files[self.CAPTURE].split())
        self.assertIn("deinit { if let watching { NotificationCenter.default.removeObserver(watching) } }", flat)
        self.assertEqual(2, flat.count("[weak self]"))
        self.assertNotIn("probe.look()", flat)
        for old, new in (("NotificationCenter.default.removeObserver(watching)", "_ = watching"),
                         ("queue: OperationQueue.main) { [weak self] _ in", "queue: OperationQueue.main) { _ in"),
                         ("{ [weak self] (_: StarCaptureProbe, _: UITraitCollection) in", "{ (_: StarCaptureProbe, _: UITraitCollection) in")):
            with self.subTest(leak=new):
                self.assertIn("must hold, as pinned, the whole capture reader", self.cover(self.planted(files, self.CAPTURE, old, new)))
        # its names stay in its file, and the watch is read by the onboarding pages alone
        planted = dict(files)
        planted["iosApp/StarApp/StarToday.swift"] += "\nlet starPlanted = StarCaptureWatch { _ in }\n"
        self.assertIn("reads the screen's capture", self.onboarding(planted))
        planted = dict(files)
        planted["iosApp/StarApp/StarToday.swift"] += "\nlet starPlanted = NotificationCenter.default\n"
        self.assertIn("names NotificationCenter", self.cover(planted))
        self.assertTrue(privacy_gate.swift_allowlist_problems("iosApp/StarApp/StarToday.swift",
                                                              "import UIKit\nlet a = UIScreen.capturedDidChangeNotification\n"))
        for old, new in (("let captured: Bool = givenCapture ?? watchedCapture ?? true", "let captured: Bool = false"),
                         # R2's L1 on #301: the watch starts open, or an unknown reading counts as not captured
                         ("@State private var watchedCapture: Bool? = nil", "@State private var watchedCapture: Bool? = false"),
                         ("@State private var watchedCapture: Bool? = nil", "@State private var watchedCapture = false"),
                         ("let captured: Bool = givenCapture ?? watchedCapture ?? true",
                          "let captured: Bool = givenCapture ?? watchedCapture ?? false"),
                         (".background(StarCaptureWatch { now in\n            watchedCapture = now\n        })", "")):
            with self.subTest(new=new):
                self.assertIn("through the one watch", self.onboarding(self.planted(files, self.PAGES, old, new)))


class D353AppearanceTest(unittest.TestCase):
    """I9c2b (D-353): the Appearance sheet, its kept choices and their reach."""

    @staticmethod
    def fill_problems(kit: str) -> list:
        # R2's L2 on #285: the chosen segment's fill is the theme's light brand in both looks
        return [] if kit.count("accent: shown, chosenFill: theme.brand, arabic: arabic,") == 1 else [
            "StarKit.swift: the chosen fill is not the theme's light brand in both looks (D-353)"]

    def test_the_chosen_fill_is_the_light_brand(self):
        kit = common.read_text(common.ROOT / "iosApp/StarApp/StarKit.swift")
        self.assertEqual([], self.fill_problems(kit))
        planted = kit.replace("chosenFill: theme.brand,", "chosenFill: shown.brand,", 1)
        self.assertNotEqual(kit, planted)
        self.assertNotEqual([], self.fill_problems(planted))

    def test_the_themes_are_named_only_where_android_fixes_them(self):
        # R2's note on #285: the Language screen's mark is the look's accent now; the brand mark keeps the fixed
        # classic blue, as Android's StarMark does ("Never redrawn, recoloured or themed", Components.kt:306-316)
        named = {common.rel(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/StarApp/")
                 and common.rel(p).endswith(".swift") and "StarThemes." in common.read_text(p)}
        # D-353: and the appearance's own default theme, before anything is chosen
        self.assertEqual({"iosApp/StarApp/StarKit.swift", "iosApp/StarApp/StarPictures.swift",
                          "iosApp/StarApp/StarAppearance.swift"}, named)
        pictures = common.read_text(common.ROOT / "iosApp/StarApp/StarPictures.swift")
        self.assertEqual(1, pictures.count("StarThemes.accents(StarThemeName.classic)"))
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/components/Components.kt")
        self.assertIn("val blue = StarThemes.accents.getValue(StarThemeName.CLASSIC).brand", android)

    def files(self):
        return {common.rel(p): common.read_text(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")}

    def test_every_look_reads_the_chosen_theme(self):
        # the liaison's ruling Q3: each struct that builds a look reads \.starTheme, and passes it
        files = self.files()
        for name, text in sorted(files.items()):
            if not name.startswith("iosApp/StarApp/") or "StarLook.reading(" not in text:
                continue
            with self.subTest(name=name):
                calls = text.count("StarLook.reading(")
                self.assertEqual(calls, text.count(", theme: chosenTheme)"), name)
                self.assertEqual(calls, text.count("@Environment(\\.starTheme) private var chosenTheme")
                                 + text.count("@Environment(\\.starTheme) var chosenTheme"), name)
        # Planted: a view that builds a look from the default theme; the compile refuses a missing theme, and this
        # holds the environment read to each call
        kit = files["iosApp/StarApp/StarKit.swift"]
        planted = kit.replace(", theme: chosenTheme)", ", theme: StarThemes.defaultTheme)", 1)
        self.assertNotEqual(kit, planted)
        self.assertNotEqual(planted.count("StarLook.reading("), planted.count(", theme: chosenTheme)"))

    def test_the_appearance_entries_hold_their_terms(self):
        files = self.files()
        self.assertEqual([], manifest_gate.ios_appearance_problems(files))
        home = "iosApp/StarApp/StarAppearance.swift"
        cases = {
            "a write on a read": ("        switch stored {\n        case \"CLASSIC\": return StarThemeName.classic",
                                  "        _ = StarSecureStore(store: StarStoreName.choices).delete(StarStoreEntry.chosenTheme)\n"
                                  "        switch stored {\n        case \"CLASSIC\": return StarThemeName.classic"),
            "a fourth put": ("    static func keepSizes(", "    static func keepMore() -> Bool {\n        StarSecureStore(store: "
                             "StarStoreName.choices).put(StarStoreEntry.chosenTheme, \"x\")\n    }\n\n    static func keepSizes("),
            "another entry": ("StarStoreEntry.chosenDarkMode, StarAppearanceKeep.modeTag(picked))",
                              "StarStoreEntry.chosenLanguage, StarAppearanceKeep.modeTag(picked))"),
            "a free value kept": ("StarStoreEntry.chosenTheme, StarAppearanceKeep.themeTag(picked))",
                                  "StarStoreEntry.chosenTheme, \"neon\")"),
            "a second hash": ("        AccountKeyHashes.shared.displaySizeKey(who: who)\n",
                              "        _ = AccountKeyHashes.shared.account(person: who)\n        return AccountKeyHashes.shared.displaySizeKey(who: who)\n"),
        }
        cases["another store"] = ("enum StarAppearanceKeep {\n", "enum StarAppearanceKeep {\n    static let spare = StarStoreName.session\n")
        messages = {"a write on a read": "writes to the Keychain or is not the pinned reader",
                    "a fourth put": "each pick is one put", "another entry": "the choices store's appearance entries",
                    "a free value kept": "each pick is one put", "a second hash": "comes only from the shared core's hash",
                    "another store": "the choices store's appearance entries"}
        for name, (old, new) in cases.items():
            with self.subTest(name=name):
                planted = dict(files)
                self.assertEqual(1, planted[home].count(old), old)
                planted[home] = planted[home].replace(old, new)
                self.assertIn(messages[name], "\n".join(manifest_gate.ios_appearance_problems(planted)))
        # an appearance entry, or the hash, named in another app file
        planted = dict(files)
        planted["iosApp/StarApp/StarToday.swift"] += "\nlet kept = StarStoreEntry.displaySizes\n"
        self.assertIn("names an appearance entry", "\n".join(manifest_gate.ios_appearance_problems(planted)))

    def test_the_choices_are_applied_as_pinned(self):
        # R2's L1 on #287: removing any of the three applications, or the root's modifier, fails
        files = self.files()
        home, root = "iosApp/StarApp/StarAppearance.swift", manifest_gate.IOS_COVER_FILE
        self.assertEqual([], manifest_gate.ios_appearance_problems(files))
        for where, old, message in (
                (home, "            .dynamicTypeSize(StarAppearanceOrder.stepped(phoneSize, by: step.steps))\n",
                 "StarAppearanceApplied applies the display size"),
                (home, "            .environment(\\.starTheme, keeper.theme)\n", "StarAppearanceApplied applies the display size"),
                (home, "            .preferredColorScheme(keeper.scheme)\n", "StarAppearanceApplied applies the display size"),
                (root, "        .modifier(StarAppearanceApplied(hold: style, sizeKey: ShellView.sizeKey(held)))\n",
                 "the root applies the chosen appearance once")):
            with self.subTest(old=old.strip()):
                planted = dict(files)
                self.assertEqual(1, planted[where].count(old), old)
                planted[where] = planted[where].replace(old, "")
                self.assertIn(message, "\n".join(manifest_gate.ios_appearance_problems(planted)))

    def test_the_main_runs_the_appearance_rule(self):
        # R2's L2 on #287: manifest_gate.main() reaches ios_appearance_problems
        root = common.ROOT
        ios = [common.rel(p) for p in common.tracked_files() if common.rel(p).startswith("iosApp/")]
        base = {name: common.read_text(root / name) for name in ios + [
            "androidApp/src/main/AndroidManifest.xml", "androidApp/src/main/java/com/starucation/app/MainActivity.kt"]}
        base.update({name: (root / name).read_bytes() for name in manifest_gate.XCODE_SHARED_RESOURCES})
        code, out = run_main(manifest_gate, base)
        self.assertNotIn("names an appearance entry", out)
        today = "iosApp/StarApp/StarToday.swift"
        planted = dict(base, **{today: base[today] + "\nlet kept = StarStoreEntry.chosenTheme\n"})
        code, out = run_main(manifest_gate, planted)
        self.assertEqual(1, code, out)
        self.assertIn(f"{today}: names an appearance entry", out)

    def test_the_cover_reads_the_hold_in_memory_alone(self):
        # the liaison's ruling 1: CoverWindow.swift stays as pinned (D-327) and ShellCover reads the hold, never the Keychain
        files = self.files()
        self.assertEqual([], manifest_gate.ios_cover_window_problems(files))
        shell = "iosApp/StarApp/ShellView.swift"
        self.assertIn("@ObservedObject private var looks: StarAppearanceHold = StarAppearanceHold.current ?? "
                      "StarAppearanceHold.untouched", files[shell])
        for old, new in (("StarAppearanceHold.current ?? StarAppearanceHold.untouched", "StarAppearanceHold.onPhone()"),
                         ("        let keeper: StarAppearanceHold = looks\n",
                          "        let keeper: StarAppearanceHold = looks\n        let _ = StarAppearanceKeep.readMode()\n")):
            with self.subTest(new=new.strip()[:40]):
                planted = dict(files)
                planted[shell] = planted[shell].replace(old, new, 1)
                self.assertNotEqual(files[shell], planted[shell])
                self.assertIn("the cover reads the appearance hold in memory alone",
                              "\n".join(manifest_gate.ios_appearance_problems(planted)))

    def test_the_sheets_wrapping_text_sets_no_line_limit(self):
        # the liaison's ruling 3: the note, the preview line and the section titles wrap
        view = common.read_text(common.ROOT / "iosApp/StarApp/StarAppearanceView.swift")
        for head in ("StarWords.phrase(StarWordKey.displaySizeNote", "StarWords.phrase(StarWordKey.appearancePreviewText",
                     "struct StarSectionTitle: View {"):
            with self.subTest(head=head):
                at = view.index(head)
                part = view[at:view.index("\n\n", at) if "struct" in head else view.index("\n", view.index(")", at) + 1) + 200]
                self.assertNotIn("lineLimit", part.split("StarAppearancePreview(")[0] if "Note" in head else part)
        self.assertNotIn("haptics", view.lower())  # the ruling Q5: no vibration row yet
        self.assertEqual(1, view.count(".accessibilityHidden(true)"))  # the preview card, hidden from VoiceOver

    def test_the_sheets_words_are_androids(self):
        words = common.read_text(common.ROOT / "iosApp/StarApp/StarWords.swift")
        english = common.read_text(common.ROOT / "androidApp/src/main/res/values/strings.xml")
        arabic = common.read_text(common.ROOT / "androidApp/src/main/res/values-ar/strings.xml")
        start = words.index("// D-353: the Appearance sheet")
        # the D-353 block ends at the next decision's block (D-354's onboarding words) or the enum's end
        block = words[start:min(words.index("}", start), words.find("    // D-354", start) % (len(words) + 1))]
        keys = re.findall(r'case (\w+)(?: = "(\w+)")?', block)
        self.assertEqual(19, len(keys))
        for case, raw in keys:
            key = raw or case
            with self.subTest(key=key):
                self.assertIn(f'name="{key}"', english)
                self.assertIn(f'name="{key}"', arabic)

    def test_the_accessor_passes_as_its_exact_text_alone(self):
        # R2's L4 on #287: `get` is excused as one exact text in one file, not as a name
        home = "iosApp/StarApp/StarAppearance.swift"
        accessor = "extension EnvironmentValues {\n    var starTheme: StarThemeName {\n        get { self[StarThemeKey.self] }\n    }\n}\n"
        self.assertEqual(1, common.read_text(common.ROOT / home).count("get { self[StarThemeKey.self] }"))
        self.assertFalse(any(" get " in p + " " for p in privacy_gate.swift_allowlist_problems(home, accessor)))
        for r, code in ((home, "var x: Int {\n    get { 1 }\n}\n"), (home, "let g = get\n"),
                        (home, "var y: StarThemeName {\n    get { self[StarThemeKey.self].other }\n}\n"),
                        ("iosApp/StarApp/StarToday.swift", "var y: StarThemeName {\n    get { self[StarThemeKey.self] }\n}\n")):
            with self.subTest(r=r, code=code):
                self.assertTrue(any("closed list: get " in p + " " for p in privacy_gate.swift_allowlist_problems(r, code)))

    def test_one_environment_value_and_three_exempt_names(self):
        code = "extension EnvironmentValues {\n    var other: Int { get { 1 } }\n}\n"
        self.assertTrue(privacy_gate.swift_environment_problems("iosApp/StarApp/StarToday.swift", code))
        self.assertTrue(privacy_gate.swift_environment_problems(privacy_gate.SWIFT_APP_ENVIRONMENT_HOME, code))
        home = common.read_text(common.ROOT / privacy_gate.SWIFT_APP_ENVIRONMENT_HOME)
        self.assertEqual([], privacy_gate.swift_environment_problems(privacy_gate.SWIFT_APP_ENVIRONMENT_HOME,
                                                                     privacy_gate.swift_code_text(home)))
        # a weight's name after another receiver, or in another file, still fails
        for r, line in (("iosApp/StarApp/StarToday.swift", "let s = DynamicTypeSize.medium\n"),
                        ("iosApp/StarApp/StarToday.swift", "let s = ColorScheme.light\n"),
                        ("iosApp/StarApp/StarAppearance.swift", "let s = PresentationDetent.medium\n"),
                        ("iosApp/StarApp/StarAppearance.swift", "let w = Font.Weight.medium\n")):
            with self.subTest(r=r):
                self.assertTrue(any("medium" in p or "light" in p for p in privacy_gate.swift_allowlist_problems(r, line)))
        # and the three exact forms pass in their own files
        for r, line in (("iosApp/StarApp/StarAppearance.swift", "let s = DynamicTypeSize.medium\n"),
                        ("iosApp/StarApp/StarAppearance.swift", "let s = ColorScheme.light\n"),
                        ("iosApp/StarApp/StarDemoShell.swift", "let s = PresentationDetent.medium\n")):
            with self.subTest(allowed=line):
                self.assertFalse(any("medium" in p or "light" in p for p in privacy_gate.swift_allowlist_problems(r, line)))
