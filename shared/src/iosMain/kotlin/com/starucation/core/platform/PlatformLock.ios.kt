package com.starucation.core.platform

import platform.Foundation.NSRecursiveLock

/** `NSRecursiveLock`: re-entrant like the JVM's `synchronized`, and unlocked in `finally` when the block throws. */
actual fun platformLock(): PlatformLock = object : PlatformLock {
    private val lock = NSRecursiveLock()
    override fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
