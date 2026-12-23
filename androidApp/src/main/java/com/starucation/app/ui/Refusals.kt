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
    private val accounts = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > KEPT
    }

    /** [s] is shown: its token is noted with its account (again after a school is learnt, D-199). */
    @Synchronized
    fun note(s: SchoolSession) {
        val key = hash(s.token)
        accounts.remove(key)
        accounts[key] = AccountKeys.account(AccountScope.person(s))
    }

    /** Sign-out: every noted key goes. */
    @Synchronized
    fun clear() = accounts.clear()

    /** The account the session of [token] was for, or null when not shown this run. */
    @Synchronized
    fun accountOf(token: String): String? = accounts[hash(token)]

    /** The account of the session shown last, or null. */
    @Synchronized
    fun newest(): String? = accounts.values.lastOrNull()

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val KEPT = 16
    }
}
