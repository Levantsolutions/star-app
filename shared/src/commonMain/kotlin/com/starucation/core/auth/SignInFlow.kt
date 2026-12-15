package com.starucation.core.auth

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ConfirmAnswer
import com.starucation.core.api.EnrolAnswer
import com.starucation.core.api.MobileApi
import com.starucation.core.api.NewSession
import com.starucation.core.api.PasswordAnswer
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.api.SecondStepAnswer
import com.starucation.core.api.SignInAnswer

/**
 * The sign-in journey as a small state machine (section 5.2).
 *
 * The password is passed through once and never kept. The challenge lasts
 * [CHALLENGE_LIFETIME_MILLIS] and allows [CHALLENGE_ATTEMPTS] codes; the flow
 * tracks both so the person is told kindly to start again instead of seeing a
 * bare error.
 *
 * Step 1.7: the requests opt in to the set-up and temporary-password answers (D-073); a server without step 1.7
 * is asked again without the opt-in. The set-up challenge, the authenticator
 * key, the recovery codes and the change ticket live only in this object's memory and are dropped as soon as
 * the step ends; none is stored or logged.
 */
class SignInFlow(
    private val api: MobileApi,
    private val nowMillis: () -> Long,
) {
    private val security = AccountSecurityApi(api)

    sealed interface State {
        data object EnterCredentials : State
        data class EnterCode(val attemptsLeft: Int, val wrongCode: Boolean) : State
        /**
         * Signed in. [recoveryHint] is set when a recovery code answered the challenge (the platform then sends
         * `recoveryCodesLeft`), also when a temporary-password change came between (D-115, D-117).
         */
        data class SignedIn(val session: NewSession, val recoveryHint: RecoveryHint.Reason? = null) : State
        data class Refused(val refusal: Refusal) : State
        data object WrongCredentials : State

        /**
         * The platform refused the sign-in request itself (400 or 422, after the one repeat without the opt-in): the
         * email or sign-in ID was not in a shape it takes. The person is asked to check it; no server detail is shown.
         */
        data object CheckDetails : State
        data object ChallengeEnded : State
        data class Problem(val error: ApiError) : State

        /** Step 1.7: the password was right; two-step sign-in must be turned on first. [key] once fetched. */
        data class SetUpTwoStep(val key: SetupKey?, val wrongCode: Boolean, val attemptsLeft: Int) : State

        /** Recovery codes, shown once. [then] tells the screen what follows once the person has kept them. */
        data class KeepRecoveryCodes(val codes: List<String>, val then: AfterCodes) : State {
            override fun toString(): String = "KeepRecoveryCodes(${codes.size}, then=$then)"
        }

        /** Step 1.7: the account holds a temporary password; a new one is needed before signing in. */
        data class ChangeTemporaryPassword(val rejected: PasswordRule?) : State
    }

    /** The authenticator key, as text for an authenticator app. A secret: never logged or stored. */
    class SetupKey(val manualKey: String, val otpauthUri: String) {
        override fun toString(): String = "SetupKey(<redacted>)"
    }

    enum class AfterCodes { SIGNED_IN, CHANGE_PASSWORD, SIGN_IN_AGAIN }

    private var setupChallenge: String? = null
    private var setupStartedAt: Long = 0
    private var setupAttemptsUsed = 0
    private var setupKey: SetupKey? = null
    private var changeTicket: String? = null
    private var ticketStartedAt: Long = 0
    private var pendingSession: NewSession? = null

    /** The recovery-code hint earned at the challenge, held only until the temporary password is replaced. */
    private var hintAfterChange: RecoveryHint.Reason? = null

    private var challenge: String? = null
    private var challengeStartedAt: Long = 0
    private var attemptsUsed = 0

    var state: State = State.EnterCredentials
        private set

    suspend fun submitCredentials(emailOrSignInId: String, password: String): State {
        reset()
        state = when (val answer = api.signIn(emailOrSignInId.trim(), password, accept = true)) {
            is SignInAnswer.NeedsSecondStep -> {
                challenge = answer.challenge
                challengeStartedAt = nowMillis()
                State.EnterCode(CHALLENGE_ATTEMPTS, wrongCode = false)
            }
            is SignInAnswer.NeedsTwoStepSetup -> {
                setupChallenge = answer.challenge
                setupStartedAt = nowMillis()
                State.SetUpTwoStep(key = null, wrongCode = false, attemptsLeft = CHALLENGE_ATTEMPTS)
            }
            is SignInAnswer.Refused -> State.Refused(answer.refusal)
            SignInAnswer.WrongCredentials -> State.WrongCredentials
            is SignInAnswer.Failed -> if (answer.error is ApiError.Invalid) State.CheckDetails else State.Problem(answer.error)
        }
        return state
    }

    /** [code] is an authenticator code or a recovery code; both go to the same route. */
    suspend fun submitCode(code: String): State {
        val current = challenge
        if (current == null || isChallengeOver()) {
            reset()
            state = State.ChallengeEnded
            return state
        }
        attemptsUsed++
        state = when (val answer = api.secondStep(current, code, accept = true)) {
            is SecondStepAnswer.SignedIn -> {
                reset()
                State.SignedIn(answer.session, hintFor(answer.session.recoveryCodesLeft))
            }
            is SecondStepAnswer.PasswordChangeRequired -> {
                reset()
                startTicket(answer.changeTicket)
                // Kept for the password change that follows: the code used here is spent either way.
                hintAfterChange = hintFor(answer.recoveryCodesLeft)
                State.ChangeTemporaryPassword(rejected = null)
            }
            SecondStepAnswer.WrongCode ->
                if (attemptsUsed >= CHALLENGE_ATTEMPTS) { reset(); State.ChallengeEnded }
                else State.EnterCode(CHALLENGE_ATTEMPTS - attemptsUsed, wrongCode = true)
            SecondStepAnswer.ChallengeEnded -> { reset(); State.ChallengeEnded }
            is SecondStepAnswer.Refused -> { reset(); State.Refused(answer.refusal) }
            is SecondStepAnswer.Failed -> {
                // A network failure or an edge refusal does not use up an attempt the platform never saw.
                if (answer.error == ApiError.Offline || answer.error == ApiError.ServiceUnreachable) attemptsUsed--
                State.Problem(answer.error)
            }
        }
        return state
    }

    /** Fetches (or replaces) the authenticator key for the set-up challenge. */
    suspend fun fetchSetupKey(): State {
        val current = setupChallenge
        if (current == null || isSetupOver()) return ended()
        state = when (val answer = security.enrol(current)) {
            is EnrolAnswer.Key -> SetupKey(answer.manualKey, answer.otpauthUri).let {
                setupKey = it
                State.SetUpTwoStep(it, wrongCode = false, attemptsLeft = CHALLENGE_ATTEMPTS - setupAttemptsUsed)
            }
            EnrolAnswer.ChallengeEnded, EnrolAnswer.AlreadyOn -> return ended()
            is EnrolAnswer.Failed -> State.Problem(answer.error)
        }
        return state
    }

    /** Confirms the first code from the new authenticator entry; two-step sign-in turns on. */
    suspend fun confirmSetup(code: String): State {
        val current = setupChallenge
        if (current == null || isSetupOver()) return ended()
        state = when (val answer = security.confirm(current, code)) {
            is ConfirmAnswer.SignedIn -> {
                reset()
                pendingSession = answer.session
                State.KeepRecoveryCodes(answer.recoveryCodes, AfterCodes.SIGNED_IN)
            }
            is ConfirmAnswer.PasswordChangeRequired -> {
                reset()
                startTicket(answer.changeTicket)
                State.KeepRecoveryCodes(answer.recoveryCodes, AfterCodes.CHANGE_PASSWORD)
            }
            // Only a code the platform refused uses up one of the challenge's attempts.
            ConfirmAnswer.WrongCode ->
                if (++setupAttemptsUsed >= CHALLENGE_ATTEMPTS) return ended()
                else State.SetUpTwoStep(setupKey, wrongCode = true, attemptsLeft = CHALLENGE_ATTEMPTS - setupAttemptsUsed)
            is ConfirmAnswer.ChallengeEnded ->
                if (answer.recoveryCodes.isEmpty()) return ended()
                else { reset(); State.KeepRecoveryCodes(answer.recoveryCodes, AfterCodes.SIGN_IN_AGAIN) }
            is ConfirmAnswer.Failed -> State.Problem(answer.error)
        }
        return state
    }

    /** The person confirmed they kept the recovery codes; the codes leave memory here. */
    fun codesKept(): State {
        val shown = state as? State.KeepRecoveryCodes ?: return state
        state = when (shown.then) {
            AfterCodes.SIGNED_IN -> pendingSession?.let { State.SignedIn(it) } ?: State.ChallengeEnded
            AfterCodes.CHANGE_PASSWORD -> if (changeTicket != null) State.ChangeTemporaryPassword(rejected = null) else State.ChallengeEnded
            AfterCodes.SIGN_IN_AGAIN -> State.ChallengeEnded
        }
        pendingSession = null
        return state
    }

    /** Replaces the temporary password; the new password passes through once. */
    suspend fun submitNewPassword(newPassword: String): State {
        val ticket = changeTicket
        if (ticket == null || nowMillis() - ticketStartedAt >= TICKET_LIFETIME_MILLIS) return ended()
        state = when (val answer = security.changeTemporaryPassword(ticket, newPassword)) {
            is PasswordAnswer.Changed -> {
                val hint = hintAfterChange
                reset()
                State.SignedIn(answer.session, hint)
            }
            is PasswordAnswer.Rejected -> State.ChangeTemporaryPassword(answer.rule)
            is PasswordAnswer.Refused -> { reset(); State.Refused(answer.refusal) }
            is PasswordAnswer.Failed -> State.Problem(answer.error)
            PasswordAnswer.TicketEnded, PasswordAnswer.Conflict, PasswordAnswer.CurrentPasswordWrong,
            PasswordAnswer.StepUpRequired -> return ended()
        }
        return state
    }

    fun startAgain() {
        reset()
        state = State.EnterCredentials
    }

    private fun ended(): State {
        reset()
        state = State.ChallengeEnded
        return state
    }

    private fun startTicket(ticket: String) {
        changeTicket = ticket
        ticketStartedAt = nowMillis()
    }

    private fun isSetupOver(): Boolean =
        setupAttemptsUsed >= CHALLENGE_ATTEMPTS || nowMillis() - setupStartedAt >= SETUP_LIFETIME_MILLIS

    private fun isChallengeOver(): Boolean =
        attemptsUsed >= CHALLENGE_ATTEMPTS || nowMillis() - challengeStartedAt >= CHALLENGE_LIFETIME_MILLIS

    /** `recoveryCodesLeft` comes only when a recovery code answered the challenge; few left is the stronger hint. */
    private fun hintFor(left: Int?): RecoveryHint.Reason? = when {
        left == null -> null
        left <= FEW_RECOVERY_CODES -> RecoveryHint.Reason.FEW_LEFT
        else -> RecoveryHint.Reason.USED_ONE
    }

    private fun reset() {
        challenge = null
        challengeStartedAt = 0
        attemptsUsed = 0
        setupChallenge = null
        setupStartedAt = 0
        setupAttemptsUsed = 0
        setupKey = null
        changeTicket = null
        ticketStartedAt = 0
        pendingSession = null
        hintAfterChange = null
    }

    companion object {
        const val CHALLENGE_LIFETIME_MILLIS = 5 * 60 * 1000L
        const val CHALLENGE_ATTEMPTS = 5
        const val SETUP_LIFETIME_MILLIS = 15 * 60 * 1000L
        const val TICKET_LIFETIME_MILLIS = 10 * 60 * 1000L
        const val FEW_RECOVERY_CODES = 3
    }
}
