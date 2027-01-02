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

    @Test
    fun theSeamIsWeekFieldsOfForLanguageTag() {
        for (tag in listOf("en-US", "en-GB", "ar-QA", "ar", "xx", "en-u-fw-mon", "en-USA", "i-klingon")) {
            assertEquals(WeekFields.of(Locale.forLanguageTag(tag)).firstDayOfWeek.value, schoolWeekStart(tag), "[$tag]")
        }
        assertEquals(WeekFields.of(Locale.getDefault()).firstDayOfWeek.value, schoolWeekStart(null))
    }
}
