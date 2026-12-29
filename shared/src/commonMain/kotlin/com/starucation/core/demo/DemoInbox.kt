package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.InboxApi
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.data.NewMail
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.model.Role

/**
 * The demo's inbox: the dataset's made-up messages for this persona in the inbox folder, newest first; the other
 * folders are empty. A message reads as unread until the demo marks it done, as on home. A reply or a new message is
 * accepted and kept nowhere; a new message may go to the made-up staff who wrote to this persona. No network call.
 */
internal class DemoInbox(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    private val personaId: String,
    private val nowIso: (hoursAgo: Int) -> String,
) : InboxData {
    override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> {
        if (page < 1) return ApiResult.Failed(ApiError.Invalid(null))
        val all = if (folder == MailFolder.INBOX) messages() else emptyList()
        val size = MailFolder.MAIL_PAGE_SIZE
        val items = all.drop((page - 1) * size).take(size)
        return ApiResult.Ok(MailPage(items, all.size, messages().count { it.unread }, page, size))
    }

    override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> {
        if (item.isSystem || MailRules.body(body) == null) return ApiResult.Failed(ApiError.Invalid(null))
        // The demo sends nothing anywhere; it keeps the platform's limits so the screens behave the same.
        if (!ReceiptLimits.INBOX.sendableAll(files)) return ApiResult.Failed(ApiError.Invalid(null))
        replies += 1
        return ApiResult.Ok(MailSent("demo-reply-$replies", 1, flagged = false, heldFromGuardian = false, notice = null))
    }

    // As on the platform, a pupil may not start a message; anyone else may write to the made-up staff who wrote to them.
    override suspend fun recipients(): ApiResult<MailDirectory> {
        if (isPupil()) return ApiResult.Failed(ApiError.NotFound)
        val users = data.messages.filter { it.forId == personaId }.map { it.from }.distinct().mapIndexed { i, name ->
            MailContact("demo-staff-${i + 1}", name, "STAFF", "")
        }
        return ApiResult.Ok(MailDirectory(users, emptyList(), readOnly = false, monitored = false, staffScreened = false))
    }

    override suspend fun send(mail: NewMail, files: List<ReceiptFile>): ApiResult<MailSent> {
        if (isPupil() || InboxApi.newBody(mail) == null || !ReceiptLimits.INBOX.sendableAll(files)) {
            return ApiResult.Failed(ApiError.Invalid(null))
        }
        replies += 1
        val reached = mail.to.distinctBy { it.id }.size + mail.groups.sumOf { it.count }
        return ApiResult.Ok(MailSent("demo-new-$replies", reached, flagged = false, heldFromGuardian = false, notice = null))
    }

    private var replies = 0

    private fun isPupil() = data.personas.firstOrNull { it.id == personaId }?.role == Role.STUDENT

    private fun messages(): List<MailItem> = data.messages.filter { it.forId == personaId }.sortedBy { it.hoursAgo }.map { m ->
        MailItem(
            id = m.id, mailId = m.id, subject = m.subject, preview = "",
            sender = MailPerson("demo-sender-${m.id}", m.from, "STAFF"),
            recipients = listOf(MailPerson(personaId, "", "")), recipientCount = 1, recipientsWithheld = false,
            createdAt = nowIso(m.hoursAgo), readAt = if (m.unread && !progress.isDone(m.id)) null else nowIso(0),
            starred = false, archived = false, replyCount = 0, isSystem = false, parentId = null,
        )
    }
}
