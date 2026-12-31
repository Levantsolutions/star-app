package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpTransport
import com.starucation.core.platform.platformSha256
import com.starucation.core.platform.toLowerHex
import com.starucation.core.platform.systemNowMillis
import com.starucation.core.update.ConfigChecker
import com.starucation.core.update.ConfigFetcher
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.FetchResult
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.SignatureVerifier
import com.starucation.core.update.UpdateSchedule
import com.starucation.core.update.UpdateSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/**
 * I6 (D-325): the config update at a launch and at a return to the foreground, as Android's `AppGraph.configDue` and
 * `updateIfDue` run it: due when none succeeded in the last day, or when the bundle in use is past its expiry and the
 * last such retry was long enough ago (D-114). Q5 is open, so there is no background run. With no pinned keys the
 * update never fetches and the bundled copies stay in use, as on Android. Nothing calls this yet: the step that first
 * builds `IosAppGraph` from Swift wires it to the launch and the foreground (D-325).
 */
class IosConfigUpdate internal constructor(
    private val store: ConfigStore,
    private val updater: ConfigUpdater?,
    private val nowMillis: () -> Long,
) {
    private val running = Mutex()

    // When an expired bundle was last retried, for this run only: a time, nothing personal.
    private var lastExpiredTry: Long? = null

    /** True when an update should run now. Reads the store's files: not on the main thread. */
    fun due(): Boolean {
        val u = updater ?: return false
        val now = nowMillis()
        if (UpdateSchedule.isStale(store.state.lastSuccessMillis, now)) return true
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

    companion object {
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
