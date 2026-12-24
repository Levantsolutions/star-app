package com.starucation.app.ui

import com.starucation.app.AccountKeys
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import java.security.MessageDigest

/**
 * The account of each session shown this run, so a refusal is matched to the account its token was for (D-208). Only
 * one-way hashes are kept, in memory, never on disk: of the token, and the account's key ([AccountKeys.account]). The
 * newest [KEPT] sessions, cleared at sign-out; a token older than that, or from before this run, is not known, and its
 * refusal ends nothing. Noted on the IO threads at a start or unlock, read on the main thread: synchronized.
 */
internal class Refusals {
    // Each token's account: its key, and its key from before it learnt its school when that differs (D-226).
    private val accounts = object : LinkedHashMap<String, Pair<String, String?>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, String?>>?) = size > KEPT
    }

    private fun keysOf(s: SchoolSession) = AccountKeys.account(AccountScope.person(s)) to earlierKeyOf(s)

    /** [s] is shown: its token is noted with its account (again after a school is learnt, D-199). */
    @Synchronized
    fun note(s: SchoolSession) {
        val key = hash(s.token)
        accounts.remove(key)
        accounts[key] = keysOf(s)
    }

    /**
     * A password change's new session [s] replaced the session of [old], the same person's (D-220): a late refusal for
     * [old] is then [s]'s account's, even when the two sessions' keys differ (one saved before D-199, the other with
     * its school). Only a token already noted, and kept in its place among the newest.
     */
    @Synchronized
    fun alias(old: String, s: SchoolSession) {
        val key = hash(old)
        if (key in accounts) accounts[key] = keysOf(s)
    }

    /** Sign-out: every noted key goes. */
    @Synchronized
    fun clear() = accounts.clear()

    /** The account the session of [token] was for, or null when not shown this run. */
    @Synchronized
    fun accountOf(token: String): String? = accounts[hash(token)]?.first

    /** The account's key from before it learnt its school, when it differs, for [token]'s session; null otherwise (D-226). */
    @Synchronized
    fun earlierOf(token: String): String? = accounts[hash(token)]?.second

    /** Both of [token]'s keys in one read (D-226 review): its account's, and its earlier one or null; null when not noted. */
    @Synchronized
    fun entryOf(token: String): Pair<String, String?>? = accounts[hash(token)]

    /** The account of the session shown last, or null. */
    @Synchronized
    fun newest(): String? = accounts.values.lastOrNull()?.first

    private fun hash(token: String): String = tokenKey(token)

    companion object {
        /**
         * The token's SHA-256 as lower-case hex, in one pass (D-215; HexFormat needs API 34, the app runs from 26): the
         * one-way form a token is matched by, also the locked session's (D-225).
         */
        fun tokenKey(token: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray())
            val out = CharArray(digest.size * 2)
            for ((k, b) in digest.withIndex()) {
                val v = b.toInt() and BYTE_MASK
                out[2 * k] = HEX[v ushr NIBBLE]
                out[2 * k + 1] = HEX[v and NIBBLE_MASK]
            }
            return String(out)
        }

        const val KEPT = 16
        private const val HEX = "0123456789abcdef"
        private const val BYTE_MASK = 0xFF
        private const val NIBBLE = 4
        private const val NIBBLE_MASK = 0x0F
    }
}
