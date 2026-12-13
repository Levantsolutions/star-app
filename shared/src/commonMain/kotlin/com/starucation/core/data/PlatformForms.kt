package com.starucation.core.data

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.FormsApi
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.capability.PlatformFeatures

/**
 * Forms in real mode (step 1.2, feature `forms`). Reading needs the answer to list `forms`; signing a slip needs it
 * for writing. Without it nothing is sent and the area stays hidden. The step-up code goes only to the step-up route.
 */
class PlatformForms(
    private val api: FormsApi,
    private val security: AccountSecurityApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : FormsData {
    override suspend fun forms(): ApiResult<List<FormSummary>> =
        if (answers.value.has(PlatformFeatures.FORMS)) api.forms(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun form(id: String): ApiResult<FormDetail> =
        if (answers.value.has(PlatformFeatures.FORMS)) api.form(token(), id) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult> =
        if (answers.value.canWrite(PlatformFeatures.FORMS)) api.signSlip(token(), id, signature)
        else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun confirmStepUp(code: String): StepUpAnswer = security.stepUp(token(), code)
}
