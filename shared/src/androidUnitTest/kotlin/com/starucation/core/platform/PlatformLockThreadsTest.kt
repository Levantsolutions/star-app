package com.starucation.core.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D-313 on the JVM: the lock excludes other threads, and a throwing holder frees it for them. */
class PlatformLockThreadsTest {
    @Test
    fun oneThreadAtATime() {
        val lock = platformLock()
        var count = 0
        var inside = 0
        var most = 0
        val threads = List(8) {
            thread {
                repeat(20_000) {
                    lock.withLock {
                        inside++
                        most = maxOf(most, inside)
                        count++
                        inside--
                    }
                }
            }
        }
        threads.forEach { it.join() }
        assertEquals(160_000, count)
        assertEquals(1, most, "never two holders at once")
    }

    @Test
    fun aThrowingHolderFreesItForOthers() {
        val lock = platformLock()
        runCatching { lock.withLock { error("boom") } }
        val got = CountDownLatch(1)
        thread { lock.withLock { got.countDown() } }
        assertTrue(got.await(5, TimeUnit.SECONDS), "another thread takes the lock after the throw")
    }
}
