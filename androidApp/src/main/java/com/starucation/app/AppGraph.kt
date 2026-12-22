package com.starucation.app

import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.stableHash
import android.content.Context
import com.starucation.app.platform.EncryptedDemoProgressStore
import com.starucation.app.platform.ExposedEntry
import com.starucation.app.platform.AndroidLockKeys
import com.starucation.app.platform.LockEntries
import com.starucation.app.platform.LockLayer
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.parsePinnedKeys
import com.starucation.app.update.FileConfigStore
import com.starucation.app.update.UpdateScheduling
import com.starucation.app.update.isMeteredNetwork
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.capability.KillSwitches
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
import com.starucation.core.session.PendingSignOuts
import kotlin.concurrent.withLock
import com.starucation.core.session.SignOut
import com.starucation.core.update.AppConfig
import com.starucation.core.update.AppVersion
import com.starucation.core.update.ConfigChecker
import com.starucation.core.update.ConfigFetcher
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.FetchResult
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.TinkSignatureVerifier
import com.starucation.core.update.UpdateSchedule
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
class AppGraph(private val context: Context) : AppServices {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val transport = KtorTransport(OkHttp)
    override val host: ApiHost = ApiHost.forBuild(devBuild = BuildConfig.DEBUG, devOrigin = BuildConfig.DEV_HOST)

    // The session and pending sign-out stores hold platform tokens: if their key is refused, the tokens in them are
    // ended on the platform, not trusted (D-139).
    private val sessionStore = SecureStore(context, "session", ExposedEntry(SESSIONS, ::sessionTokens) { exposedEnding.keep(it, from = null) })
    private val demoStore = SecureStore(context, "demo")
    /** Two slots; a slot that refused its key hands its tokens to the other and is made again when written (D-139). */
    private val pending: PendingStore = PendingStore { slot ->
        SecureStore(context, slot, ExposedEntry(PENDING, PendingSignOuts::decode) { exposedEnding.keep(it, from = slot) })
    }
    private val offline = SecureStore(context, "offline")
    private val checkouts = SecureStore(context, "checkout")

    // ---- the app lock's key (MASVS-GAP-7, D-142) ------------------------------

    private val lockStore = SecureStore(context, "lock")
    private val uiPrefs by lazy { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }

    /** With the lock on, the session and the offline copy are sealed under a key only the person's unlock opens. */
    val lock = LockLayer(AndroidLockKeys(context), object : LockEntries {
        override fun read(name: String) = lockStore.read(name)
        override fun write(name: String, value: String) = lockStore.write(name, value)
        override fun delete(name: String) = lockStore.delete(name)
    })

    /** True when the phone has a screen lock: without one, the app lock cannot ask for anything and stays off. */
    fun deviceSecure(): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true

    /** The person's choice, or the default by role (D-010): on for staff, off for guardians and pupils; never without a screen lock. */
    fun lockOn(role: Role): Boolean =
        deviceSecure() && uiPrefs.getBoolean(APP_LOCK, role != Role.GUARDIAN && role != Role.STUDENT)

    fun setLockChoice(on: Boolean) { uiPrefs.edit().putBoolean(APP_LOCK, on).apply() }

    override fun sealsSession(): Boolean = lock.active()

    override fun closeLock() = lock.close()

    override fun lockedSession(): LockedSession? {
        val raw = runCatching { sessionStore.read(SESSIONS) }.getOrNull() ?: return null
        if (!lock.isSealed(raw) || lock.isOpen()) return null
        val info = runCatching { sessionStore.read(LOCK_INFO) }.getOrNull()?.split('|')
        val role = info?.getOrNull(0)?.let { w -> Role.entries.firstOrNull { it.wire == w } }
        // No readable expiry: treated as expired, so the person signs in again rather than meeting a lock that never ends.
        val expires = info?.getOrNull(1)?.toLongOrNull() ?: 0L
        return LockedSession(role, expires)
    }

    override fun forgetLockedSession() = accountLock.withLock {
        sessionStore.delete(SESSIONS)
        sessionStore.delete(LOCK_INFO)
        offline.clear()
        lock.turnOff()
    }

