package com.starucation.app

import com.starucation.app.ui.screens.schoolClock
import com.starucation.app.ui.screens.schoolDate
import com.starucation.core.model.CalendarDate
import com.starucation.core.platform.SchoolZone
import com.starucation.core.platform.readSchoolZone
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I10-0b (D-371): Android's schoolDate and schoolClock read the school's zone through the common rule, and change on
 * malformed input only. Every zone name java.time knows that the rule accepts reads exactly as before; every form the
 * rule refuses read as the phone's zone before and gives none now. The ids java.time accepts that are refused now are
 * printed, so the whole change is in the test's output.
 */
class SchoolZoneParityTest {
    /**
     * The reading before D-371, verbatim from main 47fcfc71 (Family.kt:65, Calendar.kt:290): an unknown or malformed
     * zone is the phone's. test_zone_gate holds this copy to that text.
     */
    private fun oldZone(schoolZone: String?, fallback: ZoneId): ZoneId =
        schoolZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback

    private fun oldDate(iso: String, schoolZone: String?, fallback: ZoneId): CalendarDate? {
        val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null
        val d = instant.atZone(oldZone(schoolZone, fallback)).toLocalDate()
        return CalendarDate(d.year, d.monthValue, d.dayOfMonth)
    }

    private fun oldClock(iso: String, schoolZone: String?, fallback: ZoneId): String? {
        val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null
        val t = instant.atZone(oldZone(schoolZone, fallback)).toLocalTime()
        return "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
    }

    private val phone: ZoneId = ZoneOffset.ofHours(5) // a fallback no school zone here shares by chance

    private fun instants(seed: Int, count: Int): List<String> {
        val random = Random(seed)
        return List(count) { Instant.ofEpochMilli(random.nextLong(-2_208_988_800_000L, 4_102_444_800_000L)).toString() } +
            listOf("2026-12-01T05:00:00.000Z", "2027-01-05T16:30:00Z", "2026-03-08T07:00:00Z", "2026-10-25T01:00:00Z")
    }

    @Test
    fun everyAcceptedZoneReadsAsBefore() {
        val accepted = ZoneId.getAvailableZoneIds().filter { readSchoolZone(it) is SchoolZone.Named }.sorted()
        assertTrue("java.time's region zones are accepted (${accepted.size})", accepted.size > 400)
        assertTrue(accepted.contains("UTC") && accepted.contains("America/Vancouver") && accepted.contains("Europe/Paris"))
        val times = instants(371, 40)
        for (zone in accepted) {
            for (iso in times) {
                assertEquals("$iso in $zone", oldDate(iso, zone, phone), schoolDate(iso, zone, phone))
                assertEquals("$iso in $zone", oldClock(iso, zone, phone), schoolClock(iso, zone, phone))
            }
        }
    }

    @Test
    fun aMissingZoneReadsAsBefore() {
        for (iso in instants(3_710, 200)) {
            assertEquals(iso, oldDate(iso, null, phone), schoolDate(iso, null, phone))
            assertEquals(iso, oldClock(iso, null, phone), schoolClock(iso, null, phone))
            assertNotNull(iso, schoolDate(iso, null, phone))
        }
    }

    @Test
    fun aRefusedZoneReadThePhonesBeforeAndGivesNoneNow() {
        val iso = "2026-12-29T07:30:00Z"
        for (text in listOf(
            "Z", "+03:00", "GMT+3", "", "Not/A_Zone", "UTC+03:00", "GMT", "EST", "EST5EDT", "Etc/GMT+3", "US/Pacific",
            "Canada/Pacific", "europe/paris", "Europe/PARIS", " Europe/Paris", "Europe/Atlantis",
        )) {
            // Before, each read either as the phone's zone (java.time could not read it) or as a zone of its own
            // (java.time read it: an offset, an abbreviation, a link); it gives none now.
            val knownToJava = runCatching { ZoneId.of(text) }.isSuccess
            val asPhone = oldDate(iso, text, phone) == oldDate(iso, null, phone) && oldClock(iso, text, phone) == oldClock(iso, null, phone)
            assertTrue("[$text] was read as the phone's zone or as its own", knownToJava || asPhone)
            if (!knownToJava) assertEquals("[$text] read as the phone's zone before", oldClock(iso, null, phone), oldClock(iso, text, phone))
            assertNull("[$text]", schoolDate(iso, text, phone))
            assertNull("[$text]", schoolClock(iso, text, phone))
        }
        // Of the liaison's five, empty and the unknown region were the phone's zone; Z, +03:00 and GMT+3 were offsets.
        for (text in listOf("", "Not/A_Zone")) assertTrue(text, runCatching { ZoneId.of(text) }.isFailure)
        for (text in listOf("Z", "+03:00", "GMT+3")) assertTrue(text, runCatching { ZoneId.of(text) }.isSuccess)
    }

    @Test
    fun theIdsJavaTimeTakesThatAreRefusedNow() {
        val refused = ZoneId.getAvailableZoneIds().filter { readSchoolZone(it) == SchoolZone.Refused }.sorted()
        println("D-371: ids java.time accepts that the rule refuses (${refused.size}): ${refused.joinToString(", ")}")
        // None is an IANA region zone: each is an Etc/ zone, a legacy link area, or an abbreviation with no area.
        val areas = setOf("Africa", "America", "Antarctica", "Arctic", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")
        for (id in refused) assertTrue(id, id.substringBefore('/') !in areas || !id.contains('/'))
        assertTrue(refused.contains("US/Pacific") && refused.contains("Etc/UTC") && refused.contains("EST5EDT") && refused.contains("GMT"))
    }
}
