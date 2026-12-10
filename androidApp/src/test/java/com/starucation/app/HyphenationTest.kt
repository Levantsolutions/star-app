package com.starucation.app

import com.starucation.app.ui.components.hyphenBreaks
import com.starucation.app.ui.components.setLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a label too long for any line is hyphenated (German at 200% text): between syllables, never mid-sound. */
class HyphenationTest {
    private fun split(word: String) = hyphenBreaks(word).let { cuts ->
        (listOf(0) + cuts + word.length).zipWithNext { a, b -> word.substring(a, b) }.joinToString("|")
    }

    @Test fun germanCompounds() {
        assertTrue(split("Hausaufgaben"), 7 in hyphenBreaks("Hausaufgaben")) // Hausauf-gaben
        assertTrue(split("Stundenplan"), 7 in hyphenBreaks("Stundenplan")) // Stunden-plan
        assertTrue(split("Stundenplan"), 4 in hyphenBreaks("Stundenplan")) // Stun-den
        assertTrue(split("unterschreiben"), 5 in hyphenBreaks("unterschreiben")) // unter-schreiben
        assertEquals("Fens|ter", split("Fenster"))
    }

    @Test fun frenchKeepsConsonantPairs() = assertTrue(split("Paramètres"), 6 in hyphenBreaks("Paramètres")) // Paramè-tres

    @Test fun existingHyphenIsABreak() = assertTrue(split("E-Mail-Adresse"), 7 in hyphenBreaks("E-Mail-Adresse"))

    @Test fun shortWordsAndOtherScriptsAreNotSplit() {
        assertEquals(emptyList<Int>(), hyphenBreaks("Plan"))
        assertEquals(emptyList<Int>(), hyphenBreaks("الواجبات"))
    }

    @Test fun linesFitAndKeepWholeWordsWhereTheyCan() {
        val width = 8 // characters, measured one per letter
        val lines = setLines(listOf("Die", "Hausaufgaben"), width) { it.length }!!
        assertTrue(lines.toString(), lines.all { it.length <= width })
        assertEquals("Die Hausaufgaben", lines.joinToString("") { it.removeSuffix("-") + if (it.endsWith("-")) "" else " " }.trim())
        assertNull(setLines(listOf("Plan"), 3) { it.length })
    }
}
