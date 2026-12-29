package com.starucation.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** D-313: the lock behind the shared state that was `@Synchronized` on Android, on both platforms. */
class PlatformLockTest {
    @Test
    fun aHolderCanTakeItAgain() {
        val lock = platformLock()
        assertEquals(3, lock.withLock { lock.withLock { lock.withLock { 3 } } }, "re-entrant, as synchronized is")
    }

    @Test
    fun aThrowingBlockLeavesItFree() {
        val lock = platformLock()
        assertFailsWith<IllegalStateException> { lock.withLock { error("boom") } }
        assertFailsWith<IllegalStateException> { lock.withLock { lock.withLock { error("deeper") } } }
        assertEquals("free", lock.withLock { "free" })
    }

    @Test
    fun eachLockIsItsOwn() {
        val a = platformLock()
        val b = platformLock()
        assertEquals(2, a.withLock { b.withLock { 2 } })
    }
}
