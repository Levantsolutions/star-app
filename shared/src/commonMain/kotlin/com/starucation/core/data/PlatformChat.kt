package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.ChatApi
import com.starucation.core.capability.PlatformFeatures

/**
 * Chat in real mode (step chat, feature `chat`, wiring steps 8a and 8b). Reading needs the answer to list `chat`; a block
 * and a message need it for writing. Without it nothing is sent. The platform lists `chat` for guardians only, and the screens open
 * only for a guardian ([ChatGates]).
 */
class PlatformChat(
    private val api: ChatApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : ChatData {
    private val reads get() = answers.value.has(PlatformFeatures.CHAT)
    private val writes get() = answers.value.canWrite(PlatformFeatures.CHAT)
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun chats(): ApiResult<ChatList> = if (reads) api.list(token(), contacts = false) else closed

    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> =
        if (reads) api.thread(token(), id, cursor, before) else closed

    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> =
        if (writes) api.block(token(), id, block) else closed

    override suspend fun chatContacts(): ApiResult<ChatList> = if (reads) api.list(token(), contacts = true) else closed

    override suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent> =
        if (writes) api.send(token(), body, to) else closed
}
