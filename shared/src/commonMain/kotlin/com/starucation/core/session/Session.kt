package com.starucation.core.session

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me

/**
 * One signed-in account. The school is known only from the session (owner decision of
 * 2026-12-03: one fixed host, no per-school address).
 */
data class SchoolSession(
    val host: ApiHost,
    val token: String,
    /** Epoch milliseconds, from the platform's `expiresAt`. No refresh token in v1. */
    val expiresAtMillis: Long,
    val me: Me,
) {
    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis

    /** Stable, non-personal key for per-school storage (cache, drafts). Never contains names or IDs. */
    val storageKey: String get() = "school-" + stableHash(AccountScope.storage(this))

    override fun toString(): String = "SchoolSession(role=${me.role}, token=<redacted>)"
}

/**
 * Where the person was when the session ended, so that after signing in again
 * they come back to the same screen with their draft restored (section 5.2.4).
 * Holds a route and a draft key only, never content.
 */
data class ReturnPoint(val route: String, val draftKey: String?)

/** FNV-1a 64-bit, hex. Used only to make opaque storage keys; not a security boundary. */
fun stableHash(text: String): String {
    var hash = -0x340d631b7bdddcdbL
    for (b in text.encodeToByteArray()) {
        hash = hash xor (b.toLong() and 0xFF)
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16).padStart(16, '0')
}
