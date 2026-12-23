"""Tests for the strings gate's mechanical glossary and untranslated-copy rules (D-174)."""
import unittest

import strings_gate as gate


class StringsGateTest(unittest.TestCase):
    def test_arabic_glossary_and_digits(self):
        en = {"string:a": "Download the file", "string:b": "Export the list", "string:c": "In 3 days"}
        bad = {"string:a": "تنزيل الملف", "string:b": "تحميل القائمة", "string:c": "خلال ٣ أيام"}
        problems = gate.arabic_problems(en, bad)
        self.assertTrue(any("glossary word is تحميل" in p for p in problems))
        self.assertTrue(any("تنزيل is not the glossary word" in p for p in problems))
        self.assertTrue(any("glossary word is تصدير" in p for p in problems))
        self.assertTrue(any("Eastern Arabic digits" in p for p in problems))
        good = {"string:a": "تحميل الملف", "string:b": "تصدير القائمة", "string:c": "خلال 3 أيام"}
        self.assertEqual([], gate.arabic_problems(en, good))

    def test_a_copy_of_english_is_found(self):
        en = {"string:a": "Notifications", "string:b": "%1$s", "plurals:p": {"one": "%d day", "other": "%d days"},
              "string-array:m": ["Jan", "Feb"]}
        tr = {"string:a": "Notifications", "string:b": "%1$s", "plurals:p": {"one": "%d jour", "many": "%d days", "other": "%d jours"},
              "string-array:m": ["janv.", "Feb"]}
        self.assertEqual({"a", "p", "m"}, gate.same_as_english(en, tr))

    def test_the_catalogues_pass(self):
        en = gate.catalogue(gate.EN)
        ar = gate.catalogue(gate.LANGUAGES["Arabic"][0])
        self.assertEqual([], gate.arabic_problems(en, ar))


if __name__ == "__main__":
    unittest.main()
