package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatSent
import com.starucation.core.data.ChatTarget

/**
 * The demo dataset has no conversations, so chat (wiring steps 8a and 8b, D-095) answers "not open to the app" in the demo: nothing
 * of it shows and nothing is sent anywhere.
 */
object DemoChatClosed : ChatData {
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun chats(): ApiResult<ChatList> = closed
    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> = closed
    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> = closed
    override suspend fun chatContacts(): ApiResult<ChatList> = closed
    override suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent> = closed
}
