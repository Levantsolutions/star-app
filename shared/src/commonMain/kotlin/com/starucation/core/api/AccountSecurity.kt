package com.starucation.core.api

import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.boolOrFalse
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import com.starucation.core.net.HttpResponse
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** `POST /api/v1/mobile/step-up` (step 1.1). */
sealed interface StepUpAnswer {
    /** The person is confirmed at this session until [until]; [byRecoveryCode] suggests new codes. */
    data class Confirmed(val byRecoveryCode: Boolean, val until: String) : StepUpAnswer
    /** 400 `code_invalid`. */
    data object WrongCode : StepUpAnswer
    /** 403 `two_step_setup_required`: the account has no authenticator app. */
    data object NoAuthenticator : StepUpAnswer
    data class Failed(val error: ApiError) : StepUpAnswer
}

/** `POST /api/auth/native/two-step/enrol` (step 1.7). The key is a secret: never logged or stored. */
sealed interface EnrolAnswer {
    data class Key(val otpauthUri: String, val manualKey: String, val expiresAt: String) : EnrolAnswer {
        override fun toString(): String = "EnrolAnswer.Key(<redacted>)"
    }
    /** 401 `challenge_gone`: sign in again. */
    data object ChallengeEnded : EnrolAnswer
    /** 409: two-step sign-in is already on. */
    data object AlreadyOn : EnrolAnswer
    data class Failed(val error: ApiError) : EnrolAnswer
}

/** `POST /api/auth/native/two-step/confirm` (step 1.7). Recovery codes are shown once and never stored. */
sealed interface ConfirmAnswer {
    data class SignedIn(val session: NewSession, val recoveryCodes: List<String>) : ConfirmAnswer {
        override fun toString(): String = "ConfirmAnswer.SignedIn($session, codes=<redacted>)"
    }
    data class PasswordChangeRequired(val changeTicket: String, val recoveryCodes: List<String>) : ConfirmAnswer {
        override fun toString(): String = "ConfirmAnswer.PasswordChangeRequired(<redacted>)"
    }
    data object WrongCode : ConfirmAnswer
    /** 401 `challenge_gone`. Codes present mean two-step sign-in is on: show them, then sign in again. */
    data class ChallengeEnded(val recoveryCodes: List<String>) : ConfirmAnswer {
        override fun toString(): String = "ConfirmAnswer.ChallengeEnded(codes=${recoveryCodes.size})"
    }
    data class Failed(val error: ApiError) : ConfirmAnswer
}

/** Why the platform refused a new password. */
enum class PasswordRule {
    /** 400: shorter than 8 characters, no letter or no digit, a common password, or equal to the current one. */
    WEAK,
    /** 422: contains part of the address, or equals the temporary password. */
    PERSONAL,
}

/** `POST /api/auth/native/password` and `POST /api/v1/mobile/account/password` (step 1.7). */
sealed interface PasswordAnswer {
    /** The password changed. Store the new session at once: every other session is signed out. */
    data class Changed(val session: NewSession) : PasswordAnswer
    data class Rejected(val rule: PasswordRule) : PasswordAnswer
    /** 403 `password_incorrect` (account route only). */
    data object CurrentPasswordWrong : PasswordAnswer
    /** 403 `step_up_required` (account route only). */
    data object StepUpRequired : PasswordAnswer
    /** 401 `challenge_gone` (temporary-password route): sign in again. */
    data object TicketEnded : PasswordAnswer
    /** 409 `conflict`: the password changed meanwhile. */
    data object Conflict : PasswordAnswer
    /**
     * 403 with a native refusal code (account route): the new password stands but the account may no longer
     * use the app; sign in again.
     */
    data class Refused(val refusal: Refusal) : PasswordAnswer
    data class Failed(val error: ApiError) : PasswordAnswer
}

/** `POST /api/v1/mobile/account/recovery-codes` (step 1.7). */
sealed interface RecoveryCodesAnswer {
    data class Codes(val recoveryCodes: List<String>) : RecoveryCodesAnswer {
        override fun toString(): String = "RecoveryCodesAnswer.Codes(${recoveryCodes.size})"
    }
    data object WrongCode : RecoveryCodesAnswer
    data object StepUpRequired : RecoveryCodesAnswer
    /** 409: two-step sign-in is off. */
    data object TwoStepOff : RecoveryCodesAnswer
    data class Failed(val error: ApiError) : RecoveryCodesAnswer
}

