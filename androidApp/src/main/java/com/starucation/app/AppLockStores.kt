package com.starucation.app

import com.starucation.core.session.KeyWindows
import com.starucation.core.session.LockedSession
import com.starucation.core.session.SessionEnd
import com.starucation.core.session.SessionLock
import com.starucation.core.session.WindowTells
import android.content.Context
import com.starucation.app.platform.AndroidLockKeys
import com.starucation.app.platform.LockEntries
import com.starucation.app.platform.LockLayer
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SessionSeal
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The app lock bound to a key, over the app's stores (MASVS-GAP-7, D-142): with the lock on, the saved session and the
 * offline copy are sealed under a data key that only the person's unlock opens ([LockLayer]). The graph's session and
 * offline-copy calls go through here; the ViewModel uses it as its [SessionLock].
 */
class AppLockStores internal constructor(
    private val context: Context,
    private val sessionStore: SecureStore,
    private val offline: SecureStore,
    /** The account's open card checkouts (D-113): sealed like the offline copy while the lock is on (D-154). */
    private val checkouts: SecureStore,
    /** The graph's account lock: held by the wipe and by every offline-copy call (SEC-6). */
    private val accountLock: ReentrantLock,
    /** The graph's session saves and wipes, under [accountLock] (D-152). */
    private val saves: SessionSaves,
    /** Where the lock's wrapped data key is kept (the existing secure storage). */
    private val lockStore: SecureStore = SecureStore(context, "lock"),
    /** The account's checkouts, cache and downloads, wiped as sign-out wipes them (D-153). */
    private val wipeAccountFiles: () -> Unit,
    /**
     * Makes the lock layer over its entries: with the app lock's Keystore key and a secure random. Tests give a software
     * key with the same contract, and a random that fails to reach a seal's failure (D-249 MED-1).
     */
    newLayer: (LockEntries) -> LockLayer = { LockLayer(AndroidLockKeys(context), it) },
    // What a window tells the others: one for the process, as the key is (D-227, D-230).
) : SessionLock, WindowTells by ProcessWindowTells() {
    private val uiPrefs by lazy { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }

    /** With the lock on, the session and the offline copy are sealed under a key only the person's unlock opens. */
    val lock = newLayer(object : LockEntries {
        override fun read(name: String) = lockStore.read(name)
        override fun write(name: String, value: String) = lockStore.write(name, value)
        override fun delete(name: String) = lockStore.delete(name)
    })

    /** The open card checkouts, carried across a change of the lock's data key (D-154). */
    private val heldCheckouts = object : SessionSeal.Carried {
        override val name = CHECKOUT_HELD

        override fun takeOut(): String? =
            runCatching { checkouts.read(HELD)?.let { copyFromStore(CHECKOUT_HELD, it) } }.getOrNull()

        override fun putBack(plain: String?) {
            runCatching {
                val stored = plain?.let { copyToStore(CHECKOUT_HELD, it) }
                if (stored != null) checkouts.write(HELD, stored) else checkouts.delete(HELD)
            }
        }

        override fun putBackSealed(sealed: String?) {
            runCatching { if (sealed != null) checkouts.write(HELD, sealed) else checkouts.delete(HELD) }
        }
    }

    private val seal = SessionSeal(lock, heldCheckouts) { clearOfflineCopy() }

    /** True when the phone has a screen lock: without one, the app lock cannot ask for anything and stays off. */
    fun deviceSecure(): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true

    /** The person's choice, or the default by role (D-010): on for staff, off for guardians and pupils; never without a screen lock. */
    fun lockOn(role: Role): Boolean =
        deviceSecure() && uiPrefs.getBoolean(APP_LOCK, role != Role.GUARDIAN && role != Role.STUDENT)

    fun setLockChoice(on: Boolean) {
        uiPrefs.edit().putBoolean(APP_LOCK, on).commit()
        // Turned off: a lock before the save that opens the session again keeps the screen-only lock (E2).
        if (!on) savedSealed = false
    }

    /**
     * The choice goes with the account (D-157): whoever signs in next gets their role's default (D-010), not the last
     * person's choice. A 401 keeps it, for the same person signing in again.
     */
    private fun forgetChoice() = uiPrefs.edit().remove(APP_LOCK).remove(APP_LOCK_OWNER).remove(APP_LOCK_EARLIER).commit()

    /**
     * The choice belongs to the person whose session was last saved (D-157): another person's save removes it first, so
     * after a 401 or an expiry (which keep it for the same person) the next person still gets their role's default.
     * Only a one-way hash of the school and person is kept beside it, as for the display size (D-056).
     */
    private fun claimChoice(session: SchoolSession) {
        val owner = AccountKeys.lockOwner(session)
        val stored = uiPrefs.getString(APP_LOCK_OWNER, null)
        val scoped = AccountScope.isScoped(session)
        // A scoped owner keeps its earlier key's hash beside it (D-209), for a server that later answers without the
        // school; written here too for a choice claimed before that.
        val earlier = if (scoped) AccountKeys.earlierLockOwner(session) else null
        if (stored == owner) {
            if (earlier != null && uiPrefs.getString(APP_LOCK_EARLIER, null) != earlier) {
                uiPrefs.edit().putString(APP_LOCK_EARLIER, earlier).commit()
            }
            return
        }
        // A choice kept under the account's earlier key (host, id, school name) moves to its (school, id) key only when
        // it is "on" (D-199): the earlier key may have been another school's account with the same id and school name,
        // and inheriting their "off" would weaken this account's lock. Anything else gives the role's default.
        // Back the other way too (D-209): a server rolled back to answers without the school gives the account its
        // earlier key again, and an "on" kept under the (school, id) key whose earlier key that is comes back with it.
        val on = uiPrefs.getBoolean(APP_LOCK, false)
        val carried = on && if (scoped) stored == earlier else stored != null && uiPrefs.getString(APP_LOCK_EARLIER, null) == owner
        uiPrefs.edit().apply {
            if (!carried) remove(APP_LOCK)
            if (earlier != null) putString(APP_LOCK_EARLIER, earlier) else remove(APP_LOCK_EARLIER)
        }.putString(APP_LOCK_OWNER, owner).commit()
    }

    /**
     * At a start: a choice made before D-157 has no owner, and may have been inherited from someone else, so it goes and
     * the person whose session is read gets their role's default (the start's reseal then matches it).
     */
    fun claimChoiceAtStart(session: SchoolSession) {
        val stored = uiPrefs.getString(APP_LOCK_OWNER, null)
        // A session that learnt its school in the last run moves its choice now (D-199).
        if (stored == null || (AccountScope.isScoped(session) && stored == AccountKeys.earlierLockOwner(session))) claimChoice(session)
        // A (school, id) owner claimed before D-209 keeps its earlier key's hash from this start on, not only from its
        // next save, so a rollback before any save still finds it.
        else if (stored == AccountKeys.lockOwner(session)) claimChoice(session)
    }

    /** Whether the saved session on disk is sealed: set when it is read at the start and at each save (E2). */
    @Volatile internal var savedSealed = false

    /**
     * The saved session is gone (a 401, an expired session): the data key leaves memory too (E2). No lock is told: nothing
     * sealed is left to lock, and locking a window would make its unlock find no session and wipe what sign-out wipes.
     * The other windows showing that session are told its end instead ([sessionEnds], D-230), after the clear.
     */
    fun sessionGone() {
        savedSealed = false
        lock.close()
    }

    // Read on the main thread at a lock: true only when a sealed session was really saved and the layer is on, so a
    // session that could not be written (a refused store, D-139) keeps the screen-only lock instead of being lost (E2).
    override fun sealsSession(): Boolean = savedSealed && runCatching { lock.active() }.getOrDefault(false)

    override fun sessionLive(token: String): Boolean = saves.live(token)

    override val wipes: Int get() = saves.wipes

    override fun prepareLock() { runCatching { if (deviceSecure()) lock.prepare() } }

    // Every close tells the windows (D-230): a lock's, a stale unlock's (D-217) and a password change's saved under the
    // lock (E2). A window still showing the sealed session then locks too (D-227); the window that closed is on its lock.
    override fun closeLock() {
        lock.close()
        noteWindowLock()
    }

    override val closes: Int get() = lock.closes

    override val windows: KeyWindows = ProcessWindows(lock::isOpen, ::closeLock)

    // Under the account lock (re-check HIGH 1 (iii)): never the earlier session paired with a save's new key.
    override fun lockedSession(): LockedSession? = accountLock.withLock {
        val raw = runCatching { sessionStore.read(SESSIONS) }.getOrNull() ?: return@withLock null
        if (!lock.isSealed(raw) || lock.isOpen()) return@withLock null
        val info = runCatching { sessionStore.read(LOCK_INFO) }.getOrNull()?.split('|')
        val role = info?.getOrNull(0)?.let { w -> Role.entries.firstOrNull { it.wire == w } }
        // No readable expiry: treated as expired, so the person signs in again rather than meeting a lock that never ends.
        val expires = info?.getOrNull(1)?.toLongOrNull() ?: 0L
        // Its token's one-way key, so a window that starts on its lock matches an end told by another (D-230).
        val tokenKey = runCatching { sessionStore.read(SESSION_KEY) }.getOrNull()
        LockedSession(role, expires, tokenKey)
    }

    @Volatile override var learntKey: String? = null

    // A save on its way for the forgotten session writes nothing after this (D-152).
    // Only while the store holds the lock's own session, or one with no key (re-check HIGH 1 (ii)).
    override fun forgetLockedSession(onlyFor: String?) = accountLock.withLock {
        forgetSession(onlyFor, runCatching { sessionStore.read(SESSION_KEY) }.getOrNull())
    }

    /**
     * [forgetLockedSession] with the key [stored] beside the session as its caller read it: forgetLockedAccount passes
     * its own read, so its rule and this one never read twice and differ (D-249 review L4).
     */
    private fun forgetSession(onlyFor: String?, stored: String?) = accountLock.withLock {
        val own = onlyFor ?: learntKey
        if (stored != null && stored != own) { own?.let(saves::endKey); return@withLock }
        saves.wipe {
            // Photos being taken go first, on every wipe (D-155); the checkouts' rule below does not apply to them.
            com.starucation.app.platform.AndroidScratchFiles.wipe(context)
            savedSealed = false
            sessionStore.delete(SESSIONS)
            sessionStore.delete(SESSION_KEY)
            sessionStore.delete(LOCK_INFO)
            clearOfflineCopy()
            // Checkouts sealed under the key that goes can never open again; ones in the clear stay for the same person.
            runCatching { checkouts.read(HELD)?.takeIf(lock::isSealed)?.let { checkouts.delete(HELD) } }
            lock.turnOff()
            // Every window whose shown token this ended leaves it (the store-wide end, D-230 review H1 (c)).
            noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED)
        }
    }

    // The key gone, or "Sign in again instead": whoever signs in next may be someone else, so what sign-out wipes goes
    // too (checkouts, the cache with a document to sign, downloads); pending sign-outs stay (D-153). Files first, so a
    // failing store below cannot leave them.
    override fun forgetLockedAccount(onlyFor: String?) = accountLock.withLock {
        val stored = runCatching { sessionStore.read(SESSION_KEY) }.getOrNull()
        // The store holds another token's session (D-230 review H1 (b), re-check HIGH 1 (ii)): it is left; only the
        // lock's own token ends. A key-less lock's own key is the one a read learnt (i); with none, a keyed store is newer.
        val own = onlyFor ?: learntKey
        if (stored != null && stored != own) { own?.let(saves::endKey); return@withLock }
        saves.wipe {
            forgetChoice()
            runCatching { AccountKeys.forgetChildren(uiPrefs) } // whose is unknown: every last child goes (D-199)
            try { wipeAccountFiles() } finally {
                try { forgetSession(stored, stored) } finally {
                    // The whole session store, and the offline copy with its owner, as sign-out: a late answer for the
                    // account left behind then writes nothing (the owner check), sealed or not (D-153).
                    try { sessionStore.clear() } finally { offline.clear() }
                }
            }
            // Every account's data is gone: no refusal waits for a wipe now (D-219). Only when every step above ran.
            RefusedMark.settle(uiPrefs)
            // No store-wide end of its own (D-249): the forgetSession above, given this read's key as its own, always
            // wipes and tells it first, and an exception there skips this line too; a second tell only took a slot.
        }
    }

    /** The offline copy's entries go; its owner stays, so the account's open offline store keeps working (D-142). */
    private fun clearOfflineCopy() = accountLock.withLock {
        val owner = runCatching { offline.read("owner") }.getOrNull()
        offline.clear()
        owner?.let { runCatching { offline.write("owner", it) } }
    }

    /** The session as stored: sealed when the lock is on for [role]; its role and expiry beside it, nothing else. */
    fun sessionForStore(session: SchoolSession, text: String): String {
        claimChoice(session)
        val role = session.me.role
        val expiresAtMillis = session.expiresAtMillis
        val stored = seal.session(lockOn(role), SESSIONS, text)
        if (stored.sealed) sessionStore.write(LOCK_INFO, "${role.wire}|$expiresAtMillis") else sessionStore.delete(LOCK_INFO)
        return stored.text
    }

    /** The saved session's text: opened when sealed (null while locked), or as stored. */
    fun sessionFromStore(raw: String): String? = seal.sessionFromStore(SESSIONS, raw)

    /**
     * At the start, off the main thread: a session saved before the lock was bound to a key, or before the choice
     * changed, is saved again by [save] so it is sealed, or opened, to match the lock now.
     */
    @Suppress("TooGenericExceptionCaught")
    fun resealIfNeeded(session: SchoolSession, save: (SchoolSession) -> Unit) {
        try {
            val sealedNow = sessionStore.read(SESSIONS)?.let(lock::isSealed) == true
            val wanted = lockOn(session.me.role) && lock.supported()
            if (sealedNow != wanted) save(session)
            // A key made ahead at a sign-in that finished first, for a person whose lock is off, goes here (D-142).
            else if (!wanted) lock.turnOff()
        } catch (ignored: Exception) { }
    }

    fun copyToStore(name: String, value: String): String? = seal.copyToStore(name, value)

    /**
     * The open checkouts as they open now (D-154): a sealed entry only through the open key, one in the clear only with
     * the lock off. An entry left in the clear by a build before D-154 while the lock is on is sealed now and read.
     */
    fun readCheckouts(): String? = accountLock.withLock {
        val raw = checkouts.read(HELD) ?: return@withLock null
        seal.copyFromStore(CHECKOUT_HELD, raw)
            ?: raw.takeIf { !lock.isSealed(it) && lock.isOpen() }?.also { plain -> writeCheckouts(plain) }
    }

    /** Stores the open checkouts as the lock wants them now; nothing while it is locked (D-154). */
    fun writeCheckouts(text: String) = accountLock.withLock {
        seal.copyToStore(CHECKOUT_HELD, text)?.let { checkouts.write(HELD, it) }
        Unit
    }

    fun copyFromStore(name: String, raw: String): String? = seal.copyFromStore(name, raw)

    /** Sign-out: the lock's key, data key and choice go with the account; the next person's sign-in makes new ones. */
    fun forget() {
        savedSealed = false
        forgetChoice()
        lock.turnOff()
    }

    companion object {
        /** The saved session's entry name in the session store. */
        const val SESSIONS = "sessions"

        /**
         * Beside the saved session: its token's one-way key only (D-230), readable while a sealed session is not, so a
         * 401 clears the saved session only when it is that token's.
         */
        const val SESSION_KEY = "session-key"


        /** The checkouts' entry, and the name a sealed one is bound to (D-154). */
        const val HELD = "held"
        const val CHECKOUT_HELD = "checkout:held"

        /** Beside a sealed session: its role and expiry only, so a locked start can draw the lock (D-142). */
        private const val LOCK_INFO = "lock-info"
        private const val APP_LOCK = "appLock"
        private const val APP_LOCK_OWNER = "appLock.owner"
        /** Beside a (school, id) owner: the one-way hash of its earlier key, so an "on" goes back with it (D-209). */
        private const val APP_LOCK_EARLIER = "appLock.earlierOwner"
    }
}

