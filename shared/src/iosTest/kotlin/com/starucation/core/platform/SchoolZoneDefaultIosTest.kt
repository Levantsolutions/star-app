package com.starucation.core.platform

import com.starucation.core.format.epochDayToDate
import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone

/**
 * R3 on #293 (D-371): a missing zone is the device's own on iOS too. The set-dependent checks are gone (the liaison's
 * fallback, after run 53215930157): on the iOS 18.5 simulator `localTimeZone` does not follow a default zone set inside
 * the process (H2, confirmed), so a test that sets one tests a harness premise the platform does not meet, not the
 * app, which never sets a default zone. What holds the behaviour here: a missing zone's moment equals the one worked
 * out from the runner's own zone's offset, and the runner's zone by its name; the JVM pin (SchoolZoneDefaultTest) and
 * the gate's pin of `localTimeZone` to the iOS clock do the rest.
 */
class SchoolZoneDefaultIosTest {
    private val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z, 10:30 in Qatar
    private val iso = "2026-12-29T07:30:00Z"

    @Test
    fun qatarIsTenThirty() {
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "10:30"), clock.momentOf(iso, "Asia/Qatar"), "momentOf(Asia/Qatar)")
    }

    /**
     * A missing zone's moment is the one the runner's own zone gives, worked out here from localTimeZone's offset at
     * each instant with this test's own arithmetic, so the check needs no zone name (a UTC runner may report GMT or
     * Etc/UTC, which the rule refuses) and holds on any runner. On a UTC runner it cannot tell localTimeZone from UTC.
     */
    @Test
    fun aMissingZoneIsTheRunnersOwnZoneByItsOffset() {
        for (at in listOf(1_798_529_400_000L, 1_782_864_000_000L, 0L, -255_600_000L, 1_767_225_599_999L)) {
            val off = NSTimeZone.localTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(at / 1000.0)).toLong()
            val wall = at + off * 1000L
            val minute = wall.mod(86_400_000L) / 60_000L
            val expected = SchoolMoment(
                epochDayToDate(wall.floorDiv(86_400_000L)),
                (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0'),
            )
            val text = isoUtcMillisText(at)
            val local = NSTimeZone.localTimeZone.name
            assertEquals(expected, schoolClockAt { at }.momentOf(text, null), "momentOf($text, null), offset $off s, localTimeZone=$local")
        }
    }

    /** The named variant, an extra check only: the runner's zone by its name, when the rule accepts that name. */
    @Test
    fun aMissingZoneIsTheRunnersOwnZoneByItsName() {
        val name = NSTimeZone.localTimeZone.name
        val read = readSchoolZone(name)
        if (read is SchoolZone.Named) {
            assertEquals(clock.momentOf(iso, name), clock.momentOf(iso, null), "the runner's zone name is $name")
        } else {
            // A name the rule refuses (GMT, Etc/UTC) gives no moment, as for any school: the check is then that.
            assertEquals(null, clock.momentOf(iso, name), "the runner's zone name is $name, which the rule refuses")
        }
    }
}
