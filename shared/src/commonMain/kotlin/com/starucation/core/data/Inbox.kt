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
    /** Page [page] (from 1) of [folder], newest first, [MailFolder.MAIL_PAGE_SIZE] at a time. */
    suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage>

    /**
     * Replies to [item] with [body] (wiring step 3d-4b) and any attached [files] (step 10a, contract step 1.6). Sent once,
     * never retried. The files are held in memory only and never named by the person's file name.
     */
    suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile> = emptyList()): ApiResult<MailSent>

    /** What a reply may carry: the contract's 3 files, 4 MB together, narrowed by the school's answer. */
    fun attachmentLimits(): ReceiptLimits = ReceiptLimits.INBOX

    /**
     * Whom a new message may go to (NATIVE-INBOX-RECIPIENTS-1, D-119): the people and groups the school's own compose
     * picker offers this account. Read fresh each time a new message is started and kept only while it is written.
     */
    suspend fun recipients(): ApiResult<MailDirectory>

    /** Sends a new message once, never retried, with any attached [files] (held in memory only, never named). */
    suspend fun send(mail: NewMail, files: List<ReceiptFile> = emptyList()): ApiResult<MailSent>
}

/** The contract's limits on a message (openapi `MailSend`). */
object MailRules {
    const val MAX_BODY = 20_000
    const val MAX_SUBJECT = 160
    const val MAX_RECIPIENTS = 500
    const val MAX_GROUPS = 20
    const val MAX_GROUP_ID = 80

    /** The body as it is sent: trimmed; null when empty or over the limit, so it is never sent. */
    fun body(text: String): String? = text.trim().takeIf { it.isNotEmpty() && it.length <= MAX_BODY }

    /** A new message's subject as it is sent: trimmed; null when empty or over the limit (required unless replying). */
    fun subject(text: String): String? = text.trim().takeIf { it.isNotEmpty() && it.length <= MAX_SUBJECT }

    /** Whether [mail] names someone and stays within the contract's counts; ids are sent once each. */
    fun addressed(mail: NewMail): Boolean {
        val ids = mail.to.map { it.id }.distinct()
        val groups = mail.groups.map { it.id }.distinct()
        return (ids.isNotEmpty() || groups.isNotEmpty()) && ids.size <= MAX_RECIPIENTS && groups.size <= MAX_GROUPS &&
            ids.none { it.isBlank() } && groups.none { it.isBlank() || it.length > MAX_GROUP_ID }
    }
}

/**
 * A person a new message may go to. [name] and [roleLabel] are text from the school, shown with automatic direction;
 * [toString] prints neither. The id is what the message names.
 */
data class MailContact(val id: String, val name: String, val role: String, val roleLabel: String) {
    val isPupil: Boolean get() = role == PUPIL_ROLE

    override fun toString() = "MailContact(role=$role)"

    companion object {
        const val PUPIL_ROLE = "STUDENT"
    }
}

/** A group a new message may go to, such as a class's guardians; [count] is how many people it reaches. */
data class MailGroup(val id: String, val label: String, val count: Int) {
    /** The school's own rule for a group that reaches pupils: everyone, every pupil, or a class. */
    val reachesPupils: Boolean get() = id == "all" || id == "role:STUDENT" || id.startsWith("class:")

    override fun toString() = "MailGroup(count=$count)"
}

/**
 * Whom this account may write to, exactly as the school's own compose picker lists it. [readOnly]: a former pupil or
 * guardian, who may read but not start a message. [staffScreened]: messages to pupils are checked by the school, said
 * whenever a pupil is addressed. [monitored]: this account's own messages are checked, said on every new message.
 * Held in memory while a message is written and never saved, logged or notified.
 */
data class MailDirectory(
    val users: List<MailContact>,
    val groups: List<MailGroup>,
    val readOnly: Boolean,
    val monitored: Boolean,
    val staffScreened: Boolean,
) {
    override fun toString() = "MailDirectory(users=${users.size}, groups=${groups.size}, readOnly=$readOnly)"
}

/** A new message: its people, groups, subject and text. [toString] prints no name, subject or text. */
data class NewMail(val to: List<MailContact>, val groups: List<MailGroup>, val subject: String, val body: String) {
    /** Whether it reaches a pupil, directly or through a group. */
    val reachesPupils: Boolean get() = to.any { it.isPupil } || groups.any { it.reachesPupils }

    override fun toString() = "NewMail(to=${to.size}, groups=${groups.size})"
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
        const val MAIL_PAGE_SIZE = 25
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
