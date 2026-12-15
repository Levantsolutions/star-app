package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.InboxApi
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits

/**
 * The inbox in real mode (step 1.2, feature `inbox`). Reading needs the answer to list `inbox`; a reply needs it for
 * writing, and only to a message the app offers a reply to; a new message and its list of recipients need it for
 * writing too. Otherwise nothing is sent.
 */
class PlatformInbox(
    private val api: InboxApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : InboxData {
    override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> =
        if (answers.value.has(PlatformFeatures.INBOX)) api.page(token(), folder, page) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> = when {
        !answers.value.canWrite(PlatformFeatures.INBOX) -> ApiResult.Failed(ApiError.NotOpenToApp)
        item.isSystem -> ApiResult.Failed(ApiError.Invalid(null))
        // Attachments within the school's limits only, each checked again: its type, size and a JPEG with no metadata.
        files.isNotEmpty() && !attachmentLimits().sendableAll(files) -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.reply(token(), item.replyParent, body, files)
    }

    override fun attachmentLimits(): ReceiptLimits = ReceiptLimits.inbox(answers.value)

    // The list serves only a new message, so it is read only where the answer allows writing.
    override suspend fun recipients(): ApiResult<MailDirectory> =
        if (answers.value.canWrite(PlatformFeatures.INBOX)) api.recipients(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun send(mail: NewMail, files: List<ReceiptFile>): ApiResult<MailSent> = when {
        !answers.value.canWrite(PlatformFeatures.INBOX) -> ApiResult.Failed(ApiError.NotOpenToApp)
        files.isNotEmpty() && !attachmentLimits().sendableAll(files) -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.send(token(), mail, files)
    }
}