/**
 * Step-up, two-step set-up, passwords and recovery codes. Codes, keys, tickets and passwords pass through
 * once and are never stored or logged here.
 */
class AccountSecurityApi(
    private val api: MobileApi,
    /** Told when a step-up is confirmed by a recovery code, so the app can suggest new codes (D-115). Never told the code. */
    private val onRecoveryCodeUsed: () -> Unit = {},
) {

    suspend fun stepUp(token: String, code: String): StepUpAnswer {
        val body = buildJsonObject { put("code", code.trim()) }.toString()
        val response = when (val r = api.send(ContractV1.STEP_UP, token, body = body)) {
            is MobileApi.Sent.Response -> r.response
            is MobileApi.Sent.Error -> return StepUpAnswer.Failed(r.error)
        }
        return parsing({ StepUpAnswer.Failed(it) }) {
            when (response.status) {
                200 -> parseObject(response.body).let { StepUpAnswer.Confirmed(it.strOrNull("method") == "recovery", it.str("until")) }
                    .also { if (it.byRecoveryCode) onRecoveryCodeUsed() }
                400 -> StepUpAnswer.WrongCode
                403 -> if (api.codeOrNull(response) == Refusal.TWO_STEP_SETUP_REQUIRED.code) StepUpAnswer.NoAuthenticator
                       else StepUpAnswer.Failed(api.errorFor(response))
                else -> StepUpAnswer.Failed(api.errorFor(response))
            }
        }
    }

    suspend fun enrol(challenge: String): EnrolAnswer {
        val body = buildJsonObject { put("challenge", challenge) }.toString()
        val response = when (val r = api.send(ContractV1.TWO_STEP_ENROL, token = null, body = body)) {
            is MobileApi.Sent.Response -> r.response
            is MobileApi.Sent.Error -> return EnrolAnswer.Failed(r.error)
        }
        return parsing({ EnrolAnswer.Failed(it) }) {
            when (response.status) {
                200 -> parseObject(response.body).let { EnrolAnswer.Key(it.str("otpauthUri"), it.str("manualKey"), it.str("expiresAt")) }
                401 -> EnrolAnswer.ChallengeEnded
                409 -> EnrolAnswer.AlreadyOn
                else -> EnrolAnswer.Failed(api.errorFor(response))
            }
        }
    }

    suspend fun confirm(challenge: String, code: String): ConfirmAnswer {
        val body = buildJsonObject { put("challenge", challenge); put("code", code.trim()) }.toString()
        val response = when (val r = api.send(ContractV1.TWO_STEP_CONFIRM, token = null, body = body)) {
            is MobileApi.Sent.Response -> r.response
            is MobileApi.Sent.Error -> return ConfirmAnswer.Failed(r.error)
        }
        return parsing({ ConfirmAnswer.Failed(it) }) {
            when (response.status) {
                200 -> {
                    val json = parseObject(response.body)
                    val codes = json.arr("recoveryCodes").strings()
                    if (json.boolOrFalse("passwordChangeRequired")) ConfirmAnswer.PasswordChangeRequired(json.str("changeTicket"), codes)
                    else ConfirmAnswer.SignedIn(MobileApi.parseNewSession(json), codes)
                }
                401 -> {
                    val json = parseObject(response.body)
                    if (json.strOrNull("code") == CODE_INVALID) ConfirmAnswer.WrongCode
                    else ConfirmAnswer.ChallengeEnded(json.arrOrEmpty("recoveryCodes").strings())
                }
                // The contract names only 401 answers here; any other status is a plain failure, never a wrong code.
                else -> ConfirmAnswer.Failed(api.errorFor(response))
            }
        }
    }

    /** Replaces a temporary password with the change ticket from the second step or the set-up. */
    suspend fun changeTemporaryPassword(changeTicket: String, newPassword: String): PasswordAnswer {
        val body = buildJsonObject { put("changeTicket", changeTicket); put("newPassword", newPassword) }.toString()
        return password(ContractV1.NATIVE_PASSWORD, token = null, body)
    }

    /** Changes the signed-in account's password; needs a fresh `account.password` step-up. */
    suspend fun changePassword(token: String, currentPassword: String, newPassword: String): PasswordAnswer {
        val body = buildJsonObject { put("currentPassword", currentPassword); put("newPassword", newPassword) }.toString()
        return password(ContractV1.ACCOUNT_PASSWORD, token, body)
    }

    /** New recovery codes for a current authenticator [code]; needs a fresh `account.recovery` step-up. */
    suspend fun newRecoveryCodes(token: String, code: String): RecoveryCodesAnswer {
        val body = buildJsonObject { put("code", code.trim()) }.toString()
        val response = when (val r = api.send(ContractV1.ACCOUNT_RECOVERY_CODES, token, body = body)) {
            is MobileApi.Sent.Response -> r.response
            is MobileApi.Sent.Error -> return RecoveryCodesAnswer.Failed(r.error)
        }
        return parsing({ RecoveryCodesAnswer.Failed(it) }) {
            when (response.status) {
                200 -> RecoveryCodesAnswer.Codes(parseObject(response.body).arr("recoveryCodes").strings())
                400 -> if (api.codeOrNull(response) == CODE_INVALID) RecoveryCodesAnswer.WrongCode
                       else RecoveryCodesAnswer.Failed(api.errorFor(response))
                409 -> RecoveryCodesAnswer.TwoStepOff
                else -> when (val e = api.errorFor(response)) {
                    ApiError.StepUpRequired -> RecoveryCodesAnswer.StepUpRequired
                    else -> RecoveryCodesAnswer.Failed(e)
                }
            }
        }
    }

    private suspend fun password(route: Route, token: String?, body: String): PasswordAnswer {
        val response = when (val r = api.send(route, token, body = body)) {
            is MobileApi.Sent.Response -> r.response
            is MobileApi.Sent.Error -> return PasswordAnswer.Failed(r.error)
        }
        return parsing({ PasswordAnswer.Failed(it) }) { passwordAnswer(route, response) }
    }

    private fun passwordAnswer(route: Route, response: HttpResponse): PasswordAnswer = when (response.status) {
        200 -> PasswordAnswer.Changed(MobileApi.parseNewSession(parseObject(response.body)))
        400 -> PasswordAnswer.Rejected(PasswordRule.WEAK)
        422 -> PasswordAnswer.Rejected(PasswordRule.PERSONAL)
        409 -> PasswordAnswer.Conflict
        // On the ticket route a 401 is the ticket, not the session; on the account route it ends the session.
        401 -> if (route == ContractV1.NATIVE_PASSWORD) PasswordAnswer.TicketEnded else PasswordAnswer.Failed(ApiError.SignInAgain)
        403 -> passwordForbidden(api.codeOrNull(response))
        else -> PasswordAnswer.Failed(api.errorFor(response))
    }

    private fun passwordForbidden(code: String?): PasswordAnswer = when (code) {
        MobileApi.STEP_UP_REQUIRED -> PasswordAnswer.StepUpRequired
        PASSWORD_INCORRECT -> PasswordAnswer.CurrentPasswordWrong
        else -> {
            val refusal = Refusal.fromCode(code)
            if (refusal == Refusal.UNKNOWN) PasswordAnswer.Failed(ApiError.Forbidden(code)) else PasswordAnswer.Refused(refusal)
        }
    }

    private inline fun <T> parsing(failed: (ApiError) -> T, block: () -> T): T =
        try { block() } catch (ignored: JsonShapeException) { failed(ApiError.Unexpected) }

    companion object {
        const val PASSWORD_INCORRECT = "password_incorrect"
        const val CODE_INVALID = "code_invalid"
    }
}

/**
 * Runs [request]; when it answers [needsStepUp], asks the person to confirm with a code ([confirm] returns
 * true once `POST step-up` succeeded) and repeats the same request exactly once. A second refusal is returned
 * as it is: the app never loops.
 */
suspend fun <T> withStepUp(request: suspend () -> T, needsStepUp: (T) -> Boolean, confirm: suspend () -> Boolean): T {
    val first = request()
    if (!needsStepUp(first)) return first
    return if (confirm()) request() else first
}
