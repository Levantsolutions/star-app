package com.starucation.core.session

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.model.Role

/**
 * Sign-out in its order (sections 5.2.5 and 11, SEC-2). On the phone first: the token is kept sealed as a pending
 * sign-out, then everything of the account is wiped, so nothing survives a closed app or a lost network. Then on the
 * platform, from a scope that outlives the screen: this device is unregistered while the token still works (never for
 * a pupil, whose token the device route refuses), and every session is ended. The pending sign-out is dropped once the
 * platform confirms it, or says the token is already invalid; otherwise it is retried at the next start (D-030).
 */
class SignOut(
    private val keepPending: (token: String) -> Unit,
    private val dropPending: (token: String) -> Unit,
    /** Gets [AccountScope.person]: the account on this phone, by school and id once the answer carries the school (D-199). */
    private val wipe: (person: String) -> Unit,
    private val unregisterDevice: suspend (token: String) -> ApiResult<Unit>,
    private val endSessions: suspend (token: String) -> ApiResult<Unit>,
) {
    /** The phone part: quick, no network. */
    fun onPhone(session: SchoolSession) {
        // The wipe matters more than the retry: if the pending sign-out cannot be saved, the phone is wiped all the
        // same, and the platform part still runs with the token held in memory.
        try {
            keepPending(session.token)
        } catch (ignored: Exception) {
            // Nothing to retry at the next start; the platform part below is the one chance.
        }
        wipe(AccountScope.person(session))
    }

    /** The platform part, after [onPhone]. */
    suspend fun onPlatform(token: String, role: Role) {
        if (role != Role.STUDENT) unregisterDevice(token)
        retry(token)
    }

    /** Ends the sessions of a pending sign-out (at the next start, or after [onPlatform]'s device step). */
    suspend fun retry(token: String) {
        val r = endSessions(token)
        if (r is ApiResult.Ok || (r as? ApiResult.Failed)?.error == ApiError.SignInAgain) dropPending(token)
    }
}

/**
 * The sign-outs still to confirm with the platform, one token each, kept sealed (D-030). A list, so a second sign-out
 * while the first is still on its way never overwrites it (one account's sessions would then never be ended). Reads
 * the older one-token form too. Tokens are never printed.
 */
object PendingSignOuts {
    /** At most this many are kept; the oldest is dropped first (a token that old has long expired on the platform). */
    const val MAX = 10

    fun decode(text: String?): List<String> {
        if (text == null) return emptyList()
        return try {
            val o = com.starucation.core.json.parseObject(text)
            val list = (o["tokens"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            // Never more than are kept (MAX): a damaged or tampered entry cannot send thousands of sign-outs (D-184).
            (list ?: listOfNotNull((o["token"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content)).takeLast(MAX)
        } catch (ignored: com.starucation.core.json.JsonShapeException) {
            emptyList()
        }
    }

    fun encode(tokens: List<String>): String =
        kotlinx.serialization.json.buildJsonObject {
            put("tokens", kotlinx.serialization.json.JsonArray(tokens.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }.toString()

    fun add(text: String?, token: String): String = encode((decode(text) - token + token).takeLast(MAX))

    /** Null when none is left, so the entry can be deleted. */
    fun remove(text: String?, token: String): String? = (decode(text) - token).takeIf { it.isNotEmpty() }?.let(::encode)
}
