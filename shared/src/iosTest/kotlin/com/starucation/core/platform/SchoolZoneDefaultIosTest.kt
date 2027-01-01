package com.starucation.core.platform

import com.starucation.core.format.epochDayToDate
import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.defaultTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.setDefaultTimeZone
import platform.Foundation.systemTimeZone
import platform.Foundation.timeZoneWithName

/**
 * R3 on #293 (D-371): a missing zone is the device's own on iOS too, pinned on a machine-independent zone. The
 * process's default zone is set to Asia/Qatar for this test alone and put back after it; the clock reads the device's
 * zone through `NSTimeZone.localTimeZone`, which Foundation documents as forwarding to the default zone, so a null
 * zone must read as Qatar does (**Unverified** until the simulator run: if localTimeZone kept an earlier zone, this
 * test fails and D-371 records that the JVM pin alone holds).
 */
class SchoolZoneDefaultIosTest {
    // G13 attempt 2 (a diagnostic step, as D-350's after run 53120416628): run 53209003439 failed the one test with no
    // message in the log (Kotlin/Native prints none), so each check is a test of its own and the failing names are the
    // finding. Hypothesis H2 (D-371): on the iOS 18.5 simulator, localTimeZone does not follow a default zone set
    // during the process. The checks and their expectations are the one test's, unchanged; each sets Asia/Qatar as the
    // default and puts the old one back in one helper's finally, so a failing test leaves no Qatar for the next.
    private val clock = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z, 10:30 in Qatar
    private val iso = "2026-12-29T07:30:00Z"

    /** [check] with the process's default zone set to Asia/Qatar, put back after; the zones are printed around it. */
    private fun withQatarAsTheDefault(check: () -> Unit) {
        val before = NSTimeZone.defaultTimeZone
        println("D-371 zones before the set: " + zones())
        try {
            NSTimeZone.setDefaultTimeZone(assertNotNull(NSTimeZone.timeZoneWithName("Asia/Qatar")))
            println("D-371 zones after the set: " + zones())
            check()
        } finally {
            NSTimeZone.setDefaultTimeZone(before)
        }
    }

    /** Zone names and the missing zone's moment only (nothing else is printed). */
    private fun zones() = "localTimeZone=" + NSTimeZone.localTimeZone.name + ", defaultTimeZone=" + NSTimeZone.defaultTimeZone.name +
        ", systemTimeZone=" + NSTimeZone.systemTimeZone.name + ", momentOf(null)=" + clock.momentOf(iso, null)

    @Test
    fun premiseTheDefaultZoneIsQatarAfterTheSet() = withQatarAsTheDefault {
        assertEquals("Asia/Qatar", NSTimeZone.defaultTimeZone.name, zones())
    }

    @Test
    fun premiseTheLocalZoneIsQatarAfterTheSet() = withQatarAsTheDefault {
        assertEquals("Asia/Qatar", NSTimeZone.localTimeZone.name, zones())
    }

    @Test
    fun qatarIsTenThirty() = withQatarAsTheDefault {
        assertEquals(SchoolMoment(CalendarDate(2026, 12, 29), "10:30"), clock.momentOf(iso, "Asia/Qatar"), "momentOf(Asia/Qatar); " + zones())
    }

    @Test
    fun aMissingZonesMomentIsQatarsAfterTheSet() = withQatarAsTheDefault {
        assertEquals(clock.momentOf(iso, "Asia/Qatar"), clock.momentOf(iso, null), "momentOf(null) against Asia/Qatar's; " + zones())
    }

    @Test
    fun aMissingZonesTodayIsQatarsAfterTheSet() = withQatarAsTheDefault {
        assertEquals(clock.today("Asia/Qatar"), clock.today(null), "today(null) against Asia/Qatar's; " + zones())
    }

    @Test
    fun aMissingZonesTimeIsTenThirtyAfterTheSet() = withQatarAsTheDefault {
        assertEquals("10:30", clock.timeOfDay(null), "timeOfDay(null); " + zones())
    }

    /**
     * With no default set (R3's check): a missing zone's moment is the one the runner's own zone gives, worked out here
     * from localTimeZone's offset at each instant with this test's own arithmetic, so the check needs no zone name
     * (a UTC runner may report GMT or Etc/UTC, which the rule refuses) and holds on any runner.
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
            assertEquals(expected, schoolClockAt { at }.momentOf(text, null), "momentOf($text, null), offset $off s; " + zones())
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
