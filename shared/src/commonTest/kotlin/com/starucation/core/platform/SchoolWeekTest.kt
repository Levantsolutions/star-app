package com.starucation.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I10b (D-373): the school's first weekday from its locale tag by the platform's CLDR data, the same on the JVM and the
 * iOS simulator for a tag with a region, and the phone's for a tag with no language, as Android's Timetable reads it.
 */
class SchoolWeekTest {
    // ISO: Monday 1 to Sunday 7. Each region's first day is CLDR's, the JDK's and Foundation's alike. One test per country
    // (G13 attempt 1 on #300, a diagnostic split, as the liaison asked): Kotlin/Native's log names a failing test but
    // prints no message, and run 53258543528 failed here without naming the tag. No vector is removed or changed.
    private fun weekOf(vectors: Map<String, Int>) {
        for ((tag, first) in vectors) {
            assertEquals(first, schoolWeekStart(tag), "the first weekday for $tag")
        }
    }

    @Test
    fun theUnitedStatesStartsOnSunday() = weekOf(mapOf("en-US" to 7))

    @Test
    fun canadaStartsOnSunday() = weekOf(mapOf("en-CA" to 7, "fr-CA" to 7))

    @Test
    fun saudiArabiaStartsOnSunday() = weekOf(mapOf("ar-SA" to 7))

    @Test
    fun britainStartsOnMonday() = weekOf(mapOf("en-GB" to 1))

    @Test
    fun irelandStartsOnMonday() = weekOf(mapOf("en-IE" to 1))

    @Test
    fun franceStartsOnMonday() = weekOf(mapOf("fr-FR" to 1))

    @Test
    fun germanyStartsOnMonday() = weekOf(mapOf("de-DE" to 1))

    @Test
    fun moroccoStartsOnMonday() = weekOf(mapOf("ar-MA" to 1))

    @Test
    fun qatarStartsOnSaturday() = weekOf(mapOf("ar-QA" to 6))

    @Test
    fun egyptStartsOnSaturday() = weekOf(mapOf("ar-EG" to 6))

    /**
     * G13 attempt 2 on #300: the Emirates start on Monday in CLDR 49.0 (ICU4J 79.1, region AE), where JDK 21 read
     * Saturday (and iOS 18.5's Foundation read not Saturday, run 53272194326; its exact value not read). Before: ar-AE 6,
     * en-AE 6. After: 1 and 1, by the pinned table, not by the run.
     */
    @Test
    fun theEmiratesStartOnMonday() = weekOf(mapOf("ar-AE" to 1, "en-AE" to 1))

    /** G13 attempt 2 on #300: Iceland starts on Sunday in CLDR 49.0 (ICU4J 79.1, region IS), where JDK 21 reads Monday. */
    @Test
    fun icelandStartsOnSunday() = weekOf(mapOf("is-IS" to 7, "en-IS" to 7))

    /**
     * The liaison's ruling 4 on G13 attempt 2: the table is pinned here, entry by entry, on the JVM and the simulator
     * alike: CLDR 49.0's weekData firstDay for the 71 ISO regions whose week does not start on Monday (ICU4J 79.1,
     * region by region), its size, Monday for a region not in it, and Monday for CLDR's "001".
     */
    @Test
    fun theTableIsCldr49sRegionByRegion() {
        val pinned = mapOf(
            "AF" to 6, "AG" to 7, "AS" to 7, "BD" to 7, "BH" to 6, "BR" to 7, "BS" to 7, "BT" to 7, "BW" to 7, "BZ" to 7,
            "CA" to 7, "CO" to 7, "DJ" to 6, "DM" to 7, "DO" to 7, "DZ" to 6, "EG" to 6, "ET" to 7, "GT" to 7, "GU" to 7,
            "HK" to 7, "HN" to 7, "ID" to 7, "IL" to 7, "IN" to 7, "IQ" to 6, "IR" to 6, "IS" to 7, "JM" to 7, "JO" to 6,
            "JP" to 7, "KE" to 7, "KH" to 7, "KR" to 7, "KW" to 6, "LA" to 7, "LY" to 6, "MH" to 7, "MM" to 7, "MO" to 7,
            "MT" to 7, "MV" to 5, "MX" to 7, "MZ" to 7, "NI" to 7, "NP" to 7, "OM" to 6, "PA" to 7, "PE" to 7, "PH" to 7,
            "PK" to 7, "PR" to 7, "PT" to 7, "PY" to 7, "QA" to 6, "SA" to 7, "SD" to 6, "SG" to 7, "SV" to 7, "SY" to 6,
            "TH" to 7, "TT" to 7, "TW" to 7, "UM" to 7, "US" to 7, "VE" to 7, "VI" to 7, "WS" to 7, "YE" to 7, "ZA" to 7,
            "ZW" to 7,
        )
        assertEquals(71, WEEK_FIRST_DAY_CLDR49.size)
        assertEquals(pinned, WEEK_FIRST_DAY_CLDR49)
        assertEquals(1, pinned.values.count { it == 5 }, "Friday: the Maldives")
        assertEquals(14, pinned.values.count { it == 6 }, "Saturday")
        assertEquals(56, pinned.values.count { it == 7 }, "Sunday")
        for ((region, first) in pinned) {
            assertEquals(first, schoolWeekStart("en-$region"), "en-$region")
        }
        for (region in listOf("GB", "FR", "DE", "MA", "CN", "RU", "AO", "CV", "GW", "ST", "TL", "GQ", "AQ", "BV")) {
            assertEquals(MONDAY, schoolWeekStart("en-$region"), "en-$region reads Monday")
            assertFalse(region in WEEK_FIRST_DAY_CLDR49, region)
        }
        assertEquals(1, MONDAY)
        assertEquals(MONDAY, schoolWeekStart("es-419"), "a region of three digits not in the table reads Monday")
        assertEquals(MONDAY, schoolWeekStart("en-ZZ"), "an unknown region reads Monday")
    }

