package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals("2026-12-29T04:30:00Z", clock.instantOf("Asia/Qatar", CalendarDate(2026, 12, 29), "07:30"))
        assertEquals("2026-07-01T12:00:00Z", clock.instantOf("America/New_York", CalendarDate(2026, 7, 1), "08:00"))
        assertEquals("2026-01-15T07:15:00Z", clock.instantOf("Europe/Berlin", CalendarDate(2026, 1, 15), "08:15"))
        assertEquals("2026-03-01T04:15:00Z", clock.instantOf("Asia/Kolkata", CalendarDate(2026, 3, 1), "09:45"))
        // Adelaide in summer (+10:30): the instant falls on the previous UTC day.
        assertEquals("2026-12-28T21:30:00Z", clock.instantOf("Australia/Adelaide", CalendarDate(2026, 12, 29), "08:00"))
    }

    @Test
    fun isoWholeSeconds() {
        assertEquals("1970-01-01T00:00:00Z", isoUtcSeconds(0))
        assertEquals("2026-12-29T07:30:00Z", isoUtcSeconds(at))
        assertEquals("2026-12-29T07:30:00Z", isoUtcSeconds(at + 999))
        assertEquals("1969-12-31T23:59:59Z", isoUtcSeconds(-1))
    }
}
