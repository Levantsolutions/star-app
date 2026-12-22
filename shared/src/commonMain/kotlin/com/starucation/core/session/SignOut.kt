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
    private val dropPending: () -> Unit,
    private val wipe: (personId: String) -> Unit,
    private val unregisterDevice: suspend (token: String) -> ApiResult<Unit>,
    private val endSessions: suspend (token: String) -> ApiResult<Unit>,
) {
    /** The phone part: quick, no network. */
    fun onPhone(session: SchoolSession) {
        keepPending(session.token)
        wipe(session.me.id)
    }

    /** The platform part, after [onPhone]. */
    suspend fun onPlatform(token: String, role: Role) {
        if (role != Role.STUDENT) unregisterDevice(token)
        retry(token)
    }

    /** Ends the sessions of a pending sign-out (at the next start, or after [onPlatform]'s device step). */
    suspend fun retry(token: String) {
        val r = endSessions(token)
        if (r is ApiResult.Ok || (r as? ApiResult.Failed)?.error == ApiError.SignInAgain) dropPending()
    }
}
