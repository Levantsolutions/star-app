package com.starucation.app

import com.starucation.app.ui.screens.weekStartOf
import com.starucation.core.platform.schoolWeekStart
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * I10b (D-373): the shared seam is Android's Timetable rule exactly (the liaison's ruling 1): weekStartOf, unchanged,
 * and schoolWeekStart agree on every vector, each malformed tag and no tag.
 */
class SchoolWeekParityTest {
    @Test
    fun theSeamIsAndroidsWeekStart() {
        val tags = listOf(
            null, "", "x", "12", "en_US", "-", "xx", "en", "ar", "en-US", "en-CA", "en-GB", "fr-FR", "de-DE", "fr-CA",
            "ar-SA", "ar-QA", "ar-EG", "ar-AE", "en-AE", "ar-MA", "und", "UND", "i-klingon", "i-enochian", "en-u-fw-mon",
        )
        for (tag in tags) {
            assertEquals("[$tag]", weekStartOf(tag), schoolWeekStart(tag))
        }
    }
}
