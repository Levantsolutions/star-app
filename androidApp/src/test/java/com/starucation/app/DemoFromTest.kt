package com.starucation.app

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * D-326: a demo dataset that does not parse is a missing one, never a crash. A signed config may replace the bundled
 * dataset; one that does not parse falls back to the bundled copy, and when neither parses the demo is not offered.
 */
class DemoFromTest {
    private val bundledText = listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map { java.io.File(it) }
        .first { it.exists() }.readText()

    @Test
    fun aSignedDatasetThatParsesIsUsed() {
        assertEquals(bundledDemo().schools.map { it.id }, assertNotNull(demoFrom(bundledText) { null }).schools.map { it.id })
    }

    @Test
    fun aSignedDatasetThatDoesNotParseFallsBackToTheBundledCopy() {
        for (bad in listOf("", "{", "not json", "[]", "{\"schools\": 7}", bundledText.dropLast(40))) {
            val data = assertNotNull(demoFrom(bad) { bundledText }, "fell back for: ${bad.take(20)}")
            assertEquals(bundledDemo().schools.size, data.schools.size)
        }
    }

    @Test
    fun whenNothingParsesTheDemoIsNotOfferedAndNothingThrows() {
        assertNull(demoFrom("{") { "{" })
        assertNull(demoFrom(null) { null })
        assertNull(demoFrom("{") { throw java.io.IOException("the bundled file cannot be read") })
        assertNull(demoFrom(null) { throw IllegalStateException("any failure") })
    }

    /** #271 review, R3's low: "none" is remembered, so a dataset that does not parse is parsed once, not per read. */
    @Test
    fun noneIsWorkedOutOnceAndSoIsADataset() {
        var parses = 0
        val none = DemoOnce()
        repeat(5) { assertNull(none.get { parses++; demoFrom("{") { null } }) }
        assertEquals(1, parses)
        parses = 0
        val found = DemoOnce()
        repeat(5) { assertNotNull(found.get { parses++; demoFrom(null) { bundledText } }) }
        assertEquals(1, parses)
    }

    /** #271 review A-L1: an Error is no missing dataset; it still crashes rather than quietly turning the demo off. */
    @Test
    fun anErrorStillCrashes() {
        assertFailsWith<StackOverflowError> { demoFrom(null) { throw StackOverflowError() } }
        assertFailsWith<OutOfMemoryError> { demoFrom("{") { throw OutOfMemoryError() } }
        assertFailsWith<NoClassDefFoundError> { demoFrom(null) { throw NoClassDefFoundError("x") } }
    }
}
