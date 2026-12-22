package com.starucation.app

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D-152: a save for a session already wiped writes nothing; saves and wipes share the account lock. */
class SessionSavesTest {
    private val lock = ReentrantLock()
    private val saves = SessionSaves(lock)
    private val disk = mutableListOf<String>()

    private fun save(token: String) = saves.save(token) { disk += token }

    @Test
    fun aSaveAfterTheWipeOfItsSessionWritesNothing() {
        assertTrue(save("token-a"))
        saves.wipe { disk.clear() }
        assertFalse(save("token-a"), "the lock switch's late save of a signed-out session")
        assertEquals(emptyList(), disk)
    }

    @Test
    fun aSessionReadAtTheStartIsCountedSoItsWipeStopsLaterSaves() {
        assertTrue(saves.note("token-a")) // read from disk at the start, never saved in this run
        saves.wipe { }
        assertFalse(save("token-a"))
        assertFalse(saves.note("token-a"), "it stays ended")
    }

    @Test
    fun aNewSignInAfterTheWipeSavesAndASecondWipeEndsItToo() {
        save("token-a")
        saves.wipe { disk.clear() }
        assertTrue(save("token-b"), "a new sign-in has a new token")
        assertTrue(save("token-b"), "and saves again while signed in (the lock switch)")
        assertEquals(listOf("token-b", "token-b"), disk)
        saves.wipe { disk.clear() }
        assertFalse(save("token-b"))
        assertFalse(save("token-a"))
    }

    @Test
    fun everySessionOfTheEndedGenerationIsEndedNotOnlyTheLast() {
        save("token-old") // a password change replaced it
        save("token-new")
        saves.wipe { }
        assertFalse(save("token-old"))
        assertFalse(save("token-new"))
    }

    @Test
    fun aSaveWaitingForTheLockWhileTheWipeRunsWritesNothing() {
        save("token-a")
        val wiping = CountDownLatch(1)
        val release = CountDownLatch(1)
        val wiper = thread {
            saves.wipe {
                wiping.countDown()
                release.await(5, TimeUnit.SECONDS)
                disk.clear()
            }
        }
        assertTrue(wiping.await(5, TimeUnit.SECONDS))
        var wrote: Boolean? = null
        val saver = thread { wrote = save("token-a") }
        // The save is blocked on the account lock for the whole wipe.
        Thread.sleep(SETTLE_MS)
        assertTrue(saver.isAlive, "the save waits for the wipe")
        release.countDown()
        wiper.join(5_000); saver.join(5_000)
        assertEquals(false, wrote)
        assertEquals(emptyList(), disk)
    }

    @Test
    fun aSaveThatTookTheLockFirstIsWipedAfterIt() {
        save("token-a")
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val saver = thread {
            saves.save("token-a") {
                writing.countDown()
                release.await(5, TimeUnit.SECONDS)
                disk += "token-a"
            }
        }
        assertTrue(writing.await(5, TimeUnit.SECONDS))
        val wiper = thread { saves.wipe { disk.clear() } }
        Thread.sleep(SETTLE_MS)
        assertTrue(wiper.isAlive, "the wipe waits for the save that holds the lock")
        release.countDown()
        saver.join(5_000); wiper.join(5_000)
        assertEquals(emptyList(), disk, "the wipe ran after the save, so nothing stays")
    }

    @Test
    fun theWipeEndsTheGenerationEvenWhenItFails() {
        save("token-a")
        runCatching { saves.wipe { error("a store failed") } }
        assertFalse(save("token-a"))
        assertFalse(lock.isLocked, "the lock is released")
    }

    private companion object {
        const val SETTLE_MS = 200L
    }
}
