package com.starucation.core.session

import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.offline.OfflineStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the app's ViewModel needs from the app graph: the platform, the saved session, the account's stores and the
 * demo. The Android app's `AppGraph` is the real one; tests give a fake, so the start, the lock and the sign-in-again paths can be tested
 * without the Keystore or the network (D-133).
 */
interface AppServices : SignOutsSettling {
    val host: ApiHost
    val demoProgress: DemoProgress
    fun api(): MobileApi
    fun updateRequiredByConfig(): Boolean
    fun demoDataset(): DemoDataset
    fun savedSession(): SchoolSession?
    fun saveSession(s: SchoolSession)
    /**
     * A 401 or an expiry for [token]: the saved session goes only when it is that token's (D-230), so a late 401 for an
     * older token (a sign-in again since, a password change in another window) never deletes or unseals a newer one.
     * [token]'s saves end either way.
     */
    fun clearSession(token: String)
    fun signOut(s: SchoolSession)
    /** [person] is [com.starucation.core.session.AccountScope.person] of the account (D-199), for its last-child key. */
    fun dropRefusedSession(person: String? = null)
    /** A refusal's account by its one-way key (D-208); by default as [dropRefusedSession] with no person. */
    val accountRefusals: AccountRefusals get() = object : AccountRefusals {
        override fun drop(account: String?) = dropRefusedSession(null)
        override fun forgetChild(account: String) = Unit
    }
    /** `GET /me` named the school of a running session saved without one (D-199): saved with it for the next start. */
    val schoolLearning: SchoolLearning get() = SchoolLearning { _, _ -> }
    fun offlineStore(s: SchoolSession): OfflineStore
    fun checkoutMemory(s: SchoolSession): CheckoutMemory

    /** The app lock bound to a key (MASVS-GAP-7, D-142); none by default. */
    val sessionLock: SessionLock get() = SessionLock.None
}

/** What a refusal for good does to an account named by its one-way key ([AccountKeyHashes.account], D-208). */
interface AccountRefusals {
    /** As [AppServices.dropRefusedSession], for [account]; null for none known (no last child goes, as whose is unknown). */
    fun drop(account: String?)

    /** Only [account]'s last child goes: a refusal for an earlier account while another is in. */
    fun forgetChild(account: String)

    /**
     * On disk until [drop] or [forgetChild] for [account] has run, so a process end cannot skip the wipe (D-219).
     * [others] are the same account's other keys (its key from before it learnt its school, the key its token was noted
     * under since): matched too. Null ones are left out; one write for all (D-226).
     */
    fun mark(account: String, vararg others: String?) = Unit

    /** Every account [mark] named and no wipe has settled yet, oldest first: each its keys, its own first (D-221). */
    fun marks(): List<List<String>> = emptyList()

    companion object {
        /** The mark that asks the next read of the session to wipe every account (D-221 review): no key is "*". */
        const val EVERY_ACCOUNT = "*"
    }
}

/**
 * What one window tells the others in this process (D-227, D-230): the key's closes as locks, and the sessions that
 * ended. Counts and one-way keys only.
 */
interface WindowTells {
    /**
     * Every close of the key by [closeLock] in any window, counted, each taken as a lock (D-227, D-230): a lock's, a stale unlock's, a password
     * change's saved under the lock. The key is every window's, so a window still showing the sealed session locks too.
     * A count only, nothing of the session.
     */
    val windowLocks: StateFlow<Int> get() = NoWindowLocks

    /**
     * Every close by [SessionLock.closeLock] ([windowLocks]): a lock, a stale unlock, a told unlock, a password change
     * saved under the lock, the last window's. Closes by a turn-off (a wipe, the lock turned off, the reseal) tell none: a wipe's end is
     * told by [noteSessionEnd]; the lock turned off by choice or by the read's own reseal is the same person's window.
     */
    fun noteWindowLock() = Unit

    /**
     * The sessions that ended in any window, newest last, a few only (D-230): each its token's one-way key and why it
     * ended. Another window showing such a session leaves it as that window did. Not a lock; in memory only, no token.
     */
    val sessionEnds: StateFlow<List<SessionEnd>> get() = NoSessionEnds

    /**
     * The session whose token has [tokenKey] ended for [cause] ([sessionEnds]); [refusal] with [SessionEnd.Cause.REFUSED].
     * [account] (a one-way account key) with a sign-out or a refusal, which end every session of the account.
     */
    fun noteSessionEnd(tokenKey: String, cause: SessionEnd.Cause, refusal: Refusal? = null, account: String? = null) = Unit
}

/** The app lock bound to a key, as the ViewModel uses it (MASVS-GAP-7, D-142). */
interface SessionLock : WindowTells {
    /**
     * The saved session when it is sealed under the app lock and the app is locked: only its role and expiry, nothing
     * personal. Null when there is no such session, or the lock is open.
     */
    fun lockedSession(): LockedSession?

    /** True while the session is sealed under the app lock. */
    fun sealsSession(): Boolean

    /**
     * The token key a read wrote beside a session that had none (a session saved before #205), kept in memory even if
     * the write failed (D-230 re-check HIGH 1 (i)): the key of a key-less lock's own session.
     */
    val learntKey: String? get() = null

    /** Whole-store wipes so far in this run (D-230 re-check L13): a start that saw one under its read reads again. */
    val wipes: Int get() = 0

    /** False once [token]'s session was wiped or cleared in this run (D-152): a read of it is never shown (D-230). */
    fun sessionLive(token: String): Boolean = true

