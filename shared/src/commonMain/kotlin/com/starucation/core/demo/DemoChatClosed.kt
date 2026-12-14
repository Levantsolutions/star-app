package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList

/**
 * The demo dataset has no conversations, so chat (wiring step 8a) answers "not open to the app" in the demo: nothing
 * of it shows and nothing is sent anywhere.
 */
object DemoChatClosed : ChatData {
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun chats(): ApiResult<ChatList> = closed
    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> = closed
    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> = closed
}
