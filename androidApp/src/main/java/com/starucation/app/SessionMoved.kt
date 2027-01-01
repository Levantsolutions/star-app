package com.starucation.app

import com.starucation.core.platform.PlatformLock
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// I8s1 (D-337): the session code both apps share now lives in the shared core (com.starucation.core.session). These
// keep the Android names where they were, so the app's call sites and its tests read as before.

/** The process's [com.starucation.core.session.WindowTells], moved to the shared core unchanged. */
internal typealias ProcessWindowTells = com.starucation.core.session.ProcessWindowTells

/** The session's saves and wipes under the account lock (D-152), moved to the shared core unchanged. */
internal typealias SessionSaves = com.starucation.core.session.SessionSaves

/** [SessionSaves] over the graph's one account lock, the same [ReentrantLock] every other account call holds. */
internal fun SessionSaves(lock: ReentrantLock): SessionSaves = com.starucation.core.session.SessionSaves(
    object : PlatformLock {
        override fun <T> withLock(block: () -> T): T = lock.withLock(block)
    },
)
