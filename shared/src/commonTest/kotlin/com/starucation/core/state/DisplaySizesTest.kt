package com.starucation.core.state

import com.starucation.core.session.AccountKeyHashes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I9c2b (D-353): the display sizes' one kept text, read strictly and rewritten whole. */
class DisplaySizesTest {
    private val device = AccountKeyHashes.displaySizeKey("device")
    private val persona = AccountKeyHashes.displaySizeKey("demo:river-guardian")

    @Test
    fun theKeysAreTheCoresHashes() {
        assertTrue(isDisplaySizeKey(device))
        assertTrue(isDisplaySizeKey(persona))
        assertFalse(isDisplaySizeKey("displaySize.abc"))
        assertFalse(isDisplaySizeKey(device.uppercase()))
        assertFalse(isDisplaySizeKey("user:someone"))
    }

    @Test
    fun aGoodTextReadsBackLineByLine() {
        val lines = assertNotNull(parseDisplaySizes("$device=LARGE\n$persona=SMALL"))
        assertEquals(listOf(device, persona), lines.map { it.personKey })
        assertEquals("LARGE", displaySizeNameOf(lines, device))
        assertEquals("SMALL", displaySizeNameOf(lines, persona))
        assertEquals("DEFAULT", displaySizeNameOf(lines, AccountKeyHashes.displaySizeKey("demo:other")))
        assertEquals(emptyList<DisplaySizeLine>(), parseDisplaySizes(""))
    }

    @Test
    fun anyMalformedTextReadsAsNone() {
        val seventeen = (0 until 17).joinToString("\n") { AccountKeyHashes.displaySizeKey("demo:p$it") + "=LARGE" }
        for (text in listOf("$device=HUGE", "$device=large", "displaySize.abc=LARGE", device, "$device=LARGE\n$device=SMALL",
            "$device=LARGE\n", seventeen, "user:someone=LARGE", "$device=LARGE=SMALL")) {
            assertNull(parseDisplaySizes(text), text)
        }
    }

    @Test
    fun aPickGoesLastAndTheOldestDropPast16() {
        var lines = emptyList<DisplaySizeLine>()
        for (i in 0 until 20) lines = rewriteDisplaySizes(lines, AccountKeyHashes.displaySizeKey("demo:p$i"), "LARGE")
        assertEquals(DISPLAY_SIZES_KEPT, lines.size)
        assertEquals(AccountKeyHashes.displaySizeKey("demo:p4"), lines.first().personKey)
        lines = rewriteDisplaySizes(lines, AccountKeyHashes.displaySizeKey("demo:p10"), "SMALL")
        assertEquals(DISPLAY_SIZES_KEPT, lines.size)
        assertEquals(AccountKeyHashes.displaySizeKey("demo:p10"), lines.last().personKey)
        assertEquals("SMALL", lines.last().keptSize)
        val again = assertNotNull(parseDisplaySizes(writeDisplaySizes(lines)))
        assertEquals(lines.map { it.personKey to it.keptSize }, again.map { it.personKey to it.keptSize })
    }
}
