package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import platform.Foundation.NSTimeZone
import platform.Foundation.defaultTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.setDefaultTimeZone
import platform.Foundation.timeZoneWithName

/**
 * R3 on #293 (D-371): a missing zone is the device's own on iOS too, pinned on a machine-independent zone. The
 * process's default zone is set to Asia/Qatar for this test alone and put back after it; the clock reads the device's
 * zone through `NSTimeZone.localTimeZone`, which Foundation documents as forwarding to the default zone, so a null
 * zone must read as Qatar does (**Unverified** until the simulator run: if localTimeZone kept an earlier zone, this
 * test fails and D-371 records that the JVM pin alone holds).
 */
class SchoolZoneDefaultIosTest {
    @Test
    fun aMissingZoneIsTheDevicesOwn() {
        val before = NSTimeZone.defaultTimeZone
        try {
            NSTimeZone.setDefaultTimeZone(assertNotNull(NSTimeZone.timeZoneWithName("Asia/Qatar")))
            val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z, 10:30 in Qatar
            val iso = "2026-12-29T07:30:00Z"
            // What the run's log needs to tell why (run 53203372213 failed this test with no message): both sides, and
            // the two zones Foundation reports after the set.
            val zones = "localTimeZone=" + NSTimeZone.localTimeZone.name + ", defaultTimeZone=" + NSTimeZone.defaultTimeZone.name
            val qatar = clock.momentOf(iso, "Asia/Qatar")
            assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "10:30"), qatar, "momentOf(Asia/Qatar); $zones")
            assertEquals(qatar, clock.momentOf(iso, null), "momentOf(null) against Asia/Qatar's; $zones")
            assertEquals(clock.today("Asia/Qatar"), clock.today(null), "today(null) against Asia/Qatar's; $zones")
            assertEquals("10:30", clock.timeOfDay(null), "timeOfDay(null); $zones")
        } finally {
            NSTimeZone.setDefaultTimeZone(before)
        }
    }
}
