package com.starucation.core.platform

import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The school day and clock time of a platform instant (I10-0, D-370), on both platforms: commonTest runs on the JVM
 * with `java.time` and on the iOS simulator with Foundation, so both must read every instant alike.
 *
 * The pinned vectors use zones whose rules have not changed in years (Qatar, Kolkata, Kiritimati, Adelaide, Los
 * Angeles, New York, London, Paris, UTC; the same zones SchoolClockTest pins), each expected value from Python's
 * zoneinfo on IANA data 2026f. America/Vancouver, the demo's River school, is not pinned to an offset: the iOS 18.5
 * simulator reads it as UTC-7 in winter (D-350), and so does IANA 2026f, while older zone data reads UTC-8, so its
 * offset depends on the data each platform ships. As D-350 does, it is checked against the same clock's own reading
 * of that instant (today and timeOfDay) and by the round trip through instantOf, with no offset written down.
 */
class SchoolMomentTest {
    private val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z

    @Test
    fun anInstantReadInTheSchoolsZone() {
        for ((iso, zone, moment) in listOf(
            Triple("2026-12-29T07:30:00Z", "Asia/Qatar", SchoolMoment(CalendarDate(2026, 12, 29), "10:30")),
            Triple("2026-12-29T07:30:00Z", "America/Los_Angeles", SchoolMoment(CalendarDate(2026, 12, 28), "23:30")),
            Triple("2026-12-29T07:30:00Z", "Pacific/Kiritimati", SchoolMoment(CalendarDate(2026, 12, 29), "21:30")),
            Triple("2026-12-29T07:30:00Z", "Asia/Kolkata", SchoolMoment(CalendarDate(2026, 12, 29), "13:00")),
            Triple("2026-12-29T07:30:00Z", "Australia/Adelaide", SchoolMoment(CalendarDate(2026, 12, 29), "18:00")),
            Triple("2026-12-29T07:30:00Z", "UTC", SchoolMoment(CalendarDate(2026, 12, 29), "07:30")),
            Triple("2027-01-05T16:30:00Z", "Europe/Paris", SchoolMoment(CalendarDate(2027, 1, 5), "17:30")),
        )) {
            assertEquals(moment, clock.momentOf(iso, zone), "$iso in $zone")
        }
    }

