package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits

/**
 * The school inbox (contract v1 step 1.2, feature `inbox`; wiring steps 3d-4a and 3d-4b): one page of a folder at a
 * time, and a reply to a received message. The contract serves no message page and no mark-read, so a message shows as
 * its subject and preview only. Every answer is read fresh and held in memory only (docs/SECURITY.md): a subject,
 * preview, name or reply text is never saved, logged or put in a notification.
 */
interface InboxData {
    /** Page [page] (from 1) of [folder], newest first, [MailFolder.PAGE_SIZE] at a time. */
    suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage>

    /**
     * Replies to [item] with [body] (wiring step 3d-4b) and any attached [files] (step 10a, contract step 1.6). Sent once,
     * never retried. The files are held in memory only and never named by the person's file name.
     */
    suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile> = emptyList()): ApiResult<MailSent>

    /** What a reply may carry: the contract's 3 files, 4 MB together, narrowed by the school's answer. */
    fun attachmentLimits(): ReceiptLimits = ReceiptLimits.INBOX
}

/** The contract's limits on a message body (openapi `MailSend`). */
object MailRules {
    const val MAX_BODY = 20_000

    /** The body as it is sent: trimmed; null when empty or over the limit, so it is never sent. */
    fun body(text: String): String? = text.trim().takeIf { it.isNotEmpty() && it.length <= MAX_BODY }
}

/**
 * The school's answer to a sent message (201). When its safeguarding review flagged the message, [flagged] is true and
 * [notice] is the school's own plain text for the sender, shown exactly as returned. [toString] never prints the notice.
 * A success whose answer could not be read in full is still a sent message ([readable] false), so it is never offered
 * for sending again; whatever could be read, a notice above all, is kept.
 */
data class MailSent(
    val id: String?,
    val recipients: Int?,
    val flagged: Boolean,
    val heldFromGuardian: Boolean,
    val notice: String?,
    val readable: Boolean = true,
) {
    override fun toString() = "MailSent(id=$id, recipients=$recipients, flagged=$flagged, held=$heldFromGuardian, readable=$readable)"

    companion object {
        /** A success whose answer was not a JSON object at all. */
        val UNREADABLE = MailSent(null, null, flagged = false, heldFromGuardian = false, notice = null, readable = false)
    }
}

/** The folders the contract serves, by their wire names. */
enum class MailFolder(val wire: String) {
    INBOX("inbox"),
    SENT("sent"),
    STARRED("starred"),
    ARCHIVED("archived"),
    ;

    companion object {
        /** The contract's default page size. */
        const val PAGE_SIZE = 25
    }
}

/** A person on a message: a name and the school's role text. The id is kept for replies. */
data class MailPerson(val id: String, val name: String, val role: String) {
    override fun toString() = "MailPerson(role=$role)"
}

/** One message in a folder. Subject and preview are plain text from people; [toString] prints neither, nor any name. */
data class MailItem(
    val id: String,
    val mailId: String,
    val subject: String,
    val preview: String,
    val sender: MailPerson,
    val recipients: List<MailPerson>,
    val recipientCount: Int,
    /** True when the school does not show who else received it; only [recipientCount] is known then. */
    val recipientsWithheld: Boolean,
    val createdAt: String,
    val readAt: String?,
    val starred: Boolean,
    val archived: Boolean,
    val replyCount: Int,
    /** Sent by the school's system rather than a person. */
    val isSystem: Boolean,
    val parentId: String?,
) {
    val unread: Boolean get() = readAt == null

    /** The id a reply names as its `parentId`. */
    val replyParent: String get() = mailId

    /** Whether the app offers a reply: a message a person sent to this account, listed in [folder]. */
    fun canReply(folder: MailFolder): Boolean = folder == MailFolder.INBOX && !isSystem

    override fun toString() = "MailItem(id=$id, unread=$unread, replies=$replyCount, system=$isSystem)"
}

/** One page of a folder, with the folder's total and the account's unread count. */
data class MailPage(val items: List<MailItem>, val total: Int, val unread: Int, val page: Int, val pageSize: Int) {
    /** Whether a later page has more. */
    val more: Boolean get() = page * pageSize < total
}
