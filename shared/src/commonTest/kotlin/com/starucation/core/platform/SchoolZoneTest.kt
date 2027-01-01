package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The school's zone text read by one rule on both platforms (I10-0b, D-371): commonTest runs on the JVM with java.time
 * and on the iOS simulator with Foundation. A text that is not a region name gives no moment on either, never the
 * device's zone; a missing zone is still the device's; the "now" readings keep the device's zone for a refused text.
 */
class SchoolZoneTest {
    private val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z
    private val iso = "2026-12-29T07:30:00Z"

    /** Forms java.time or Foundation read today that are no school zone, and texts out of place. */
    private val refusedForms = listOf(
        "", " ", "Z", "z", "+03:00", "-05:00", "+0300", "GMT+3", "UTC+03:00", "UTC+3", "GMT", "UT", "UCT", "EST", "PST",
        "EST5EDT", "CET", "Etc/GMT+3", "Etc/UTC", "US/Pacific", "Canada/Pacific", "Brazil/East", "SystemV/PST8",
        "Not/A_Zone", "utc", "europe/paris", "Europe/paris", "EUROPE/Paris", "Europe", "Europe/", "/Paris", "Europe//Paris",
        "Europe/Paris/", "Europe/Paris ", " Europe/Paris", "Europe/Paris\n", "Europe /Paris", "Europe/Pаris",
        "America/Argentina/Buenos_Aires/More", "Europe/" + "A".repeat(31), "Europe/Par is", "Europe\\Paris",
    )

    @Test
    fun aMissingZoneIsThePhonesAndAnIanaNameIsNamed() {
        assertEquals(SchoolZone.Phone, readSchoolZone(null))
        for (name in listOf(
            "UTC", "Europe/Paris", "America/Vancouver", "Asia/Qatar", "Asia/Kolkata", "Pacific/Kiritimati", "Australia/Lord_Howe",
            "America/Argentina/Buenos_Aires", "America/North_Dakota/New_Salem", "America/Port-au-Prince", "Antarctica/DumontDUrville",
            "Arctic/Longyearbyen", "Atlantic/Cape_Verde", "Indian/Maldives", "Africa/Dar_es_Salaam", "Europe/" + "A".repeat(30),
        )) {
            assertEquals(SchoolZone.Named(name), readSchoolZone(name), name)
        }
    }

    @Test
    fun theServersShapesResolveOnBothPlatforms() {
        // The liaison checked the server's zone list on 2027-01-01 (419 names, all accepted by the rule); these are its
        // shapes, each read to a moment on the JVM and on the simulator: UTC, a three-part name, a hyphen, an
        // underscore and a capital inside a segment.
        for (name in listOf("UTC", "America/Argentina/Buenos_Aires", "America/Port-au-Prince", "Africa/Dar_es_Salaam", "Antarctica/DumontDUrville")) {
            assertEquals(true, readSchoolZone(name) is SchoolZone.Named, name)
            assertTrue(clock.momentOf(iso, name) != null, name)
        }
    }

    @Test
    fun anythingElseIsRefused() {
        for (text in refusedForms) assertEquals(SchoolZone.Refused, readSchoolZone(text), "[$text]")
    }

    @Test
    fun aRefusedZoneGivesNoMomentOnEitherPlatform() {
        for (text in refusedForms) assertNull(clock.momentOf(iso, text), "[$text]")
        // A well-formed name neither platform knows, and one that differs only in case, are refused by the look-up.
        for (text in listOf("Europe/Atlantis", "America/Nowhere_Town", "Europe/PARIS", "Asia/QATAR")) {
            assertEquals(true, readSchoolZone(text) is SchoolZone.Named, text)
            assertNull(clock.momentOf(iso, text), text)
        }
    }

    @Test
    fun aMissingZoneIsStillThePhonesAndANamedOneIsRead() {
        assertEquals(SchoolMoment(clock.today(null), clock.timeOfDay(null)), clock.momentOf(iso, null))
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "10:30"), clock.momentOf(iso, "Asia/Qatar"))
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "07:30"), clock.momentOf(iso, "UTC"))
    }

    @Test
    fun aLinkInsideAnAreaIsReadAsItsZoneOrNotAtAll() {
        // Asia/Calcutta is Asia/Kolkata's old name. The server never sends one (it maps renamed zones to their names
        // now); java.time keeps the name, Foundation may rename it, and then the id check refuses it there (D-371).
        // Either way it is never another zone and never the device's.
        val moment = clock.momentOf(iso, "Asia/Calcutta")
        assertTrue(moment == null || moment == SchoolMoment(CalendarDate(2026, 12, 29), "13:00"), "$moment")
    }

    /**
     * Foundation's check on iOS (G13 attempt 1 after run 53203372213, R3's reading): Foundation may keep an old name,
     * so `Asia/Kolkata` resolves to a zone named `Asia/Calcutta` and the known names list `Asia/Calcutta`; a current
     * name is then accepted, and a case variant refused, whether Foundation's look-up ignores case or not.
     */
    @Test
    fun foundationAcceptsACurrentNameItAliasesAndRefusesACaseVariant() {
        assertTrue(foundationAccepts("Asia/Kolkata", "Asia/Calcutta", listOf("Asia/Calcutta", "Asia/Qatar")), "Kolkata aliased")
        assertTrue(foundationAccepts("Europe/Kyiv", "Europe/Kiev", listOf("Europe/Kiev")), "Kyiv aliased")
        assertTrue(foundationAccepts("Europe/Paris", "Europe/Paris", listOf("Europe/Paris")), "Paris as itself")
        assertTrue(foundationAccepts("UTC", "GMT", listOf("GMT")), "UTC named GMT")
        assertEquals(false, foundationAccepts("Europe/PARIS", "Europe/Paris", listOf("Europe/Paris")), "a case variant Foundation resolves")
        assertEquals(false, foundationAccepts("Europe/PARIS", "Europe/PARIS", listOf("Europe/Paris")), "a case variant Foundation echoes")
        assertEquals(false, foundationAccepts("Europe/PARIS", "Europe/Paris", emptyList()), "a case variant Foundation resolves, not listed")
        assertEquals(false, foundationAccepts("Europe/Atlantis", null, listOf("Europe/Paris")), "nothing resolved")
        assertEquals(false, foundationAccepts("UTC", null, emptyList()), "UTC not resolved")
    }

    @Test
    fun theNowReadingsForARefusedZoneAreThePhones() {
        // D-371's known limit: today, the time of day and a school-time instant keep the device's zone.
        for (text in refusedForms + listOf("Europe/Atlantis", "Europe/PARIS")) {
            assertEquals(clock.today(null), clock.today(text), "[$text]")
            assertEquals(clock.timeOfDay(null), clock.timeOfDay(text), "[$text]")
            assertEquals(
                clock.instantOf(null, CalendarDate(2026, 12, 29), "08:00"), clock.instantOf(text, CalendarDate(2026, 12, 29), "08:00"),
                "[$text]",
            )
        }
    }
}
