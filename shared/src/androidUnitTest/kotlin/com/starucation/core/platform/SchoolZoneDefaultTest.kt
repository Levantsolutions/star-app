package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * R3 on #293 (D-371): a missing zone is the device's own, pinned on a machine-independent zone. The JVM's default is
 * set to Asia/Qatar for this test alone and put back after it, so a null zone must read as Qatar does, whatever the
 * machine's own zone. Gradle runs a module's test classes one at a time in its test JVM (no parallel setting here),
 * and no other test sets the default, so nothing else reads it while it is changed.
 */
class SchoolZoneDefaultTest {
    @Test
    fun aMissingZoneIsTheDevicesOwn() {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Qatar"))
            val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z, 10:30 in Qatar
            val iso = "2026-12-29T07:30:00Z"
            assertEquals(clock.momentOf(iso, "Asia/Qatar"), clock.momentOf(iso, null))
            assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "10:30"), clock.momentOf(iso, null))
            assertEquals(clock.today("Asia/Qatar"), clock.today(null))
            assertEquals(clock.timeOfDay("Asia/Qatar"), clock.timeOfDay(null))
            assertEquals("10:30", clock.timeOfDay(null))
        } finally {
            TimeZone.setDefault(before)
        }
    }
}
