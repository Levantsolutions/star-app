package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.platform.PlatformLock
import com.starucation.core.session.PendingSignOuts
import com.starucation.core.session.LockedSession
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionSaves
import com.starucation.core.session.parseSavedSession
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The session's text as [SessionText.forStore] keeps it: [sealed] when it was sealed under the app lock (I5f2b's). */
class StoredSession(val text: String, val sealed: Boolean)

/**
 * The one seam for the saved session's text (I8b1, D-338), Android's `AppLockStores.sessionForStore` and
 * `sessionFromStore`: every write of the `sessions` entry goes through [forStore] and every read through [fromStore],
 * so I5f2b seals and opens it here without changing the store. Until then the text is kept as it is ([Clear]).
 */
interface SessionText {
    /** [text] as it is to be kept in [entry] for [s], or null when nothing may be written now (a seal that failed, M1). */
    fun forStore(entry: String, s: SchoolSession, text: String): StoredSession?

    /** The kept value's text, or null when it does not open now (sealed while locked): then there is no session. */
    fun fromStore(entry: String, raw: String): String?

    /** Whether a kept value is sealed under the app lock. */
    fun isSealed(raw: String): Boolean = false

    /** Whether the app lock's key is open now. */
    fun keyOpen(): Boolean = true

    /** A session was written, sealed or not, or found at a start ([sealed]): Android's savedSealed (E2, M2). */
    fun noteStored(sealed: Boolean) = Unit

    /** At a start's read of [s]: [sealedNow] whether its kept value is sealed; [reseal] saves it again (D-142). */
    fun started(s: SchoolSession, sealedNow: Boolean, reseal: () -> Unit) = Unit

    /** The token key a first read wrote beside a session that had none (D-230 re-check HIGH 1 (i)). */
    fun learnt(key: String) = Unit

    /** The saved session went (a 401, an expiry). */
    fun gone() = Unit

    /** No app lock: the text is kept as it is, and read as it is. */
    object Clear : SessionText {
        override fun forStore(entry: String, s: SchoolSession, text: String): StoredSession = StoredSession(text, sealed = false)
        override fun fromStore(entry: String, raw: String): String? = raw
    }
}

/**
 * The saved session on iOS (I8b1, D-338): Android's `AppGraph` session store over the Keychain (D-324, Swift's
 * StarSessionEntries), with Android's stores and entries, its saved shape ([parseSavedSession]), its one-way key
 * beside the session (`session-key`, D-230), `lock-info` as Android writes it (`role|expiresAtMillis`, only for a
 * sealed session), and its [SessionSaves] under the one account [lock] (D-152). One per process ([IosSessions]).
 * A store that does not answer reads as nothing (IosSecureStore fails closed) and writes nothing. Nothing is logged.
 */
