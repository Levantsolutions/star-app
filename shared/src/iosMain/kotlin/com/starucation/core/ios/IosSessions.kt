package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.platformLock
import com.starucation.core.session.SessionSaves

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
    /** The session's text seam; [SessionText.Clear] until I5f2b seals it. */
    text: SessionText = SessionText.Clear,
) {
    internal val saves: SessionSaves = SessionSaves(lockRun.lock)
    internal val store: IosSessionStore = IosSessionStore(stores, saves, lockRun.lock, host, text)

    internal companion object {
        /** A run that keeps nothing (no Keychain, no files), its own: a window or a test with no store. */
        fun keepsNothing(): IosSessionRun = IosSessionRun({ IosSecureStore.KeepsNothing })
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
