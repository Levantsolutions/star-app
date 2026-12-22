package com.starucation.core.forms

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipResult
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipView

/**
 * Signing a permission slip (contract v1 step 1.2, wiring step 3d-2). The signature is the name the person types,
 * never pre-filled; the full consent text and the step-up notice show before the sign button, and the button works
 * only once every child has a decision, the name is typed and consent is ticked.
 *
 * A 403 `step_up_required` asks for a code (`POST step-up`) and the same request is then sent once more, exactly as
 * before; a second refusal is shown as a problem, never looped. The pending signature (with the typed name) is held
 * in memory only while a step-up is open and dropped as soon as it is answered, on [close] and on sign-out (the owner
 * drops the flow). Nothing is stored or logged.
 */
class SlipFlow(private val source: FormsData) {

    sealed interface Problem {
        data object WrongCode : Problem
        /** 403 `two_step_setup_required` on step-up: the account has no authenticator app. */
        data object NoAuthenticator : Problem
        /** The repeated request was refused again for a step-up: the app does not ask a third time. */
        data object StepUpNotAccepted : Problem
        /** 409: the wording changed since it was shown, or the slip closed. The slip is opened again. */
        data object Changed : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface State {
        /** Nothing on its way. */
        data object Idle : State
        data object Sending : State
        data class StepUp(val busy: Boolean = false, val problem: Problem? = null) : State
        data class Refused(val problem: Problem) : State
        data class Signed(val result: SlipResult) : State
    }

    private class Pending(val formId: String, val signature: SlipSignature) {
        override fun toString(): String = "Pending(<redacted>)"
    }

    private var pending: Pending? = null

    /** Moves on at every open and close, so an answer to an older request can neither hold nor re-send a signature. */
    private var generation = 0

    fun open(): State { pending = null; generation++; return State.Idle }

    /** Leaves the slip: a held signature is dropped, and an answer still on its way cannot hold one again. */
    fun close() { pending = null; generation++ }

    /** True while a typed name is held for a step-up. */
    val holdsSignature: Boolean get() = pending != null

    suspend fun sign(formId: String, signature: SlipSignature): State = answer(Pending(formId, signature), afterStepUp = false, generation)

    /** The code typed into the step-up prompt: an authenticator code or a recovery code. */
    suspend fun confirmStepUp(code: String): State {
        val waiting = pending ?: return State.Idle
        val asked = generation
        return when (val a = source.confirmStepUp(code.trim())) {
            // Re-sent only if the person is still on that prompt: leaving it while the code was checked sends nothing.
            is StepUpAnswer.Confirmed -> if (asked == generation && pending === waiting) answer(waiting, afterStepUp = true, asked) else State.Idle
            StepUpAnswer.WrongCode -> State.StepUp(problem = Problem.WrongCode)
            StepUpAnswer.NoAuthenticator -> done(State.Refused(Problem.NoAuthenticator))
            is StepUpAnswer.Failed ->
                if (a.error == ApiError.SignInAgain || a.error == ApiError.UpdateRequired) done(State.Refused(Problem.Error(a.error)))
                else State.StepUp(problem = Problem.Error(a.error))
        }
    }

    private suspend fun answer(request: Pending, afterStepUp: Boolean, asked: Int): State =
        when (val r = source.signSlip(request.formId, request.signature)) {
            is ApiResult.Ok -> done(State.Signed(r.value))
            is ApiResult.Failed -> when (r.error) {
                ApiError.StepUpRequired ->
                    if (afterStepUp) done(State.Refused(Problem.StepUpNotAccepted))
                    else if (asked == generation) { pending = request; State.StepUp() } else State.Idle
                is ApiError.Conflict -> done(State.Refused(Problem.Changed))
                else -> done(State.Refused(Problem.Error(r.error)))
            }
        }

    /** Every answer that ends the request drops the held signature. */
    private fun done(state: State): State { pending = null; return state }

    companion object {
        /**
         * Whether the app can sign this slip at all: the platform allows it and it asks no required question the app
         * cannot answer (D-120). A closed
         * slip still takes a withdrawal of a permission given (contract: 409 for anything else), so `withdrawOnly`
         * counts even if `canSign` is false; [allows] then accepts withdrawals only.
         */
        fun signable(detail: FormDetail, canWrite: Boolean): Boolean {
            val slip = detail.slip ?: return false
            return canWrite && (slip.canSign || slip.withdrawOnly) && !detail.needsWeb && choosable(slip).isNotEmpty()
        }

        /**
         * The signature to send, or null while something is missing: a decision for each child (or, on a slip that
         * only allows withdrawals, one or more withdrawals of a permission given), an answer to each required question
         * the app answers, the typed name, and consent. Answers are trimmed; empty ones, and any for a question the
         * app does not answer or the slip does not ask, are left out.
         */
        fun signature(
            detail: FormDetail,
            decisions: Map<String, SlipDecision>,
            typedName: String,
            consent: Boolean,
            answers: Map<String, String> = emptyMap(),
        ): SlipSignature? {
            val slip = detail.slip ?: return null
            val name = typedName.trim()
            // A slip that must be signed on the website is never signed here, whatever the page holds.
            if (!consent || name.isEmpty() || detail.needsWeb || !allows(slip, decisions)) return null
            // A withdrawal asks no questions and sends no answers, so it never overwrites answers given on the web
            // and is never held up by them (D-120(3)).
            val given = if (slip.withdrawOnly) emptyMap() else answersToSend(detail, answers) ?: return null
            val ordered = slip.children.mapNotNull { c -> decisions[c.id]?.let { c.id to it } }
            return SlipSignature(ordered, name, slip.formChecksum, given)
        }

        /** The answers to send, in the form's order, or null while a required one is empty or one is too long. */
        fun answersToSend(detail: FormDetail, answers: Map<String, String>): Map<String, String>? {
            val out = LinkedHashMap<String, String>()
            for (q in detail.answerable) {
                val kind = q.answer ?: continue
                val text = answers[q.id]?.trim().orEmpty()
                if (text.length > kind.maxLength) return null
                if (text.isEmpty()) { if (q.required) return null else continue }
                out[q.id] = text
            }
            return out
        }

        /** The required questions the app answers that are still empty (none on a withdrawal): the page marks them. */
        fun unanswered(detail: FormDetail, answers: Map<String, String>): List<String> =
            if (detail.slip?.withdrawOnly == true) emptyList()
            else detail.answerable.filter { it.required && answers[it.id]?.trim().isNullOrEmpty() }.map { it.id }

        /** The decisions this slip accepts (contract: 409 for anything but a withdrawal on a closed slip). */
        fun allows(slip: SlipView, decisions: Map<String, SlipDecision>): Boolean {
            val ids = slip.children.map { it.id }.toSet()
            if (decisions.isEmpty() || !ids.containsAll(decisions.keys)) return false
            return if (slip.withdrawOnly) {
                decisions.all { (id, d) -> d == SlipDecision.DECLINED && slip.children.first { it.id == id }.mine?.decision == SlipDecision.GRANTED }
            } else {
                decisions.keys == ids
            }
        }

        /** The children a decision can be chosen for: every child, or on a withdraw-only slip those with permission given. */
        fun choosable(slip: SlipView): Set<String> =
            if (slip.withdrawOnly) slip.children.filter { it.mine?.decision == SlipDecision.GRANTED }.map { it.id }.toSet()
            else slip.children.map { it.id }.toSet()
    }
}
