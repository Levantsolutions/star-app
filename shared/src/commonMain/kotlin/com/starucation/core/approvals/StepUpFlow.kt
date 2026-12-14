package com.starucation.core.approvals

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer

/**
 * One write behind a fresh step-up (wiring step 7b: leave and family-notice actions, step-up `approval.decide`), as
 * [com.starucation.core.expenses.DecideFlow] decides a claim. The person's tap sends the request once. A 403
 * `step_up_required` opens the code prompt; after a confirmed code the same request is sent exactly once more. A second
 * `step_up_required` asks the person to confirm again: the app never loops and never repeats the step-up call itself.
 * No proof is kept: the platform holds the step-up window. The held request is in memory only, and dropped as soon as
 * it is answered, on cancel and on [close] (D-092).
 */
class StepUpFlow<R : Any, T>(
    private val send: suspend (R) -> ApiResult<T>,
    private val confirm: suspend (String) -> StepUpAnswer,
) {

    sealed interface Problem {
        data object WrongCode : Problem
        /** 403 `two_step_setup_required` on step-up: the account has no authenticator app. */
        data object NoAuthenticator : Problem
        /** The repeated request was refused again for a step-up: confirm again. */
        data object StepUpNotAccepted : Problem
        /** 403 (not a step-up): not this person's to act on. */
        data object NotYours : Problem
        /** 404: not there for this person (another school's behaves as missing). */
        data object Gone : Problem
        /** 409: its status no longer allows the action, or something else changed first. Read it again. */
        data object Changed : Problem
        /** 400: the platform refused the request as written. */
        data object Invalid : Problem
        /** 429: too many writes; [seconds] is the wait the platform gave. */
        data class TooMany(val seconds: Long) : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface State<out T> {
        data object Idle : State<Nothing>
        data class StepUp(val busy: Boolean = false, val problem: Problem? = null) : State<Nothing>
        data class Refused(val problem: Problem) : State<Nothing>
        data class Done<T>(val value: T) : State<T> {
            override fun toString(): String = "Done"
        }
    }

    /** The request held for a step-up. Its contents are a person's, so it never prints them. */
    private class Pending<R>(val request: R) {
        override fun toString(): String = "Pending(<redacted>)"
    }

    private var pending: Pending<R>? = null
    private var generation = 0

    /** Starts afresh: anything held is dropped, and an answer to an earlier request is ignored. */
    fun open(): State<T> { close(); return State.Idle }

    fun close() { pending = null; generation++ }

    /** True while a request is held for a step-up. */
    val holdsRequest: Boolean get() = pending != null

    /** The person's own tap: sends [request] once. */
    suspend fun start(request: R): State<T> = answer(Pending(request), afterStepUp = false, generation)

    /** The code typed into the prompt. On a confirmed code the held request is sent once more. */
    suspend fun confirmStepUp(code: String): State<T> {
        val waiting = pending ?: return State.Idle
        val asked = generation
        return when (val a = confirm(code.trim())) {
            is StepUpAnswer.Confirmed -> if (asked == generation && pending === waiting) answer(waiting, afterStepUp = true, asked) else State.Idle
            StepUpAnswer.WrongCode -> State.StepUp(problem = Problem.WrongCode)
            StepUpAnswer.NoAuthenticator -> done(State.Refused(Problem.NoAuthenticator), asked)
            is StepUpAnswer.Failed ->
                if (a.error == ApiError.SignInAgain || a.error == ApiError.UpdateRequired) done(State.Refused(Problem.Error(a.error)), asked)
                else State.StepUp(problem = Problem.Error(a.error))
        }
    }

    private suspend fun answer(held: Pending<R>, afterStepUp: Boolean, asked: Int): State<T> =
        when (val r = send(held.request)) {
            is ApiResult.Ok -> done(State.Done(r.value), asked)
            is ApiResult.Failed -> when (val e = r.error) {
                ApiError.StepUpRequired ->
                    if (afterStepUp) done(State.Refused(Problem.StepUpNotAccepted), asked)
                    else if (asked == generation) { pending = held; State.StepUp() } else State.Idle
                else -> done(State.Refused(problemOf(e)), asked)
            }
        }

    /** Drops the held request, unless the page moved on and a newer one is held: a late answer never touches that. */
    private fun done(state: State<T>, asked: Int): State<T> {
        if (asked == generation) pending = null
        return state
    }

    companion object {
        fun problemOf(error: ApiError): Problem = when (error) {
            is ApiError.Forbidden -> Problem.NotYours
            ApiError.NotFound -> Problem.Gone
            is ApiError.Conflict -> Problem.Changed
            is ApiError.Invalid -> Problem.Invalid
            is ApiError.TooManyRequests -> Problem.TooMany(error.retryAfterSeconds)
            else -> Problem.Error(error)
        }

        /** A failure after which the write may or may not have reached the platform: read again, never send again. */
        fun uncertain(error: ApiError): Boolean =
            error == ApiError.Offline || error == ApiError.ServiceUnreachable || error == ApiError.Unexpected || error is ApiError.Server
    }
}
