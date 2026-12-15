package com.starucation.core.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecoveryHintTest {

    @Test
    fun aUsedCodePromptsOnceAndTheNoticeStaysUntilNewCodes() {
        val h = RecoveryHint()
        assertNull(h.current)
        h.recoveryCodeUsed()
        assertEquals(RecoveryHint.Hint(RecoveryHint.Reason.USED_ONE, prompt = true), h.current)
        h.promptSeen()
        assertEquals(RecoveryHint.Hint(RecoveryHint.Reason.USED_ONE, prompt = false), h.current)
        h.clear()
        assertNull(h.current)
    }

    @Test
    fun fewLeftNeverReplacesAUsedCodeHint() {
        val h = RecoveryHint()
        h.fewLeft()
        assertEquals(RecoveryHint.Reason.FEW_LEFT, h.current?.reason)
        h.recoveryCodeUsed()
        h.promptSeen()
        h.fewLeft()
        assertEquals(RecoveryHint.Hint(RecoveryHint.Reason.USED_ONE, prompt = false), h.current)
    }

    @Test
    fun anotherUseAfterThePromptWasSeenPromptsAgain() {
        val h = RecoveryHint()
        h.recoveryCodeUsed(); h.promptSeen(); h.recoveryCodeUsed()
        assertEquals(true, h.current?.prompt)
    }

    @Test
    fun everyChangeIsPassedOn() {
        val seen = mutableListOf<RecoveryHint.Hint?>()
        val h = RecoveryHint { seen += it }
        h.recoveryCodeUsed(); h.promptSeen(); h.clear()
        assertEquals(listOf(RecoveryHint.Hint(RecoveryHint.Reason.USED_ONE, true), RecoveryHint.Hint(RecoveryHint.Reason.USED_ONE, false), null), seen)
    }

    @Test
    fun promptSeenWithNoHintDoesNothing() {
        val h = RecoveryHint()
        h.promptSeen()
        assertNull(h.current)
    }
}
