package com.starucation.core.platform

import com.starucation.core.format.Digits
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The school clock (D-309) on both platforms: commonTest runs on the JVM with `java.time` and on the iOS simulator with
 * Foundation, from the same fixed instant, so both must read the same zones alike. Expected values from Python's
 * zoneinfo (IANA data), including half-hour and +14 zones and a southern-hemisphere summer.
 */
class SchoolClockTest {
    private val at = 1_798_529_400_000L // 2026-12-29T07:30:00Z
    private val clock = schoolClockAt { at }

    @Test
    fun nowIsTheClocksOwn() {
        assertEquals(at, clock.nowMillis())
        assertTrue(systemSchoolClock().nowMillis() > 1_700_000_000_000L, "the real clock is after 2023")
    }

    @Test
    fun todayAndTheTimeOfDayInTheSchoolsZone() {
        for ((zone, day, time) in listOf(
            Triple("Asia/Qatar", CalendarDate(2026, 12, 29), "10:30"),
            Triple("America/Los_Angeles", CalendarDate(2026, 12, 28), "23:30"),
            Triple("Pacific/Kiritimati", CalendarDate(2026, 12, 29), "21:30"),
            Triple("Asia/Kolkata", CalendarDate(2026, 12, 29), "13:00"),
            Triple("Australia/Adelaide", CalendarDate(2026, 12, 29), "18:00"),
            Triple("UTC", CalendarDate(2026, 12, 29), "07:30"),
        )) {
            assertEquals(day, clock.today(zone), zone)
            assertEquals(time, clock.timeOfDay(zone), zone)
        }
    }

    @Test
    fun anUnknownOrMissingZoneIsTheDevicesZone() {
        assertEquals(clock.today(null), clock.today("Not/A_Zone"))
        assertEquals(clock.timeOfDay(null), clock.timeOfDay("Not/A_Zone"))
        assertTrue(clock.hourOfDay() in 0..23)
        assertTrue(Regex("^[0-9]{2}:[0-9]{2}$").matches(clock.timeOfDay(null)))
    }

    @Test
    fun theInstantOfASchoolTime() {
        assertEquals("2026-12-29T04:30:00Z", clock.instantOf("Asia/Qatar", CalendarDate(2026, 12, 29), "07:30"), "instantOf in Asia/Qatar")
        assertEquals("2026-07-01T12:00:00Z", clock.instantOf("America/New_York", CalendarDate(2026, 7, 1), "08:00"), "instantOf in America/New_York")
        assertEquals("2026-01-15T07:15:00Z", clock.instantOf("Europe/Berlin", CalendarDate(2026, 1, 15), "08:15"), "instantOf in Europe/Berlin")
        assertEquals("2026-03-01T04:15:00Z", clock.instantOf("Asia/Kolkata", CalendarDate(2026, 3, 1), "09:45"), "instantOf in Asia/Kolkata")
        // Adelaide in summer (+10:30): the instant falls on the previous UTC day.
        assertEquals("2026-12-28T21:30:00Z", clock.instantOf("Australia/Adelaide", CalendarDate(2026, 12, 29), "08:00"), "instantOf in Australia/Adelaide")
    }

    @Test
    fun isoWholeSeconds() {
        assertEquals("1970-01-01T00:00:00Z", isoUtcSeconds(0))
        assertEquals("2026-12-29T07:30:00Z", isoUtcSeconds(at))
        assertEquals("2026-12-29T07:30:00Z", isoUtcSeconds(at + 999))
        assertEquals("1969-12-31T23:59:59Z", isoUtcSeconds(-1))
        assertEquals("1969-12-31T23:59:58Z", isoUtcSeconds(-1001))
    }

    @Test
    fun theLastMillisecondOfTheYear() {
        val c = schoolClockAt { 1_798_761_599_999L } // 2026-12-31T23:59:59.999Z
        assertEquals(CalendarDate(2026, 12, 31), c.today("UTC"))
        assertEquals("23:59", c.timeOfDay("UTC"))
        assertEquals(CalendarDate(2027, 1, 1), c.today("Asia/Qatar"))
        assertEquals("02:59", c.timeOfDay("Asia/Qatar"))
        assertEquals(CalendarDate(2026, 12, 31), c.today("America/Los_Angeles"))
    }

