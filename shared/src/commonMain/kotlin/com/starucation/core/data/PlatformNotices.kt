package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.NoticesApi
import com.starucation.core.capability.PlatformFeatures

/**
 * Family notices in real mode (step 1.2, feature `notices`). Reading needs the answer to list `notices`; cancelling
 * and sending need it for writing. Without it nothing is sent and the notices stay hidden.
 */
class PlatformNotices(
    private val api: NoticesApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : NoticesData {
    override suspend fun familyNotices(): ApiResult<FamilyNotices> =
        if (answers.value.has(PlatformFeatures.NOTICES)) api.notices(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice> =
        if (answers.value.canWrite(PlatformFeatures.NOTICES)) api.cancel(token(), id, kind) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun sendNotice(notice: NewNotice): ApiResult<FamilyNotice> =
        if (answers.value.canWrite(PlatformFeatures.NOTICES)) api.create(token(), notice) else ApiResult.Failed(ApiError.NotOpenToApp)
}
