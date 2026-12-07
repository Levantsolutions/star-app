package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ConcernText
import com.starucation.core.data.ConcernsData

/**
 * Concerns in the demo: the text is checked and then dropped. Nothing is sent, and nothing is recorded, not even in
 * the demo's progress, so Reset demo has nothing to remove and no concern ever reaches the phone's storage.
 */
object DemoConcerns : ConcernsData {
    override suspend fun raiseConcern(text: String): ApiResult<Unit> =
        if (ConcernText.fits(text)) ApiResult.Ok(Unit) else ApiResult.Failed(ApiError.Invalid("concern"))
}
