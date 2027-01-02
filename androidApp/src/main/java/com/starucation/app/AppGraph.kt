package com.starucation.app

import com.starucation.core.session.AccountRefusals
import com.starucation.core.session.AppServices
import com.starucation.core.session.SchoolLearning
import com.starucation.core.session.SessionEnd
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.stableHash
import android.content.Context
import com.starucation.app.platform.EncryptedDemoProgressStore
import com.starucation.app.platform.ExposedEntry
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
import com.starucation.core.json.parseObject
import com.starucation.core.json.strOrNull
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.ktor.KtorTransport
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.parseSavedSession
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
class AppGraph internal constructor(
    private val context: Context,
    /** The app lock's key; tests give a software one, as Robolectric has no Keystore. */
    lockKeys: com.starucation.app.platform.LockKeys = com.starucation.app.platform.AndroidLockKeys(context),
    /** The app lock layer's random; tests give one that fails, to reach a seal's failure (D-249 MED-1). */
    lockRandom: java.security.SecureRandom = java.security.SecureRandom(),
    /** The bundled demo dataset's text; null reads the app's asset. Tests give one that does not parse (D-326). */
    private val bundledDemoText: (() -> String)? = null,
    /** Opens each secure store; tests give one with a software key, as Robolectric has no Keystore. */
    storeFor: (name: String, exposed: ExposedEntry?) -> SecureStore,
) : AppServices {
    constructor(context: Context) : this(context, storeFor = { name, exposed -> SecureStore(context, name, exposed) })

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val transport = KtorTransport(OkHttp)
    override val host: ApiHost = ApiHost.forBuild(devBuild = BuildConfig.DEBUG, devOrigin = BuildConfig.DEV_HOST)

    // The session and pending sign-out stores hold platform tokens: if their key is refused, the tokens in them are
    // ended on the platform, not trusted (D-139).
    private val sessionStore = storeFor("session", ExposedEntry(SESSIONS, ::sessionTokens) { exposedEnding.keep(it, from = null) })
    private val demoStore = storeFor("demo", null)
    /** Two slots; a slot that refused its key hands its tokens to the other and is made again when written (D-139). */
    private val pending: PendingStore = PendingStore { slot ->
        storeFor(slot, ExposedEntry(PENDING, PendingSignOuts::decode) { exposedEnding.keep(it, from = slot) })
    }
    private val offline = storeFor("offline", null)
    private val checkouts = storeFor("checkout", null)

    /** Held by the wipe and by every offline-copy call (SEC-6). */
    private val accountLock = java.util.concurrent.locks.ReentrantLock()

    /** For tests: whether a thread waits for the account lock (D-403, R3's L1), so a race test sees the lock itself. */
    internal val accountLockQueuedForTest: (Thread) -> Boolean = accountLock::hasQueuedThread

    /** Session saves and the wipes that end a session, under [accountLock]: nothing wiped is saved again (D-152). */
    private val saves = SessionSaves(accountLock)

    /** The app lock bound to a key (MASVS-GAP-7, D-142): seals the session and the offline copy while it is on. */
    override val sessionLock = AppLockStores(
        context, sessionStore, offline, checkouts, accountLock, saves, storeFor("lock", null),
        { wipeAccountFiles() }, { entries -> com.starucation.app.platform.LockLayer(lockKeys, entries, lockRandom) },
    )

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
        /** Its demo dataset, or none, worked out once (#271 review low: none is remembered too). */
        val demo = DemoOnce()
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

    /** The copy bundled with this release, or null when it cannot be read or does not parse (D-326: never a crash). */
    private val bundledDemo: DemoDataset? by lazy {
        demoFrom(null) { bundledDemoText?.invoke() ?: context.assets.open("demo-v1.json").bufferedReader().use { it.readText() } }
    }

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

    /**
     * Newest valid demo data: the verified update's copy if any, otherwise the copy bundled with this release; null
     * when neither parses, and then the demo is not offered (D-326), as on iOS (D-345).
     */
    private val demoOrNull: DemoDataset?
        get() {
            val v = verified()
            return v.demo.get { demoFrom(v.usable?.demoText) { null } ?: bundledDemo }
        }

    /** Whether the demo can be offered: some dataset parses. */
    val offersDemo: Boolean get() = demoOrNull != null

    /** Reached only when [offersDemo] (the model opens the demo only when the platform offers it). */
    override fun demoDataset(): DemoDataset = checkNotNull(demoOrNull) { "no demo dataset parses" }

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
    /** A no-op seam for tests: runs between a read's open of the session and its count (re-check HIGH 2). */
    @Volatile internal var afterOpenForTest: (() -> Unit)? = null

    override fun savedSession(): SchoolSession? {
        // A session sealed under the app lock opens only while the lock is open (D-142); the start asks lockedSession() first.
        val open: (String) -> SchoolSession? = { raw ->
            sessionLock.sessionFromStore(raw)?.let { parseSavedSession(it, host) }
        }
        // A whole-store wipe while this reads ends the token it read (re-check HIGH 2): taken before the open.
        val wipesAt = saves.wipes
        val session = savedSessionIn(sessionStore, SESSIONS, open, System.currentTimeMillis()) { sweepStaleAccountData() }
        afterOpenForTest?.invoke()
        session?.let { saves.noteRead(it.token, wipesAt) }
        // Counted in this generation, so a wipe of it (a 401, a sign-out) stops any later save of it (D-152).
        // A session that learnt its school in the last run (D-199) moves to its (school, id) keys now, at the start:
        // the settings first, while the lock choice's owner still says whose the earlier ones were.
        // A read claims only while the store still holds its session (D-229 RV-1): a wipe since claims nothing.
        session?.let { accountLock.withLock { if (claimable(it.token)) claimAccount(it) } }
        // The lock choice is claimed under the account lock, as every save's claim is, so a wipe never runs half way
        // through it (D-214, the D-209 re-verifier's low).
        // Only while the token is live, checked under the account lock with the wipes (D-229 RV-1).
        session?.let {
            accountLock.withLock {
                if (claimable(it.token)) {
                    sessionLock.claimChoiceAtStart(it)
                    // A session saved before its key was kept beside it gets one at its first read (D-230 review H2).
                    if (runCatching { sessionStore.read(AppLockStores.SESSION_KEY) }.getOrNull() == null) {
                        val key = com.starucation.core.session.Refusals.tokenKey(it.token)
                        // Kept in memory whether or not the write lands: a key-less lock's own key (re-check HIGH 1 (i)).
                        sessionLock.learntKey = key
                        runCatching { sessionStore.write(AppLockStores.SESSION_KEY, key) }
                    }
                }
            }
        }
        // Off the main thread at the start: a session saved before the lock was bound to a key (or before the choice
        // changed) is sealed, or opened, to match the lock now (D-142).
        // Only while the store still holds it (review F5): a whole-store wipe inside this read is never written back.
        // The sealed flag is read and set with the store under the account lock, as every save sets it (D-403): a save
        // that lands while this start reads is never undone by what the read saw before it. A read that throws (a busy
        // Keystore) answers sealed, the protective answer at each of the model's callers (R3's M1 on D-403): the session
        // was just read, so it is written, and a session in the clear has the layer off; none kept stays not sealed.
        accountLock.withLock {
            if (session != null && claimable(session.token)) sessionLock.resealIfNeeded(session, ::saveSession)
            sessionLock.savedSealed =
                runCatching { sessionStore.read(SESSIONS)?.let(sessionLock.lock::isSealed) == true }.getOrDefault(true)
        }
        return session
    }

    override fun saveSession(s: SchoolSession) {
        val text = buildJsonObject {
            put("token", s.token)
            put("expiresAtMillis", s.expiresAtMillis)
            put("me", buildJsonObject {
                put("id", s.me.id); put("name", s.me.name); put("role", s.me.role.wire)
                put("schoolName", s.me.schoolName); s.me.expiresAt?.let { put("expiresAt", it) }
                (s.me.schoolId ?: learnt?.takeIf { it.first == s.token }?.second)?.let { put("schoolId", it) }
            })
        }.toString()
        // A store that refused an unprotected key (D-139) saves nothing: the session lives in memory only for this run,
        // and the next start asks to sign in again.
        // Under the account lock with the wipes: a save for a session already wiped (the lock switch's save landing
        // just after a sign-out, D-144) writes nothing (D-152).
        saves.save(s.token) {
            claimAccount(s)
            try {
                val stored = sessionLock.sessionForStore(s, text)
                val key = com.starucation.core.session.Refusals.tokenKey(s.token)
                // A session saved before its key was kept beside it is read for its token, where it opens (the
                // re-verifier's low: the tell then also comes for a session saved by an earlier build).
                val earlierKey = runCatching { sessionStore.read(AppLockStores.SESSION_KEY) }.getOrNull()
                    ?: runCatching {
                        sessionStore.read(SESSIONS)?.let(sessionLock::sessionFromStore)?.let { parseSavedSession(it, host)?.token }
                    }.getOrNull()?.let(com.starucation.core.session.Refusals::tokenKey)
                // The earlier session goes first, then its key, then the new key, then the session (re-check L1): an end at
                // any step leaves the earlier session with its key, a key alone (no session), nothing, or the new session
                // with its key; never a session beside the wrong key, nor one without its key.
                sessionStore.delete(SESSIONS)
                // No session is kept now: a write below that fails leaves none sealed, so a lock never drops the only copy
                // of this session from memory (E2, R3's M2 on D-403); the flag is set again once the write lands.
                sessionLock.savedSealed = false
                sessionStore.delete(AppLockStores.SESSION_KEY)
                // The earlier token's session is gone: its windows are told now, even if a write below fails.
                if (earlierKey != null && earlierKey != key) sessionLock.noteSessionEnd(earlierKey, SessionEnd.Cause.ENDED)
                sessionStore.write(AppLockStores.SESSION_KEY, key)
                sessionStore.write(SESSIONS, stored)
                // Another token's session was saved here (a fresh sign-in, a password change's new session): it is no
                // longer the saved one, so a window still showing it leaves it, or, on its lock, signs in again at its
                // unlock with nothing wiped (D-230, the liaison's early read and the re-verifier's medium).
                // Only a sealed session that was really written can be dropped from memory at a lock (E2).
                sessionLock.savedSealed = sessionLock.lock.isSealed(stored)
            } catch (ignored: SecureStore.Unavailable) {
            } catch (ignored: java.security.GeneralSecurityException) {
                // The lock's key failed while sealing, or a seal failed after a new key (`LockLayer.SealFailed`, D-249
                // MED-1): nothing is written; the session lives in memory for this run, under the lock.
            }
        }
    }

    /**
     * The school a running session learnt from `GET /me` (D-199): the token and the school's id. Saved with that session
     * from then on, so the next start (or the next unlock, which reads the saved session again and rebuilds the shell)
     * uses the (school, id) keys; until then the open screens keep the keys they opened with.
     */
    @Volatile private var learnt: Pair<String, String>? = null

    override val schoolLearning = SchoolLearning { s, schoolId ->
        if (s.me.schoolId != null || schoolId.isEmpty()) return@SchoolLearning
        accountLock.withLock {
            // Only over this same session as stored: never over a newer one (a password change's) saved meanwhile, nor
            // while it is sealed and locked (the next start's answer tries again).
            val stored = runCatching { sessionStore.read(SESSIONS)?.let(sessionLock::sessionFromStore)?.let { parseSavedSession(it, host) } }.getOrNull()
            if (stored?.token != s.token || stored.me.id != s.me.id) return@withLock
            learnt = s.token to schoolId
            saveSession(s)
        }
    }

    /**
     * What the phone kept for this account under its earlier key moves to (school, id) or goes, at once (D-199): the
     * settings in [AccountKeys], and the offline copy and checkouts the earlier key owns, which are removed (never
     * moved: the earlier key may have been another school's account). Under the account lock with the wipes.
     */
    private fun claimAccount(s: SchoolSession) = accountLock.withLock {
        // Only for a live token (D-229 RV-1): a save's token is counted live under this lock by its save; a read checks
        // more (the store still holding its session, `claimable`) before it calls this.
        if (!AccountScope.isScoped(s) || !saves.live(s.token)) return@withLock
        runCatching { AccountKeys.claim(context.getSharedPreferences("ui", Context.MODE_PRIVATE), s) }
        val earlier = stableHash(AccountScope.earlierOwner(s))
        runCatching { if (offline.read("owner") == earlier) offline.clear() }
        runCatching { if (checkouts.read("owner") == earlier) checkouts.clear() }
    }

    /**
     * The offline copy for this account (prompt section 18): encrypted, one account at a time. Signing in as
     * someone else, or to another school, wipes the copy left by the previous account first.
     */
    override fun offlineStore(s: SchoolSession): OfflineStore {
        val owner = stableHash(AccountScope.owner(s))
        try {
            // Under the account lock with the wipes, and only for a live token (D-229 RV-1): a read whose session was
            // wiped since never claims the copy for the wiped account.
            accountLock.withLock {
                if (!claimable(s.token)) return NoOfflineCopy
                if (offline.read("owner") != owner) {
                    offline.clear()
                    offline.write("owner", owner)
                }
            }
        } catch (ignored: SecureStore.Unavailable) {
            // The store refused an unprotected key (D-139): no offline copy this run, reading needs the network.
            return NoOfflineCopy
        }
        // Every read and write checks the owner again, as checkouts do (SEC-6): an answer that lands after sign-out
        // (owner gone) or after another account signed in writes nothing and reads nothing.
        return object : OfflineStore {
            // One lock with the wipe, so a write can never land between the owner check and a sign-out's clear.
            private fun mine() = saves.live(s.token) && offline.read("owner") == owner
            // With the app lock on, each copy is sealed under its key too (D-142): unreadable and not written while locked.
            override fun read(name: String) = accountLock.withLock {
                if (mine()) offline.read("copy:$name")?.let { raw -> sessionLock.copyFromStore("copy:$name", raw) } else null
            }
            override fun write(name: String, value: String) = accountLock.withLock {
                val sealed = sessionLock.copyToStore("copy:$name", value)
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
        val owner = stableHash(AccountScope.owner(s))
        accountLock.withLock {
            // Only for a live token (D-229 RV-1), as every later call checks.
            if (!claimable(s.token)) return@runCatching CheckoutMemory.None
            if (checkouts.read("owner") != owner) {
                checkouts.clear()
                checkouts.write("owner", owner)
            }
        }
        // Every call checks again, under the account lock with the wipes (D-154): the owner (gone after sign-out, another
        // after someone else's sign-in) and this session's generation (D-152), so a late answer for a session already
        // wiped reads and writes nothing, even after the same person signs in again. With the app lock on, the checkouts
        // are sealed under its key like the offline copy: not written or read while locked.
        object : CheckoutMemory {
            private fun mine() = saves.live(s.token) && checkouts.read("owner") == owner
            override fun load() = accountLock.withLock { if (mine()) sessionLock.readCheckouts() else null }
            override fun save(text: String) = accountLock.withLock { if (mine()) sessionLock.writeCheckouts(text) }
            override fun clear() = accountLock.withLock { if (mine()) checkouts.delete(HELD) }
        }
    }.getOrDefault(CheckoutMemory.None)

    /** The last child chosen in [s]'s shell: written only while [s] was not wiped (D-205). */
    val childMemory: (SchoolSession) -> com.starucation.core.state.ChildMemory = { s ->
        SessionChildMemory(
            context.getSharedPreferences("ui", Context.MODE_PRIVATE), accountLock, { saves.live(s.token) },
            com.starucation.app.ui.displaySizeKey("user:" + AccountScope.person(s)) + ".child",
        )
    }

    /** The offline copy and checkouts a 401 left behind go once too old (D-139); a store that cannot be opened is skipped. */
    private fun sweepStaleAccountData() = accountLock.withLock {
        @Suppress("TooGenericExceptionCaught")
        try {
            StaleAccountData.sweep(offline, checkouts, System.currentTimeMillis(), sessionLock.lock::isSealed)
        } catch (ignored: Exception) { }
    }

    /**
     * Any 401 (or an expiry) for [token]: the token is no longer valid; remove the saved session (drafts are stored
     * separately and kept), only when it is that token's (D-230). [token]'s saves end either way.
     */
    override fun clearSession(token: String) = saves.wipeToken(token) {
        // A late 401 for an older token (another window signed in again, or changed the password, since) leaves the newer
        // session saved, sealed and its key open: it is not this token's.
        if (!savedIsFor(sessionStore, sessionLock, host, token)) return@wipeToken
        // A photo being taken goes first (D-155): the person may not be the one who signs in next.
        com.starucation.app.platform.AndroidScratchFiles.wipe(context)
        // The cleared session is never saved again, not even by a save already on its way (D-152).
        sessionStore.delete(SESSIONS)
        sessionStore.delete(AppLockStores.SESSION_KEY)
        // No session to lock: the lock's data key leaves memory with it (E2). The same person's next sign-in makes a new
        // one, and the offline copy sealed under this one goes then.
        sessionLock.sessionGone()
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
        wipe = { person -> wipeAccount(person?.let(AccountKeys::account), SessionEnd.Cause.SIGNED_OUT) },
        unregisterDevice = { token -> api().unregisterDevice(token) },
        endSessions = { token -> api().signOut(token) },
    )

    /**
     * Under the account lock: an owner may be claimed for [token]'s session only while its token is live and the store
     * still holds that session (D-229 RV-1, the re-verifier's medium): a wipe ends only the tokens it counted, so a read
     * whose token was never counted (a window that started on its lock) is caught by the session being gone from disk.
     */
    private val claimable: (String) -> Boolean = { token -> saves.live(token) && holdsToken(sessionStore, sessionLock, host, token) }

    /** Everything the app keeps for one account on the phone: session, offline copy, checkouts, cache, downloads, child. */
    // A save on its way for the wiped session writes nothing after this (D-152).
    private fun wipeAccount(account: String?, cause: SessionEnd.Cause = SessionEnd.Cause.REFUSED) = saves.wipe {
        // Each step is tried even when one before it fails, as at the lock's own wipe (D-219, review round 2).
        try { sessionStore.clear() } finally {
            // The app lock's key and data key go with the account (D-142); the next person's sign-in makes new ones.
            try { sessionLock.forget() } finally {
                try { offline.clear() } finally {
                    try { wipeAccountFiles() } finally {
                        if (account != null) AccountKeys.forgetChildOf(context.getSharedPreferences("ui", Context.MODE_PRIVATE), account)
                    }
                }
            }
        }
        // Every account's data is gone: no refusal waits for a wipe now (D-219). Only when every step above ran.
        RefusedMark.settle(context.getSharedPreferences("ui", Context.MODE_PRIVATE))
        // Every window on a token this ended leaves, as for its cause (the store-wide end, D-230 review H1 (c)).
        sessionLock.noteSessionEnd(SessionEnd.WIPED, cause, account = account)
    }

    /**
     * The account's checkouts, cache and downloads: gone at sign-out and, since nothing of a sealed session can be read
     * to know whose they are, when the lock's key is gone or the person chooses to sign in again at the lock (D-153).
     * Pending sign-outs and the demo's progress stay. Each part is tried even when one before it fails.
     */
    private val wipeAccountFiles: () -> Unit = {
        accountLock.withLock {
            runCatching { checkouts.clear() }
            // Empties cache/sign-view/ (a document to sign, API 26 to 29) with the rest of the cache (D-097).
            context.cacheDir.deleteRecursively()
            java.io.File(context.noBackupFilesDir, "downloads").deleteRecursively()
            com.starucation.app.platform.AndroidScratchFiles.wipe(context) // photos being taken (D-155)
        }
    }

    /**
     * The platform refused this account mid-session for good (403 `student_web_only`, contract step pupil): the token
     * and the offline copy are wiped here and the token is not sent again, not even to sign out.
     */
    override fun dropRefusedSession(person: String?) = wipeAccount(person?.let(AccountKeys::account))

    override val accountRefusals = object : AccountRefusals {
        override fun drop(account: String?) = wipeAccount(account)

        /** Under the account lock with the wipes, as every last-child read and write (D-205). */
        override fun forgetChild(account: String) = accountLock.withLock {
            AccountKeys.forgetChildOf(context.getSharedPreferences("ui", Context.MODE_PRIVATE), account)
            RefusedMark.settle(context.getSharedPreferences("ui", Context.MODE_PRIVATE), account)
        }

        // Written on the main thread before the refusal's screen, as the lock's own flag is (D-219): a few bytes.
        override fun mark(account: String, vararg others: String?) =
            RefusedMark.mark(context.getSharedPreferences("ui", Context.MODE_PRIVATE), account, *others)

        override fun marks(): List<List<String>> = RefusedMark.marks(context.getSharedPreferences("ui", Context.MODE_PRIVATE))
    }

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


    // ---- push -------------------------------------------------------------------
    // None until the owner approves a push service near the store release (D-061). Notifications and Today
    // refresh when the app opens and on pull to refresh. The device registration call stays in the API client.

    companion object {
        private const val PENDING = PendingStore.ENTRY
        private const val SESSIONS = AppLockStores.SESSIONS
        private const val HELD = AppLockStores.HELD

        /** The token of a saved session, and nothing else of it; for a refused session store only (D-139). */
        private fun sessionTokens(text: String): List<String> = listOfNotNull(parseObject(text).strOrNull("token"))

        /** The platform's signed app config. */
        const val CONFIG_PATH = "/api/public/app-config"
        private const val EXPIRED_TRY_KEY = "expiredTryAt"
    }
}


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

/**
 * Whether the saved session is [token]'s, by the one-way key beside it (D-230). A session saved before that key
 * existed is read in the clear when it can be; a sealed one with no key counts as [token]'s, so it is cleared as
 * before (the next save writes its key).
 */
private fun savedIsFor(sessionStore: SecureStore, sessionLock: AppLockStores, host: ApiHost, token: String): Boolean {
    val key = runCatching { sessionStore.read(AppLockStores.SESSION_KEY) }.getOrNull()
    if (key != null) return key == com.starucation.core.session.Refusals.tokenKey(token)
    val raw = runCatching { sessionStore.read(AppLockStores.SESSIONS) }.getOrNull() ?: return true
    if (sessionLock.lock.isSealed(raw)) return true
    return runCatching { parseSavedSession(raw, host)?.token }.getOrNull()?.let { it == token } ?: true
}

/**
 * Whether the saved session on disk is [token]'s (D-229 RV-1): by the one-way key beside it; with no key, a session in the
 * clear is read for its token, a sealed one counts as [token]'s (saved before the key existed); no session, none.
 */
private fun holdsToken(sessionStore: SecureStore, sessionLock: AppLockStores, host: ApiHost, token: String): Boolean {
    val key = runCatching { sessionStore.read(AppLockStores.SESSION_KEY) }.getOrNull()
    if (key != null) return key == com.starucation.core.session.Refusals.tokenKey(token)
    val raw = runCatching { sessionStore.read(AppLockStores.SESSIONS) }.getOrNull() ?: return false
    if (sessionLock.lock.isSealed(raw)) return true
    return runCatching { parseSavedSession(raw, host)?.token }.getOrNull() == token
}

/**
 * A verified config's demo dataset, worked out once, "none" included (#271 review, R3's low): with no dataset that
 * parses, a signed demo that fails to parse is not parsed again on every read on the main thread. Two first reads at
 * once may both work it out; both give the same answer, and the second is kept.
 */
internal class DemoOnce {
    @Volatile private var tried = false
    @Volatile private var kept: DemoDataset? = null

    fun get(work: () -> DemoDataset?): DemoDataset? {
        if (tried) return kept
        return work().also { kept = it; tried = true }
    }
}

/**
 * D-326: a demo dataset from [signed] (a verified update's text) or else from [fallback], or null. Any failure to read
 * or parse either is a missing dataset, never a crash: a signed config may replace the dataset, and one that does
 * not parse fails closed.
 */
internal fun demoFrom(signed: String?, fallback: () -> String?): DemoDataset? =
    signed?.let { text -> datasetOrNull { DemoDataset.parse(text) } }
        ?: datasetOrNull { fallback()?.let { DemoDataset.parse(it) } }

/**
 * [read]'s dataset, or null when reading or parsing throws an [Exception] (#271 review A-L1). An [Error] (out of memory,
 * a stack overflow, a class not found) is no missing dataset: it still crashes, so it is never hidden as "no demo".
 */
private inline fun datasetOrNull(read: () -> DemoDataset?): DemoDataset? =
    try {
        read()
    } catch (ignored: Exception) {
        null
    }

