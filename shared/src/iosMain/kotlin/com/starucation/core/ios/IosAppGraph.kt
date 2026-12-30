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
 * The iOS app's graph for [com.starucation.core.state.AppModel] (I8a, D-344): Android's `AppGraph` for the demo path.
 * What only the platform can keep comes in through the constructor, so I5d (the Keychain session store) and I5e (the
 * encrypted demo progress and offline stores) each pass their own object here and this class does not change.
 *
 * Until those land, nothing is kept on the phone: there is no saved session (a start opens on Welcome), the demo's
 * progress lives in memory for this run only ([MemoryDemoProgressStore]), and the signed-in path, which I8b brings,
 * keeps no offline copy and no checkout. No call is made at a start; the network is reached only by the sign-in screens
 * (I8b), through the Darwin transport.
 */
class IosAppGraph(
    /** The bundled demo dataset's text ([bundledDemoText]); null when the build has none, and the demo is not offered. */
    private val demoText: String?,
    /** Where the demo's progress is kept: in memory until I5e's encrypted store. */
    demoStore: DemoProgressStore,
    /** The app's version (CFBundleShortVersionString), for the capability answer's minimum version (D-116). */
    private val appVersion: String,
    private val transport: () -> HttpTransport = { StarCoreBridge.transport() },
) : AppServices {
    override val host: ApiHost = ApiHost.production

    /** One for the run: the store keeps no file another instance could read, unlike Android's. */
    override val demoProgress: DemoProgress = DemoProgress(demoStore)

    private val demo: DemoDataset? by lazy { demoText?.let { DemoDataset.parse(it) } }

    /** Whether this build offers the demo: it has the dataset. */
    val offersDemo: Boolean get() = demoText != null

    override fun api(): MobileApi = MobileApi(transport(), host, appVersion, delay = { delay(it) }, platform = DevicePlatform.IOS)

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
 * The demo's progress for this run only (I8a, D-344): held in memory, written nowhere, gone when the app quits. Until
 * I5e brings the encrypted store, the demo keeps no progress between launches.
 */
class MemoryDemoProgressStore : DemoProgressStore {
    private var json: String? = null
    override fun load(): String? = json
    override fun save(json: String) { this.json = json }
    override fun clear() { json = null }
}
