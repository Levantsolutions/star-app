package com.starucation.core.ios

import com.starucation.core.platform.PlatformLock
import com.starucation.core.state.MINIMAL_DEMO
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I5f2a (D-333, the liaison's condition 3): the lock key's one call site, on the background dispatcher (never the caller's
 * thread, and Swift's StarLockLayer refuses the main thread itself, StarLockKeysTests), under the account lock.
 */
class IosLockLayerTest {
    /** A re-entrant lock that counts how deep it is held, so the fake can tell a call made outside it. */
    private class HeldLock : PlatformLock {
        var depth = 0
        override fun <T> withLock(block: () -> T): T {
            depth++
            try {
                return block()
            } finally {
                depth--
            }
        }
    }

    /** The Swift layer's contract, recording where makeKey ran. */
    private class FakeLayer(private val lock: HeldLock) : LockLayerSeam {
        var makes = 0
        var underLock = false
        override fun makeKey(): Boolean {
            makes++
            underLock = lock.depth > 0
            return true
        }
        override fun holdsWrappedKey() = false
        override fun isOpen() = false
        override fun turnOn() = false
        override fun turnOff() = Unit
        override fun closeKey() = Unit
        override fun openKey() = false
        override fun sealWords(entry: String, words: String): String? = null
        override fun openWords(entry: String, stored: String): String? = null
    }

    /** A dispatcher that holds its work until [drain], so a test sees that the caller did not wait. */
    private class HeldDispatcher : CoroutineDispatcher() {
        val queued = mutableListOf<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queued += block }
        fun drain() { while (queued.isNotEmpty()) queued.removeAt(0).run() }
    }

    private fun graph(layer: LockLayerSeam?, lock: PlatformLock, background: CoroutineDispatcher? = null) =
        IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", sessions = IosSessionRun(
            { IosSecureStore.KeepsNothing },
            lockRun = if (background == null) LockRun(lock, layer = layer) else LockRun(lock, background, layer),
        ))

    @Test
    fun theLockKeyIsMadeOffTheMainThreadUnderTheAccountLock() = runBlocking {
        val lock = HeldLock()
        val layer = FakeLayer(lock)
        assertNotNull(graph(layer, lock).prepareLockKey()).join()
        assertEquals(1, layer.makes)
        assertTrue(layer.underLock, "made under the account lock")
        assertEquals(0, lock.depth)
    }

    @Test
    fun theCallerNeverWaitsForTheKey() {
        val lock = HeldLock()
        val layer = FakeLayer(lock)
        val held = HeldDispatcher()
        val job = assertNotNull(graph(layer, lock, held).prepareLockKey())
        assertEquals(0, layer.makes, "prepareLockKey returned before the key was made: it runs on the background dispatcher alone")
        assertFalse(job.isCompleted)
        held.drain()
        assertEquals(1, layer.makes)
        assertTrue(layer.underLock)
    }

    @Test
    fun noLayerMakesNoKey() {
        assertNull(graph(null, HeldLock()).prepareLockKey())
    }
}
