package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.Role

/**
 * A guardian's conversations with staff (contract step chat, feature `chat`, wiring step 8a: read and block;
 * 8b: send). Guardians only: the platform answers 403 to anyone else and the app never asks for anyone else.
 * Conversations are monitored, and the list's `notice` line is always shown. Nothing of a conversation is cached, logged,
 * put in a notification or kept after its screen closes; the messages are plain text.
 */
interface ChatData {
    /** The guardian's conversations, newest first, with the unread total and the monitoring line. */
    suspend fun chats(): ApiResult<ChatList>

    /** One conversation: the latest page, what arrived after [cursor], or the page before [before] (never both). */
    suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation>

    /** Blocks ([block] true) or unblocks the member of staff of one conversation. Sent once, never repeated by itself. */
    suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult>

    /** The list with the staff the guardian may write to (`contacts=1`), for a new conversation (wiring step 8b). */
    suspend fun chatContacts(): ApiResult<ChatList>

    /**
     * Sends one message [to] a conversation or a contact (wiring step 8b). [body] is trimmed and 1 to 4000 characters
     * ([ChatText]); anything else is refused here and never sent. Sent once, with no Idempotency-Key, never repeated.
     */
    suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent>
}

/** A conversation's state. Anything the app does not know reads as closed, so the app never offers more than it may. */
enum class ChatState(val wire: String) {
    OPEN("open"), CLOSED("closed");

    companion object {
        fun of(wire: String): ChatState = entries.firstOrNull { it.wire == wire } ?: CLOSED
    }
}

/** The member of staff a conversation is with (or a contact): id, name and role, as the platform words the role. */
data class ChatPerson(val id: String, val name: String, val role: String) {
    override fun toString(): String = "ChatPerson(id=$id)"
}

/** The guardian's own child a conversation is about; a conversation with the office about no child has none. */
data class ChatChild(val id: String, val name: String) {
    override fun toString(): String = "ChatChild(id=$id)"
}

/**
 * One message. [mine] says whose it is; there is never a sender id or a flag. A message of an erased person arrives as
 * "Message removed" and is shown as it comes. Messages cannot be edited or deleted.
 */
data class ChatMessage(val id: String, val body: String, val mine: Boolean, val createdAt: String, val readAt: String?) {
    override fun toString(): String = "ChatMessage(id=$id, mine=$mine)"
}

/** The last message of a conversation in the list, as the list shows it. */
data class ChatPreview(val body: String, val mine: Boolean) {
    override fun toString(): String = "ChatPreview(mine=$mine)"
}

/** One of the guardian's conversations in the list. */
data class ChatThread(
    val id: String,
    val state: ChatState,
    val with: ChatPerson,
    val child: ChatChild?,
    val lastMessageAt: String,
    val lastMessage: ChatPreview?,
    val unread: Int,
) {
    override fun toString(): String = "ChatThread(id=$id, state=$state, unread=$unread)"
}

/** A member of staff the guardian may start a conversation with, about one child or (the office) about none. */
data class ChatContact(val id: String, val name: String, val role: String, val child: ChatChild?) {
    override fun toString(): String = "ChatContact(id=$id)"
}

/** The list: the conversations, the unread total, the contacts when asked, and the monitoring line to show. */
data class ChatList(val threads: List<ChatThread>, val unread: Int, val contacts: List<ChatContact>, val notice: String) {
    override fun toString(): String = "ChatList(${threads.size} threads, unread=$unread, ${contacts.size} contacts)"
}

/**
 * One conversation. [cursor] asks for what arrives after this page; [more] says older messages exist, read with
 * [earliest] as `before`. [archived] and a closed [state] both mean no new message can be written.
 */
data class ChatConversation(
    val id: String,
    val state: ChatState,
    val blockedByMe: Boolean,
    val with: ChatPerson,
    val child: ChatChild?,
    val messages: List<ChatMessage>,
    val cursor: String?,
    val more: Boolean,
    val earliest: String?,
    val archived: Boolean,
) {
    /** True when the guardian cannot write here for a reason the app never names (closed, a staff block, a link). */
    val closedToMe: Boolean get() = !blockedByMe && (state == ChatState.CLOSED || archived)

    override fun toString(): String =
        "ChatConversation(id=$id, state=$state, blockedByMe=$blockedByMe, ${messages.size} messages, more=$more, archived=$archived)"
}

/** Where a message goes: into one of the guardian's conversations, or to a contact (a null [New.childId] is the office about no child). */
sealed interface ChatTarget {
    data class Reply(val threadId: String) : ChatTarget

    data class New(val withId: String, val childId: String?) : ChatTarget
}

/** The answer to a sent message: the message as the platform keeps it, its conversation and the cursor after it. */
data class ChatSent(val message: ChatMessage, val threadId: String, val cursor: String) {
    override fun toString(): String = "ChatSent(threadId=$threadId, message=${message.id})"
}

/**
 * A message's text (D-095): trimmed, then 1 to [MAX] characters. A character is a code point, so an emoji made of a
 * surrogate pair counts once and is never cut in half.
 */
object ChatText {
    const val MAX = 4000

    /** The characters in [text], a surrogate pair counting once. */
    fun length(text: String): Int {
        var n = 0
        var i = 0
        while (i < text.length) {
            i += step(text, i)
            n++
        }
        return n
    }

    /** [text] cut to at most [max] characters, never between the two halves of a surrogate pair. */
    fun cut(text: String, max: Int = MAX): String {
        var n = 0
        var i = 0
        while (i < text.length && n < max) {
            i += step(text, i)
            n++
        }
        return text.substring(0, i)
    }

    /** The text to send: [text] trimmed, or null when that is empty or longer than [MAX]. */
    fun prepare(text: String): String? = text.trim().takeIf { length(it) in 1..MAX }

    private fun step(text: String, i: Int): Int =
        if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
}

/** The answer to a block or an unblock. */
data class BlockResult(val state: ChatState, val blockedByMe: Boolean)

/** Who may use chat: a guardian only, while the capability answer lists `chat`. */
object ChatGates {
    fun mayUse(role: Role?, listed: Boolean): Boolean = listed && role == Role.GUARDIAN
}

/**
 * When chat asks again (D-094): an open conversation every 15 s and the list every 60 s, only while its screen is in
 * front. Three failed reads in a row stop the polling until a manual refresh; a 429 adds a 60 s pause and counts as a failure.
 */
object ChatPolling {
    const val THREAD_MS = 15_000L
    const val LIST_MS = 60_000L
    const val MAX_FAILS = 3
    const val RATE_PAUSE_MS = 60_000L

    /** The wait before the next read: the usual interval, plus a 60 s pause after a 429. */
    fun nextDelay(intervalMs: Long, rateLimited: Boolean): Long = if (rateLimited) intervalMs + RATE_PAUSE_MS else intervalMs

    /** True once [fails] reads in a row have failed: polling stops and the screen offers a manual refresh. */
    fun shouldStop(fails: Int): Boolean = fails >= MAX_FAILS
}
