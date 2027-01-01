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
 * Until those land, nothing is kept on the phone: there is no saved session (a start opens on Welcome), the demo's
 * progress lives in memory for this run only ([MemoryDemoProgressStore]), and the signed-in path, which I8b brings,
 * keeps no offline copy and no checkout. No call is made at a start; the network is reached only by the sign-in screens
 * (I8b), through the Darwin transport.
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
     * The Keychain, one store per name (Android's seven: session, demo, pending, pending2, offline, checkout, lock), as
     * I5d's Swift store implements it (I1's shape). Not read yet: the signed path that uses it is I8b's. Until I5d it is
     * [IosSecureStore.KeepsNothing].
     */
    val secureStore: (store: String) -> IosSecureStore = { IosSecureStore.KeepsNothing },
    /**
     * The offline copy's encrypted files (I5e, D-330), as Swift's StarEncryptedFiles keeps them; null keeps no copy.
     * Passed by the step that first builds this graph from Swift, as I6's store is.
     */
    private val offlineFiles: EncryptedEntries? = null,
    /**
     * Whether [SchoolSession] is still the live one; a copy is read and written only while it is. Until the signed-in
     * path's session store (I8b) says otherwise, a session this graph was given is live.
     */
    private val sessionLive: (SchoolSession) -> Boolean = { true },
    /** The account lock, the lock key's background dispatcher and the data-key layer (D-333); a test may pass its own. */
    private val lockRun: LockRun = LockRun(),
    /**
     * The process's one config run (D-334): the verified stored config the update-required read and the demo prefer.
     * An iOS build pins no keys (D-325), so nothing stored is used; a test passes its own.
     */
    internal val config: IosConfigRun = IosConfig.run,
) : AppServices {
    /** The app lock's data-key layer (I5f2a, D-333), Swift's StarLockLayer; null keeps no lock key. */
    private val lockLayer: LockLayerSeam? = lockRun.layer

    /** Held by every offline-copy and lock-layer call (R3's E-L1 on #278); I8b's sign-out wipe takes it too (D-152). */
    private val accountLock: PlatformLock = lockRun.lock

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

    /** No session store until I5d: a start finds none. */
    override fun savedSession(): SchoolSession? = null

    /** No session store until I5d: nothing is written, so nothing of a session outlives the run. */
    override fun saveSession(s: SchoolSession) = Unit

    override fun clearSession(token: String) = Unit

    /** The platform's sign-out call and the account's wipe come with the signed-in path (I8b) and its stores. */
    override fun signOut(s: SchoolSession) = Unit

    override fun dropRefusedSession(person: String?) = Unit

    /**
     * The account's offline copy in I5e's encrypted files (D-330), one account at a time; none when the graph has no
     * files or the copy cannot be claimed. Sealing each copy under the app lock (D-142) is I5f's.
     */
    override fun offlineStore(s: SchoolSession): OfflineStore =
        offlineFiles?.let { files ->
            claimOfflineCopy(files, s, live = { sessionLive(s) }, nowMillis = ::systemNowMillis, lock = accountLock)
        } ?: KeepsNothing

    /** The lock key's background work; ended with the graph's run. */
    private val lockScope = CoroutineScope(SupervisorJob() + lockRun.background)

    /**
     * The one place the lock key is made (D-333, the liaison's condition 3): ahead of a sign-in, on the background
     * dispatcher, under the account lock, so two first calls make one key; nothing waits for it. A test joins the job.
     */
    fun prepareLockKey(): Job? = lockLayer?.let { layer -> lockScope.launch { accountLock.withLock { layer.makeKey() } } }

    override fun checkoutMemory(s: SchoolSession): CheckoutMemory = CheckoutMemory.None

    /** No sign-out call is ever on its way while nothing signs out (I8b). */
    override suspend fun awaitSignOutsSettled() = Unit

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
 * pending-sign-out). Swift implements it over the Keychain and fails closed on a name it does not know (null or false).
 */
interface IosSecureStore {
    fun read(entry: String): String?

    /** False when nothing was written. */
    fun put(entry: String, value: String): Boolean

    fun delete(entry: String): Boolean

    fun clear(): Boolean

    /** Until I5d: reads nothing and writes nothing, and says so (false), so no caller takes a save for done. */
    object KeepsNothing : IosSecureStore {
        override fun read(entry: String): String? = null
        override fun put(entry: String, value: String): Boolean = false
        override fun delete(entry: String): Boolean = false
        override fun clear(): Boolean = false
    }
}
