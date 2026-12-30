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
import com.starucation.core.session.AppServices
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.delay

/**
 * The iOS app's graph for [com.starucation.core.state.AppModel] (I8a, D-345): Android's `AppGraph` for the demo path.
 * What only the platform can keep comes in through the constructor, so I5d (the Keychain session store) and I5e (the
 * encrypted demo progress and offline stores) each pass their own object here and this class does not change.
 *
 * Until those land, nothing is kept on the phone: there is no saved session (a start opens on Welcome), the demo's
 * progress lives in memory for this run only ([MemoryDemoProgressStore]), and the signed-in path, which I8b brings,
 * keeps no offline copy and no checkout. No call is made at a start; the network is reached only by the sign-in screens
 * (I8b), through the Darwin transport.
 */
class IosAppGraph(
    /** The bundled demo dataset's text ([bundledDemoText]); null when the build has none or it cannot be read. */
    private val demoText: String?,
    /** Where the demo's progress is kept: in memory until I5e's encrypted store. */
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
) : AppServices {
    override val host: ApiHost = ApiHost.production

    /** One for the run: the store keeps no file another instance could read, unlike Android's. */
    override val demoProgress: DemoProgress = DemoProgress(demoStore)

    /**
     * The demo dataset, read once. Missing, unreadable or not parsing, it is null and the demo is not offered: never an
     * empty demo, and never a failure at the first demo role (the liaison's terms for the bundled file, D-345).
     */
    private val demo: DemoDataset? = demoText?.let { text -> runCatching { DemoDataset.parse(text) }.getOrNull() }

    /** Whether this build offers the demo: it has a dataset that parses. */
    val offersDemo: Boolean get() = demo != null

    /** One transport for the run, as Android's graph keeps one: each `api()` shares it (the I8a review's M3). */
    private val sharedTransport: HttpTransport by lazy(transport)

    override fun api(): MobileApi = MobileApi(sharedTransport, host, appVersion, delay = { delay(it) }, platform = DevicePlatform.IOS)

    /** The signed config's minimum version is I6's; until then no config asks for an update. */
    override fun updateRequiredByConfig(): Boolean = false

    /** Only reached with [offersDemo] (AppModel opens the demo only when the platform offers it). */
    override fun demoDataset(): DemoDataset = checkNotNull(demo) { "no demo in this build" }

    /** No session store until I5d: a start finds none. */
    override fun savedSession(): SchoolSession? = null

    /** No session store until I5d: nothing is written, so nothing of a session outlives the run. */
    override fun saveSession(s: SchoolSession) = Unit

    override fun clearSession(token: String) = Unit

    /** The platform's sign-out call and the account's wipe come with the signed-in path (I8b) and its stores. */
    override fun signOut(s: SchoolSession) = Unit

    override fun dropRefusedSession(person: String?) = Unit

    /** No offline copy until I5e's encrypted store: nothing is read or written. */
    override fun offlineStore(s: SchoolSession): OfflineStore = KeepsNothing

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
 * The demo's progress for this run only (I8a, D-345): held in memory, written nowhere, gone when the app quits. Until
 * I5e brings the encrypted store, the demo keeps no progress between launches.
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
