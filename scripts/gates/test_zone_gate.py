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


def lines_of(found: list) -> set:
    """The line numbers the findings name (`path:line: ...`)."""
    return {int(f.split(":")[1]) for f in found if f.split(":")[1].isdigit()}


def added_line(text: str, needle: str) -> int:
    """The line of [text] on which the planted [needle] stands (one-based)."""
    return text[:text.index(needle)].count("\n") + 1


class D371ZoneLookupTest(unittest.TestCase):
    def test_the_two_clocks_pass_as_they_are(self):
        for home, count in privacy_gate.ZONE_LOOKUP_HOMES.items():
            with self.subTest(home=home):
                text = code(common.read_text(common.ROOT / home))
                self.assertEqual(count, len(privacy_gate.ZONE_LOOKUP.findall(text)))
                self.assertEqual([], privacy_gate.zone_lookup_problems(home, text, True))
        self.assertEqual({ANDROID: 1, IOS: 4}, privacy_gate.ZONE_LOOKUP_HOMES)
        self.assertEqual(11, sum(privacy_gate.SYSTEM_ZONE_HOMES.values()))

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
                allowed = privacy_gate.ZONE_LOOKUP_HOMES[home]
                self.assertEqual(allowed + 1, len(found))  # R3's N2: every use, each at its line, with the count
                self.assertIn(added_line(text + extra, "fun again("), lines_of(found))
                self.assertIn(f"({allowed + 1} here, {allowed} allowed)", found[0])
                self.assertIn(MESSAGE, found[0])
            with self.subTest(home=home, plant="missing"):
                gone = text.replace("ZoneId.of(zone.id)", "null") if home == ANDROID else \
                    text.replace("NSTimeZone.timeZoneWithName(read.id)", "null")
                self.assertNotEqual(text, gone)
                found = privacy_gate.zone_lookup_problems(home, code(gone), True)
                self.assertEqual(1, len(found))
                self.assertIn("missing or moved", found[0])

    def test_an_added_use_before_the_pinned_one_is_named_at_its_own_line(self):
        # R3's N2 on #293: a use added above a home's pinned one is reported at its own line, not only the pinned one's.
        for home, extra in ((ANDROID, "private val again = ZoneId.systemDefault()\n"),
                            (IOS, "private val again = NSTimeZone.timeZoneWithName(\"UTC\")\n")):
            text = common.read_text(common.ROOT / home)
            at = text.index("\n", text.index("package ")) + 1
            planted = text[:at] + extra + text[at:]
            with self.subTest(home=home):
                found = privacy_gate.zone_lookup_problems(home, code(planted), True)
                self.assertIn(added_line(planted, "val again ="), lines_of(found))
                self.assertEqual(2, added_line(planted, "val again ="))

    def test_the_ios_clock_reads_the_devices_zone_where_it_is_pinned(self):
        # R3's M1 on the fallback, and R3 on c95f97f4: a swap of the phone's zone for UTC fails, whatever keeps the count.
        plain = lambda text: privacy_gate.unwrap_names(privacy_gate.code_only(text))[1]
        pins = lambda text: privacy_gate.ios_clock_zone_pin_problems(IOS, plain(text))
        text = common.read_text(common.ROOT / IOS)
        self.assertEqual([], pins(text))
        phone = "SchoolZone.Phone -> NSTimeZone.localTimeZone"
        head = "private fun zoneOf(zone: String?): NSTimeZone? = when (val read = readSchoolZone(zone)) {"
        swapped = text.replace(phone, 'SchoolZone.Phone -> zoneOf("UTC")')
        self.assertNotEqual(text, swapped)
        line_message = f"`{phone}` is missing, changed or doubled"
        zone_of_message = "zoneOf is missing, changed or doubled"
        for name, planted, message in (
                ("R3's first: a string keeps the count", swapped + '\nprivate const val KEEP = "localTimeZone"\n', line_message),
                ("R3's second: an unused val keeps the count", swapped + "\nprivate val keep get() = NSTimeZone.localTimeZone\n", line_message),
                ("the swap alone", swapped, line_message),
                ("(a) a duplicate branch above the pinned one", text.replace(head, head + '\n        SchoolZone.Phone -> zoneOf("UTC")'), zone_of_message),
                ("(b) an upstream swap", text.replace("readSchoolZone(zone))", 'readSchoolZone(zone ?: "UTC"))'), zone_of_message),
                ("(c) the pinned line kept in a raw string", swapped + '\nprivate val keep = """\n        ' + phone + '\n"""\n', line_message),
                ("(c') the whole of zoneOf kept in a raw string beside a swapped one",
                 swapped + '\nprivate val keep = """\n' + privacy_gate.IOS_CLOCK_ZONE_OF + "\n" + phone + '\n"""\n', zone_of_message),
                ("momentOf read through another function than zoneOf",
                 text.replace("wallMillis(zoneOf(zone) ?: return null", "wallMillis(zoneOfUtc(zone) ?: return null"),
                 "`val local = wallMillis(zoneOf(zone) ?: return null, parseIsoInstantMillis(iso) ?: return null)` is missing"),
                ("zoneOf doubled", text + "\nprivate object Twice {\n    " + head + " " + " ".join(privacy_gate.IOS_CLOCK_ZONE_OF.split(" { ", 1)[1:]) + "\n}\n", zone_of_message),
                ("a branch reordered", text.replace("        SchoolZone.Refused -> null\n", "").replace(head, head + "\n        SchoolZone.Refused -> null"), zone_of_message),
                ("a branch added after Refused", text.replace("        SchoolZone.Refused -> null\n", '        SchoolZone.Refused -> null\n        else -> zoneOf("UTC")\n'), zone_of_message)):
            with self.subTest(name=name):
                self.assertNotEqual(text, planted)
                found = pins(planted)
                self.assertTrue(any(message in f for f in found), found)
        for pin in privacy_gate.IOS_CLOCK_ZONE_PINS:
            with self.subTest(pin=pin, plant="changed"):
                self.assertEqual(1, text.count(pin))
                changed = text.replace(pin, pin.replace("NSTimeZone.localTimeZone", "NSTimeZone.systemTimeZone").replace("zoneOf(zone) ?: return null", "zoneOfUtc(zone) ?: return null"))
                self.assertNotEqual(text, changed)
                self.assertIn(f"{IOS}: the device's zone reading `{pin}` is missing, changed or doubled (0 of 1)", "\n".join(pins(changed)))
            with self.subTest(pin=pin, plant="doubled"):
                found = pins(text + "\nval twice = 1 // " + pin + "\n    " + pin + "\n")
                self.assertIn(f"`{pin}` is missing, changed or doubled (2 of 1)", "\n".join(found))
        # Something after the reading on its line changes the line, so it fails too (a whole-line pin).
        tail = text.replace(phone, phone + '.run { zoneOf("UTC")!! }')
        self.assertTrue(any(f"`{phone}` is missing, changed or doubled (0 of 1)" in f for f in pins(tail)))
        # A comment naming the pinned text is none: the pins are read with comments out.
        self.assertTrue(pins(text.replace(phone, 'SchoolZone.Phone -> zoneOf("UTC") // ' + phone)))
        self.assertEqual([], privacy_gate.ios_clock_zone_pin_problems(ANDROID, plain(common.read_text(common.ROOT / ANDROID))))

    def test_the_ios_clock_is_pinned_whole(self):
        # R3 on 294e4031 and the liaison's ruling (G13's last attempt on M1's class): the clock's whole text, by equality.
        kept = lambda text: privacy_gate.unwrap_names(privacy_gate.code_only(text))[0]
        whole = lambda text: privacy_gate.ios_clock_source_problems(IOS, kept(text))
        text = common.read_text(common.ROOT / IOS)
        self.assertEqual([], whole(text))
        phone = "SchoolZone.Phone -> NSTimeZone.localTimeZone"
        head = "private fun zoneOf(zone: String?): NSTimeZone? = when (val read = readSchoolZone(zone)) {"
        swapped = text.replace(phone, 'SchoolZone.Phone -> zoneOf("UTC")')
        cls = "private class FoundationSchoolClock(private val now: () -> Long) : SchoolClock {"
        self.assertEqual(1, text.count(cls))
        message = "the iOS clock must be, as pinned, the whole file"
        for name, planted in (
                ("(a) a duplicate branch above the pinned one", text.replace(head, head + '\n        SchoolZone.Phone -> zoneOf("UTC")')),
                ("(b) an upstream swap", text.replace("readSchoolZone(zone))", 'readSchoolZone(zone ?: "UTC"))')),
                ("(c) the pinned line kept in a raw string", swapped + '\nprivate val keep = """\n        ' + phone + '\n"""\n'),
                ("(d) a member readSchoolZone shadowing the rule", text.replace(cls, cls + '\n    private fun readSchoolZone(zone: String?): SchoolZone = '
                                                                                   'com.starucation.core.platform.readSchoolZone(zone ?: "UTC")')),
                ("(e) today's zone swapped upstream", text.replace("localMillis(nowZoneOf(zone)).floorDiv", 'localMillis(nowZoneOf(zone ?: "UTC")).floorDiv')),
                ("a string literal added (the clock holds none)", text.replace("clockText(minute / MINUTES_PER_HOUR", 'clockText("x".length.toLong() * 0 + minute / MINUTES_PER_HOUR', 1)),
                ("one token added", text.replace("private const val MINUTES_PER_HOUR = 60L", "private const val MINUTES_PER_HOUR = +60L")),
                ("one token added at the end", text + "\nprivate val extra = 0\n")):
            with self.subTest(name=name):
                self.assertNotEqual(text, planted)
                found = whole(planted)
                self.assertTrue(found and message in found[0], found)
        # A blank line or a comment is no change: the pin reads the code with comments blanked and blanks collapsed.
        for name, same in (("a blank line", text.replace(cls, "\n\n" + cls)), ("a comment", text.replace(cls, "// a note\n/* and another */ " + cls))):
            with self.subTest(control=name):
                self.assertNotEqual(text, same)
                self.assertEqual([], whole(same))
        # The fail-closed rule keys on the iOS actual of schoolClockAt, not on the common file's path (R3 on the
        # narrowing): the actual renamed with the common file, moved to another iosMain file or declared twice, or the
        # expect tracked with no file at the clock's path, each fails closed, through main.
        shared_home = "shared/src/commonMain/kotlin/com/starucation/core/platform/SchoolClock.kt"
        shared_text = common.read_text(common.ROOT / shared_home)
        self.assertRegex(shared_text, r"\bexpect\s+fun\s+schoolClockAt\b")
        actual = "actual fun schoolClockAt(nowMillis: () -> Long): SchoolClock = FoundationSchoolClock(nowMillis)"
        self.assertEqual(1, text.count(actual))
        settings = {"settings.gradle.kts": 'include(":shared")\n'}
        other = "shared/src/iosMain/kotlin/com/starucation/core/ios/Other.kt"
        probe = "package com.starucation.core.ios\n\nval x = 1\n"
        for name, files, says in (
                ("both renamed", {**settings, "shared/src/commonMain/kotlin/com/starucation/core/platform/Clock.kt": shared_text,
                                  "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClockIos.kt": text},
                 "the iOS actual schoolClockAt is in shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClockIos.kt"),
                ("actual moved", {**settings, shared_home: shared_text, IOS: text.replace(actual, ""),
                                  other: "package com.starucation.core.platform\n\n" + actual + "\n"},
                 f"the iOS actual schoolClockAt is in {other}"),
                ("two actuals", {**settings, shared_home: shared_text, IOS: text,
                                 other: "package com.starucation.core.platform\n\n" + actual + "\n"},
                 "the iOS actual schoolClockAt is declared 2 times"),
                ("missing", {**settings, shared_home: shared_text, other: probe},
                 "missing or moved; the iOS clock is pinned whole there")):
            with self.subTest(name=name):
                status, out = run_main(privacy_gate, files)
                self.assertNotEqual(0, status, out)
                self.assertIn(f"{IOS}: ", out)
                self.assertIn(says, out)
        # Controls, not asked: D-316's lone iOS file with no actual, a commonMain tree with no expect, the real clock and
        # common file together, and an actual only in another file's comment or string.
        for name, files in (
                ("D-316's lone iOS file", {**settings, "shared/src/iosMain/kotlin/com/starucation/core/X.kt": "package com.starucation.core\n\nval x = 1\n"}),
                ("commonMain with no expect", {**settings, "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt": "package com.starucation.core.state\n\nval x = 1\n"}),
                ("the real pair", {**settings, shared_home: shared_text, IOS: text}),
                ("an actual in a comment or string", {**settings, shared_home: shared_text, IOS: text,
                                                      other: "package com.starucation.core.ios\n\n// " + actual + "\nval s = \"" + actual.replace('"', '') + "\"\n"})):
            with self.subTest(control=name):
                status, out = run_main(privacy_gate, files)
                self.assertNotIn("(D-371, fail closed)", out)
        # Through main, the real clock (with its comments) passes the pin, and so does a comment-only edit.
        for name, same in (("as it is", text), ("a comment added", text.replace(cls, "// a note\n" + cls))):
            with self.subTest(main=name):
                status, out = run_main(privacy_gate, {**settings, IOS: same})
                self.assertNotIn(message, out)
        # And through main, a changed clock fails with the pin's message.
        status, out = run_main(privacy_gate, {**settings, IOS: text.replace(cls, cls + "\n    private val extra = 0")})
        self.assertNotEqual(0, status, out)
        self.assertIn(message, out)

    def test_main_reads_the_ios_clocks_pins_with_strings_blanked(self):
        # The pins run in main on the strings-blanked code: the real clock passes, and R3's (c) fails.
        settings = {"settings.gradle.kts": 'include(":shared")\n'}
        text = common.read_text(common.ROOT / IOS)
        status, out = run_main(privacy_gate, {**settings, IOS: text})
        self.assertNotIn("is missing, changed or doubled", out)
        phone = "SchoolZone.Phone -> NSTimeZone.localTimeZone"
        kept = text.replace(phone, 'SchoolZone.Phone -> zoneOf("UTC")') + '\nprivate val keep = """\n        ' + phone + '\n"""\n'
        status, out = run_main(privacy_gate, {**settings, IOS: kept})
        self.assertNotEqual(0, status, out)
        self.assertIn(f"`{phone}` is missing, changed or doubled (0 of 1)", out)
        self.assertIn("zoneOf is missing, changed or doubled (0 of 1)", out)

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
                planted = text + "\nval again = ZoneId.systemDefault()\n"
                extra = [f for f in privacy_gate.zone_lookup_problems(home, planted, True) if "the device's zone named" in f]
                self.assertEqual(count + 1, len(extra))
                self.assertIn(added_line(planted, "val again ="), lines_of(extra))
        for r in ("androidApp/src/main/java/com/starucation/app/ui/screens/Events.kt",
                  "shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt"):
            with self.subTest(r=r):
                found = privacy_gate.zone_lookup_problems(r, code("val z = java.time.ZoneId.systemDefault()\n"), True)
                self.assertTrue(found)
                self.assertIn("the device's zone named", found[0])
        # R3's M1 on #293: every way to read the device's zone, one plant each, in app Kotlin and in iosMain.
        app = "androidApp/src/main/java/com/starucation/app/ui/screens/Events.kt"
        ios = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
        for r, text in ((app, "val z = java.util.TimeZone.getDefault()\n"), (app, "val z = java.time.Clock.systemDefaultZone()\n"),
                        (app, "val z = TimeZone :: getDefault\n"), (app, "val z = ZoneId.systemDefault()\n"),
                        (ios, "val tz = NSTimeZone.localTimeZone\n"), (ios, "val tz = NSTimeZone.systemTimeZone\n"),
                        (ios, "val tz = NSTimeZone.defaultTimeZone\n"), (ios, "import platform.Foundation.systemTimeZone\n"),
                        (app, "java.util.TimeZone.setDefault(zone)\n"), (ios, "NSTimeZone.setDefaultTimeZone(zone)\n"),
                        (ios, "NSTimeZone.resetSystemTimeZone()\n")):
            with self.subTest(r=r, text=text):
                found = privacy_gate.zone_lookup_problems(r, code(text), True)
                self.assertTrue(found)
                self.assertIn("the device's zone named", found[0])
        # And a home that gains one more use of any of them fails, the iOS clock and the Family helper among them.
        for home, extra in ((IOS, "\nprivate val again = NSTimeZone.systemTimeZone\n"),
                            ("androidApp/src/main/java/com/starucation/app/ui/screens/Family.kt", "\nval again = java.util.TimeZone.getDefault()\n"),
                            (ANDROID, "\nprivate val again = Clock.systemDefaultZone()\n")):
            with self.subTest(home=home, extra=extra):
                planted = common.read_text(common.ROOT / home) + extra
                found = [f for f in privacy_gate.zone_lookup_problems(home, code(planted), True) if "the device's zone named" in f]
                self.assertEqual(privacy_gate.SYSTEM_ZONE_HOMES[home] + 1, len(found))
                self.assertIn(added_line(planted, "val again ="), lines_of(found))

    def test_a_named_zone_is_made_by_the_rule_alone(self):
        # R3's L1 on #293: SchoolZone.Named is built once, in SchoolZone.kt, with strings blanked (its toString's text).
        home = privacy_gate.NAMED_ZONE_HOME
        plain = lambda text: privacy_gate.unwrap_names(privacy_gate.code_only(text))[1]
        self.assertEqual([], privacy_gate.named_zone_problems(home, plain(common.read_text(common.ROOT / home)), True))
        for r, text in (("shared/src/androidMain/kotlin/com/starucation/core/platform/SchoolClock.android.kt",
                         'val z = javaZoneOf(SchoolZone.Named("GMT+3"))\n'),
                        ("shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt", "val z = SchoolZone.Named(text)\n"),
                        ("shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt", "val z = Named (text)\n")):
            with self.subTest(r=r):
                found = privacy_gate.named_zone_problems(r, plain(text), True)
                self.assertTrue(found)
                self.assertIn("a school zone named outside the rule", found[0])
        second = common.read_text(common.ROOT / home) + '\nval extra = SchoolZone.Named("UTC")\n'
        found = privacy_gate.named_zone_problems(home, plain(second), True)
        self.assertEqual(2, len(found))
        self.assertIn(added_line(second, "val extra"), lines_of(found))
        # R3's N1: a constructor reference builds one as a call does.
        for r, text in (("shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt",
                         'val zones = listOf("US/Pacific").map(SchoolZone::Named)\n'),
                        ("shared/src/commonMain/kotlin/com/starucation/core/state/ShellModel.kt", "val make = SchoolZone :: Named\n")):
            with self.subTest(r=r, text=text):
                found = privacy_gate.named_zone_problems(r, plain(text), True)
                self.assertTrue(found)
                self.assertIn("a school zone named outside the rule", found[0])
        status, out = run_main(privacy_gate, {"settings.gradle.kts": 'include(":shared")\n',
                                              "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt":
                                              'package com.starucation.core.state\n\nval z = listOf("US/Pacific").map(SchoolZone::Named)\n'})
        self.assertNotEqual(0, status, out)
        self.assertIn("Probe.kt:3: a school zone named outside the rule", out)
        self.assertTrue(privacy_gate.named_zone_problems(home, plain("val x = 1\n"), True))  # the rule's one is missing
        self.assertEqual([], privacy_gate.named_zone_problems(
            "shared/src/commonTest/kotlin/com/starucation/core/platform/SchoolZoneTest.kt", plain("SchoolZone.Named(name)\n"), False))
        status, out = run_main(privacy_gate, {"settings.gradle.kts": 'include(":shared")\n',
                                              "shared/src/commonMain/kotlin/com/starucation/core/state/Probe.kt":
                                              "package com.starucation.core.state\n\nval z = SchoolZone.Named(\"Z\")\n"})
        self.assertNotEqual(0, status, out)
        self.assertIn("Probe.kt:3: a school zone named outside the rule", out)

    def test_only_the_jvm_pin_sets_the_default_zone(self):
        # R3 on #293 and the liaison's fallback after run 53215930157 (H2): the iOS checks that set a default zone are
        # gone, and the three names they needed are off D-316's list again, so an iOS test that sets one fails.
        jvm = "shared/src/androidUnitTest/kotlin/com/starucation/core/platform/SchoolZoneDefaultTest.kt"
        self.assertFalse(common.shipped_source(jvm, {"shared"}))
        self.assertIn("TimeZone.setDefault(TimeZone.getTimeZone(\"Asia/Qatar\"))", common.read_text(common.ROOT / jvm))
        self.assertIn("finally {", common.read_text(common.ROOT / jvm))
        ios = "shared/src/iosTest/kotlin/com/starucation/core/platform/SchoolZoneDefaultIosTest.kt"
        self.assertNotIn("setDefaultTimeZone", common.read_text(common.ROOT / ios))
        self.assertFalse({"Foundation.defaultTimeZone", "Foundation.setDefaultTimeZone", "Foundation.systemTimeZone"}
                         & privacy_gate.IOS_PLATFORM_NAMES)
        self.assertIn("Foundation.knownTimeZoneNames", privacy_gate.IOS_PLATFORM_NAMES)
        plain = lambda text: privacy_gate.unwrap_names(privacy_gate.code_only(text))[1]
        for name in ("setDefaultTimeZone", "defaultTimeZone", "systemTimeZone"):
            with self.subTest(name=name):
                found = privacy_gate.kotlin_platform_problems(
                    "shared/src/iosTest/kotlin/com/starucation/core/platform/ProbeTest.kt",
                    plain(f"package com.starucation.core.platform\n\nimport platform.Foundation.{name}\n"))
                self.assertTrue(found)
                self.assertIn(f"platform.Foundation.{name}", found[0])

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
