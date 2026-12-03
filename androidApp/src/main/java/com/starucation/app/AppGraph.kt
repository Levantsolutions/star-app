package com.starucation.app

import android.content.Context
import android.os.Build
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.starucation.app.platform.EncryptedDemoProgressStore
import com.starucation.app.platform.KeystoreTokenStore
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.parsePinnedKeys
import com.starucation.app.push.AppEvent
import com.starucation.app.update.FileBundleStore
import com.starucation.app.update.isMeteredNetwork
import com.starucation.core.api.ApiResult
import com.starucation.core.api.DevicePlatform
import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.ktor.KtorTransport
import com.starucation.core.session.SchoolSession
import com.starucation.core.update.BundleChecker
import com.starucation.core.update.BundleFetcher
import com.starucation.core.update.BundleKind
import com.starucation.core.update.ConfigUpdater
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

/**
 * Hand-wired dependencies. Small enough not to need a DI framework, and keeps the
 * approved dependency list short (docs/DECISIONS.md D-006).
 */
class AppGraph(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val transport = KtorTransport(OkHttp)
    val events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 8)

    private val sessionStore = SecureStore(context, "session")
    private val demoStore = SecureStore(context, "demo")
    val tokens = KeystoreTokenStore(sessionStore)
    val demoProgress get() = DemoProgress(EncryptedDemoProgressStore(demoStore))

    val bundles = FileBundleStore(context)
    private val pinned: PinnedKeys? = parsePinnedKeys(BuildConfig.BUNDLE_PUBLIC_KEYS)
        .takeIf { it.isNotEmpty() }?.let(::PinnedKeys)

    /**
     * The nightly update. With no pinned keys configured (local builds) every
     * bundle is rejected as UNKNOWN_KEY and the bundled copies stay in use.
     */
    val updater = ConfigUpdater(
        fetcher = BundleFetcher { kind -> fetchPublicBundle(kind) },
        checker = BundleChecker(pinned ?: PinnedKeys(mapOf("none" to ByteArray(32))), TinkSignatureVerifier),
        store = bundles,
        nowMillis = System::currentTimeMillis,
    )

    fun isMetered() = context.isMeteredNetwork()

    fun api(school: SchoolAddress) = MobileApi(transport, school, delay = { delay(it) })

    /**
     * PROPOSED ROUTE, pending the platform (docs/APIS-NEEDED.md #15). Public bundles live
     * on the platform's public address; until the route exists the fetch fails and the
     * bundled copies stay in use. It is not called when no address is configured.
     */
    private suspend fun fetchPublicBundle(kind: BundleKind): String? {
        val base = SchoolAddress.parse(BuildConfig.PLATFORM_PUBLIC_ADDRESS) ?: return null
        return try {
            val r = transport.execute(HttpRequest(HttpMethod.GET, base.origin + "/api/v1/mobile/app-config/" + kind.key))
            if (r.status == 200 && r.body.length <= kind.maxBytes * 2 + 4096) r.body else null
        } catch (e: Exception) { null }
    }

    // ---- demo dataset ----------------------------------------------------

    /** Newest valid demo data: the update's bundle if any, otherwise the copy bundled with this release. */
    fun demoDataset(): DemoDataset {
        bundles.current(BundleKind.DEMO)?.let { stored ->
            try { return DemoDataset.parse(stored.payloadText) } catch (e: JsonShapeException) { /* fall back */ }
        }
        return DemoDataset.parse(context.assets.open("demo-v1.json").bufferedReader().use { it.readText() })
    }

    // ---- sessions ---------------------------------------------------------

    /** Section 8 allows several schools; v1 screens use the first. Stored encrypted; never logged. */
    fun savedSession(): SchoolSession? = try {
        sessionStore.read("sessions")?.let { text ->
            val j = parseObject(text)
            val me = j.obj("me")
            SchoolSession(
                school = SchoolAddress.parse(j.str("origin"), BuildConfig.ALLOW_LOCAL_HOSTS) ?: return null,
                token = j.str("token"),
                expiresAtMillis = j.long("expiresAtMillis"),
                me = Me(me.str("id"), me.str("name"), Role.fromWire(me.str("role")) ?: return null, me.str("schoolName"), me.str("expiresAt")),
            )
        }
    } catch (e: Exception) { null }

    fun saveSession(s: SchoolSession) {
        sessionStore.write("sessions", buildJsonObject {
            put("origin", s.school.origin)
            put("token", s.token)
            put("expiresAtMillis", s.expiresAtMillis)
            put("me", buildJsonObject {
                put("id", s.me.id); put("name", s.me.name); put("role", s.me.role.wire)
                put("schoolName", s.me.schoolName); put("expiresAt", s.me.expiresAt)
            })
        }.toString())
    }

    /** Sign-out order from section 11: platform sign-out, device, push token, token, cache, downloads. */
    suspend fun signOut(s: SchoolSession) {
        val api = api(s.school)
        api.signOut(s.token)            // ends every session of the account and removes this device
        api.unregisterDevice(s.token)   // harmless if the platform already removed it
        if (firebaseReady()) runCatching { FirebaseMessaging.getInstance().deleteToken().await() }
        sessionStore.clear()
        context.cacheDir.deleteRecursively()
        java.io.File(context.noBackupFilesDir, "downloads").deleteRecursively()
    }

    // ---- push -------------------------------------------------------------

    private fun firebaseReady() = FirebaseApp.getApps(context).isNotEmpty()

    /** After every sign-in and on each app start (section 15). */
    fun registerDevice(s: SchoolSession) {
        if (!firebaseReady()) return
        scope.launch {
            val token = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull() ?: return@launch
            register(s, token)
        }
    }

    fun onNewPushToken(token: String) {
        val s = savedSession() ?: return
        scope.launch { register(s, token) }
    }

    private suspend fun register(s: SchoolSession, pushToken: String) {
        val result = api(s.school).registerDevice(s.token, DevicePlatform.ANDROID, pushToken, BuildConfig.VERSION_NAME)
        if (result is ApiResult.Failed) Unit // best effort; retried on next start
    }

    val osVersion: String get() = Build.VERSION.RELEASE
}