    @Test
    fun theInstantsOwnOffsetAndFractionAreRead() {
        // The platform writes `.000Z`; an offset or a long fraction is read as the common reader reads it (D-308).
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 1), "08:00"), clock.momentOf("2026-12-01T05:00:00.000Z", "Asia/Qatar"), "momentOf(2026-12-01T05:00:00.000Z, Asia/Qatar)")
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 1), "08:00"), clock.momentOf("2026-12-01T08:00:00+03:00", "Asia/Qatar"), "momentOf(2026-12-01T08:00:00+03:00, Asia/Qatar)")
        assertEquals(SchoolMoment(CalendarDate(2026, 7, 1), "18:00"), clock.momentOf("2026-07-01T12:00:00-04:00", "Europe/Paris"), "momentOf(2026-07-01T12:00:00-04:00, Europe/Paris)")
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "02:00"), clock.momentOf("2026-12-29T07:30:00.123456789+05:30", "UTC"), "momentOf(2026-12-29T07:30:00.123456789+05:30, UTC)")
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 30), "03:45"), clock.momentOf("2026-12-28T23:45:00-14:00", "Pacific/Kiritimati"), "momentOf(2026-12-28T23:45:00-14:00, Pacific/Kiritimati)")
    }

    @Test
    fun theLastMillisecondOfTheYearAndBefore1970() {
        assertEquals(SchoolMoment(CalendarDate(2027, 1, 1), "02:59"), clock.momentOf("2026-12-31T23:59:59.999Z", "Asia/Qatar"), "momentOf(2026-12-31T23:59:59.999Z, Asia/Qatar)")
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 31), "23:59"), clock.momentOf("2026-12-31T23:59:59.999Z", "UTC"), "momentOf(2026-12-31T23:59:59.999Z, UTC)")
        assertEquals(SchoolMoment(CalendarDate(1969, 12, 29), "06:30"), clock.momentOf("1969-12-29T01:00:00Z", "Asia/Kolkata"), "momentOf(1969-12-29T01:00:00Z, Asia/Kolkata)")
        // A negative instant that is not a whole second, and a summer past 2038 (each platform reads it by its rules).
        assertEquals(SchoolMoment(CalendarDate(1969, 12, 31), "23:59"), clock.momentOf("1969-12-31T23:59:59.999Z", "UTC"), "momentOf(1969-12-31T23:59:59.999Z, UTC)")
        assertEquals(SchoolMoment(CalendarDate(2050, 7, 1), "14:00"), clock.momentOf("2050-07-01T12:00:00Z", "Europe/Paris"), "momentOf(2050-07-01T12:00:00Z, Europe/Paris)")
    }

    @Test
    fun theClocksChangeInTheSchoolsZone() {
        // New York goes forward at 02:00 on 8 Mar 2026; London goes back at 02:00 BST on 25 Oct 2026.
        assertEquals(SchoolMoment(CalendarDate(2026, 3, 8), "01:59"), clock.momentOf("2026-03-08T06:59:00Z", "America/New_York"), "momentOf(2026-03-08T06:59:00Z, America/New_York)")
        assertEquals(SchoolMoment(CalendarDate(2026, 3, 8), "03:00"), clock.momentOf("2026-03-08T07:00:00Z", "America/New_York"), "momentOf(2026-03-08T07:00:00Z, America/New_York)")
        assertEquals(SchoolMoment(CalendarDate(2026, 10, 25), "01:59"), clock.momentOf("2026-10-25T00:59:00Z", "Europe/London"), "momentOf(2026-10-25T00:59:00Z, Europe/London)")
        assertEquals(SchoolMoment(CalendarDate(2026, 10, 25), "01:00"), clock.momentOf("2026-10-25T01:00:00Z", "Europe/London"), "momentOf(2026-10-25T01:00:00Z, Europe/London)")
    }

    @Test
    fun textThatIsNotAnInstantHasNoMoment() {
        // Exactly the texts the common reader refuses, on both platforms alike.
        for (bad in listOf(
            "", "2026-12-01", "2026-12-01T05:00Z", "2026-12-01T05:00:00", "2026-12-01T05:00:00z", "2026-12-01 05:00:00Z",
            "2026-12-01T24:00:00Z", "2026-02-30T05:00:00Z", "2026-12-01T05:00:60Z", "2026-12-01T05:00:00+0300",
            "2026-12-01T05:00:00+19:00", "٢٠٢٦-12-01T05:00:00Z", " 2026-12-01T05:00:00Z", "2026-12-01T05:00:00.Z",
        )) {
            assertNull(clock.momentOf(bad, "Asia/Qatar"), bad)
            assertNull(parseIsoInstantMillis(bad), "the common reader refuses $bad too")
        }
    }

    @Test
    fun aMissingZoneIsTheDevicesAndAnUnknownOneIsNone() {
        val iso = "2026-12-29T07:30:00Z"
        assertNotNull(clock.momentOf(iso, null))
        // D-371: a zone text that is not a region name gives no moment, never the device's zone.
        assertNull(clock.momentOf(iso, "Not/A_Zone"))
        // The clock's own instant read in the device's zone is its today and time of day there.
        assertEquals(SchoolMoment(clock.today(null), clock.timeOfDay(null)), clock.momentOf(iso, null))
    }

    @Test
    fun theSameAsTheClocksOwnTodayAndTimeOfDay() {
        // The demo's three schools' zones, Vancouver among them (not pinned, D-350), and the pinned ones: at any
        // instant, the moment of "now" is the clock's own today and time of day in that zone.
        val random = Random(370)
        val zones = listOf("America/Vancouver", "Europe/Paris", "Asia/Qatar", "America/Los_Angeles", "Australia/Lord_Howe", "Pacific/Apia", null)
        repeat(400) {
            val millis = random.nextLong(-2_208_988_800_000L, 4_102_444_800_000L) // 1900 to 2100
            val at = schoolClockAt { millis }
            for (zone in zones) {
                assertEquals(SchoolMoment(at.today(zone), at.timeOfDay(zone)), at.momentOf(isoUtcMillisText(millis), zone), "$millis in $zone")
            }
        }
    }

    @Test
    fun aSchoolTimeComesBackAsItself() {
        // instantOf then momentOf gives the same day and time, in every zone, wherever the time exists on that day
        // (a time the clocks skip moves later, so only the hours the zone keeps are taken here: 08:00 to 20:59).
        val random = Random(3_700)
        val zones = listOf("America/Vancouver", "Europe/Paris", "Asia/Qatar", "Asia/Kolkata", "Australia/Adelaide", "America/New_York")
        repeat(300) {
            val day = CalendarDate(2020, 1, 1).plusDays(random.nextInt(0, 3_650))
            val time = random.nextInt(8, 21).toString().padStart(2, '0') + ":" + random.nextInt(0, 60).toString().padStart(2, '0')
            for (zone in zones) {
                assertEquals(SchoolMoment(day, time), clock.momentOf(clock.instantOf(zone, day, time), zone), "$day $time in $zone")
            }
        }
    }

    @Test
    fun timesAre24HourWesternDigits() {
        for (zone in listOf("Asia/Riyadh", "Africa/Cairo", "Europe/Paris", "America/Los_Angeles", null)) {
            val text = assertNotNull(clock.momentOf("2026-12-29T19:05:00Z", zone)).clock
            assertTrue(Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$").matches(text), "$zone $text")
        }
    }
}
