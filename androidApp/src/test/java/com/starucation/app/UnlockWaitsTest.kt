package com.starucation.app

import com.starucation.core.state.UnlockWaits
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D-223 (D-217's low): the unlocks waiting for the saves' lock are counted, not one flag. */
class UnlockWaitsTest {
    @Test
    fun theFirstUnlockToGetTheLockNeverClearsTheWaitOfOneBehindIt() = runBlocking {
        val lock = Mutex()
        val waits = UnlockWaits()
        lock.lock() // a save holds the lock
        val order = mutableListOf<String>()
        val first = launch(Dispatchers.Unconfined) { waits.after(lock) { order += "first"; assertTrue(waits.any, "the second still waits") } }
        val second = launch(Dispatchers.Unconfined) { waits.after(lock) { order += "second"; assertFalse(waits.any) } }
        assertTrue(waits.any)
        lock.unlock() // the save ends
        first.join(); second.join()
        assertEquals(listOf("first", "second"), order)
        assertFalse(waits.any)
    }

    @Test
    fun aCancelledWaitIsNoLongerCounted() = runBlocking {
        val lock = Mutex()
        val waits = UnlockWaits()
        lock.lock()
        val waiter = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { waits.after(lock) { } }
        assertTrue(waits.any)
        waiter.cancelAndJoin()
        assertFalse(waits.any, "the screen gone: nothing waits")
        lock.unlock()
        yield()
    }

    @Test
    fun aFailingReadStillEndsItsCount() = runBlocking {
        val lock = Mutex()
        val waits = UnlockWaits()
        runCatching { waits.after(lock) { error("the store cannot be read") } }
        assertFalse(waits.any)
        assertFalse(lock.isLocked)
    }
}
