"""D-371: a school's zone text reaches a platform's zone look-up only through the common rule (readSchoolZone)."""
import unittest

import common
import privacy_gate
from test_gate_readings import run_main

ANDROID = "shared/src/androidMain/kotlin/com/starucation/core/platform/SchoolClock.android.kt"
IOS = "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClock.ios.kt"
MESSAGE = "a zone looked up by its text"


def code(text: str) -> str:
    return privacy_gate.unwrap_names(privacy_gate.code_only(text))[0]


class D371ZoneLookupTest(unittest.TestCase):
    def test_the_two_clocks_pass_as_they_are(self):
        for home, count in privacy_gate.ZONE_LOOKUP_HOMES.items():
            with self.subTest(home=home):
                text = code(common.read_text(common.ROOT / home))
                self.assertEqual(count, len(privacy_gate.ZONE_LOOKUP.findall(text)))
                self.assertEqual([], privacy_gate.zone_lookup_problems(home, text, True))
        self.assertEqual({ANDROID: 1, IOS: 4}, privacy_gate.ZONE_LOOKUP_HOMES)
        self.assertEqual(7, sum(privacy_gate.SYSTEM_ZONE_HOMES.values()))

    def test_the_tree_has_no_other_look_up(self):
        # Every shipped Kotlin file of every module, as main reads it.
        modules = {"shared", "androidApp", "baselineprofile"}
        seen = 0
        for p in privacy_gate.tracked_files():
            r = privacy_gate.rel(p)
            if p.suffix == ".kt" and r.startswith(tuple(m + "/src/" for m in modules)) and common.shipped_source(r, modules):
                seen += 1
                self.assertEqual([], privacy_gate.zone_lookup_problems(r, code(common.read_text(p) or ""), True), r)
        self.assertGreater(seen, 200)  # 252 shipped Kotlin files today

    def test_a_look_up_anywhere_else_fails(self):
        app = "androidApp/src/main/java/com/starucation/app/ui/screens/Family.kt"
        core = "shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt"
        ios = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
        for r, text in (
                (app, "val z = ZoneId.of(schoolZone)\n"),
                (app, "val z = java.time.ZoneId.of(schoolZone)\n"),
                (app, "val z = ZoneId . of(schoolZone)\n"),
                (app, "val z = `ZoneId`.`of`(schoolZone)\n"),
                (app, "val z = ZoneId.of(schoolZone, ZoneId.SHORT_IDS)\n"),
                (app, "val z = ZoneId.ofOffset(\"UTC\", offset)\n"),
                (app, "val z = ZoneOffset.of(schoolZone)\n"),
                (app, "val z = TimeZone.getTimeZone(schoolZone).toZoneId()\n"),
                (app, "val f = ZoneId::of\n"),
                (app, "val f = ZoneId :: of\n"),
                (app, "val z = ZonedDateTime.parse(text)\n"),
                (ios, "val tz = NSTimeZone.alloc()!!.initWithName(zone)\n"),
                (core, "val p = ZoneRulesProvider.getAvailableZoneIds()\n"),
                (ios, "val tz = NSTimeZone.timeZoneWithName(zone)\n"),
                (ios, "val tz = NSTimeZone(name = zone)\n"),
                (ios, "val tz = NSTimeZone.timeZoneWithAbbreviation(zone)\n"),
                (ios, "val names = NSTimeZone.knownTimeZoneNames\n"),
                (ios, "import platform.Foundation.timeZoneWithName\n"),
                (app, "val z = ZoneId.from(temporal)\n"),
                (app, "val z = android.icu.util.TimeZone.getDefault()\n"),
                (ios, "val tz = NSTimeZone.timeZoneForSecondsFromGMT(3600)\n"),
                (ios, "val tz = NSTimeZone.alloc().initWithName(zone)\n"),
        ):
            with self.subTest(r=r, text=text):
                found = privacy_gate.zone_lookup_problems(r, code(text), True)
                self.assertTrue(found)
                self.assertIn(MESSAGE, found[0])
                self.assertIn("(D-371)", found[0])

    def test_a_second_look_up_in_a_clock_fails_and_a_missing_one_too(self):
        for home in (ANDROID, IOS):
            text = common.read_text(common.ROOT / home)
            with self.subTest(home=home, plant="second"):
                extra = "\nprivate fun again(z: String) = ZoneId.of(z)\n" if home == ANDROID else \
                    "\nprivate fun again(z: String) = NSTimeZone.timeZoneWithName(z)\n"
                found = privacy_gate.zone_lookup_problems(home, code(text + extra), True)
                self.assertEqual(1, len(found))
                self.assertIn(MESSAGE, found[0])
            with self.subTest(home=home, plant="missing"):
                gone = text.replace("ZoneId.of(zone.id)", "null") if home == ANDROID else \
                    text.replace("NSTimeZone.timeZoneWithName(read.id)", "null")
                self.assertNotEqual(text, gone)
                found = privacy_gate.zone_lookup_problems(home, code(gone), True)
                self.assertEqual(1, len(found))
                self.assertIn("missing or moved", found[0])

    def test_a_zone_class_is_never_imported_under_another_name(self):
        app = "androidApp/src/main/java/com/starucation/app/ui/screens/Events.kt"
        for text in ("import java.time.ZoneId as Z\nval z = Z.of(x)\n", "import java.util.TimeZone as T\n",
                     "import platform.Foundation.NSTimeZone as Tz\n", "  import java.time.ZonedDateTime as Zdt\n"):
            with self.subTest(text=text):
                found = privacy_gate.zone_lookup_problems(app, code(text), True)
                self.assertTrue(any("imported under another name" in f for f in found), found)
        self.assertEqual([], privacy_gate.zone_lookup_problems(app, code("import java.time.ZoneId\nimport java.time.Instant as I\n"), True))

    def test_the_devices_zone_is_named_only_where_it_is_the_fallback(self):
        for home, count in privacy_gate.SYSTEM_ZONE_HOMES.items():
            with self.subTest(home=home):
                text = code(common.read_text(common.ROOT / home))
                self.assertEqual(count, len(privacy_gate.SYSTEM_ZONE.findall(text)))
                extra = privacy_gate.zone_lookup_problems(home, text + "\nval again = ZoneId.systemDefault()\n", True)
                self.assertEqual(1, len(extra))
                self.assertIn("the device's zone named", extra[0])
        for r in ("androidApp/src/main/java/com/starucation/app/ui/screens/Events.kt",
                  "shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt"):
            with self.subTest(r=r):
                found = privacy_gate.zone_lookup_problems(r, code("val z = java.time.ZoneId.systemDefault()\n"), True)
                self.assertTrue(found)
                self.assertIn("the device's zone named", found[0])

    def test_the_apps_swift_looks_up_no_zone(self):
        app = "iosApp/StarApp/StarToday.swift"
        for text in ('let z = TimeZone(identifier: "Europe/Paris")\n', "let z = TimeZone(abbreviation: code)\n",
                     "let z = TimeZone.init(identifier: code)\n", "let z = TimeZone(secondsFromGMT: 3600)\n",
                     "let z = NSTimeZone(name: code)\n", "let n = TimeZone.knownTimeZoneIdentifiers\n"):
            with self.subTest(text=text):
                found = privacy_gate.swift_zone_problems(app, common.swift_code_text(text), True)
                self.assertTrue(found)
                self.assertIn(MESSAGE, found[0])
        kept = '// TimeZone(identifier: x) is the core\'s\nlet s = "TimeZone(identifier: x)"\nlet t = StarTimeZoneNote()\n'
        self.assertEqual([], privacy_gate.swift_zone_problems(app, common.swift_code_text(kept), True))
        self.assertEqual([], privacy_gate.swift_zone_problems(
            "iosApp/StarAppTests/StarProbeTests.swift", common.swift_code_text('let z = TimeZone(identifier: "UTC")\n'), False))
        status, out = run_main(privacy_gate, {"settings.gradle.kts": 'include(":shared")\n',
                                              "iosApp/StarApp/StarProbe.swift": 'import SwiftUI\nlet z = TimeZone(identifier: "UTC")\n'})
        self.assertNotEqual(0, status, out)
        self.assertIn(f"iosApp/StarApp/StarProbe.swift:2: {MESSAGE}", out)

    def test_the_parity_tests_copy_of_the_old_reading_is_mains(self):
        # SchoolZoneParityTest compares with the reading before D-371, copied from main 47fcfc71 (Family.kt:65,
        # Calendar.kt:290). The copy is held to that text here, so it cannot drift.
        test = common.read_text(common.ROOT / "androidApp/src/test/java/com/starucation/app/SchoolZoneParityTest.kt")
        self.assertIn("main 47fcfc71 (Family.kt:65, Calendar.kt:290)", test)
        self.assertIn("        schoolZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback\n", test)
        self.assertIn("val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null", test)
        self.assertEqual(2, test.count("val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null"))
        self.assertIn("val accepted = ZoneId.getAvailableZoneIds().filter { readSchoolZone(it) is SchoolZone.Named }.sorted()", test)
        self.assertIn(".filter { readSchoolZone(it) == SchoolZone.Refused }.sorted()", test)

    def test_comments_strings_tests_and_other_names_pass(self):
        app = "androidApp/src/main/java/com/starucation/app/ui/screens/Events.kt"
        for r, text in (
                (app, "// ZoneId.of(schoolZone) is the clock's alone\n/* NSTimeZone(name = x) */\nval s = 1\n"),
                (app, "val zone: ZoneId? = null\nfun f(z: ZoneId) = z.id\n"),
                (app, "val z = javaZoneOf(readSchoolZone(schoolZone))\n"),
                (app, "val offsetOfSomething = 1\nfun timeZoneWithNameOf() = 0\n"),
                # A name that only ends in ZoneId is no ZoneId (Kotlin calls no static through a value).
                (app, "val z = schoolZoneId.of(x)\nval t = myNSTimeZone(1)\n"),
        ):
            with self.subTest(r=r, text=text):
                self.assertEqual([], privacy_gate.zone_lookup_problems(r, code(text), True))
        # A string that names a look-up fails, closed, as the gates' other name rules read strings (reword it).
        self.assertTrue(privacy_gate.zone_lookup_problems(app, code('val s = "ZoneId.of"\n'), True))
        test = "androidApp/src/test/java/com/starucation/app/SchoolZoneParityTest.kt"
        self.assertFalse(common.shipped_source(test, {"androidApp"}))
        self.assertEqual([], privacy_gate.zone_lookup_problems(test, code("val z = ZoneId.of(id)\n"), False))

    def test_main_refuses_a_look_up_in_app_kotlin_ios_main_and_common_main(self):
        settings = {"settings.gradle.kts": 'include(":shared")\ninclude(":androidApp")\n'}
        for name, text in (
                ("androidApp/src/main/java/com/starucation/app/Probe.kt",
                 "package com.starucation.app\n\nval z = java.time.ZoneId.of(\"GMT+3\")\n"),
                ("shared/src/iosMain/kotlin/com/starucation/core/ios/Probe.kt",
                 "package com.starucation.core.ios\n\nval z = platform.Foundation.NSTimeZone.timeZoneWithName(\"Z\")\n"),
                ("shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt",
                 "package com.starucation.core.state\n\nval z = ZoneRulesProvider.getAvailableZoneIds()\n")):
            with self.subTest(name=name):
                status, out = run_main(privacy_gate, {**settings, name: text})
                self.assertNotEqual(0, status, out)
                self.assertIn(f"{name}:3: {MESSAGE}", out)
        # A test set's look-up passes main's rule.
        status, out = run_main(privacy_gate, {**settings, "androidApp/src/test/java/com/starucation/app/ProbeTest.kt":
                                              "package com.starucation.app\n\nval z = java.time.ZoneId.of(\"UTC\")\n"})
        self.assertNotIn(MESSAGE, out)

    def test_every_instant_day_on_ios_is_the_seams(self):
        # iOS's data-layer school day is the clock's moment (D-371), so a refused zone gives none there as on Android,
        # not a day in the device's zone from today().
        app = common.read_text(common.ROOT / "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt")
        self.assertIn("schoolDay = { iso, zone -> schoolClock.momentOf(iso, zone)?.day },", app)
        self.assertNotIn(".today(zone)", app)
        android = common.read_text(common.ROOT / "androidApp/src/main/java/com/starucation/app/ui/AppViewModel.kt")
        self.assertIn("schoolDay = { iso, zone -> schoolDate(iso, zone) },", android)
        # Android's two helpers read the zone through the rule, and take the phone's zone only while none is known.
        for name in ("Family.kt", "Calendar.kt"):
            helper = common.read_text(common.ROOT / f"androidApp/src/main/java/com/starucation/app/ui/screens/{name}")
            with self.subTest(name=name):
                self.assertIn("val zone = when (val read = readSchoolZone(schoolZone)) {\n"
                              "        SchoolZone.Phone -> fallback\n"
                              "        else -> javaZoneOf(read) ?: return null\n    }\n", helper)


if __name__ == "__main__":
    unittest.main()
