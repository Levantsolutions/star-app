package com.starucation.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LatinDigitsTest {
    @Test
    fun arabicFormatsNumbersWithWesternDigits() {
        val ar = withLatinDigits(Locale.forLanguageTag("ar"))
        assertEquals("ar", ar.language)
        assertEquals("latn", ar.getUnicodeLocaleType("nu"))
        assertEquals("حاضر 12 · غائب 3", String.format(ar, "حاضر %1\$d · غائب %2\$d", 12, 3))
        assertEquals("EG", withLatinDigits(Locale.forLanguageTag("ar-EG")).country)
    }

    @Test
    fun otherLanguagesAndExplicitChoicesAreLeftAlone() {
        assertEquals(Locale.ENGLISH, withLatinDigits(Locale.ENGLISH))
        val arab = Locale.forLanguageTag("ar-u-nu-arab")
        assertEquals(arab, withLatinDigits(arab))
    }
}
