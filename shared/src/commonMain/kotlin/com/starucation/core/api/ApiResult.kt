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

    data object NotFound : ApiError
    data class Conflict(val code: String?) : ApiError
    data class Invalid(val code: String?) : ApiError

    /** 429: honour Retry-After before trying again. */
    data class TooManyRequests(val retryAfterSeconds: Long) : ApiError

    data class Server(val status: Int) : ApiError
    data object Offline : ApiError

    /** 426 `app_update_required` (MOBILE-API-2 decision 3): show the update screen. */
    data object UpdateRequired : ApiError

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
