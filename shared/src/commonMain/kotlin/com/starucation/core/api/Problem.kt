package com.starucation.core.api

/** What the person is told about a failed call. Each kind has one message in every language. */
enum class ProblemKind { OFFLINE, BUSY, SERVER, SERVICE_UNREACHABLE, NOT_AVAILABLE, GENERIC }

fun ApiError.problemKind(): ProblemKind = when (this) {
    ApiError.Offline -> ProblemKind.OFFLINE
    is ApiError.TooManyRequests -> ProblemKind.BUSY
    is ApiError.Server -> ProblemKind.SERVER
    ApiError.ServiceUnreachable -> ProblemKind.SERVICE_UNREACHABLE
    ApiError.NotFound, ApiError.NotOpenToApp -> ProblemKind.NOT_AVAILABLE
    ApiError.SignInAgain, ApiError.UpdateRequired, ApiError.Unexpected, ApiError.StepUpRequired,
    is ApiError.Forbidden, is ApiError.Conflict, is ApiError.Invalid -> ProblemKind.GENERIC
}
