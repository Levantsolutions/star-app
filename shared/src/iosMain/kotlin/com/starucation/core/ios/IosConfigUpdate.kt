package com.starucation.core.ios

import com.starucation.core.demo.DemoDataset
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpTransport
import com.starucation.core.platform.platformLock
import com.starucation.core.platform.platformSha256
import com.starucation.core.platform.toLowerHex
import com.starucation.core.platform.systemNowMillis
import com.starucation.core.update.AppConfig
import com.starucation.core.update.ConfigChecker
import com.starucation.core.update.ConfigFetcher
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.FetchResult
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.SignatureVerifier
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdateSchedule
import com.starucation.core.update.UpdateSummary
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex

/**
 * I6 (D-325): the config update at a launch and at a return to the foreground, as Android's `AppGraph.configDue` and
 * `updateIfDue` run it: due when none succeeded in the last day, or when the bundle in use is past its expiry and the
 * last such retry was long enough ago (D-114). Q5 is open, so there is no background run. With no pinned keys the
 * update never fetches and the bundled copies stay in use, as on Android. I6b (D-334) wires it: [IosConfigRun] runs it
 * at a launch and a return to the foreground, and the graph reads [verified].
 */
class IosConfigUpdate internal constructor(
    /** Null with no pinned keys ([unpinned]): there is then nothing stored the app may use, so no store is opened. */
    private val store: ConfigStore?,
    private val updater: ConfigUpdater?,
    private val nowMillis: () -> Long,
) {
    private val running = Mutex()

    // When an expired bundle was last retried, for this run only: a time, nothing personal.
    private var lastExpiredTry: Long? = null

    /** True when an update should run now. Reads the store's files: not on the main thread. */
    fun due(): Boolean {
        val u = updater ?: return false
        val s = store ?: return false
        val now = nowMillis()
        if (UpdateSchedule.isStale(s.state.lastSuccessMillis, now)) return true
        if (!u.heldIsStale()) return false
        if (!UpdateSchedule.expiredRetryDue(lastExpiredTry, now)) return false
        lastExpiredTry = now
        return true
    }

    /**
     * One update run when [due], skipped while another run holds the lock; never fails the caller. Every network is
     * read as metered (iOS asks no question of the network yet), so a large demo dataset waits, as on Android's
     * metered networks.
     */
    suspend fun runIfDue(): UpdateSummary? {
        val u = updater ?: return null
        if (!running.tryLock()) return null
        return try {
            if (due()) u.run(metered = true) else null
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            null // a disk or parse failure fails this run only; the next launch or foreground tries again
        } finally {
            running.unlock()
        }
    }

    // The last answer of [verified], kept for its stored bundle and blocked list, as Android's AppGraph.verifiedKept.
    @Volatile private var verifiedKept: Kept? = null

    private class Kept(val stored: StoredConfig?, val blocked: Set<ConfigVersion>, val verified: VerifiedConfig)

    /**
     * The stored bundle the app may use, and its config (D-334), as Android's `AppGraph.verified()`: only a bundle
     * [ConfigUpdater.usable] keeps (its key pinned for its epoch, its environment, not rolled back), which D-325's
     * checks accepted before the store took it. Null with no pinned keys, and then no store is read; a store that
     * holds none, a damaged one, a refused one or fails to read gives a [VerifiedConfig] with nothing usable, so the
     * caller uses the bundled copies. Reads the store's files once: not on the main thread.
     */
    fun verified(): VerifiedConfig? {
        val u = updater ?: return null
        val s = store ?: return null
        return try {
            val stored = s.current()
            val blocked = s.state.blocked
            verifiedKept?.takeIf { it.stored === stored && it.blocked === blocked }?.let { return it.verified }
            val usable = try { u.usable(stored) } catch (ignored: Exception) { null }
            val config = try { usable?.let { AppConfig.parse(it.payloadText) } } catch (ignored: Exception) { null }
            VerifiedConfig(usable, config).also { verifiedKept = Kept(stored, blocked, it) }
        } catch (ignored: Exception) {
            VerifiedConfig(null, null) // a store that cannot be read: the bundled copies, as with none
        }
    }

    companion object {
        /**
         * The update an iOS build has (D-334): it pins no keys (where they come from is the owner's build-file step,
         * D-325), so it never fetches, no store is opened, and nothing stored is used.
         */
        fun unpinned(): IosConfigUpdate = IosConfigUpdate(store = null, updater = null, nowMillis = ::systemNowMillis)

        /** Android's path (AppGraph.CONFIG_PATH): the same host and route, through the app's one transport. */
        const val CONFIG_PATH = "/api/public/app-config"

        /** The update for [host], or one that never fetches when the build pins no keys ([keys] null). */
        fun create(
            transport: HttpTransport,
            host: ApiHost,
            appVersion: String,
            keys: PinnedKeys?,
            verifier: SignatureVerifier,
            store: ConfigStore = IosConfigStore.inApplicationSupport(),
            nowMillis: () -> Long = ::systemNowMillis,
        ): IosConfigUpdate {
            val sha = platformSha256()
            val updater = keys?.let {
                ConfigUpdater(
                    fetcher = Fetcher(transport, host, appVersion),
                    checker = ConfigChecker(it, verifier),
                    store = store,
                    sha256Hex = { bytes -> sha.digest(bytes).toLowerHex() },
                    nowMillis = nowMillis,
                )
            }
            return IosConfigUpdate(store, updater, nowMillis)
        }
    }

    /** [verified]'s answer: the usable bundle, its config, and its demo dataset worked out once. */
    class VerifiedConfig internal constructor(val usable: StoredConfig?, val config: AppConfig?) {
        /**
         * The bundle's own demo dataset, or null when it carries none or it does not parse (Android's `demoFrom`):
         * the caller then uses the bundled copy. Worked out once.
         */
        val demo: DemoDataset? by lazy {
            usable?.demoText?.let { text ->
                try {
                    DemoDataset.parse(text)
                } catch (ignored: Exception) {
                    null
                }
            }
        }
    }

    /** Public, same-host GET, as Android's: no token, no cookie. Paths come from code or a verified bundle only. */
    private class Fetcher(private val transport: HttpTransport, private val host: ApiHost, private val appVersion: String) : ConfigFetcher {
        override suspend fun fetchConfig(etag: String?): FetchResult = fetch(CONFIG_PATH, etag)

        override suspend fun fetchDemo(path: String): String? = (fetch(path, null) as? FetchResult.Body)?.text

        private suspend fun fetch(path: String, etag: String?): FetchResult = try {
            val headers = buildMap {
                put("Accept", "application/json")
                put("X-App-Version", appVersion)
                if (etag != null) put("If-None-Match", etag)
            }
            val r = transport.execute(HttpRequest(HttpMethod.GET, host.origin + path, headers))
            when (r.status) {
                200 -> FetchResult.Body(r.body, r.header("ETag"))
                304 -> FetchResult.NotModified
                else -> FetchResult.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            FetchResult.Failed
        }
    }
}

/**
 * A config update's runs (I6b, D-334): [refresh] at a launch and at a return to the foreground starts one run on the
 * background dispatcher and returns at once, never waiting and never failing the caller; the update's own lock skips a
 * second run while one is going (D-325). The update is made on first use, off the caller's thread when [refresh] is
 * first.
 */
class IosConfigRun internal constructor(
    made: () -> IosConfigUpdate,
    background: CoroutineDispatcher = Dispatchers.Default,
) {
    private val scope = CoroutineScope(SupervisorJob() + background)

    /** Made once, on first use: Kotlin's lazy is synchronized by default, so two threads never make two (D-334). */
    internal val update: IosConfigUpdate by lazy(made)

    private val counting = platformLock()
    private var refreshes = 0

    /** One run when due, on the background; the answer is for a test, the app does not wait for it. */
    fun refresh(): Deferred<UpdateSummary?> {
        counting.withLock { refreshes++ }
        return scope.async { update.runIfDue() }
    }

    /** How many times [refresh] was asked in this process: a count, nothing else, for the app's trigger test. */
    fun asked(): Int = counting.withLock { refreshes }

    /** The verified stored config (D-334), or null with no pinned keys: the graph's reads, not on the main thread. */
    fun verified(): IosConfigUpdate.VerifiedConfig? = update.verified()
}

/**
 * The process's one config run (D-334), as Android has one graph per process: every window's graph reads it, so two
 * windows never run two updates or open two stores over the same files. An iOS build pins no keys (D-325: where they
 * come from is the owner's build-file step), so it is [IosConfigUpdate.unpinned]: no request is made and nothing stored
 * is used. Kotlin/Native initialises an object once, thread-safely, on first use, and the run makes its update once
 * (a synchronized lazy), so the process has one update, one lock and, once keys exist, one store (Android's single
 * writer, D-325). Swift sees it as `IosConfig.shared`; StarApp calls [refresh] at the process start and at each return
 * to the foreground, and at nothing else.
 */
object IosConfig {
    val run: IosConfigRun = IosConfigRun({ IosConfigUpdate.unpinned() })

    /** At a launch and at a return to the foreground (StarApp.swift): one run when due, and the caller never waits. */
    fun refresh(): Deferred<UpdateSummary?> = run.refresh()
}