/** The [WindowTells] of the process (D-227, D-230): the key's closes as locks, and a few ended sessions, newest last. */
internal class ProcessWindowTells : WindowTells {
    private val windowLockCount = MutableStateFlow(0)

    override val windowLocks: StateFlow<Int> = windowLockCount

    override fun noteWindowLock() = windowLockCount.update { it + 1 }

    private val ends = MutableStateFlow<List<SessionEnd>>(emptyList())

    override val sessionEnds: StateFlow<List<SessionEnd>> = ends

    // A few only (D-230): each window acts on news at once; an older end matches no session still shown. A token's
    // newest end replaces its earlier one; each store-wide end stays its own entry (re-check L4).
    override fun noteSessionEnd(tokenKey: String, cause: SessionEnd.Cause, refusal: com.starucation.core.api.Refusal?, account: String?) =
        ends.update { list ->
            val seq = (list.lastOrNull()?.seq ?: 0) + 1
            // A later 401 or expiry of the same token never weakens an earlier sign-out's or refusal's end (review
            // CC-6): its cause, refusal and account are kept.
            // Not for the store-wide end, which every wipe shares: each wipe's own cause and account stand (re-verifier).
            val earlier = list.lastOrNull { it.tokenKey == tokenKey && tokenKey != SessionEnd.WIPED }
                ?.takeIf { it.cause != SessionEnd.Cause.ENDED && cause == SessionEnd.Cause.ENDED }
            val end = earlier?.copy(seq = seq) ?: SessionEnd(seq, tokenKey, cause, refusal, account)
            (list.filter { it.tokenKey != tokenKey || tokenKey == SessionEnd.WIPED } + end).takeLast(ENDS_KEPT)
        }

