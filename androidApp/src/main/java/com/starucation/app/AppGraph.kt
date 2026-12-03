package com.starucation.app

import android.content.Context
import android.os.Build
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.starucation.app.platform.EncryptedDemoProgressStore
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
    private val pendingStore = SecureStore(context, "pending")
    val demoProgress get() = DemoProgress(EncryptedDemoProgressStore(demoStore))

    val bundles = FileBundleStore(context)
    private val pinned: PinnedKeys? = parsePinnedKeys(BuildConfig.BUNDLE_PUBLIC_KEYS)
        .takeIf { it.isNotEmpty() }?.let(::PinnedKeys)

    /** False in builds with no pinned keys or no public address: the update never fetches, bundled copies stay in use. */
    val updatesEnabled: Boolean = pinned != null && SchoolAddress.parse(BuildConfig.PLATFORM_PUBLIC_ADDRESS) != null

    /**
     * The nightly update. Without pinned keys nothing is fetched at all; the checker's
     * placeholder key is random, never a fixed or weak value, and is never consulted.
     */
    val updater = ConfigUpdater(
        fetcher = BundleFetcher { kind -> if (updatesEnabled) fetchPublicBundle(kind) else null },
        checker = BundleChecker(
            pinned ?: PinnedKeys(mapOf("unused" to ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })),
            TinkSignatureVerifier,
        ),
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
        try {
            bundles.current(BundleKind.DEMO)?.let { return DemoDataset.parse(it.payloadText) }
        } catch (e: JsonShapeException) { /* fall back to the bundled copy */ }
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

    /** Any 401: the token is no longer valid; remove the saved session (drafts are stored separately and kept). */
    fun clearSession() = sessionStore.delete("sessions")

    /**
     * Sign-out (section 11): unregister this device while the token still works, then end every
     * session on the platform, delete the push token and wipe local data. If the platform cannot
     * be reached, the token is kept in a pending entry and sign-out is retried at the next start,
     * so it does not stay valid on the server unnoticed.
     */
    suspend fun signOut(s: SchoolSession) {
        val api = api(s.school)
        api.unregisterDevice(s.token)
        val ended = api.signOut(s.token) is ApiResult.Ok
        if (firebaseReady()) runCatching { FirebaseMessaging.getInstance().deleteToken().await() }
        sessionStore.clear()
        if (!ended) pendingStore.write("pending-sign-out", buildJsonObject {
            put("origin", s.school.origin); put("token", s.token)
        }.toString())
        context.cacheDir.deleteRecursively()
        java.io.File(context.noBackupFilesDir, "downloads").deleteRecursively()
    }

    /** Retries a sign-out that could not reach the platform. Called at app start. */
    fun retryPendingSignOut() {
        val text = pendingStore.read("pending-sign-out") ?: return
        scope.launch {
            try {
                val j = parseObject(text)
                val school = SchoolAddress.parse(j.str("origin"), BuildConfig.ALLOW_LOCAL_HOSTS)
                val r = school?.let { api(it).signOut(j.str("token")) }
                // Done when it worked, the token is already invalid, or the entry is unreadable.
                if (r == null || r is ApiResult.Ok || (r as? ApiResult.Failed)?.error == com.starucation.core.api.ApiError.SignInAgain) {
                    pendingStore.delete("pending-sign-out")
                }
            } catch (e: JsonShapeException) { pendingStore.delete("pending-sign-out") }
        }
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
