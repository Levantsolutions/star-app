package com.starucation.core.ios

import com.starucation.core.api.DevicePlatform
import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.systemNowMillis
import com.starucation.core.session.AppServices
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionLock
import com.starucation.core.session.SignOut
import com.starucation.core.update.AppVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The iOS app's graph for [com.starucation.core.state.AppModel] (I8a, D-345): Android's `AppGraph` for the demo path.
 * What only the platform can keep comes in through the constructor, so I5d (the Keychain session store) and I5e (the
 * offline copy's encrypted files, D-330) each pass their own object here and this class does not change. The demo's
 * progress stays in memory: I5e keeps the offline copy only (the liaison's Q4).
 *
 * Since I8b1 (D-338) the saved session is the process's one ([IosSessionRun]): kept in the Keychain through the
 * session's text seam ([SessionText]), under the one account lock, wiped in one order. The demo's progress lives in
 * memory for this run only ([MemoryDemoProgressStore]); no checkout is kept. No call is made at a start; the network
 * is reached only by the sign-in screens (I8b2b), through the Darwin transport.
 */
class IosAppGraph(
    /** The bundled demo dataset's text ([bundledDemoText]); null when the build has none or it cannot be read. */
    private val demoText: String?,
    /** Where the demo's progress is kept: in memory (I5e keeps the offline copy only, D-330). */
    demoStore: DemoProgressStore,
    /** The app's version (CFBundleShortVersionString), for the capability answer's minimum version (D-116). */
    private val appVersion: String,
    private val transport: () -> HttpTransport = { StarCoreBridge.transport() },
    /**
     * What the process keeps of the account (I8b1, D-338): the Keychain's session store, its saves, the offline copy's
     * files and the account lock (D-333). The app's is the process's one ([IosSessions], handed over by IosApp); with
     * none, the graph keeps nothing of its own (a test, or a window with no store) and shares nothing with another.
     */
    private val sessions: IosSessionRun = IosSessionRun.keepsNothing(),
    /**
     * The process's one config run (D-334): the verified stored config the update-required read and the demo prefer.
     * An iOS build pins no keys (D-325), so nothing stored is used; a test passes its own.
     */
    internal val config: IosConfigRun = IosConfig.run,
) : AppServices {
    private val lockRun: LockRun = sessions.lockRun

    /** The app lock's data-key layer (I5f2a, D-333), Swift's StarLockLayer; null keeps no lock key. */
    private val lockLayer: LockLayerSeam? = lockRun.layer

    /** Held by every offline-copy, lock-layer and session call (R3's E-L1 on #278), and by the wipe (D-152). */
    private val accountLock: PlatformLock = lockRun.lock

    /** The Keychain, one store per name (D-324), as the process's run holds it. */
    internal val secureStore: (store: String) -> IosSecureStore = sessions.stores

    private val offlineFiles: EncryptedEntries? = sessions.offlineFiles

    private val store: IosSessionStore = sessions.store

    /**
     * The process's app lock (I5f2b1, D-400), IosSessionRun's one, with its one wiring of prepareLock to this graph's
     * prepareLockKey (D-333, L3 of R3's review of D-400).
     */
    override val sessionLock: SessionLock = object : SessionLock by sessions.lock { override fun prepareLock() { prepareLockKey() } }

    override val host: ApiHost = ApiHost.production

    /** One for the run: the store keeps no file another instance could read, unlike Android's. */
    override val demoProgress: DemoProgress = DemoProgress(demoStore)

    /**
     * The bundled demo dataset, read once. Missing, unreadable or not parsing, it is null and the demo is not offered:
     * never an empty demo, and never a failure at the first demo role (the liaison's terms for the bundled file, D-345).
     */
    private val bundledDemo: DemoDataset? = demoText?.let { text -> runCatching { DemoDataset.parse(text) }.getOrNull() }

    /**
     * Whether this build offers the demo: its bundled dataset parses. Read on the main thread when the app is made, so
     * it never reads the config store; Android's also counts a signed dataset (D-334 records the one difference).
     */
    val offersDemo: Boolean get() = bundledDemo != null

    /** One transport for the run, as Android's graph keeps one: each `api()` shares it (the I8a review's M3). */
    private val sharedTransport: HttpTransport by lazy(transport)

    override fun api(): MobileApi = MobileApi(sharedTransport, host, appVersion, delay = { delay(it) }, platform = DevicePlatform.IOS)

    /**
     * True when the verified config asks for a newer app than this one (D-334), as Android's `updateRequiredByConfig`:
     * only a config D-325's checks accepted; none, damaged or refused is false. Read at a start, off the main thread.
     */
    override fun updateRequiredByConfig(): Boolean {
        val min = config.verified()?.config?.minAppVersionIos ?: return false
        return runCatching { AppVersion.parse(appVersion) < min }.getOrDefault(false)
    }

    /**
     * The newest valid demo data (D-334), as Android's `demoOrNull`: the verified config's own dataset if any, else the
     * bundled copy. Read when a demo starts, so a run while a demo is open changes nothing it shows. Only reached with
     * [offersDemo] (AppModel opens the demo only when the platform offers it).
     */
    override fun demoDataset(): DemoDataset = checkNotNull(config.verified()?.demo ?: bundledDemo) { "no demo in this build" }

    /**
     * The saved session at a start (D-338), read off the main thread by the model; null when none is kept, the Keychain
     * does not answer, or it does not open now (sealed): the start then opens on Welcome. [sessionLock] stays
     * SessionLock.None until I5f2b.
     */
    override fun savedSession(): SchoolSession? = store.saved()

    /** Saved under the account lock, unless its session was wiped (D-152). */
    override fun saveSession(s: SchoolSession) {
        store.save(s)
    }

    override fun clearSession(token: String) = store.clear(token)

    /**
     * Sign-out, phone first (SEC-2, D-030): the token is kept as a pending sign-out, then the account is wiped. Then, on
     * the process's background work, counted so a sign-in waits for it, the platform's part: the device's unregistering
     * (never for a pupil) and the sessions' end, over the graph's transport, the held one while IOS_REQUESTS_ALLOWED is
     * false (D-339): it answers offline, nothing is sent, and the token stays pending for the next start.
     */
    override fun signOut(s: SchoolSession) {
        signOutSteps.onPhone(s)
        sessions.signOutCall { signOutSteps.onPlatform(s.token, s.me.role) }
    }

    /**
     * The pending sign-outs retried, once for the process (Android's retryPendingSignOut at its start): IosApp calls it
     * when a window's app is made, before its model starts, so the start's sign-in waits for it.
     */
    fun retryPendingSignOut() = sessions.retryPendingOnce { token -> signOutSteps.retry(token) }

    override fun dropRefusedSession(person: String?) = wipeAccount()

    private val signOutSteps = SignOut(
        keepPending = { token -> store.keepPending(token) },
        dropPending = { token -> store.dropPending(token) },
        wipe = { wipeAccount() },
        unregisterDevice = { token -> api().unregisterDevice(token) },
        endSessions = { token -> api().signOut(token) },
    )

    /**
     * Everything of the account on the phone, in D-152's order (the session, the lock's keys, the offline copy, the
     * account's other files), under the account lock; nothing wiped is saved again. The lock's keys are I5f2b's
     * (StarLockLayer.turnOff); iOS keeps no checkouts or downloads yet.
     */
    private fun wipeAccount() = store.wipe(forgetLock = { sessions.lock.forget() }, offline = { offlineFiles?.clear() }, files = {})

    /**
     * The account's offline copy in I5e's encrypted files (D-330), one account at a time; none when the graph has no
     * files or the copy cannot be claimed. Sealing each copy under the app lock (D-142) is I5f's.
     */
    override fun offlineStore(s: SchoolSession): OfflineStore =
        offlineFiles?.let { files ->
            claimOfflineCopy(files, s, live = { store.claimable(s.token) }, nowMillis = ::systemNowMillis, lock = accountLock, seal = sessions.lock)
        } ?: KeepsNothing

    /** The lock key's background work; ended with the graph's run. */
    private val lockScope = CoroutineScope(SupervisorJob() + lockRun.background)

    /**
     * The one place the lock key is made (D-333, the liaison's condition 3): ahead of a sign-in, on the background
     * dispatcher, under the account lock, so two first calls make one key; nothing waits for it. A test joins the job.
     */
    fun prepareLockKey(): Job? = lockLayer?.let { layer -> lockScope.launch { accountLock.withLock { sessions.lock.noteKeyMade(layer.makeKey()) } } }

    override fun checkoutMemory(s: SchoolSession): CheckoutMemory = CheckoutMemory.None

    /** The process's sign-out calls on their way, a retry's included (D-139). */
    override suspend fun awaitSignOutsSettled() = sessions.signOuts.awaitSettled()

    private object KeepsNothing : OfflineStore {
        override fun read(name: String): String? = null
        override fun write(name: String, value: String) = Unit
        override fun clear() = Unit
    }
}

/**
 * The demo's progress for this run only (I8a, D-345): held in memory, written nowhere, gone when the app quits. I5e
 * keeps the offline copy only (D-330), so the demo still keeps no progress between launches.
 */
class MemoryDemoProgressStore : DemoProgressStore {
    private var json: String? = null
    override fun load(): String? = json
    override fun save(json: String) { this.json = json }
    override fun clear() { json = null }
}

/**
 * The Keychain seam (I5d, I1's shape): one named store's entries (Android's twelve names: sessions, session-key, held,
 * checkout:held, lock-info, appLock, appLock.owner, appLock.earlierOwner, expiredTryAt, owner, demo-progress,
 * pending-sign-out). Swift implements it over the Keychain (StarSessionEntries, D-338: the session's and the pending
 * sign-outs' entries only) and fails closed: a name it does not know, a Keychain that does not answer, or a call on the
 * main thread reads null and writes false.
 */
interface IosSecureStore {
    /**
     * The entry as the Keychain answers (D-400, d): found (PRESENT), none kept (MISSING), or no answer (UNREADABLE), as
     * StarStoreRead, so a Keychain that does not answer is never taken for nothing kept. Not `read`: EncryptedEntries
     * exports `read(entry:)` under that name.
     */
    fun readKept(entry: String): EntryRead

    /** False when nothing was written. */
    fun put(entry: String, words: String): Boolean

    fun delete(entry: String): Boolean

    /**
     * Every entry of the store. Not `clear`: Kotlin/Native gives Swift another name for a selector that other exported
     * types declare with another signature (the offline store's `clear()`), which the Swift seam would not implement.
     */
    fun clearStore(): Boolean

    /** No Keychain (a test, or a window with none): reads nothing and writes nothing, and says so (false). */
    object KeepsNothing : IosSecureStore {
        override fun readKept(entry: String): EntryRead = EntryRead(EntryOutcome.MISSING, null)
        override fun put(entry: String, words: String): Boolean = false
        override fun delete(entry: String): Boolean = false
        override fun clearStore(): Boolean = false
    }
}

/** The entry's words when found, else null: a read that need not tell none kept from no answer (Android's runCatching). */
internal fun IosSecureStore.readWords(entry: String): String? =
    readKept(entry).let { if (it.outcome == EntryOutcome.PRESENT) it.entryText else null }
