package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.platform.PlatformLock
import com.starucation.core.session.PendingSignOuts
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
    /** [text] as it is to be kept for [s]. */
    fun forStore(s: SchoolSession, text: String): StoredSession

    /** The kept value's text, or null when it does not open now (sealed while locked): then there is no session. */
    fun fromStore(raw: String): String?

    /** No app lock yet (I5f2b): the text is kept as it is, and read as it is. */
    object Clear : SessionText {
        override fun forStore(s: SchoolSession, text: String): StoredSession = StoredSession(text, sealed = false)
        override fun fromStore(raw: String): String? = raw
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
    private fun keptSessions(): String? = session.readWords(SESSIONS)

    /** The saved session's text through the seam; null when none is kept or it does not open now. */
    private fun readSessions(): String? = keptSessions()?.let(text::fromStore)

    /** The one write of the `sessions` entry: through the seam. */
    private fun writeSessions(store: IosSecureStore, stored: StoredSession): Boolean = store.put(SESSIONS, stored.text)

    private fun opened(): SchoolSession? = readSessions()?.let { runCatching { parseSavedSession(it, host) }.getOrNull() }

    /**
     * The saved session, or null: none kept, a store that does not answer, a value that does not open now (sealed) or
     * is not of the saved shape. As Android's, an expired one is returned (the start ends it), and its token is counted
     * in this generation, unless a whole-store wipe ran while it was read (D-230 re-check HIGH 2). A session saved before
     * its key was kept beside it gets one now, under the lock, while the store still holds it.
     */
    fun saved(): SchoolSession? {
        val wipesAt = saves.wipes
        val found = opened() ?: return null
        saves.noteRead(found.token, wipesAt)
        lock.withLock {
            if (claimable(found.token) && session.readWords(SESSION_KEY) == null) session.put(SESSION_KEY, Refusals.tokenKey(found.token))
        }
        return found
    }

    /**
     * Saves [s] under the account lock, only while its session was not wiped (D-152), in Android's order: `lock-info`
     * as the seam says (written for a sealed session, else deleted), then the earlier session goes, then its key, then
     * the new key, then the session (re-check L1): an end at any step leaves the earlier session with its key, a key
     * alone, nothing, or the new session with its key; never a session beside the wrong key, nor one without its key.
     */
    fun save(s: SchoolSession): Boolean = saves.save(s.token) {
        val stored = text.forStore(s, savedText(s))
        val store = session
        if (stored.sealed) store.put(LOCK_INFO, "${s.me.role.wire}|${s.expiresAtMillis}") else store.delete(LOCK_INFO)
        store.delete(SESSIONS)
        store.delete(SESSION_KEY)
        if (store.put(SESSION_KEY, Refusals.tokenKey(s.token))) writeSessions(store, stored)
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
        val raw = keptSessions() ?: return false
        val open = text.fromStore(raw) ?: return true
        return runCatching { parseSavedSession(open, host)?.token }.getOrNull() == token
    }

    /** Whether the saved session is [token]'s (Android's savedIsFor): with no key and one that cannot be read, it is. */
    private fun savedIsFor(token: String): Boolean {
        val key = session.readWords(SESSION_KEY)
        if (key != null) return key == Refusals.tokenKey(token)
        val raw = keptSessions() ?: return true
        val open = text.fromStore(raw) ?: return true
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
