package com.starucation.core.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** I5f2a (D-333): the away rule, as Android's MainActivity had it, at its edges. */
class LockTimingTest {
    private val start = 1_000_000_000L

    @Test
    fun fiveMinutesIsTheLimit() {
        assertEquals(300_000L, LOCK_AFTER_MILLIS)
    }

    @Test
    fun neverAwayNeverLocks() {
        assertFalse(lockDue(0L, start))
        assertFalse(lockDue(0L, start + LOCK_AFTER_MILLIS * 10))
    }

    @Test
    fun exactlyFiveMinutesLocksAndJustUnderDoesNot() {
        assertTrue(lockDue(start, start + LOCK_AFTER_MILLIS))
        assertFalse(lockDue(start, start + LOCK_AFTER_MILLIS - 1))
        assertFalse(lockDue(start, start))
        assertTrue(lockDue(start, start + LOCK_AFTER_MILLIS + 1))
    }

    @Test
    fun aClockSetBackwardsLocks() {
        assertTrue(lockDue(start, start - 1))
        assertTrue(lockDue(start, start - LOCK_AFTER_MILLIS * 2))
    }
}