internal class IosSessionStore(
    private val stores: (store: String) -> IosSecureStore,
    private val saves: SessionSaves,
    private val lock: PlatformLock,
    private val host: ApiHost,
    private val text: SessionText,
) {
    private val session: IosSecureStore get() = stores(SESSION_STORE)
    private val pending: IosSecureStore get() = stores(PENDING_STORE)

    /** The one read of the `sessions` entry, as kept; every use of it opens it through the seam ([text]). */
    private fun keptSessions(): EntryRead = session.readKept(SESSIONS)

    /** The kept value, or null when none is kept; a Keychain that does not answer is never taken for none (D-400, d). */
    private fun keptWords(): String? = keptSessions().let { read ->
        when (read.outcome) {
            EntryOutcome.PRESENT -> read.entryText ?: throw Unavailable()
            EntryOutcome.MISSING -> null
            EntryOutcome.UNREADABLE -> throw Unavailable()
        }
    }

    /** The saved session's text through the seam; null when none is kept or it does not open now. */
    private fun readSessions(): String? = keptWords()?.let { text.fromStore(SESSIONS, it) }

    /** The one write of the `sessions` entry: through the seam. */
    private fun writeSessions(store: IosSecureStore, stored: StoredSession): Boolean = store.put(SESSIONS, stored.text)

    /** A Keychain that did not answer: a start asks to sign in again, and nothing is wiped (D-400, d). */
    class Unavailable : IllegalStateException("the Keychain did not answer")

    private fun opened(): SchoolSession? = readSessions()?.let { runCatching { parseSavedSession(it, host) }.getOrNull() }

    /**
     * The saved session, or null: none kept, a value that does not open now (sealed) or is not of the saved shape. A
     * Keychain that does not answer throws [Unavailable], and the start asks to sign in again (D-400, d). As Android's,
     * an expired one is returned (the start ends it), and its token is counted in this generation, unless a whole-store
     * wipe ran while it was read (D-230 re-check HIGH 2). A session saved before its key was kept beside it gets one now,
     * under the lock, while the store still holds it (its key learnt, as Android's learntKey); a session whose seal no
     * longer matches the lock is saved again (the reseal, D-142), and the seam learns whether the kept one is sealed.
     */
    fun saved(): SchoolSession? {
        val wipesAt = saves.wipes
        val found = opened() ?: return null
        saves.noteRead(found.token, wipesAt)
        lock.withLock {
            if (claimable(found.token) && session.readWords(SESSION_KEY) == null) {
                val key = Refusals.tokenKey(found.token)
                text.learnt(key)
                session.put(SESSION_KEY, key)
            }
        }
        lock.withLock {
            if (claimable(found.token)) text.started(found, keptSealed()) { save(found) }
        }
        text.noteStored(keptSealed())
        return found
    }

    /** Whether the kept value is sealed; false when none is kept or the Keychain does not answer. */
    private fun keptSealed(): Boolean = keptSessions().let { it.outcome == EntryOutcome.PRESENT && it.entryText?.let(text::isSealed) == true }

    /**
     * Saves [s] under the account lock, only while its session was not wiped (D-152), in Android's order: `lock-info`
     * as the seam says (written for a sealed session, else deleted), then the earlier session goes, then its key, then
     * the new key, then the session (re-check L1): an end at any step leaves the earlier session with its key, a key
     * alone, nothing, or the new session with its key; never a session beside the wrong key, nor one without its key.
     */
    fun save(s: SchoolSession): Boolean = saves.save(s.token) {
        // A seal that failed writes nothing and deletes nothing: the earlier session and its key stay (M1 of D-400).
        val stored = text.forStore(SESSIONS, s, savedText(s)) ?: return@save
        val store = session
        if (stored.sealed) store.put(LOCK_INFO, "${s.me.role.wire}|${s.expiresAtMillis}") else store.delete(LOCK_INFO)
        store.delete(SESSIONS)
        store.delete(SESSION_KEY)
        if (store.put(SESSION_KEY, Refusals.tokenKey(s.token)) && writeSessions(store, stored)) text.noteStored(stored.sealed)
    }

    /**
     * A 401 or an expiry for [token] (D-230): its saves end either way, and the saved session goes only when it is
     * [token]'s, so a late 401 for an older token leaves a newer session saved.
     */
    fun clear(token: String) {
        saves.wipeToken(token) {
            if (savedIsFor(token)) {
                session.delete(SESSIONS)
                session.delete(SESSION_KEY)
                // No session to lock: the data key leaves memory with it (E2).
                text.gone()
            }
        }
    }

    /**
     * The locked session (D-142), under the account lock: a sealed session while the key is closed gives its role and
     * expiry from lock-info (no readable expiry is 0, so the person signs in again) and its token's one-way key; none
     * otherwise, a Keychain that does not answer included (the start's read then asks to sign in again).
     */
    fun lockedSession(seal: SessionText): LockedSession? = lock.withLock {
        val raw = keptSessions().takeIf { it.outcome == EntryOutcome.PRESENT }?.entryText ?: return@withLock null
        if (!seal.isSealed(raw) || seal.keyOpen()) return@withLock null
        val info = session.readWords(LOCK_INFO)?.split('|')
        val role = info?.getOrNull(0)?.let { w -> Role.entries.firstOrNull { it.wire == w } }
        LockedSession(role, info?.getOrNull(1)?.toLongOrNull() ?: 0L, session.readWords(SESSION_KEY))
    }

    /**
     * A locked session forgotten (the key gone), Android's forgetLockedSession: only while the store holds the lock's own
     * session ([onlyFor], or the key a read [learnt]) or one with no key beside it; a newer session saved since is left,
     * and only the lock's own token ends. Its entries go under the wipe, then [after] (the copy, the layer, the tell).
     */
    fun forgetSession(onlyFor: String?, learnt: String?, after: () -> Unit) = lock.withLock {
        forgetStored(onlyFor, learnt, session.readWords(SESSION_KEY), after)
    }

    private fun forgetStored(onlyFor: String?, learnt: String?, stored: String?, after: () -> Unit) {
        val own = onlyFor ?: learnt
        if (stored != null && stored != own) {
            own?.let(saves::endKey)
            return
        }
        saves.wipe {
            session.delete(SESSIONS)
            session.delete(SESSION_KEY)
            session.delete(LOCK_INFO)
            after()
        }
    }

    /**
     * The key gone, or "Sign in again instead" (D-153), Android's forgetLockedAccount: as [forgetSession] with this
     * read's key as its own, then the whole session store and the offline copy with its owner; each step tried when one
     * before it fails. Pending sign-outs stay.
     */
    fun forgetAccount(onlyFor: String?, learnt: String?, session: () -> Unit, offline: () -> Unit) = lock.withLock {
        val stored = this.session.readWords(SESSION_KEY)
        val own = onlyFor ?: learnt
        if (stored != null && stored != own) {
            own?.let(saves::endKey)
            return@withLock
        }
        saves.wipe {
            try {
                forgetStored(stored, learnt, stored, session)
            } finally {
                try {
                    this.session.clearStore()
                } finally {
                    offline()
                }
            }
        }
    }

    /**
     * Everything of the account, in D-152 and D-153's order, each step tried even when one before it fails (D-219):
     * the session store, the app lock's keys ([forgetLock], I5f2b's), the offline copy ([offline]), then the account's
     * other files ([files]). Ends the generation first, under the account lock: nothing wiped is saved again.
     */
    fun wipe(forgetLock: () -> Unit, offline: () -> Unit, files: () -> Unit) {
        saves.wipe { wipeInOrder(forgetLock, offline, files) }
    }

    private fun wipeInOrder(forgetLock: () -> Unit, offline: () -> Unit, files: () -> Unit) {
        try {
            session.clearStore()
        } finally {
            try {
                forgetLock()
            } finally {
                try {
                    offline()
                } finally {
                    files()
                }
            }
        }
    }

    /** A sign-out's token, kept until the platform confirms it (D-030); under the account lock. */
    fun keepPending(token: String): Boolean = lock.withLock {
        val store = pending
        store.put(PENDING, PendingSignOuts.add(store.readWords(PENDING), token))
    }

    fun dropPending(token: String) = lock.withLock {
        val store = pending
        PendingSignOuts.remove(store.readWords(PENDING), token)?.let { store.put(PENDING, it) } ?: store.delete(PENDING)
    }

    /** The sign-outs still to confirm, at most [PendingSignOuts.MAX]. */
    fun pendingTokens(): List<String> = lock.withLock { PendingSignOuts.decode(pending.readWords(PENDING)) }

    /** Under the account lock: [token]'s session is live and the store still holds it (D-229 RV-1, Android's claimable). */
    fun claimable(token: String): Boolean = lock.withLock { saves.live(token) && holds(token) }

    /** Whether the store holds [token]'s session: by the key beside it; with none, one that opens is read for its token. */
    private fun holds(token: String): Boolean {
        val key = session.readWords(SESSION_KEY)
        if (key != null) return key == Refusals.tokenKey(token)
        val raw = keptSessions().takeIf { it.outcome == EntryOutcome.PRESENT }?.entryText ?: return false
        val open = text.fromStore(SESSIONS, raw) ?: return true
        return runCatching { parseSavedSession(open, host)?.token }.getOrNull() == token
    }

    /** Whether the saved session is [token]'s (Android's savedIsFor): with no key and one that cannot be read, it is. */
    private fun savedIsFor(token: String): Boolean {
        val key = session.readWords(SESSION_KEY)
        if (key != null) return key == Refusals.tokenKey(token)
        val raw = keptSessions().takeIf { it.outcome == EntryOutcome.PRESENT }?.entryText ?: return true
        val open = text.fromStore(SESSIONS, raw) ?: return true
        return runCatching { parseSavedSession(open, host)?.token }.getOrNull()?.let { it == token } ?: true
    }

    companion object {
        const val SESSION_STORE = "session"
        const val PENDING_STORE = "pending"
        const val SESSIONS = "sessions"
        const val SESSION_KEY = "session-key"
        const val LOCK_INFO = "lock-info"
        const val PENDING = "pending-sign-out"

        /** The saved shape, as Android's `AppGraph.saveSession` writes it. */
        fun savedText(s: SchoolSession): String = buildJsonObject {
            put("token", s.token)
            put("expiresAtMillis", s.expiresAtMillis)
            put("me", buildJsonObject {
                put("id", s.me.id)
                put("name", s.me.name)
                put("role", s.me.role.wire)
                put("schoolName", s.me.schoolName)
                s.me.expiresAt?.let { put("expiresAt", it) }
                s.me.schoolId?.let { put("schoolId", it) }
            })
        }.toString()
    }
}
