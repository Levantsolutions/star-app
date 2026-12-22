package com.starucation.core.json

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An answer nested deeper than any contract answer is refused before parsing, so it cannot overflow the stack (F2). */
class JsonDepthTest {
    private fun nested(levels: Int) = "{\"a\":".repeat(levels) + "1" + "}".repeat(levels)

    @Test
    fun anAnswerAsDeepAsTheLimitIsRead() {
        assertEquals(setOf("a"), parseObject(nested(MAX_DEPTH)).keys)
    }

    @Test
    fun aDeeperOneIsRefusedNotOverflowed() {
        assertFailsWith<JsonShapeException> { parseObject(nested(MAX_DEPTH + 1)) }
        assertFailsWith<JsonShapeException> { parseObject("[".repeat(50_000) + "]".repeat(50_000)) }
    }

    @Test
    fun bracketsInsideTextDoNotCount() {
        val text = "{\"a\":\"" + "{[".repeat(10_000) + "\\\"\"}"
        assertFalse(nestedDeeperThan(text, MAX_DEPTH))
        assertEquals(setOf("a"), parseObject(text).keys)
    }

    @Test
    fun anEscapedQuoteDoesNotEndTheText() {
        assertTrue(nestedDeeperThan("{\"a\":\"\\\"\"," + "[".repeat(70) + "]".repeat(70) + "}", MAX_DEPTH))
    }
}
