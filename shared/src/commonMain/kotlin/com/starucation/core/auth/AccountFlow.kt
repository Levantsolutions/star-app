package com.starucation.core.auth

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.NewSession
import com.starucation.core.api.PasswordAnswer
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.RecoveryCodesAnswer
import com.starucation.core.api.Refusal
import com.starucation.core.api.StepUpAnswer

/**
 * Settings > Account (contract step 1.7): changing the password and getting new recovery codes, each behind the
 * platform's step-up. A route that answers 403 `step_up_required` asks for a code (`POST step-up`) and is then sent
 * once more, exactly as before; a second refusal is shown as a problem, never looped.
 *
 * Passwords and codes are held in memory only while a step-up is open, so the same request can be repeated, and
 * are dropped as soon as it is answered, on [close] and on sign-out (the owner drops the flow). Nothing is stored
 * or logged; every state that carries a secret redacts it in `toString`.
 */
class AccountFlow(private val api: AccountSecurityApi, private val token: () -> String) {

    enum class Task { PASSWORD, RECOVERY_CODES }

    /** Why the form or the step-up prompt shows a message. */
    sealed interface Problem {
        data class Rejected(val rule: PasswordRule) : Problem
        data object CurrentPasswordWrong : Problem
        /** 409 on the password route: the password changed meanwhile. */
        data object PasswordChangedElsewhere : Problem
        data object WrongCode : Problem
        /** 409 on the recovery-codes route, or 403 `two_step_setup_required` on step-up. */
        data object TwoStepOff : Problem
        /** The repeated request was refused again for a step-up: the app does not ask a third time. */
        data object StepUpNotAccepted : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface State {
        data class Form(val task: Task, val busy: Boolean = false, val problem: Problem? = null) : State
        data class StepUp(val task: Task, val busy: Boolean = false, val problem: Problem? = null) : State
        /** New recovery codes, shown once. */
        data class Codes(val codes: List<String>) : State {
            override fun toString(): String = "Codes(${codes.size})"
        }
        /** Store [session] at once: the old token and every other session are signed out. */
        data class PasswordChanged(val session: NewSession) : State
        /** The new password stands but the account may no longer use the app ([refusal]), or the session ended. */
        data class SignInAgain(val refusal: Refusal?) : State
    }

    /** What a step-up repeats. Holds a secret, so it never prints one. */
    private sealed interface Pending {
        class Password(val current: String, val new: String) : Pending {
            override fun toString(): String = "Password(<redacted>)"
        }
        class Codes(val code: String) : Pending {
            override fun toString(): String = "Codes(<redacted>)"
        }
    }

    private var pending: Pending? = null
    private var closed = false

    /**
     * The token the last action was sent with, read once per action (a step-up and the request it repeats use the same
     * one), or null before any action. The owner matches an ending answer (a 401, a new session) to it, never to the
     * token showing when the answer comes back, which a password change may have replaced meanwhile (D-156, D-161).
     * A bearer token: compared only, never logged or shown.
     */
    var sentWith: String? = null
        private set

    /** Reads the token once for an action and remembers it as [sentWith]. */
    private fun tokenForAction(): String = token().also { sentWith = it.ifEmpty { null } }

    fun open(task: Task): State { pending = null; closed = false; return State.Form(task) }

    /** Leaves the flow: any held secret is dropped, and an answer still on its way cannot hold one again. */
    fun close() { pending = null; closed = true }

    suspend fun changePassword(current: String, new: String): State =
        send(Pending.Password(current, new), tokenForAction(), afterStepUp = false)

    suspend fun newRecoveryCodes(code: String): State = send(Pending.Codes(code.trim()), tokenForAction(), afterStepUp = false)

    /** The code typed into the step-up prompt: an authenticator code or a recovery code. */
    suspend fun confirmStepUp(code: String): State {
        val waiting = pending ?: return State.Form(Task.PASSWORD, problem = Problem.Error(ApiError.Unexpected))
        val task = taskOf(waiting)
        val used = tokenForAction()
        return when (val answer = api.stepUp(used, code.trim())) {
            is StepUpAnswer.Confirmed -> send(waiting, used, afterStepUp = true)
            StepUpAnswer.WrongCode -> State.StepUp(task, problem = Problem.WrongCode)
            StepUpAnswer.NoAuthenticator -> done(State.Form(task, problem = Problem.TwoStepOff))
            is StepUpAnswer.Failed ->
                if (answer.error == ApiError.SignInAgain) done(State.SignInAgain(null)) else State.StepUp(task, problem = Problem.Error(answer.error))
        }
    }

    private suspend fun send(request: Pending, used: String, afterStepUp: Boolean): State = when (request) {
        is Pending.Password -> passwordState(request, api.changePassword(used, request.current, request.new), afterStepUp)
        is Pending.Codes -> codesState(request, api.newRecoveryCodes(used, request.code), afterStepUp)
    }

    private fun passwordState(request: Pending, answer: PasswordAnswer, afterStepUp: Boolean): State {
        val form = { p: Problem -> done(State.Form(Task.PASSWORD, problem = p)) }
        return when (answer) {
            is PasswordAnswer.Changed -> done(State.PasswordChanged(answer.session))
            PasswordAnswer.StepUpRequired -> stepUp(request, Task.PASSWORD, afterStepUp)
            is PasswordAnswer.Rejected -> form(Problem.Rejected(answer.rule))
            PasswordAnswer.CurrentPasswordWrong -> form(Problem.CurrentPasswordWrong)
            PasswordAnswer.Conflict -> form(Problem.PasswordChangedElsewhere)
            is PasswordAnswer.Refused -> done(State.SignInAgain(answer.refusal))
            // Only the temporary-password route answers this; on the account route it is not expected.
            PasswordAnswer.TicketEnded -> form(Problem.Error(ApiError.Unexpected))
            is PasswordAnswer.Failed -> failed(Task.PASSWORD, answer.error)
        }
    }

    private fun codesState(request: Pending, answer: RecoveryCodesAnswer, afterStepUp: Boolean): State {
        val form = { p: Problem -> done(State.Form(Task.RECOVERY_CODES, problem = p)) }
        return when (answer) {
            is RecoveryCodesAnswer.Codes -> done(State.Codes(answer.recoveryCodes))
            RecoveryCodesAnswer.StepUpRequired -> stepUp(request, Task.RECOVERY_CODES, afterStepUp)
            RecoveryCodesAnswer.WrongCode -> form(Problem.WrongCode)
            RecoveryCodesAnswer.TwoStepOff -> form(Problem.TwoStepOff)
            is RecoveryCodesAnswer.Failed -> failed(Task.RECOVERY_CODES, answer.error)
        }
    }

    private fun stepUp(request: Pending, task: Task, afterStepUp: Boolean): State {
        if (afterStepUp) return done(State.Form(task, problem = Problem.StepUpNotAccepted))
        if (!closed) pending = request
        return State.StepUp(task)
    }

    private fun failed(task: Task, error: ApiError): State =
        done(if (error == ApiError.SignInAgain) State.SignInAgain(null) else State.Form(task, problem = Problem.Error(error)))

    /** Every answer that ends the request drops the held secret. */
    private fun done(state: State): State { pending = null; return state }

    private fun taskOf(p: Pending) = when (p) {
        is Pending.Password -> Task.PASSWORD
        is Pending.Codes -> Task.RECOVERY_CODES
    }

    /** True while a password or code is held for a step-up. */
    val holdsSecret: Boolean get() = pending != null
}
