package com.starucation.core.api

/** Outcome of one platform call, with every failure the contract defines made explicit. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Failed(val error: ApiError) : ApiResult<Nothing>
}

sealed interface ApiError {
    /** 401: the token is missing, expired or revoked. Sign in again and return the user to their place. */
    data object SignInAgain : ApiError

    /** 403 with an optional machine code. */
    data class Forbidden(val code: String?) : ApiError

    /**
     * 403 `step_up_required`: confirm the person with a fresh code (`POST /api/v1/mobile/step-up`), then repeat the
     * same request once (see [withStepUp]).
     */
    data object StepUpRequired : ApiError

    data object NotFound : ApiError
    data class Conflict(val code: String?) : ApiError
    /**
     * 400 or 422. [message] is the platform's own `error` text, kept only so a screen that the decision log allows
     * (a slip's 422, D-120) can show it; it is plain text, never part of equality and never printed.
     */
    class Invalid(val code: String?, val message: String? = null) : ApiError {
        override fun equals(other: Any?): Boolean = other is Invalid && other.code == code
        override fun hashCode(): Int = code.hashCode()
        override fun toString(): String = "Invalid(code=$code)"
    }

    /** 429: honour Retry-After before trying again. */
    data class TooManyRequests(val retryAfterSeconds: Long) : ApiError

    data class Server(val status: Int) : ApiError
    data object Offline : ApiError

    /** 426 `app_update_required`: show the update screen. */
    data object UpdateRequired : ApiError

    /**
     * Something in front of the platform answered instead of it: a login wall, a proxy or a captive portal.
     * The answer is a redirect or a refusal without the contract's JSON error, so the platform never saw the
     * request and nothing is concluded about the password or the session. Shown as "Can't reach the school
     * service", never as a wrong password, and the session is kept.
     */
    data object ServiceUnreachable : ApiError

    /** The answer did not match the contract. Never shown raw to the user. */
    data object Unexpected : ApiError

    /** The route is not yet open to the app token (section 7); the feature stays hidden in real mode. */
    data object NotOpenToApp : ApiError
}

inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Ok -> ApiResult.Ok(transform(value))
    is ApiResult.Failed -> this
}

fun <T> ApiResult<T>.valueOrNull(): T? = (this as? ApiResult.Ok)?.value
