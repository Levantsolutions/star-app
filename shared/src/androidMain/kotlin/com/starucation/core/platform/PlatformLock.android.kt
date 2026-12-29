package com.starucation.core.platform

/** `synchronized` on a private object: re-entrant, and released when the block throws, as `@Synchronized` was. */
actual fun platformLock(): PlatformLock = object : PlatformLock {
    private val monitor = Any()
    override fun <T> withLock(block: () -> T): T = synchronized(monitor) { block() }
}
