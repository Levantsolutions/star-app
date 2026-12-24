package com.starucation.app.ui

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The unlocks waiting for the saves' lock before they read the sealed session (E2), counted (D-223): while any waits,
 * a save that lands under the lock keeps the key open for it. A count, not one flag, so the first unlock to get the
 * lock never clears the wait of one still behind it. Main thread only, as every caller.
 */
internal class UnlockWaits {
    private var waiting = 0

    /** True while at least one unlock waits for the lock. */
    val any: Boolean get() = waiting > 0

    /** Runs [block] under [lock], counted as waiting until it holds it (or gives up: a cancelled wait). */
    suspend fun <T> after(lock: Mutex, block: suspend () -> T): T {
        waiting++
        var counted = true
        try {
            return lock.withLock {
                waiting--
                counted = false
                block()
            }
        } finally {
            if (counted) waiting--
        }
    }
}