    @Test
    fun theClocksChangeInTheSchoolsZone() {
        // New York goes forward at 02:00 on 8 Mar 2026; London goes back at 02:00 BST on 25 Oct 2026.
        for ((millis, zone, time) in listOf(
            Triple(1_772_953_140_000L, "America/New_York", "01:59"),
            Triple(1_772_953_200_000L, "America/New_York", "03:00"),
            Triple(1_792_889_940_000L, "Europe/London", "01:59"),
            Triple(1_792_890_000_000L, "Europe/London", "01:00"),
        )) {
            val c = schoolClockAt { millis }
            assertEquals(time, c.timeOfDay(zone), "$zone $millis")
            assertEquals(if (zone == "Europe/London") CalendarDate(2026, 10, 25) else CalendarDate(2026, 3, 8), c.today(zone), "today in $zone at $millis")
        }
        val ny = "America/New_York"
        assertEquals("2026-03-07T13:00:00Z", clock.instantOf(ny, CalendarDate(2026, 3, 7), "08:00"), "instantOf in " + ny)
        assertEquals("2026-03-08T12:00:00Z", clock.instantOf(ny, CalendarDate(2026, 3, 8), "08:00"), "instantOf in " + ny)
        // A skipped time moves later by the gap (02:30 reads as 03:30 EDT); a repeated one takes the earlier offset.
        assertEquals("2026-03-08T07:30:00Z", clock.instantOf(ny, CalendarDate(2026, 3, 8), "02:30"), "instantOf in " + ny)
        assertEquals("2026-11-01T05:30:00Z", clock.instantOf(ny, CalendarDate(2026, 11, 1), "01:30"), "instantOf in " + ny)
        assertEquals("2026-10-25T00:30:00Z", clock.instantOf("Europe/London", CalendarDate(2026, 10, 25), "01:30"), "instantOf in Europe/London")
        // Lord Howe goes forward by half an hour (02:00 to 02:30, 4 Oct 2026); Samoa skipped all of 30 Dec 2011.
        val lordHowe = "Australia/Lord_Howe"
        assertEquals("2026-10-02T21:30:00Z", clock.instantOf(lordHowe, CalendarDate(2026, 10, 3), "08:00"), "instantOf in " + lordHowe)
        assertEquals("2026-10-03T21:00:00Z", clock.instantOf(lordHowe, CalendarDate(2026, 10, 4), "08:00"), "instantOf in " + lordHowe)
        assertEquals("2026-10-03T15:45:00Z", clock.instantOf(lordHowe, CalendarDate(2026, 10, 4), "02:15"), "instantOf in " + lordHowe)
        assertEquals("2011-12-30T20:00:00Z", clock.instantOf("Pacific/Apia", CalendarDate(2011, 12, 30), "10:00"), "instantOf in Pacific/Apia")
        // Before 1970: 29 Dec 1969, 06:30 in Kolkata.
        val early = schoolClockAt { -255_600_000L }
        assertEquals(CalendarDate(1969, 12, 29), early.today("Asia/Kolkata"), "today in Asia/Kolkata, 1969")
        assertEquals("06:30", early.timeOfDay("Asia/Kolkata"), "timeOfDay in Asia/Kolkata, 1969")
    }

    @Test
    fun timesAre24HourWesternDigitsWithNoAmOrPm() {
        // As the app has always shown them (TimetableDays.clock, schoolClock): "23:30", never "11:30 PM" or "١١:٣٠ م".
        for (zone in listOf("America/Los_Angeles", "Asia/Qatar", "Asia/Riyadh", "Africa/Cairo", "Europe/Paris", null)) {
            val text = clock.timeOfDay(zone)
            assertTrue(Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$").matches(text), "$zone $text")
        }
        assertEquals("23:30", clock.timeOfDay("America/Los_Angeles"))
    }

    @Test
    fun theSchoolsDateInTheCataloguesWordsAndOrder() {
        // The month names and the day-month-year order come from the wording catalogue (values/ and values-ar/
        // strings.xml), never from a device locale; digits stay Western in Arabic.
        val english = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))
        val arabic = MonthNames(
            listOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"),
        )
        val german = MonthNames(english.short, "{d}. {m} {y}")
        assertEquals("29 Dec 2026", formatCalendarDate(clock.today("Asia/Qatar"), english))
        assertEquals("28 Dec 2026", formatCalendarDate(clock.today("America/Los_Angeles"), english))
        assertEquals("29 ديسمبر 2026", formatCalendarDate(clock.today("Asia/Qatar"), arabic))
        assertEquals("28 ديسمبر 2026", formatCalendarDate(clock.today("America/Los_Angeles"), arabic, Digits.LATIN))
        assertEquals("29. Dec 2026", formatCalendarDate(clock.today("Asia/Qatar"), german))
        assertTrue(formatCalendarDate(clock.today("Asia/Qatar"), arabic).none { it in '\u0660'..'\u0669' })
    }

    @Test
    fun onlyAStrictClockTimeIsASchoolTime() {
        for (bad in listOf("7:30", "07:30:00", "24:00", "07:60", "٠٧:٣٠", "", " 07:30")) {
            assertFailsWith<IllegalArgumentException>(bad) { clock.instantOf("Asia/Qatar", CalendarDate(2026, 12, 29), bad) }
        }
        assertEquals("2026-12-29T20:59:00Z", clock.instantOf("Asia/Qatar", CalendarDate(2026, 12, 29), "23:59"), "instantOf in Asia/Qatar")
        assertEquals("2026-12-28T21:00:00Z", clock.instantOf("Asia/Qatar", CalendarDate(2026, 12, 29), "00:00"), "instantOf in Asia/Qatar")
    }
}
