package com.starucation.app

import com.starucation.app.ui.screens.schoolClock
import com.starucation.app.ui.screens.schoolDate
import com.starucation.core.platform.JavaTimeSchoolClock
import com.starucation.core.platform.SchoolMoment
import com.starucation.core.platform.parseIsoInstantMillis
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * I10-0 (D-370): the shared seam's `momentOf` reads an instant exactly as Android's screens do with `schoolDate` and
 * `schoolClock` (Family.kt, Calendar.kt), on every text the common reader takes, in every zone, the phone's zone
 * included, so iOS's cards can use the seam and Android's screens keep their own code, unchanged. Where Android's
 * `OffsetDateTime.parse` reads more than the common reader (D-308), the difference is pinned here: the seam gives no
 * moment where Android still gives a date, so iOS shows no date for such a text. The platform writes `.000Z`.
 */
class SchoolMomentParityTest {
    private val seam = JavaTimeSchoolClock()

    private fun android(iso: String, zone: String?): SchoolMoment? {
        val day = schoolDate(iso, zone) ?: return null
        val clock = schoolClock(iso, zone) ?: throw AssertionError("Android gave a date with no time")
        return SchoolMoment(day, clock)
    }

    @Test
    fun theSameDayAndTimeAsAndroidsScreens() {
        val random = Random(370)
        val zones = listOf(
            "America/Vancouver", "Europe/Paris", "Asia/Qatar", "America/Los_Angeles", "America/New_York", "Europe/London",
            "Asia/Kolkata", "Australia/Adelaide", "Australia/Lord_Howe", "Pacific/Kiritimati", "Pacific/Apia", "UTC",
            "Not/A_Zone", null,
        )
        val offsets = listOf("Z", "+00:00", "+03:00", "-04:00", "+05:30", "-14:00", "+18:00", "-18:00")
        repeat(3_000) {
            val millis = random.nextLong(-2_208_988_800_000L, 4_102_444_800_000L) // 1900 to 2100
            val offset = offsets[random.nextInt(offsets.size)]
            val fraction = listOf("", ".000", ".5", ".123456789")[random.nextInt(4)]
            val iso = text(millis, offset, fraction)
            assertNotNull("the common reader takes $iso", parseIsoInstantMillis(iso))
            for (zone in zones) {
                assertEquals("$iso in $zone", android(iso, zone), seam.momentOf(iso, zone))
            }
        }
    }

    @Test
    fun theDemosOwnInstantsAndTheEdges() {
        for (iso in listOf(
            "2026-12-01T05:00:00.000Z", "2026-12-31T23:59:59.999Z", "2027-01-05T16:30:00Z", "1970-01-01T00:00:00Z",
            "1969-12-31T23:59:59.999Z", "2026-03-08T06:59:59Z", "2026-03-08T07:00:00Z", "2026-11-01T05:59:59Z",
            "2026-11-01T06:00:00Z", "2026-10-25T00:59:59Z", "2026-10-25T01:00:00Z", "0001-01-01T00:00:00Z",
            "9999-12-31T23:59:59Z",
        )) {
            for (zone in listOf("America/Vancouver", "Europe/Paris", "Asia/Qatar", "America/New_York", "Europe/London", "Pacific/Kiritimati", null)) {
                assertEquals("$iso in $zone", android(iso, zone), seam.momentOf(iso, zone))
            }
        }
    }

    @Test
    fun textsNeitherReads() {
        for (bad in listOf("", "2026-12-01", "2026-12-01T05:00:00", "2026-12-01T05:00:00+0300", "2026-12-01 05:00:00Z", "+2026-12-01T05:00:00Z")) {
            assertNull(bad, schoolDate(bad, "Asia/Qatar"))
            assertNull(bad, seam.momentOf(bad, "Asia/Qatar"))
        }
    }

    @Test
    fun textsOnlyAndroidReads() {
        // The recorded difference (D-370): OffsetDateTime reads these, the common reader refuses them (D-308).
        for (only in listOf(
            "2026-12-01T05:00Z", "2026-12-01T05:00:00+03", "2026-12-01T05:00:00+03:00:00", "2026-12-01T05:00:00.Z",
            "2026-12-01T05:00:00z",
        )) {
            assertNotNull(only, schoolDate(only, "Asia/Qatar"))
            assertNull(only, seam.momentOf(only, "Asia/Qatar"))
        }
    }

    /** [millis] written at [offset] ("Z" or "+hh:mm") with [fraction] after the seconds. */
    private fun text(millis: Long, offset: String, fraction: String): String {
        val zone = if (offset == "Z") ZoneOffset.UTC else ZoneOffset.of(offset)
        val local = Instant.ofEpochMilli(millis).atOffset(zone).withNano(0)
        return local.format(DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")) + fraction + offset
    }

    @Test
    fun thePhonesZoneIsTheSeamsToo() {
        // Both read a missing zone as the phone's own (ZoneId.systemDefault), so they agree wherever it is; both give
        // none for a zone text that is not a region name (D-371).
        for (iso in listOf("2026-12-29T07:30:00Z", "2027-01-05T16:30:00.000Z")) {
            assertNotNull(iso, seam.momentOf(iso, null))
            assertEquals(iso, android(iso, null), seam.momentOf(iso, null))
            assertNull(iso, android(iso, "Not/A_Zone"))
            assertNull(iso, seam.momentOf(iso, "Not/A_Zone"))
        }
    }
}
