package com.starucation.core.expenses

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpensesData
import com.starucation.core.model.Role

/**
 * Deciding a claim's current step (step 1.3, step-up `expenses.decide`, wiring step 7a), as [com.starucation.core.forms.SlipFlow]
 * signs a slip. A 403 `step_up_required` asks for a code; the same decision is then sent once more, exactly as before.
 * A second `step_up_required` asks the person to confirm again: the app never loops, and never repeats the step-up
 * call itself. No proof is kept: the platform holds the step-up window. The pending decision (with its comment) is held
 * in memory only while the prompt is open, and dropped as soon as it is answered, on cancel and on [close]. Leaving the
 * screen with the prompt open keeps it in memory, never on disk, until one of those (D-091).
 */
class DecideFlow(private val source: ExpensesData) {

    sealed interface Problem {
        data object WrongCode : Problem
        /** 403 `two_step_setup_required` on step-up: the account has no authenticator app. */
        data object NoAuthenticator : Problem
        /** The repeated decision was refused again for a step-up: confirm again. */
        data object StepUpNotAccepted : Problem
        /** 403 (not a step-up): the step belongs to another role, the person decided another step, or it is their own claim. */
        data object NotYours : Problem
        /** 404: the claim is not there for this person. */
        data object Gone : Problem
        /** 409: no step is pending, or another decision landed first. */
        data object Changed : Problem
        /** 400: a refusal or request for changes without a comment. */
        data object NeedsComment : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface State {
        data object Idle : State
        data class StepUp(val busy: Boolean = false, val problem: Problem? = null) : State
        data class Refused(val problem: Problem) : State
        data class Decided(val claim: ExpenseClaim) : State
    }

    private class Pending(val id: String, val decision: ClaimDecision, val comment: String?) {
        override fun toString(): String = "Pending(<redacted>)"
    }

    private var pending: Pending? = null
    private var generation = 0

    fun open(): State { pending = null; generation++; return State.Idle }

    fun close() { pending = null; generation++ }

    /** True while a decision is held for a step-up. */
    val holdsDecision: Boolean get() = pending != null

    suspend fun decide(id: String, decision: ClaimDecision, comment: String?): State {
        if (!ClaimDecision.commentFits(decision, comment)) return State.Refused(Problem.NeedsComment)
        return answer(Pending(id, decision, comment?.trim()?.takeIf { it.isNotEmpty() }), afterStepUp = false, generation)
    }

    suspend fun confirmStepUp(code: String): State {
        val waiting = pending ?: return State.Idle
        val asked = generation
        return when (val a = source.confirmClaimStepUp(code.trim())) {
            is StepUpAnswer.Confirmed -> if (asked == generation && pending === waiting) answer(waiting, afterStepUp = true, asked) else State.Idle
            StepUpAnswer.WrongCode -> State.StepUp(problem = Problem.WrongCode)
            StepUpAnswer.NoAuthenticator -> done(State.Refused(Problem.NoAuthenticator))
            is StepUpAnswer.Failed ->
                if (a.error == ApiError.SignInAgain || a.error == ApiError.UpdateRequired) done(State.Refused(Problem.Error(a.error)))
                else State.StepUp(problem = Problem.Error(a.error))
        }
    }

    private suspend fun answer(request: Pending, afterStepUp: Boolean, asked: Int): State =
        when (val r = source.decideClaim(request.id, request.decision, request.comment)) {
            is ApiResult.Ok -> done(State.Decided(r.value))
            is ApiResult.Failed -> when (val e = r.error) {
                ApiError.StepUpRequired ->
                    if (afterStepUp) done(State.Refused(Problem.StepUpNotAccepted))
                    else if (asked == generation) { pending = request; State.StepUp() } else State.Idle
                is ApiError.Forbidden -> done(State.Refused(Problem.NotYours))
                ApiError.NotFound -> done(State.Refused(Problem.Gone))
                is ApiError.Conflict -> done(State.Refused(Problem.Changed))
                is ApiError.Invalid -> done(State.Refused(Problem.NeedsComment))
                else -> done(State.Refused(Problem.Error(e)))
            }
        }

    private fun done(state: State): State { pending = null; return state }

    companion object {
        /** The roles the contract lets read the queue (step 1.3): never a teacher. */
        val APPROVER_ROLES: Set<Role> = setOf(Role.STAFF, Role.VICE_PRINCIPAL, Role.PRINCIPAL, Role.BOARD)

        /** The queue opens only for an approver role whose own list says they may decide claims. */
        fun mayOpenQueue(role: Role?, mine: ExpenseClaims?): Boolean = role in APPROVER_ROLES && mine?.canApprove == true

        /** Decide shows only on someone else's claim with a step waiting, for a person who may open the queue and write. */
        fun mayDecide(role: Role?, mine: ExpenseClaims?, canWrite: Boolean, claim: ExpenseClaim): Boolean =
            canWrite && mayOpenQueue(role, mine) && claim.awaitsDecision
    }
}
