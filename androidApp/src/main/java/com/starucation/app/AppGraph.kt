package com.starucation.app

import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.stableHash
import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.starucation.app.platform.EncryptedDemoProgressStore
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.parsePinnedKeys
import com.starucation.app.push.AppEvent
import com.starucation.app.update.FileConfigStore
import com.starucation.app.update.isMeteredNetwork
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.DevicePlatform
import com.starucation.core.api.MobileApi
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.host.ApiHost
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.ktor.KtorTransport
import com.starucation.core.session.SchoolSession
import com.starucation.core.update.AppConfig
import com.starucation.core.update.AppVersion
import com.starucation.core.update.ConfigChecker
import com.starucation.core.update.ConfigFetcher
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.FetchResult
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.TinkSignatureVerifier
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * Hand-wired dependencies (docs/DECISIONS.md D-006).
 *
 * The app talks to one fixed host (D-033): production in release builds; the Dev host,
 * from build configuration, in Dev (debug) builds only. Nothing typed, linked or answered
 * can change it.
 */
class AppGraph(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val transport = KtorTransport(OkHttp)
    val events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 8)
    val host: ApiHost = ApiHost.forBuild(devBuild = BuildConfig.DEBUG, devOrigin = BuildConfig.DEV_HOST)

    private val sessionStore = SecureStore(context, "session")
    private val demoStore = SecureStore(context, "demo")
    private val pendingStore = SecureStore(context, "pending")
    private val offline = SecureStore(context, "offline")
    val demoProgress get() = DemoProgress(EncryptedDemoProgressStore(demoStore))

    // ---- app config (nightly update) -----------------------------------------

    val configStore = FileConfigStore(context)
    private val pinned: PinnedKeys? = parsePinnedKeys(BuildConfig.CONFIG_PUBLIC_KEYS)
        .takeIf { it.isNotEmpty() }?.let { PinnedKeys(BuildConfig.CONFIG_ENV, it) }

    /** False in builds with no pinned keys: the update never fetches and the bundled copies stay in use. */
    val updatesEnabled: Boolean = pinned != null

    val updater: ConfigUpdater? = pinned?.let { keys ->
        ConfigUpdater(
            fetcher = object : ConfigFetcher {
                override suspend fun fetchConfig(etag: String?): FetchResult = fetch(CONFIG_PATH, etag)
                override suspend fun fetchDemo(path: String): String? = (fetch(path, null) as? FetchResult.Body)?.text
            },
            checker = ConfigChecker(keys, TinkSignatureVerifier),
            store = configStore,
            sha256Hex = { bytes -> MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } },
            nowMillis = System::currentTimeMillis,
        )
    }

    /** Public, same-host GET. No token, no cookie. Paths come from code or a verified bundle only. */
    private suspend fun fetch(path: String, etag: String?): FetchResult = try {
        val headers = buildMap {
            put("Accept", "application/json")
            put("X-App-Version", BuildConfig.VERSION_NAME)
            if (etag != null) put("If-None-Match", etag)
        }
        val r = transport.execute(HttpRequest(HttpMethod.GET, host.origin + path, headers))
        when (r.status) {
            200 -> FetchResult.Body(r.body, r.header("ETag"))
            304 -> FetchResult.NotModified
            else -> FetchResult.Failed
        }
    } catch (ignored: Exception) { FetchResult.Failed }

    /**
     * The current config, or null to use the copies built into the app: no update ran yet, or the stored
     * bundle is expired, signed by a key this build no longer pins, or rolled back (ConfigUpdater.usable).
     */
    fun appConfig(): AppConfig? =
        try { updater?.usable(configStore.current())?.let { AppConfig.parse(it.payloadText) } } catch (ignored: Exception) { null }

    fun killSwitches(): Set<Module> = appConfig()?.killSwitches.orEmpty()

    /** True when the verified config asks for a newer app than this one (shows the update screen). */
    fun updateRequiredByConfig(): Boolean {
        val min = appConfig()?.minAppVersionAndroid ?: return false
        return runCatching { AppVersion.parse(BuildConfig.VERSION_NAME) < min }.getOrDefault(false)
    }

    fun isMetered() = context.isMeteredNetwork()

    fun api() = MobileApi(transport, host, BuildConfig.VERSION_NAME, delay = { delay(it) })

    // ---- demo dataset ----------------------------------------------------------

    /** Newest valid demo data: the verified update's copy if any, otherwise the copy bundled with this release. */
    fun demoDataset(): DemoDataset {
        try {
            updater?.usable(configStore.current())?.demoText?.let { return DemoDataset.parse(it) }
        } catch (ignored: JsonShapeException) { /* fall back to the bundled copy */ }
        return DemoDataset.parse(context.assets.open("demo-v1.json").bufferedReader().use { it.readText() })
    }

    // ---- sessions ---------------------------------------------------------------

    /** One signed-in account. Stored encrypted; never logged. */
    fun savedSession(): SchoolSession? = try {
        sessionStore.read("sessions")?.let { text ->
            val j = parseObject(text)
            val me = j.obj("me")
            SchoolSession(
                host = host,
                token = j.str("token"),
                expiresAtMillis = j.long("expiresAtMillis"),
                me = Me(me.str("id"), me.str("name"), Role.fromWire(me.str("role")) ?: return null, me.str("schoolName"), me.strOrNull("expiresAt")),
            )
        }
    } catch (ignored: Exception) { null }

    fun saveSession(s: SchoolSession) {
        sessionStore.write("sessions", buildJsonObject {
            put("token", s.token)
            put("expiresAtMillis", s.expiresAtMillis)
            put("me", buildJsonObject {
                put("id", s.me.id); put("name", s.me.name); put("role", s.me.role.wire)
                put("schoolName", s.me.schoolName); s.me.expiresAt?.let { put("expiresAt", it) }
            })
        }.toString())
    }

    /**
     * The offline copy for this account (prompt section 18): encrypted, one account at a time. Signing in as
     * someone else, or to another school, wipes the copy left by the previous account first.
     */
    fun offlineStore(s: SchoolSession): OfflineStore {
        val owner = stableHash(s.host.origin + "|" + s.me.id + "|" + s.me.schoolName)
        if (offline.read("owner") != owner) {
            offline.clear()
            offline.write("owner", owner)
        }
        return object : OfflineStore {
            override fun read(name: String) = offline.read("copy:$name")
            override fun write(name: String, value: String) = offline.write("copy:$name", value)
            override fun clear() = offline.clear()
        }
    }

    /** Any 401: the token is no longer valid; remove the saved session (drafts are stored separately and kept). */
    fun clearSession() = sessionStore.delete("sessions")

    /**
     * Sign-out (section 11): unregister this device while the token still works, end every session
     * on the platform, delete the push token and wipe local data. If the platform cannot be reached,
     * the token is kept encrypted as a pending sign-out and retried at the next start (D-030).
     */
    suspend fun signOut(s: SchoolSession) {
        val api = api()
        api.unregisterDevice(s.token)
        val ended = api.signOut(s.token) is ApiResult.Ok
        if (firebaseReady()) runCatching { FirebaseMessaging.getInstance().deleteToken().await() }
        sessionStore.clear()
        if (!ended) pendingStore.write("pending-sign-out", buildJsonObject { put("token", s.token) }.toString())
        offline.clear()
        context.cacheDir.deleteRecursively()
        java.io.File(context.noBackupFilesDir, "downloads").deleteRecursively()
    }

    /** Retries a sign-out that could not reach the platform. Called at app start. */
    fun retryPendingSignOut() {
        val text = pendingStore.read("pending-sign-out") ?: return
        scope.launch {
            try {
                val r = api().signOut(parseObject(text).str("token"))
                // Done when it worked or the token is already invalid.
                if (r is ApiResult.Ok || (r as? ApiResult.Failed)?.error == ApiError.SignInAgain) pendingStore.delete("pending-sign-out")
            } catch (ignored: JsonShapeException) { pendingStore.delete("pending-sign-out") }
        }
    }

    // ---- push -------------------------------------------------------------------

    private fun firebaseReady() = FirebaseApp.getApps(context).isNotEmpty()

    /** After every sign-in and on each app start (section 15). Also subscribes to the config topic. */
    fun registerDevice(s: SchoolSession) {
        if (!firebaseReady()) return
        scope.launch {
            val token = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull() ?: return@launch
            register(s, token)
            runCatching { FirebaseMessaging.getInstance().subscribeToTopic("config-" + BuildConfig.CONFIG_ENV).await() }
        }
    }

    fun onNewPushToken(token: String) {
        val s = savedSession() ?: return
        scope.launch { register(s, token) }
    }

    private suspend fun register(s: SchoolSession, pushToken: String) {
        // Best effort; retried on the next start.
        api().registerDevice(s.token, DevicePlatform.ANDROID, pushToken, BuildConfig.VERSION_NAME)
    }

    companion object {
        /** The platform's signed app config. */
        const val CONFIG_PATH = "/api/public/app-config"
    }
}
