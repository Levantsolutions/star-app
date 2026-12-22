package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.host.ApiHost
import com.starucation.core.ok
import com.starucation.core.runSuspend
import kotlin.test.assertIs

/**
 * [ParserFuzz.check], after making sure [valid] itself reads as a success through [call]: a body the client already
 * refuses, or a call stopped before it is sent, would make every variant pass without reaching the parser.
 */
internal fun fuzz(name: String, valid: String, call: suspend (MobileApi) -> ApiResult<*>) {
    runSuspend {
        val api = MobileApi(FakeTransport(ok(valid)), ApiHost.production, "0.1.0", delay = {})
        assertIs<ApiResult.Ok<*>>(call(api), "$name: the valid answer must read as a success")
    }
    ParserFuzz.check(name, valid, call)
}

/** A sign-in or account answer as an [ApiResult]: its success cases are [ApiResult.Ok], anything else a failure. */
internal fun answered(answer: Any): ApiResult<Any> = when (answer) {
    is SecondStepAnswer.SignedIn, is SecondStepAnswer.PasswordChangeRequired,
    is StepUpAnswer.Confirmed, is EnrolAnswer.Key,
    is ConfirmAnswer.SignedIn, is ConfirmAnswer.PasswordChangeRequired,
    is PasswordAnswer.Changed, is RecoveryCodesAnswer.Codes -> ApiResult.Ok(answer)
    is SecondStepAnswer.Failed -> ApiResult.Failed(answer.error)
    is StepUpAnswer.Failed -> ApiResult.Failed(answer.error)
    is EnrolAnswer.Failed -> ApiResult.Failed(answer.error)
    is ConfirmAnswer.Failed -> ApiResult.Failed(answer.error)
    is PasswordAnswer.Failed -> ApiResult.Failed(answer.error)
    is RecoveryCodesAnswer.Failed -> ApiResult.Failed(answer.error)
    else -> ApiResult.Failed(ApiError.Unexpected)
}
