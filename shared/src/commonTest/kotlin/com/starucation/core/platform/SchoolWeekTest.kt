package com.starucation.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * I10b (D-373): the school's first weekday from its locale tag by the platform's CLDR data, the same on the JVM and the
 * iOS simulator for a tag with a region, and the phone's for a tag with no language, as Android's Timetable reads it.
 */
class SchoolWeekTest {
    @Test
    fun aTagWithARegionGivesItsCountrysWeek() {
        // ISO: Monday 1 to Sunday 7. Each region's first day is CLDR's, the JDK's and Foundation's alike.
        val vectors = mapOf(
            "en-US" to 7, "en-CA" to 7, "en-GB" to 1, "fr-FR" to 1, "de-DE" to 1, "fr-CA" to 7,
            "en-IE" to 1, "ar-SA" to 7, "ar-QA" to 6, "ar-EG" to 6, "ar-AE" to 6, "en-AE" to 6, "ar-MA" to 1,
        )
        for ((tag, first) in vectors) {
            assertEquals(first, schoolWeekStart(tag), "the first weekday for $tag")
        }
    }

    @Test
    fun aTagWithNoLanguageTakesThePhonesWeekAsNoTagDoes() {
        // The liaison's ruling 1 on I10b: the fallback is Android's rule (forLanguageTag gives no language), not
        // Foundation's reading, which takes almost any text as a locale.
        val phone = schoolWeekStart(null)
        for (tag in listOf("", "x", "12", "en_US", "-", "-en", "en US", " en", "und", "und-US", "x-foo", "i-enochian", "abcdefghi")) {
            assertFalse(weekTagUsable(tag), "[$tag] gives no language")
            assertEquals(phone, schoolWeekStart(tag), "[$tag] takes the phone's week")
        }
    }

    @Test
    fun theUsableTagRuleIsForLanguageTags() {
        for (tag in listOf("xx", "en", "ar", "EN", "en-us", "en-", "en--US", "abcd", "abcdefgh", "root", "UND", "Und",
            "i-klingon", "I-KLINGON", "i-default", "art-lojban", "sgn-BE-FR", "en-USA", "en-GB-oed", "en-u-fw-mon")) {
            assertTrue(weekTagUsable(tag), "[$tag] gives a language")
        }
        assertFalse(weekTagUsable(null))
        // the reviewer's L1 on I10b: an irregular tag is matched in ASCII only, so the Kelvin sign is no `k`
        for (tag in listOf("a", "e1", "i", "i-", "i-foo", "ée", "12-en", "i-\u212Alingon", "I-\u212ALINGON")) {
            assertFalse(weekTagUsable(tag), "[$tag] gives no language")
        }
    }

    @Test
    fun foundationsWeekdaysReadAsIso() {
        // Foundation counts Sunday 1 to Saturday 7.
        assertEquals(listOf(7, 1, 2, 3, 4, 5, 6), (1..7).map(::isoWeekdayOfFoundation))
    }

    @Test
    fun everyAnswerIsAnIsoDay() {
        for (tag in listOf(null, "en", "ar", "xx", "fr", "de", "ar-QA")) {
            assertTrue(schoolWeekStart(tag) in 1..7, "[$tag]")
        }
    }
}
