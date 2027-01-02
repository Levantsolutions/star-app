package com.starucation.core.platform

import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * I10b (D-373): the JVM's answers for tags with no region, which Foundation may read through other likely subtags;
 * iOS's are SchoolWeekIosTest's. Recorded per D-350, not picked around (the liaison's ruling 1 on I10b).
 */
class SchoolWeekJvmTest {
    @Test
    fun bareTagsReadAsTheJdkReadsThem() {
        assertEquals(7, schoolWeekStart("en"))
        assertEquals(7, schoolWeekStart("ar"))
        assertEquals(7, schoolWeekStart("xx"))
    }

    @Test
    fun theUsableRuleIsForLanguageTagsOverManyTags() {
        val random = Random(2027)
        val letters = "abcdeiuxzAEIUXZ-_0129 é\u212A\u0130\u0131"
        val tags = List(100_000) { String(CharArray(random.nextInt(12)) { letters[random.nextInt(letters.length)] }) } +
            listOf("i-ami", "i-bnn", "i-default", "i-enochian", "i-hak", "i-klingon", "i-lux", "i-mingo", "i-navajo",
                "i-pwn", "i-tao", "i-tay", "i-tsu", "und", "UND", "und-US", "root", "i-\u212Alingon", "\u0130-default", "en\u0131")
        for (tag in tags) {
            assertEquals(Locale.forLanguageTag(tag).language.isNotEmpty(), weekTagUsable(tag), "[$tag]")
        }
    }

    /**
     * R1's M1 on #300: on a Monday phone (fr-FR), a tag with no language takes the phone's Monday, where reading it
     * unguarded (the root locale) would give Sunday; the test JVM's own default (en-US) and the root both read Sunday,
     * so only a Monday default tells the fallback apart. Restored after; Gradle runs a module's tests one at a time in
     * one fork (no parallel setting in the build), so no other test sees the change.
     */
    @Test
    fun aTagWithNoLanguageTakesAMondayPhonesWeek() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fr-FR"))
            assertEquals(1, schoolWeekStart(null), "no tag: the phone's Monday")
            for (tag in listOf("", "x", "12", "en_US", "-", "-en", "en US", "und", "und-US", "x-foo", "i-enochian", "i-\u212Alingon")) {
                assertEquals(7, WeekFields.of(Locale.forLanguageTag(tag)).firstDayOfWeek.value, "[$tag] read unguarded is Sunday")
                assertEquals(1, schoolWeekStart(tag), "[$tag] takes the phone's Monday")
            }
            assertEquals(7, schoolWeekStart("en-US"), "a tag with a language is still its own")
        } finally {
            Locale.setDefault(before)
        }
    }

    /**
     * The liaison's ruling 5 on G13 attempt 2: the region is java.util.Locale's, over lower-case regions, three-digit
     * regions, scripts, extlangs, variants, extensions, private use and the grandfathered tags, upper-cased. One case is
     * mapped to the table's result instead, as the ruling asks: a tag whose first subtag is "und", in any letter case,
     * reads no region (Monday), where java.util.Locale would make a following extlang its language and read a region
     * after it, and keeps an upper-case "UND" as a language.
     */
    @Test
    fun theRegionIsForLanguageTagsCountry() {
        val random = Random(373)
        val parts = listOf("en", "ar", "zh", "sgn", "abcd", "abcde", "und", "i", "x", "EN", "Zh", "yue", "cmn", "min", "nan",
            "Latn", "Hant", "arab", "US", "us", "AE", "Gb", "419", "001", "12", "1234", "USA", "U", "oed", "1996", "fonipa",
            "u", "fw", "mon", "priv", "a", "bbb", "t", "", "\u00e9", "\u212A")
        val tags = listOf("sgn-BE-FR", "sgn-BE-NL", "sgn-CH-DE", "zh-min-nan", "zh-min", "en-GB-oed", "EN-gb-OED", "i-klingon",
            "i-default", "art-lojban", "no-bok", "cel-gaulish", "zh-hakka", "es-419", "en-us", "zh-Hant-TW", "zh-yue-HK",
            "en-Latn-US", "sr-Latn", "en--US", "en-US-", "-US", "en-US-u-fw-mon", "en-x-US", "en-a-bbb-US", "en-USA",
            "zh-cmn-Hans-CN", "en-US-1996", "de-DE-1996-fonipa", "ar-AE", "en-AE", "i-enochian", "i-foo-US") +
            List(100_000) { (1..1 + random.nextInt(5)).joinToString("-") { parts[random.nextInt(parts.size)] } }
        for (tag in tags.filterNot { it.substringBefore('-').lowercase() == "und" }) {
            val java = Locale.forLanguageTag(tag).let { if (it.language.isEmpty()) null else it.country.uppercase().ifEmpty { null } }
            assertEquals(java, weekRegion(tag), "[$tag]")
        }
        for (tag in listOf("und-US", "und-bbb-US", "und-Latn-AE", "UND-US")) {
            assertEquals(MONDAY, schoolWeekStart(tag), "[$tag]: und reads Monday")
        }
    }

    /**
     * The liaison's ruling 1 on G13 attempt 2, held on the JVM: the table equals JDK 21's WeekFields for every ISO
     * region but exactly AE (Saturday in the JDK, Monday in CLDR 49) and IS (Monday in the JDK, Sunday in CLDR 49).
     */
    @Test
    fun theTableIsTheJdksButForTheEmiratesAndIceland() {
        val differ = Locale.getISOCountries().filter { region ->
            WeekFields.of(Locale.forLanguageTag("und-$region")).firstDayOfWeek.value != schoolWeekStart("en-$region")
        }
        assertEquals(listOf("AE", "IS"), differ)
        assertEquals(249, Locale.getISOCountries().size)
    }

    @Test
    fun theSeamIsWeekFieldsOfForLanguageTag() {
        for (tag in listOf("en-US", "en-GB", "ar-QA", "ar", "xx", "en-u-fw-mon", "en-USA", "i-klingon")) {
            assertEquals(WeekFields.of(Locale.forLanguageTag(tag)).firstDayOfWeek.value, schoolWeekStart(tag), "[$tag]")
        }
        assertEquals(WeekFields.of(Locale.getDefault()).firstDayOfWeek.value, schoolWeekStart(null))
    }
}
