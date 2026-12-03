package com.starucation.core.session

import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.model.Me

/**
 * One signed-in school. A guardian with children in two schools has two of these,
 * kept apart: separate token, separate cache, separate drafts (section 8).
 */
data class SchoolSession(
    val school: SchoolAddress,
    val token: String,
    /** Epoch milliseconds, from the platform's `expiresAt`. No refresh token in v1. */
    val expiresAtMillis: Long,
    val me: Me,
) {
    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis

    /** Stable, non-personal key for per-school storage (cache, drafts). Never contains names or IDs. */
    val storageKey: String get() = "school-" + stableHash(school.origin + "|" + me.id)

    override fun toString(): String = "SchoolSession(${school.host}, role=${me.role}, token=<redacted>)"
}

/**
 * Where the person was when the session ended, so that after signing in again
 * they come back to the same screen with their draft restored (section 5.2.4).
 * Holds a route and a draft key only, never content.
 */
data class ReturnPoint(val route: String, val draftKey: String?)

/** Secure token storage. Android: Keystore-backed encrypted storage. iOS: Keychain. */
interface TokenStore {
    fun read(schoolKey: String): String?
    fun write(schoolKey: String, token: String)
    fun delete(schoolKey: String)
}

/** What the app must do on sign-out, in order (sections 5.2.5 and 11). */
enum class SignOutStep { CALL_PLATFORM_SIGN_OUT, UNREGISTER_DEVICE, DELETE_PUSH_TOKEN, DELETE_TOKEN, WIPE_SCHOOL_CACHE, WIPE_DOWNLOADS }

val SIGN_OUT_STEPS: List<SignOutStep> = SignOutStep.entries.toList()

/** FNV-1a 64-bit, hex. Used only to make opaque storage keys; not a security boundary. */
fun stableHash(text: String): String {
    var hash = -0x340d631b7bdddcdbL
    for (b in text.encodeToByteArray()) {
        hash = hash xor (b.toLong() and 0xFF)
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16).padStart(16, '0')
}
