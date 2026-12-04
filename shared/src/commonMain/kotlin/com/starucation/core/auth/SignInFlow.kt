package com.starucation.core.auth

import com.starucation.core.api.ApiError
import com.starucation.core.api.MobileApi
import com.starucation.core.api.NewSession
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
 */
class SignInFlow(
    private val api: MobileApi,
    private val nowMillis: () -> Long,
) {
    sealed interface State {
        data object EnterCredentials : State
        data class EnterCode(val attemptsLeft: Int, val wrongCode: Boolean) : State
        data class SignedIn(val session: NewSession, val fewRecoveryCodesLeft: Boolean) : State
        data class Refused(val refusal: Refusal) : State
        data object WrongCredentials : State
        data object ChallengeEnded : State
        data class Problem(val error: ApiError) : State
    }

    private var challenge: String? = null
    private var challengeStartedAt: Long = 0
    private var attemptsUsed = 0

    var state: State = State.EnterCredentials
        private set

    suspend fun submitCredentials(emailOrSignInId: String, password: String): State {
        reset()
        state = when (val answer = api.signIn(emailOrSignInId.trim(), password)) {
            is SignInAnswer.NeedsSecondStep -> {
                challenge = answer.challenge
                challengeStartedAt = nowMillis()
                State.EnterCode(CHALLENGE_ATTEMPTS, wrongCode = false)
            }
            is SignInAnswer.Refused -> State.Refused(answer.refusal)
            SignInAnswer.WrongCredentials -> State.WrongCredentials
            is SignInAnswer.Failed -> State.Problem(answer.error)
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
        state = when (val answer = api.secondStep(current, code)) {
            is SecondStepAnswer.SignedIn -> {
                reset()
                val left = answer.session.recoveryCodesLeft
                State.SignedIn(answer.session, fewRecoveryCodesLeft = left != null && left <= FEW_RECOVERY_CODES)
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

    fun startAgain() {
        reset()
        state = State.EnterCredentials
    }

    private fun isChallengeOver(): Boolean =
        attemptsUsed >= CHALLENGE_ATTEMPTS || nowMillis() - challengeStartedAt >= CHALLENGE_LIFETIME_MILLIS

    private fun reset() {
        challenge = null
        challengeStartedAt = 0
        attemptsUsed = 0
    }

    companion object {
        const val CHALLENGE_LIFETIME_MILLIS = 5 * 60 * 1000L
        const val CHALLENGE_ATTEMPTS = 5
        const val FEW_RECOVERY_CODES = 3
    }
}
