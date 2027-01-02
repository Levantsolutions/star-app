package com.starucation.app

import com.starucation.app.ui.screens.weekStartOf
import com.starucation.core.platform.schoolWeekStart
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * I10b (D-373): Android's Timetable reads the app's one week rule: weekStartOf is schoolWeekStart (G13 attempt 2 on
 * #300, the CLDR 49 table), on every vector, each malformed tag and no tag, whatever the phone's default locale.
 */
class SchoolWeekParityTest {
    @Test
    fun theSeamIsAndroidsWeekStart() {
        val tags = listOf(
            null, "", "x", "12", "en_US", "-", "xx", "en", "ar", "en-US", "en-CA", "en-GB", "fr-FR", "de-DE", "fr-CA",
            "ar-SA", "ar-QA", "ar-EG", "ar-AE", "en-AE", "ar-MA", "und", "UND", "i-klingon", "i-enochian", "en-u-fw-mon",
        )
        // R1's M1 on #300: on the JVM's own default (en-US) and on a Monday phone (fr-FR), where a tag with no
        // language must take Monday, not the root's Sunday. Restored after; Gradle runs these tests one at a time in one
        // fork (no parallel setting in the build).
        val before = Locale.getDefault()
        try {
            for (phone in listOf("en-US", "fr-FR")) {
                Locale.setDefault(Locale.forLanguageTag(phone))
                for (tag in tags) {
                    assertEquals("[$tag] on $phone", weekStartOf(tag), schoolWeekStart(tag))
                }
            }
            for (tag in listOf(null, "", "x", "12", "en_US", "-", "und", "i-enochian")) {
                assertEquals("[$tag] on fr-FR", 1, schoolWeekStart(tag))
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