    /** The layer's rules for the session and the offline copy (D-142). */
    private val seal = com.starucation.app.platform.SessionSeal(lock) { accountLock.withLock { offline.clear() } }

    /** The session as stored: sealed when the lock is on for [role]; its role and expiry beside it, nothing else. */
    private fun sessionForStore(role: Role, expiresAtMillis: Long, text: String): String {
        val stored = seal.session(lockOn(role), SESSIONS, text)
        if (stored.sealed) sessionStore.write(LOCK_INFO, "${role.wire}|$expiresAtMillis") else sessionStore.delete(LOCK_INFO)
        return stored.text
    }

    override val demoProgress get() = DemoProgress(EncryptedDemoProgressStore(demoStore))

    // ---- app config (nightly update) -----------------------------------------

    val configStore = FileConfigStore(context)
    // When an expired bundle was last retried at a start or foreground (D-114). A time only, nothing personal.
    private val updatePrefs by lazy { context.getSharedPreferences("update", Context.MODE_PRIVATE) }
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
     * bundle is signed by a key this build no longer pins, or rolled back (ConfigUpdater.usable). A bundle
     * past its expiry stays in use, marked stale (D-114).
     */
    fun appConfig(): AppConfig? = verified().config

    /**
     * The usable stored bundle and its parsed config and demo data, worked out once per stored bundle and blocked
     * list (the store keeps both in memory and replaces them on commit or rollback), so screens and the kill
     * switches never parse the same files again (PERF-3, PERF-4, PERF-5).
     */
    private class Verified(val stored: StoredConfig?, val blocked: Set<ConfigVersion>, val usable: StoredConfig?, val config: AppConfig?) {
        @Volatile var demo: DemoDataset? = null
    }

    @Volatile private var verifiedKept: Verified? = null

    private fun verified(): Verified {
        val stored = configStore.current()
        val blocked = configStore.state.blocked
        verifiedKept?.takeIf { it.stored === stored && it.blocked === blocked }?.let { return it }
        val usable = try { updater?.usable(stored) } catch (ignored: Exception) { null }
        val config = try { usable?.let { AppConfig.parse(it.payloadText) } } catch (ignored: Exception) { null }
        return Verified(stored, blocked, usable, config).also { verifiedKept = it }
    }

    private val bundledDemo by lazy { DemoDataset.parse(context.assets.open("demo-v1.json").bufferedReader().use { it.readText() }) }

    fun killSwitches(): KillSwitches = appConfig()?.killSwitches ?: KillSwitches.NONE

    /**
     * True when an update should run now: none succeeded in the last day, or the bundle in use is past its expiry.
     * An expired bundle stays in use, marked stale in Settings; the update retries at a process start or a return
     * to the foreground, at most once in [UpdateSchedule.EXPIRED_RETRY_MILLIS] (D-114). Reads files: not on the
     * main thread.
     */
    fun configDue(): Boolean {
        val now = System.currentTimeMillis()
        if (UpdateSchedule.isStale(configStore.state.lastSuccessMillis, now)) return true
        if (updater?.heldIsStale() != true) return false
        val last = updatePrefs.getLong(EXPIRED_TRY_KEY, -1L).takeIf { it >= 0 }
        if (!UpdateSchedule.expiredRetryDue(last, now)) return false
        updatePrefs.edit().putLong(EXPIRED_TRY_KEY, now).apply()
        return true
    }

