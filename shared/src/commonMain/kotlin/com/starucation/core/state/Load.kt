package com.starucation.core.state

import com.starucation.core.api.ApiError

/**
 * A refresh failure that keeps what is on screen (STATE-7, approved in D-121): no network, the service unreachable
 * (a captive portal), a server error or "busy". In memory only; the offline copy (D-059) stays Offline-only.
 * Shared with iOS since step I3b (D-307), moved unchanged.
 */
fun keepsScreen(error: ApiError): Boolean =
    error == ApiError.Offline || error == ApiError.ServiceUnreachable || error is ApiError.Server || error is ApiError.TooManyRequests

/** Loading state of one piece of a screen. Screens show skeletons, never spinners, while LOADING. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    /**
     * [problem] is set when a refresh failed for a passing reason (no network, the service unreachable, busy or
     * failing) and the data already shown was kept, in memory only (STATE-5, STATE-7; D-121): the screen says so.
     */
    data class Ready<T>(val value: T, val refreshedAtMillis: Long, val problem: ApiError? = null) : Load<T>
    data class Failed(val error: ApiError) : Load<Nothing>
}

/** Trying again can help: no answer, the service busy or failing, or an answer the app could not read. */
fun isRetryable(error: ApiError): Boolean = when (error) {
    ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Unexpected -> true
    is ApiError.Server, is ApiError.TooManyRequests -> true
    else -> false
}
