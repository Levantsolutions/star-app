package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.FeeReviewsApi
import com.starucation.core.capability.PlatformFeatures

/**
 * Event fee reviews in real mode (step 1.3, feature `events.fees`, wiring step 7c). Reading needs the answer to list
 * `events.fees`; a review needs it for writing. Without it nothing is sent. A note outside the contract's rules is
 * never sent either, whichever screen called.
 */
class PlatformFeeReviews(
    private val api: FeeReviewsApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : FeeReviewsData {
    private val reads get() = answers.value.has(PlatformFeatures.EVENTS_FEES)
    private val writes get() = answers.value.canWrite(PlatformFeatures.EVENTS_FEES)
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun feeReviews(): ApiResult<FeeReviews> = if (reads) api.list(token()) else closed

    override suspend fun reviewFee(id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision> = when {
        !writes -> closed
        !FeeDecision.noteFits(decision, note) -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.review(token(), id, decision, note)
    }
}