    /** At a process start or a return to the foreground: checks [configDue] off the main thread. */
    fun updateIfDue(context: Context) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) { if (configDue()) UpdateScheduling.runSoon(app) }
    }

    /** True when the bundle in use is past its expiry (Settings shows it as stale). Reads files: not on the main thread. */
    fun configStale(): Boolean = runCatching { updater?.heldIsStale() == true }.getOrDefault(false)

    /**
     * Pull to refresh: one update run off the main thread, under the lock every run takes. Skipped while another
     * run holds the lock (it fetches the same answer), in a build without keys, and never fails the caller.
     */
    suspend fun syncConfig() {
        val u = updater ?: return
        withContext(Dispatchers.IO) {
            if (!UpdateScheduling.lock.tryLock()) return@withContext
            try {
                u.run(metered = isMetered())
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
                // A disk or parse failure fails this run only; the nightly run and the next start try again.
            } finally {
                UpdateScheduling.lock.unlock()
            }
        }
    }

    /** True when the verified config asks for a newer app than this one (shows the update screen). */
    override fun updateRequiredByConfig(): Boolean {
        val min = appConfig()?.minAppVersionAndroid ?: return false
        return runCatching { AppVersion.parse(BuildConfig.VERSION_NAME) < min }.getOrDefault(false)
    }

    fun isMetered() = context.isMeteredNetwork()

    override fun api() = MobileApi(transport, host, BuildConfig.VERSION_NAME, delay = { delay(it) })

    // ---- demo dataset ----------------------------------------------------------

    /** Newest valid demo data: the verified update's copy if any, otherwise the copy bundled with this release. */
    override fun demoDataset(): DemoDataset {
        val v = verified()
        v.demo?.let { return it }
        val parsed = try {
            v.usable?.demoText?.let { DemoDataset.parse(it) }
        } catch (ignored: JsonShapeException) { null } // fall back to the bundled copy
        return (parsed ?: bundledDemo).also { v.demo = it }
    }

    // ---- sessions ---------------------------------------------------------------

    /** Tokens found under a refused key (D-139): kept as pending sign-outs first, then ended under [signOutGate]. */
    private val exposedEnding: ExposedEnding by lazy {
        ExposedEnding(
            ExposedTokens(
                endSessions = { token -> api().signOut(token) },
                keepPending = { token -> pending.keep(token) },
                dropPending = { token -> pending.drop(token) },
            ),
            pending, signOutGate, scope,
        )
    }

    /**
     * Sign-out calls on their way (D-139). The platform's sign-out ends every session of the account, so a sign-in made
     * meanwhile would be ended too. Counts the start's pending sign-out retry from the moment the graph is made.
     */
    private val signOutGate = SignOutGate().apply { begin() }

    override suspend fun awaitSignOutsSettled() = signOutGate.awaitSettled()

    /**
     * One signed-in account, read at start. Stored encrypted; never logged. A session the store removed with a key the
     * Keystore did not protect (D-139) throws, so the start asks to sign in again instead of showing Welcome. With no
     * session that can be used (none, or expired), what a 401 left goes once too old, before anyone signs in (D-139).
     */
    override fun savedSession(): SchoolSession? {
        // A session sealed under the app lock opens only while the lock is open (D-142); the start asks lockedSession() first.
        val open: (String) -> SchoolSession? = { raw ->
            seal.sessionFromStore(SESSIONS, raw)?.let { parseSavedSession(it, host) }
        }
        return savedSessionIn(sessionStore, SESSIONS, open, System.currentTimeMillis()) { sweepStaleAccountData() }
    }

    override fun saveSession(s: SchoolSession) {
        val text = buildJsonObject {
            put("token", s.token)
            put("expiresAtMillis", s.expiresAtMillis)
            put("me", buildJsonObject {
                put("id", s.me.id); put("name", s.me.name); put("role", s.me.role.wire)
                put("schoolName", s.me.schoolName); s.me.expiresAt?.let { put("expiresAt", it) }
            })
        }.toString()
        // A store that refused an unprotected key (D-139) saves nothing: the session lives in memory only for this run,
        // and the next start asks to sign in again.
        try {
            sessionStore.write(SESSIONS, sessionForStore(s.me.role, s.expiresAtMillis, text))
        } catch (ignored: SecureStore.Unavailable) { }
    }

    /**
     * The offline copy for this account (prompt section 18): encrypted, one account at a time. Signing in as
     * someone else, or to another school, wipes the copy left by the previous account first.
     */
    override fun offlineStore(s: SchoolSession): OfflineStore {
        val owner = stableHash(s.host.origin + "|" + s.me.id + "|" + s.me.schoolName)
        try {
            if (offline.read("owner") != owner) {
                offline.clear()
                offline.write("owner", owner)
            }
        } catch (ignored: SecureStore.Unavailable) {
            // The store refused an unprotected key (D-139): no offline copy this run, reading needs the network.
            return NoOfflineCopy
        }
        // Every read and write checks the owner again, as checkouts do (SEC-6): an answer that lands after sign-out
        // (owner gone) or after another account signed in writes nothing and reads nothing.
        return object : OfflineStore {
            // One lock with the wipe, so a write can never land between the owner check and a sign-out's clear.
            private fun mine() = offline.read("owner") == owner
            // With the app lock on, each copy is sealed under its key too (D-142): unreadable and not written while locked.
            override fun read(name: String) = accountLock.withLock {
                if (mine()) offline.read("copy:$name")?.let { raw -> seal.copyFromStore("copy:$name", raw) } else null
            }
            override fun write(name: String, value: String) = accountLock.withLock {
                val sealed = seal.copyToStore("copy:$name", value)
                if (mine() && sealed != null) {
                    offline.write("copy:$name", sealed)
                    // When the copy was last written, so a copy no one signs in to read again goes after 7 days (D-139).
                    offline.write(StaleAccountData.WRITTEN, System.currentTimeMillis().toString())
                }
            }
            override fun clear() = accountLock.withLock { if (mine()) offline.clear() }
        }
    }

    /**
     * The open card checkouts of this account (D-113): each one's ref, invoice id and start time, nothing else. One account
     * at a time: signing in as someone else, or to another school, wipes what the previous account left. Kept on a 401
     * (the same person signs in again), wiped at sign-out.
     */
    override fun checkoutMemory(s: SchoolSession): CheckoutMemory = runCatching {
        val owner = stableHash(s.host.origin + "|" + s.me.id + "|" + s.me.schoolName)
        if (checkouts.read("owner") != owner) {
            checkouts.clear()
            checkouts.write("owner", owner)
        }
        // Every write checks the owner again: after sign-out (owner gone) or another account's sign-in, a late answer
        // for this account writes nothing.
        object : CheckoutMemory {
            private fun mine() = checkouts.read("owner") == owner
            override fun load() = if (mine()) checkouts.read("held") else null
            override fun save(text: String) { if (mine()) checkouts.write("held", text) }
            override fun clear() { if (mine()) checkouts.delete("held") }
        }
    }.getOrDefault(CheckoutMemory.None)

    /** The offline copy and checkouts a 401 left behind go once too old (D-139); a store that cannot be opened is skipped. */
    private fun sweepStaleAccountData() = accountLock.withLock {
        @Suppress("TooGenericExceptionCaught")
        try { StaleAccountData.sweep(offline, checkouts, System.currentTimeMillis()) } catch (ignored: Exception) { }
    }

    /** Any 401: the token is no longer valid; remove the saved session (drafts are stored separately and kept). */
    override fun clearSession() {
        sessionStore.delete(SESSIONS)
        com.starucation.app.platform.SignView.sweep(context)
    }

    /**
     * Sign-out (section 11), phone first (SEC-2): the token is kept sealed as a pending sign-out, then everything on
     * the phone is wiped at once, so nothing of the account survives a closed app or a lost network. Only then, on the
     * app's own scope (it outlives the screen), this device is unregistered while the token still works and every
     * session is ended on the platform; when that is confirmed (or the token is already invalid) the pending sign-out is
     * dropped, otherwise it is retried at the next start (D-030). Reads and writes files: not on the main thread.
     */
    override fun signOut(s: SchoolSession) {
        signOutSteps.onPhone(s)
        signOutGate.launch(scope) { signOutSteps.onPlatform(s.token, s.me.role) }
    }

    private val signOutSteps = SignOut(
        // A pending store that finds its key in the clear at this write is replaced by a fresh one (D-139).
        keepPending = { token -> pending.keep(token) },
        dropPending = { token -> pending.drop(token) },
        wipe = { personId -> wipeAccount(personId) },
        unregisterDevice = { token -> api().unregisterDevice(token) },
        endSessions = { token -> api().signOut(token) },
    )

    /** Everything the app keeps for one account on the phone: session, offline copy, checkouts, cache, downloads, child. */
    private fun wipeAccount(personId: String?) = accountLock.withLock {
        sessionStore.clear()
        // The app lock's key and data key go with the account (D-142); the next person's sign-in makes new ones.
        lock.turnOff()
        offline.clear()
        checkouts.clear()
        // Empties cache/sign-view/ (a document to sign, API 26 to 29) with the rest of the cache (D-097).
        context.cacheDir.deleteRecursively()
        java.io.File(context.noBackupFilesDir, "downloads").deleteRecursively()
        if (personId != null) forgetChild(personId)
    }

    /** The last child chosen (a one-way hash, docs/SECURITY.md), under the person's hashed key in the app's settings. */
    private fun forgetChild(personId: String) {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
            .remove(com.starucation.app.ui.displaySizeKey("user:$personId") + ".child").apply()
    }

    /**
     * The platform refused this account mid-session for good (403 `student_web_only`, contract step pupil): the token
     * and the offline copy are wiped here and the token is not sent again, not even to sign out.
     */
    override fun dropRefusedSession(personId: String?) = wipeAccount(personId)

    /**
     * Retries a sign-out that could not reach the platform. Called once, at app start; a sign-in waits for it (D-139):
     * [signOutGate] counted it from the start and is released when the retry ends, or at once when there is none.
     */
    fun retryPendingSignOut() {
        var started = false
        try {
            val tokens = pending.tokens()
            if (tokens.isEmpty()) return
            // Each is dropped when it worked or the token is already invalid.
            scope.launch { try { tokens.forEach { signOutSteps.retry(it) } } finally { signOutGate.done() } }
            started = true
        } finally {
            if (!started) signOutGate.done()
        }
    }

    /** Held by the wipe and by every offline-copy call (SEC-6). */
    private val accountLock = java.util.concurrent.locks.ReentrantLock()

    // ---- push -------------------------------------------------------------------
    // None until the owner approves a push service near the store release (D-061). Notifications and Today
    // refresh when the app opens and on pull to refresh. The device registration call stays in the API client.

    companion object {
        private const val PENDING = PendingStore.ENTRY
        private const val SESSIONS = "sessions"
        /** Beside a sealed session: its role and expiry only, so a locked start can draw the lock (D-142). */
        private const val LOCK_INFO = "lock-info"
        private const val APP_LOCK = "appLock"

        /** The token of a saved session, and nothing else of it; for a refused session store only (D-139). */
        private fun sessionTokens(text: String): List<String> = listOfNotNull(parseObject(text).strOrNull("token"))

        /** The platform's signed app config. */
        const val CONFIG_PATH = "/api/public/app-config"
        private const val EXPIRED_TRY_KEY = "expiredTryAt"
    }
}

