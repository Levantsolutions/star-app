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

    @Test
    fun theSeamIsWeekFieldsOfForLanguageTag() {
        for (tag in listOf("en-US", "en-GB", "ar-QA", "ar", "xx", "en-u-fw-mon", "en-USA", "i-klingon")) {
            assertEquals(WeekFields.of(Locale.forLanguageTag(tag)).firstDayOfWeek.value, schoolWeekStart(tag), "[$tag]")
        }
        assertEquals(WeekFields.of(Locale.getDefault()).firstDayOfWeek.value, schoolWeekStart(null))
    }
}
