package com.starucation.app

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The child-name pattern (D-198) matches every child and pupil of the bundled demo, alone and inside a sentence. */
class ChildNamesTest {
    private val data = bundledDemo()
    private val pattern = childNamePattern(data)

    @Test
    fun everyDemoChildAndPupilIsMatched() {
        val names = data.children.map { it.name } + data.pupils.map { it.name }
        assertTrue(names.size >= 2, "the demo holds children and pupils: $names")
        val missed = names.filterNot { pattern.containsMatchIn(it) && pattern.containsMatchIn("Absence for $it today.") }
        assertTrue(missed.isEmpty(), "names the check would not hear: $missed")
    }

    @Test
    fun aGivenNameAloneIsMatchedButNotInsideAnotherWord() {
        val given = (data.children.map { it.name } + data.pupils.map { it.name }).map { it.split(' ').first() }.first { it.length >= 3 }
        assertTrue(pattern.containsMatchIn("$given is in class"), "a given name alone: $given")
        assertFalse(pattern.containsMatchIn("x${given.lowercase()}y and ${given}abc"), "not inside another word: $given")
    }
}
