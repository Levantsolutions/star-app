package com.starucation.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every colour the app draws text or an icon in is checked for contrast (D-171): a StarColors token given as a text,
 * tint or content colour anywhere in the app's code must be the text colour of at least one pair in ContrastTest.
 * Surfaces and fills are what text sits on, so they are checked as backgrounds there, not here.
 */
class ContrastCoverageTest {
    private val root = listOf(File("src/main/java"), File("androidApp/src/main/java")).first { it.exists() }
    private val contrastTest = listOf(File("src/test/java/com/starucation/app/ContrastTest.kt"), File("androidApp/src/test/java/com/starucation/app/ContrastTest.kt")).first { it.exists() }

    private val surfaces = setOf("canvas", "surface", "surfaceMuted", "actionSoft", "emeraldSurface", "warningSurface", "errorSurface", "sunSurface", "coralSurface")

    @Test
    fun everyTextAndIconColourHasAContrastPair() {
        val drawn = mutableMapOf<String, String>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { i, line ->
                if (FOREGROUND.containsMatchIn(line) && !line.contains("background(") && !line.contains("containerColor")) {
                    TOKEN.findAll(line).map { it.groupValues[1] }.filter { it !in surfaces && it != "dark" }
                        .forEach { drawn.putIfAbsent(it, "${file.name}:${i + 1}") }
                }
            }
        }
        val checked = PAIR_TEXT.findAll(contrastTest.readText()).map { it.groupValues[1] }.toSet()
        val missing = drawn.filterKeys { it !in checked }
        assertTrue("Text or icon colours with no contrast pair in ContrastTest: $missing", missing.isEmpty())
        assertTrue("the scan found the app's colours", drawn.keys.containsAll(setOf("ink", "textMuted")))
    }

    private companion object {
        val FOREGROUND = Regex("""\b(color|tint|contentColor|titleContentColor|textContentColor|iconContentColor)\s*=""")
        val TOKEN = Regex("""StarColors\.(\w+)""")
        /** The text colour of a pair: the second argument of aa(...) or shape(...), as `c.token`. */
        val PAIR_TEXT = Regex("""\b(?:aa|shape)\("[^"]*",\s*c\.(\w+)""")
    }
}
