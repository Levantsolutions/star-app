"""D-373 (I10b): the school's week is the app's own CLDR 49 table, so Foundation's calendar and locale names have no home
in the app's Kotlin (G13 attempt 2, the liaison's ruling): any use fails, in the former seam's file as anywhere else."""
import unittest

import privacy_gate
from test_gate_readings import run_main

FORMER = privacy_gate.IOS_WEEK_FILE
SETTINGS = {"settings.gradle.kts": 'include(":shared")\n'}


def code(text: str) -> str:
    return privacy_gate.unwrap_names(privacy_gate.code_only(text))[0]


class D373WeekNamesTest(unittest.TestCase):
    def test_the_names_have_no_home(self):
        # the liaison's ruling 3 on attempt 2: the count pins are replaced by a pin that the list has no home
        self.assertEqual({}, privacy_gate.WEEK_NAMES_HOMES)
        self.assertNotIn(FORMER, privacy_gate.IOS_PLATFORM_FILE_NAMES)
        self.assertFalse({"Foundation.NSCalendar", "Foundation.NSCalendarIdentifierGregorian", "Foundation.NSLocale",
                          "Foundation.currentLocale"} & privacy_gate.IOS_PLATFORM_NAMES)

    def test_a_week_name_in_the_former_file_or_any_other_fails(self):
        for where in (FORMER,
                      "shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt",
                      "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt",
                      "shared/src/androidMain/kotlin/com/starucation/core/platform/Probe.kt",
                      "androidApp/src/main/java/com/starucation/app/Probe.kt"):
            for planted in ("val c = NSCalendar.currentCalendar", "val l = NSLocale.currentLocale",
                            "val d = calendar.firstWeekday", "val x = NSLocale(localeIdentifier = tag)",
                            "val s = \"firstWeekday\"", "val a = NSLocaleIdentifier", "val g = NSCalendarIdentifierGregorian"):
                with self.subTest(where=where, planted=planted):
                    found = privacy_gate.week_name_problems(where, code(f"package p\n\n{planted}\n"), True)
                    self.assertTrue(found)
                    self.assertTrue(all(f.startswith(f"{where}:3:") and "the school's week is the app's own table" in f
                                        for f in found), found)

    def test_a_comment_or_a_longer_name_passes_and_a_test_is_not_asked(self):
        for text in ("// NSCalendar and firstWeekday were SchoolWeek.ios.kt's\nval weekStart = 1\n",
                     "/* currentLocale */ val myFirstWeekdayCount = 1\nval calendarIdentifiers = 2\n"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code(text), True))
        self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosTest/kotlin/X.kt", code("val c = NSCalendar"), False))

    def test_a_name_after_a_word_character_is_another_name(self):
        # R1's L1 on #300: the lookbehind is pinned; a name joined to a word character or `$` is another identifier
        for text in ("val xNSCalendar = 1\n", "val a = $currentLocale\n", "val b = my_firstWeekday\n"):
            with self.subTest(text=text):
                self.assertEqual([], privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code(text), True))
        found = privacy_gate.week_name_problems("shared/src/iosMain/kotlin/X.kt", code("val x = (NSCalendar)\nval y = .firstWeekday\n"), True)
        self.assertEqual(2, len(found), found)

    def test_every_plant_is_reported_not_only_the_first(self):
        # R1's L1 on #300: each use is its own finding, at its own line
        text = "package p\n\nval a = NSCalendar\nval b = 1\nval c = NSLocale.currentLocale\nval d = cal.firstWeekday\n"
        found = privacy_gate.week_name_problems("shared/src/commonMain/kotlin/X.kt", code(text), True)
        self.assertEqual(4, len(found), found)
        self.assertEqual([3, 5, 5, 6], [int(f.split(":")[1]) for f in found])
        self.assertEqual(["NSCalendar", "NSLocale", "currentLocale", "firstWeekday"], [f.split("(")[1].split(")")[0] for f in found])

    def test_the_imports_fail_in_the_former_file_too(self):
        imports = "import platform.Foundation.NSCalendar\nimport platform.Foundation.NSLocale\nimport platform.Foundation.currentLocale\n"
        plain = privacy_gate.unwrap_names(privacy_gate.code_only("package com.starucation.core.platform\n\n" + imports))[1]
        for where in (FORMER, "shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt"):
            with self.subTest(where=where):
                found = privacy_gate.kotlin_platform_problems(where, plain)
                self.assertEqual(3, len(found), found)
                self.assertTrue(all("platform API outside the closed list" in f for f in found))

    def test_through_main_the_tree_passes_and_a_plant_fails(self):
        status, out = run_main(privacy_gate, dict(SETTINGS))
        self.assertNotIn("(D-373)", out)
        for where in (FORMER, "shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt"):
            with self.subTest(where=where):
                planted = {**SETTINGS, where: "package com.starucation.core.ios\n\n"
                           "val start = platform.Foundation.NSCalendar.currentCalendar.firstWeekday\n"}
                status, out = run_main(privacy_gate, planted)
                self.assertNotEqual(0, status, out)
                self.assertIn("the school's week is the app's own table", out)
                self.assertIn("platform.Foundation.NSCalendar (D-316)", out)
        # main reads the names with strings kept, so a name held in a string fails closed there too
        named = {**SETTINGS, "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt":
                 'package com.starucation.core.state\n\nval key = "firstWeekday"\n'}
        status, out = run_main(privacy_gate, named)
        self.assertNotEqual(0, status, out)
        self.assertIn("Probe.kt:3: Foundation's calendar or locale (firstWeekday) in the app's Kotlin", out)


if __name__ == "__main__":
    unittest.main()