    private companion object {
        /** How many ended sessions are kept for the other windows (D-230). */
        const val ENDS_KEPT = 8
    }
}

/**
 * The windows of the process (D-249), in memory only: each is its ViewModel, and nothing of the session is kept here. Lost
 * with the process, it fails closed: a new process starts with the key closed and reads the kept lock from preferences.
 * Called on the main thread, and from a save's, an unlock's or a start's end wherever it completes: synchronized.
 */
internal class ProcessWindows(private val keyOpen: () -> Boolean, private val closeKey: () -> Unit) : KeyWindows {
    private val live = LinkedHashSet<SessionLock.Window>()
    private val kept = HashSet<SessionLock.Window>()

    @Synchronized
    override fun opened(window: SessionLock.Window) { live += window }

    /**
     * A window closed for good (M1): the open key closes when no other window shows the session or has an unlock of its
     * own on its way. A kept lock of the closed window stays in preferences (its window closed at the prompt), until an
     * unlock in a window with no other kept lock lifts it.
     */
    @Synchronized
    override fun closed(window: SessionLock.Window) {
        live -= window
        kept -= window
        recheck()
    }

    /** The open key closes when no live window holds it: after a window closed, a save ended or an unlock ended. */
    @Synchronized
    override fun recheck() {
        if (keyOpen() && live.none { it.holdsKey() }) closeKey()
    }

    /** CLAIM-1: whether a kept lock is to stay in preferences, after [window]'s own is kept or lifted. */
    @Synchronized
    override fun keep(window: SessionLock.Window, on: Boolean): Boolean {
        if (on && window in live) kept += window else if (!on) kept -= window
        return on || kept.isNotEmpty()
    }
}
