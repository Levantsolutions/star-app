package com.starucation.core.data

import com.starucation.core.api.ApiResult

/**
 * The school inbox (contract v1 step 1.2, feature `inbox`; wiring step 3d-4a): one page of a folder at a time. The
 * contract serves no message page and no mark-read, so a message shows as its subject and preview only. Every answer is
 * read fresh and held in memory only (docs/SECURITY.md): a subject, preview or name is never saved, logged or put in a
 * notification.
 */
interface InboxData {
    /** Page [page] (from 1) of [folder], newest first, [MailFolder.PAGE_SIZE] at a time. */
    suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage>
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

    override fun toString() = "MailItem(id=$id, unread=$unread, replies=$replyCount, system=$isSystem)"
}

/** One page of a folder, with the folder's total and the account's unread count. */
data class MailPage(val items: List<MailItem>, val total: Int, val unread: Int, val page: Int, val pageSize: Int) {
    /** Whether a later page has more. */
    val more: Boolean get() = page * pageSize < total
}
