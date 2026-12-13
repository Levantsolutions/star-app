package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.InboxApi
import com.starucation.core.capability.PlatformFeatures

/** The inbox in real mode (step 1.2, feature `inbox`). Read only while the answer lists `inbox`; otherwise nothing is sent. */
class PlatformInbox(
    private val api: InboxApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : InboxData {
    override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> =
        if (answers.value.has(PlatformFeatures.INBOX)) api.page(token(), folder, page) else ApiResult.Failed(ApiError.NotOpenToApp)
}