/** A saved session as [AppGraph.saveSession] wrote it, or null when it is not of that shape. */
private fun parseSavedSession(text: String, host: ApiHost): SchoolSession? = try {
    val j = parseObject(text)
    val me = j.obj("me")
    Role.fromWire(me.str("role"))?.let { role ->
        SchoolSession(
            host = host,
            token = j.str("token"),
            expiresAtMillis = j.long("expiresAtMillis"),
            me = Me(me.str("id"), me.str("name"), role, me.str("schoolName"), me.strOrNull("expiresAt")),
        )
    }
} catch (ignored: JsonShapeException) { null }

/**
 * The saved session in [store], or null (D-139). A store that cannot be read now (the Keystore failing, D-129) throws to
 * the start, which asks to sign in again, and nothing is swept. A session removed with a refused key throws
 * [SecureStore.Unavailable] (sign in again). Only none saved, one of the wrong shape ([parse] gives null) or an expired
 * one runs [sweep]: what a 401 left goes once too old.
 */
internal fun savedSessionIn(
    store: SecureStore,
    entry: String,
    parse: (String) -> SchoolSession?,
    nowMillis: Long,
    sweep: () -> Unit,
): SchoolSession? {
    val session = store.read(entry)?.let(parse)
    if (session == null && store.droppedEntries) throw SecureStore.Unavailable()
    if (session == null || session.isExpired(nowMillis)) sweep()
    return session
}

/** The offline copy of a store that cannot be used (D-139): nothing is read or kept. */
private object NoOfflineCopy : OfflineStore {
    override fun read(name: String): String? = null
    override fun write(name: String, value: String) = Unit
    override fun clear() = Unit
}
