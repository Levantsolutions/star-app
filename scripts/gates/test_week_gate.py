"""D-373 (I10b): Foundation's calendar and locale, for the school's first weekday, are read in SchoolWeek.ios.kt alone."""
import unittest

import common
import privacy_gate
from test_gate_readings import run_main

HOME = privacy_gate.IOS_WEEK_FILE
SETTINGS = {"settings.gradle.kts": 'include(":shared")\n'}


def code(text: str) -> str:
    return privacy_gate.unwrap_names(privacy_gate.code_only(text))[0]


class D373WeekNamesTest(unittest.TestCase):
    def home_text(self) -> str:
        return common.read_text(common.ROOT / HOME)

    def test_the_home_passes_with_its_exact_count(self):
        text = code(self.home_text())
        self.assertEqual(12, len(privacy_gate.WEEK_NAMES.findall(text)))
        self.assertEqual({HOME: 12}, privacy_gate.WEEK_NAMES_HOMES)
        self.assertEqual(tuple(sorted(m.group(0) for m in privacy_gate.WEEK_NAMES.finditer(text))), privacy_gate.WEEK_NAMES_IN_HOME)
        self.assertEqual([], privacy_gate.week_name_problems(HOME, text, True))

    def test_a_week_name_anywhere_else_fails(self):
        for where in ("shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt",
                      "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt",
                      "shared/src/androidMain/kotlin/com/starucation/core/platform/Probe.kt",
                      "androidApp/src/main/java/com/starucation/app/Probe.kt"):
            for planted in ("val c = NSCalendar.currentCalendar", "val l = NSLocale.currentLocale",
                            "val d = calendar.firstWeekday", "val x = NSLocale(localeIdentifier = tag)",
                            "val s = \"firstWeekday\"", "val a = NSLocaleIdentifier", "val g = NSCalendarIdentifierGregorian"):
                with self.subTest(where=where, planted=planted):
                    found = privacy_gate.week_name_problems(where, code(f"package p\n\n{planted}\n"), True)
                    self.assertTrue(found)
                    self.assertTrue(all(f.startswith(f"{where}:3:") and "outside the week seam" in f for f in found), found)

    def test_a_name_after_a_word_character_is_another_name(self):
        # R1's L1 on #300: the lookbehind is pinned; a name joined to a word character or `$` is another identifier
        for text in ("val xNSCalendar = 1\n", "val a = $currentLocale\n", "val b = my_firstWeekday\n", "val c = 1\n"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code(text), True))
        found = privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code("val x = (NSCalendar)\nval y = .firstWeekday\n"), True)
        self.assertEqual(2, len(found), found)

    def test_every_plant_is_reported_not_only_the_first(self):
        # R1's L1 on #300: each use outside the home is its own finding, at its own line
        text = "package p\n\nval a = NSCalendar\nval b = 1\nval c = NSLocale.currentLocale\nval d = cal.firstWeekday\n"
        found = privacy_gate.week_name_problems("shared/src/commonMain/kotlin/X.kt", code(text), True)
        self.assertEqual(4, len(found), found)
        self.assertEqual([3, 5, 5, 6], [int(f.split(":")[1]) for f in found])
        self.assertEqual(["NSCalendar", "NSLocale", "currentLocale", "firstWeekday"], [f.split("(")[1].split(")")[0] for f in found])

    def test_the_homes_own_imports_are_exactly_the_four(self):
        # R1's L1 on #300: the per-file list holds the seam's four imports and nothing more
        self.assertEqual(frozenset({"Foundation.NSCalendar", "Foundation.NSCalendarIdentifierGregorian", "Foundation.NSLocale",
                                    "Foundation.currentLocale"}), privacy_gate.IOS_PLATFORM_FILE_NAMES[HOME])

    def test_a_comment_or_a_longer_name_passes_and_a_test_is_not_asked(self):
        for text in ("// NSCalendar and firstWeekday are SchoolWeek.ios.kt's\nval weekStart = 1\n",
                     "/* currentLocale */ val myFirstWeekdayCount = 1\nval calendarIdentifiers = 2\n"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code(text), True))
        self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosTest/kotlin/X.kt", code("val c = NSCalendar"), False))

    def test_one_more_or_one_fewer_in_the_home_fails(self):
        text = self.home_text()
        more = text.replace("return isoWeekdayOfFoundation(calendar.firstWeekday.toInt())",
                            "val again = calendar.firstWeekday\n    return isoWeekdayOfFoundation(calendar.firstWeekday.toInt())")
        self.assertNotEqual(text, more)
        found = privacy_gate.week_name_problems(HOME, code(more), True)
        self.assertTrue(found and all("(13 here, 12 allowed)" in f for f in found), found)
        fewer = text.replace("?: NSLocale.currentLocale", "?: phone()")
        self.assertNotEqual(text, fewer)
        self.assertEqual([f"{HOME}: Foundation's calendar and locale names are missing or moved (10 of 12); the week "
                          f"seam reads them here alone (D-373)"], privacy_gate.week_name_problems(HOME, code(fewer), True))

    def test_a_name_swapped_in_the_home_at_the_same_count_fails(self):
        # the reviewer's L3 on I10b: the count alone would pass a swap
        text = self.home_text()
        swapped = text.replace("calendar.firstWeekday.toInt()", "calendar.NSLocaleCountryCode.toInt()")
        self.assertNotEqual(text, swapped)
        found = privacy_gate.week_name_problems(HOME, code(swapped), True)
        self.assertEqual(1, len(found), found)
        self.assertIn("are not the week seam's", found[0])
        self.assertIn("NSLocaleCountryCode", found[0])

    def test_the_imports_pass_in_the_home_alone(self):
        imports = "import platform.Foundation.NSCalendar\nimport platform.Foundation.NSLocale\nimport platform.Foundation.currentLocale\n"
        plain = privacy_gate.unwrap_names(privacy_gate.code_only("package com.starucation.core.platform\n\n" + imports))[1]
        self.assertEqual([], privacy_gate.kotlin_platform_problems(HOME, plain))
        other = "shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt"
        found = privacy_gate.kotlin_platform_problems(other, plain)
        self.assertEqual(3, len(found), found)
        self.assertTrue(all("platform API outside the closed list" in f for f in found))
        self.assertFalse({"Foundation.NSCalendar", "Foundation.NSLocale", "Foundation.currentLocale",
                          "Foundation.NSCalendarIdentifierGregorian"} & privacy_gate.IOS_PLATFORM_NAMES)

    def test_through_main_the_tree_passes_and_a_plant_fails(self):
        home = {**SETTINGS, HOME: self.home_text()}
        status, out = run_main(privacy_gate, home)
        self.assertNotIn("(D-373)", out)
        planted = {**home, "shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt":
                   "package com.starucation.core.ios\n\nval start = platform.Foundation.NSCalendar.currentCalendar.firstWeekday\n"}
        status, out = run_main(privacy_gate, planted)
        self.assertNotEqual(0, status, out)
        self.assertIn("outside the week seam", out)
        self.assertIn("platform.Foundation.NSCalendar (D-316)", out)
        # main reads the names with strings kept, so a name held in a string fails closed there too
        named = {**home, "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt":
                 'package com.starucation.core.state\n\nval key = "firstWeekday"\n'}
        status, out = run_main(privacy_gate, named)
        self.assertNotEqual(0, status, out)
        self.assertIn("Probe.kt:3: Foundation's calendar or locale (firstWeekday) outside the week seam", out)


if __name__ == "__main__":
    unittest.main()
