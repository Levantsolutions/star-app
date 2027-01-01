package com.starucation.core.ios

import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.platformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * I5f2a (D-333): the app lock's data-key layer as Swift's StarLockLayer keeps it (LockKeys.swift), the counterpart of
 * Android's LockLayer (D-142). The data key never reaches Kotlin: only words to seal and the sealed text come back.
 * [makeKey], [turnOn] and [open] are background calls (false on the main thread); every call is made under the graph's
 * account lock. The SessionLock over it (the session and the offline copy sealed, the locked start) is I5f2b's.
 */
interface LockLayerSeam {
    /** The lock key made ahead of a sign-in. */
    fun makeKey(): Boolean

    /** True while a wrapped data key is kept. */
    fun holdsWrappedKey(): Boolean

    /** True while the data key is held open. */
    fun isOpen(): Boolean

    /** A new data key, wrapped, kept and held open; false with nothing kept when it cannot be. */
    fun turnOn(): Boolean

    /** The data key, its wrapped copy and the lock key go. */
    fun turnOff()

    /** The data key leaves memory. */
    fun closeKey()

    /** The data key opened after the system's prompt; false on any failure. */
    fun openKey(): Boolean

    /** [words] sealed for [entry], or null while locked. */
    fun sealWords(entry: String, words: String): String?

    /** A value sealed for [entry], opened; null while locked or when it does not open. */
    fun openWords(entry: String, stored: String): String?
}

/**
 * Where the graph runs the lock's work (D-333): the account lock every offline-copy and lock-layer call holds, the
 * background dispatcher the lock key is made on, never the main thread, and the lock's data-key layer, Swift's
 * StarLockLayer (null keeps no lock key; carried here since D-334, so the graph's constructor stays within detekt's
 * limit). A test passes its own of any.
 */
class LockRun(
    val lock: PlatformLock = platformLock(),
    val background: CoroutineDispatcher = Dispatchers.Default,
    val layer: LockLayerSeam? = null,
)
