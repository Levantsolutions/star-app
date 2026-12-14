package com.starucation.core.api

import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatChild
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatMessage
import com.starucation.core.data.ChatPerson
import com.starucation.core.data.ChatPreview
import com.starucation.core.data.ChatSent
import com.starucation.core.data.ChatState
import com.starucation.core.data.ChatTarget
import com.starucation.core.data.ChatText
import com.starucation.core.data.ChatThread
import com.starucation.core.json.arr
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Step chat (guardians' conversations with staff, feature `chat`), wiring step 8a: read and block; 8b: send. Exactly
 * the listed fields are read. Every route is a guardian's only (403 for anyone else) and 404 with the school's add-on
 * off or for a conversation that is not the guardian's. The block and send POSTs carry their listed fields only, with
 * no Idempotency-Key, and are never repeated on their own.
 */
class ChatApi(private val api: MobileApi) {

    /** `GET chat` (with `contacts=1` when [contacts]): the conversations, the unread total and the monitoring line. */
    suspend fun list(token: String, contacts: Boolean): ApiResult<ChatList> =
        api.call(ContractV1.CHAT, token, query = if (contacts) "contacts=1" else null) { parseList(it) }

    /**
     * `GET chat/{id}`: the latest page, what arrived after [cursor], or the page before [before]. Both together are
     * never sent (400 on the platform); an id the app would not put in a path reads as missing and is never sent.
     */
    suspend fun thread(token: String, id: String, cursor: String?, before: String?): ApiResult<ChatConversation> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        if (cursor != null && before != null) return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.CHAT_THREAD, token, query = query(cursor, before), pathId = id) { parseThread(it) }
    }

    /** `POST chat/{id}/block` `{ action: block | unblock }`: 200 `{ state, blockedByMe }`; 409 to unblock what is not blocked. */
    suspend fun block(token: String, id: String, block: Boolean): ApiResult<BlockResult> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.CHAT_BLOCK, token, body = blockBody(block), pathId = id) { parseBlock(it) }
    }

    /**
     * `POST chat` `{ body, threadId }` or `{ body, withId, childId }` (childId null for the office about no child): 200
     * `{ message, threadId, cursor }`; 404 for anyone the guardian may not reach, 409 when the guardian blocked the
     * conversation, 429 past the daily limits. A body outside 1 to 4000 characters after trimming is refused here
     * (400), and an id the app would not put in a path reads as missing; neither is sent.
     */
    suspend fun send(token: String, body: String, to: ChatTarget): ApiResult<ChatSent> {
        val text = ChatText.prepare(body) ?: return ApiResult.Failed(ApiError.Invalid(null))
        val ids = when (to) {
            is ChatTarget.Reply -> listOf(to.threadId)
            is ChatTarget.New -> listOfNotNull(to.withId, to.childId)
        }
        if (!ids.all(MobileApi::isPathId)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.CHAT_SEND, token, body = sendBody(text, to)) {
            ChatSent(parseMessage(it.obj("message")), it.str("threadId"), it.str("cursor"))
        }
    }

    /** The send body: exactly `body` and `threadId`, or `body`, `withId` and `childId` (an explicit null for the office). */
    private fun sendBody(text: String, to: ChatTarget): String = buildJsonObject {
        put("body", text)
        when (to) {
            is ChatTarget.Reply -> put("threadId", to.threadId)
            is ChatTarget.New -> {
                put("withId", to.withId)
                put("childId", to.childId)
            }
        }
    }.toString()

    companion object {
        fun query(cursor: String?, before: String?): String? = when {
            cursor != null -> "cursor=${MobileApi.encodeQuery(cursor)}"
            before != null -> "before=${MobileApi.encodeQuery(before)}"
            else -> null
        }

        fun blockBody(block: Boolean): String = buildJsonObject { put("action", if (block) "block" else "unblock") }.toString()

        fun parseList(o: JsonObject): ChatList = ChatList(
            threads = o.arr("threads").objects().map(::parseThreadRow).distinctBy { it.id },
            unread = o.int("unread"),
            contacts = o.arrOrEmpty("contacts").objects().map(::parseContact),
            notice = o.str("notice"),
        )

        fun parseThreadRow(o: JsonObject): ChatThread = ChatThread(
            id = o.str("id"),
            state = ChatState.of(o.str("state")),
            with = parsePerson(o.obj("with")),
            child = parseChild(o),
            lastMessageAt = o.str("lastMessageAt"),
            lastMessage = o.objOrNull("lastMessage")?.let { ChatPreview(it.str("body"), it.bool("mine")) },
            unread = o.int("unread"),
        )

        fun parseThread(o: JsonObject): ChatConversation = ChatConversation(
            id = o.str("id"),
            state = ChatState.of(o.str("state")),
            blockedByMe = o.bool("blockedByMe"),
            with = parsePerson(o.obj("with")),
            child = parseChild(o),
            messages = o.arr("messages").objects().map(::parseMessage).distinctBy { it.id },
            cursor = o.strOrNull("cursor"),
            more = o.bool("more"),
            earliest = o.strOrNull("earliest"),
            archived = o.bool("archived"),
        )

        fun parseMessage(o: JsonObject): ChatMessage = ChatMessage(
            id = o.str("id"),
            body = o.str("body"),
            mine = o.bool("mine"),
            createdAt = o.str("createdAt"),
            readAt = o.strOrNull("readAt"),
        )

        fun parseBlock(o: JsonObject): BlockResult = BlockResult(ChatState.of(o.str("state")), o.bool("blockedByMe"))

        private fun parsePerson(o: JsonObject): ChatPerson = ChatPerson(o.str("id"), o.str("name"), o.str("role"))

        private fun parseChild(o: JsonObject): ChatChild? = o.objOrNull("child")?.let { ChatChild(it.str("id"), it.str("name")) }

        private fun parseContact(o: JsonObject): ChatContact =
            ChatContact(o.str("id"), o.str("name"), o.str("role"), parseChild(o))
    }
}
