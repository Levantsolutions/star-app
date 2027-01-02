package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.platformLock
import com.starucation.core.session.SessionSaves
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the process keeps of the signed-in account on iOS (I8b1, D-338), one for the process as Android's one graph per
 * process keeps it: the account lock (D-333's [LockRun], so every window's offline copy, lock key and session use one
 * lock), the session's saves ([SessionSaves], D-152), its store ([IosSessionStore]) and the offline copy's files
 * (D-330). Before D-338 each window's graph made its own LockRun, and none was given a real store. The app's comes from
 * [IosSessions]; a test builds its own through the internal constructor, so no test shares or changes the process's.
 */
class IosSessionRun internal constructor(
    /** The Keychain, one store per name (Swift's StarSessionEntries, D-324); fails closed. */
    internal val stores: (store: String) -> IosSecureStore,
    /** The offline copy's encrypted files (I5e, D-330); null keeps no copy. */
    internal val offlineFiles: EncryptedEntries? = null,
    /** The account lock, the lock key's background dispatcher and the data-key layer (D-333). */
    internal val lockRun: LockRun = LockRun(),
    host: ApiHost = ApiHost.production,
    /** Whether the app lock is on for a role: held off until I5f3 (D-400); a test passes its own. */
    choice: LockChoice = LockChoice.Held,
    /** A test's own text seam in place of the lock's; the app's is always the lock (D-400). */
    text: SessionText? = null,
) {
    internal val saves: SessionSaves = SessionSaves(lockRun.lock)

    /** The process's app lock (I5f2b1, D-400): the session's text seam and the offline copy's seal. */
    internal val lock: IosSessionLock = IosSessionLock(lockRun.layer, choice, lockRun.lock, saves, offlineFiles)
    internal val store: IosSessionStore = IosSessionStore(stores, saves, lockRun.lock, host, text ?: lock)

    init {
        lock.store = store
    }

    /** The sign-out calls on their way, for the process (D-139): a sign-in waits for them (awaitSignOutsSettled). */
    internal val signOuts: SignOutCount = SignOutCount()

    /** The process's background work for the platform's sign-out calls; a failure ends only that call, never the app. */
    private val work = CoroutineScope(SupervisorJob() + lockRun.background + CoroutineExceptionHandler { _, _ -> })

    private val retried = Once<Unit>()

    /** Runs [block] on the background while it is counted in [signOuts]. */
    internal fun signOutCall(block: suspend () -> Unit) = signOuts.launch(work, block)

    /**
     * The pending sign-outs retried once for the process (D-030, Android's retryPendingSignOut at its start), each by
     * [retry] (SignOut.retry, over the graph's transport: the held one while IOS_REQUESTS_ALLOWED is false, D-339, so
     * each answers offline and stays pending). Counted from its first call, so a sign-in made meanwhile waits for it.
     */
    internal fun retryPendingOnce(retry: suspend (token: String) -> Unit) {
        retried.get { signOutCall { store.pendingTokens().forEach { retry(it) } } }
    }

    internal companion object {
        /** A run that keeps nothing (no Keychain, no files), its own: a window or a test with no store. */
        fun keepsNothing(): IosSessionRun = IosSessionRun({ IosSecureStore.KeepsNothing })
    }
}

/** Counts the sign-out calls on their way (Android's SignOutGate, D-139): [awaitSettled] returns when none is. */
internal class SignOutCount {
    private val running = MutableStateFlow(0)

    /** Runs [block] on [scope] while it is counted. */
    fun launch(scope: CoroutineScope, block: suspend () -> Unit) {
        running.update { it + 1 }
        scope.launch {
            try {
                block()
            } finally {
                running.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    suspend fun awaitSettled() {
        running.first { it == 0 }
    }
}

/** Made once, by whichever caller comes first; every later caller gets the same one (D-338). */
internal class Once<T : Any>(private val lock: PlatformLock = platformLock()) {
    private var made: T? = null

    fun get(make: () -> T): T = lock.withLock { made ?: make().also { made = it } }
}

/**
 * The process's one [IosSessionRun] (D-338), in IosConfig's pattern (D-334): the first window's app hands over the
 * Keychain ([runFor]); every later window gets the same run, whatever it passes, so the session has one writer.
 */
object IosSessions {
    private val once = Once<IosSessionRun>()

    /** The process's run, made with [stores] by the first caller. */
    fun runFor(stores: (store: String) -> IosSecureStore): IosSessionRun = once.get { IosSessionRun(stores) }
}
