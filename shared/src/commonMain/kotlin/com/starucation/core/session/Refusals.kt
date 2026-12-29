package com.starucation.core.session

import com.starucation.core.platform.hexOf
import com.starucation.core.platform.platformLock
import com.starucation.core.platform.platformSha256

/**
 * The account of each session shown this run, so a refusal is matched to the account its token was for (D-208). Only
 * one-way hashes are kept, in memory, never on disk: of the token, and the account's key ([AccountKeyHashes.account]).
 * The newest [KEPT] sessions, cleared at sign-out; a token older than that, or from before this run, is not known, and
 * its refusal ends nothing. Noted on the IO threads at a start or unlock, read on the main thread: every read and write
 * holds [lock], a re-entrant lock as the JVM's synchronized methods were before I3h (D-313).
 */
class Refusals {
    private val lock = platformLock()

    // Each token's account: its key, and its key from before it learnt its school when that differs (D-226). In the
    // order noted (LinkedHashMap keeps it on every platform); a [put] past [KEPT] drops the oldest, as the JVM map's
    // removeEldestEntry did.
    private val accounts = LinkedHashMap<String, Pair<String, String?>>()

    private fun put(key: String, value: Pair<String, String?>) {
        accounts[key] = value
        if (accounts.size > KEPT) accounts.remove(accounts.keys.first())
    }

    private fun keysOf(s: SchoolSession) = AccountKeyHashes.account(AccountScope.person(s)) to AccountKeyHashes.earlierKeyOf(s)

    /** [s] is shown: its token is noted with its account (again after a school is learnt, D-199). */
    fun note(s: SchoolSession) = lock.withLock {
        val key = hash(s.token)
        accounts.remove(key)
        put(key, keysOf(s))
    }

    /**
     * A password change's new session [s] replaced the session of [old], the same person's (D-220): a late refusal for
     * [old] is then [s]'s account's, even when the two sessions' keys differ (one saved before D-199, the other with
     * its school). Only a token already noted, and kept in its place among the newest.
     */
    fun alias(old: String, s: SchoolSession) = lock.withLock {
        val key = hash(old)
        if (key in accounts) put(key, keysOf(s))
    }

    /** Sign-out: every noted key goes. */
    fun clear() = lock.withLock { accounts.clear() }

    /** The account the session of [token] was for, or null when not shown this run. */
    fun accountOf(token: String): String? = lock.withLock { accounts[hash(token)]?.first }

    /** The account's key from before it learnt its school, when it differs, for [token]'s session; null otherwise (D-226). */
    fun earlierOf(token: String): String? = lock.withLock { accounts[hash(token)]?.second }

    /** Both of [token]'s keys in one read (D-226 review): its account's, and its earlier one or null; null when not noted. */
    fun entryOf(token: String): Pair<String, String?>? = lock.withLock { accounts[hash(token)] }

    /** The account of the session shown last, or null. */
    fun newest(): String? = lock.withLock { accounts.values.lastOrNull()?.first }

    private fun hash(token: String): String = tokenKey(token)

    companion object {
        /**
         * The token's SHA-256 as lower-case hex, in one pass (D-215; HexFormat needs API 34, the app runs from 26): the
         * one-way form a token is matched by, also the locked session's (D-225).
         */
        fun tokenKey(token: String): String = SHA256.hexOf(token)

        const val KEPT = 16
        /** The platform's SHA-256 (D-308): `MessageDigest` here, as before. */
        private val SHA256 = platformSha256()
    }
}