    @Test
    fun theRegionIsReadAsJavaReadsIt() {
        val vectors = mapOf(
            "en-US" to "US", "en-us" to "US", "EN-us" to "US", "zh-Hant-TW" to "TW", "sr-Latn" to null, "es-419" to "419",
            "zh-yue-HK" to "HK", "zh-cmn-Hans-CN" to "CN", "en-US-u-fw-mon" to "US", "en-US-x-priv" to "US", "en-x-US" to null,
            "en--US" to null, "en-USA" to null, "de-DE-1996" to "DE", "en-GB-oed" to "GB", "sgn-BE-FR" to null,
            "zh-min-nan" to null, "i-klingon" to null, "und-US" to null, "en" to null, "" to null, "-US" to null,
            // R1's L5 on #300: at most three extlangs are read, as java.util.Locale reads them
            "en-aaa-bbb-ccc-US" to "US", "en-aaa-bbb-ccc-ddd-US" to null,
        )
        for ((tag, region) in vectors) {
            assertEquals(region, weekRegion(tag), "[$tag]")
        }
        assertNull(weekRegion(null))
        // The liaison's ruling 5: the -u-fw- extension is not read; the week is the region's
        assertEquals(7, schoolWeekStart("en-US-u-fw-mon"))
    }

    /**
     * G13 attempt 2 on #300 (the liaison's ruling 2): no tag and a tag no language can be read from read Monday,
     * CLDR's "001", on every phone. Before: the phone's week (schoolWeekStart(null)), by each platform's CLDR copy.
     */
    @Test
    fun aTagWithNoLanguageReadsMondayAsNoTagDoes() {
        assertEquals(MONDAY, schoolWeekStart(null), "no tag: Monday")
        for (tag in listOf("", "x", "12", "en_US", "-", "-en", "en US", " en", "und", "und-US", "x-foo", "i-enochian", "abcdefghi")) {
            assertFalse(weekTagUsable(tag), "[$tag] gives no language")
            assertEquals(MONDAY, schoolWeekStart(tag), "[$tag] reads Monday")
        }
    }

    /**
     * G13 attempt 2 on #300 (the liaison's ruling 2): a tag with no region reads Monday, CLDR's "001", on every phone,
     * as the platform's ten school locales each carry a region. Before: the JDK read en, ar and xx as Sunday
     * (SchoolWeekJvmTest.bareTagsReadAsTheJdkReadsThem) and Foundation read en Sunday, ar Saturday and xx Monday
     * (SchoolWeekIosTest, removed).
     */
    @Test
    fun aTagWithNoRegionReadsMonday() {
        for (tag in listOf("en", "ar", "xx", "fr", "de", "ja", "he", "i-klingon", "zh-Hant", "zh-min-nan", "sgn-BE-FR")) {
            assertEquals(MONDAY, schoolWeekStart(tag), "[$tag] has no region: Monday")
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
    fun everyAnswerIsAnIsoDay() {
        for (tag in listOf(null, "en", "ar", "xx", "fr", "de", "ar-QA")) {
            assertTrue(schoolWeekStart(tag) in 1..7, "[$tag]")
        }
    }
}
