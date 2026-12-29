package com.starucation.core.platform

/**
 * A lock for state shared between threads (I3h, D-313), where the Android code used `@Synchronized`. Re-entrant on
 * both platforms, as `synchronized` is: a holder that calls back into the same lock does not wait on itself. Released
 * when [block] throws.
 */
interface PlatformLock {
    fun <T> withLock(block: () -> T): T
}

/** A new re-entrant lock: `synchronized` on a private object on Android, `NSRecursiveLock` on iOS. */
expect fun platformLock(): PlatformLock