    /**
     * Drops the app lock's data key from memory: the sealed session cannot be read until the next unlock. Every window is
     * told ([noteWindowLock]), so one still showing the sealed session locks too (D-230).
     */
    fun closeLock()

    /**
     * How many times the key was closed, by [closeLock] or otherwise (a 401's session gone, a turn-off): the key is one
     * for every window, so an unlock in one window can see that it was closed under its read (D-223).
     */
    val closes: Int get() = 0

    /** The app lock's key is gone for good: the sealed session, the offline copy and the lock key go. */
    fun forgetLockedSession(onlyFor: String? = null)

    /**
     * The key is gone, or the person chose to sign in again at the lock: as [forgetLockedSession], and the account's
     * checkouts, cache and downloads go as at sign-out (D-153). Pending sign-outs stay. With [onlyFor] (the lock's token
     * key), only while the store still holds that token's session or a session with no key beside it: a newer session
     * saved since (a sign-in in another window) is left, and only [onlyFor]'s saves end (D-230 review H1 (b)).
     */
    fun forgetLockedAccount(onlyFor: String? = null)

    /** Makes the app lock's key ahead of a sign-in, off the main thread. */
    fun prepareLock()

    /** A window of this process (D-249): [holdsKey] while it shows the session or an unlock of its own is on its way. */
    fun interface Window {
        fun holdsKey(): Boolean
    }

    /** The windows of the process, for the key's holders and their kept locks (D-249); none by default. */
    val windows: KeyWindows get() = KeyWindows.None

    /** No app lock key (tests, and the default). */
    object None : SessionLock {
        override fun lockedSession(): LockedSession? = null
        override fun sealsSession() = false
        override fun closeLock() = Unit
        override fun forgetLockedSession(onlyFor: String?) = Unit
        override fun forgetLockedAccount(onlyFor: String?) = Unit
        override fun prepareLock() = Unit
    }
}

/** The windows of the process (D-249): which hold the app lock's key, and which keep their lock. */
interface KeyWindows {
    /** [window] began; main thread. */
    fun opened(window: SessionLock.Window)

    /**
     * [window] closed, other than by a configuration change (its ViewModel cleared). The open key closes when no other
     * window holds it (M1): a new window then opens on the lock, never on the session unprompted.
     */
    fun closed(window: SessionLock.Window)

    /** [window]'s own lock is kept ([on]) or lifted. True while any live window keeps its lock, or [on] (CLAIM-1). */
    fun keep(window: SessionLock.Window, on: Boolean): Boolean

    /** A save, an unlock or a start ended: the open key closes if no live window holds it (review M1-race, L1, D-263). */
    fun recheck()

    object None : KeyWindows {
        override fun opened(window: SessionLock.Window) = Unit
        override fun closed(window: SessionLock.Window) = Unit
        override fun keep(window: SessionLock.Window, on: Boolean) = on
        override fun recheck() = Unit
    }
}

/** What a locked app knows of its saved session (D-142): the role for the lock screen's look, and when it expires. */
data class LockedSession(
    val role: Role?,
    val expiresAtMillis: Long,
    /** Its token's one-way key, when saved beside it (D-230): an end told by another window is matched by it. */
    val tokenKey: String? = null,
) {
    /** The token key is one-way, but kept out of any text all the same (review N1). */
    override fun toString() = "LockedSession($role, $expiresAtMillis)"

    fun isExpired(nowMillis: Long) = nowMillis >= expiresAtMillis
}

/** The part of [AppServices] a sign-in waits on (D-139). */
interface SignOutsSettling {
    /**
     * Returns once no sign-out call is on its way: an exposed token being ended, the start's pending sign-out retry or a
     * sign-out's platform part (D-139). The platform's sign-out ends every session of the account, so a sign-in waits for
     * this first (the ViewModel bounds the wait), or the new session would be ended with the old one.
     */
    suspend fun awaitSignOutsSettled()
}

/** Saves a running session with the school `GET /me` named for it (D-199). */
fun interface SchoolLearning {
    fun learn(s: SchoolSession, schoolId: String)
}

/** The [SessionLock.windowLocks] of a lock with no windows to tell: it never changes. */
private val NoWindowLocks: StateFlow<Int> = MutableStateFlow(0)

/** A session that ended in a window (D-230), told to the others: [seq] counts the ends, so a window acts only on news. */
data class SessionEnd(
    val seq: Int,
    val tokenKey: String,
    val cause: Cause,
    val refusal: Refusal? = null,
    /** With a sign-out or a refusal: the account's one-way key, as they end every session of it, whatever its token. */
    val account: String? = null,
) {
    /** A 401 or an expiry (sign in again), a sign-out (Welcome), a refusal for good (its screen). */
    enum class Cause { ENDED, SIGNED_OUT, REFUSED }

    /** One-way key only, but kept out of any text all the same. */
    override fun toString() = "SessionEnd($seq, $cause)"

    /** This end, unless [earlier] is a sign-out or refusal and this a 401 or expiry: that one stands (CC-6, re-check L4). */
    fun over(earlier: SessionEnd?): SessionEnd =
        earlier?.takeIf { it.cause != Cause.ENDED && cause == Cause.ENDED } ?: this

    companion object {
        /**
         * The [tokenKey] of a wipe of the whole store (D-230 review H1 (c)): it names no token; every window whose shown
         * token the wipe ended (no longer live) leaves, and a window on its lock goes there at its unlock.
         */
        const val WIPED = "*"
    }
}

/** The [SessionLock.sessionEnds] of a lock with no windows to tell: it never changes. */
private val NoSessionEnds: StateFlow<List<SessionEnd>> = MutableStateFlow(emptyList())
