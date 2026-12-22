package com.starucation.app

import com.starucation.app.ui.screens.ChatModel
import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.SendNote
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatChild
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatMessage
import com.starucation.core.data.ChatPerson
import com.starucation.core.data.ChatPreview
import com.starucation.core.data.ChatSent
import com.starucation.core.data.ChatState
import com.starucation.core.data.ChatTarget
import com.starucation.core.data.ChatThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TEACHER = ChatPerson("s1", "Teacher One", "TEACHER")
private val CHILD = ChatChild("c1", "Child One")
private val CONTACT = ChatContact("s1", "Teacher One", "TEACHER", CHILD)

/**
 * Writing in chat (D-095): one POST per tap, the cursor after a send, the checks after an answer that may or may not have
 * landed, and the 409 paths. The fake keeps conversations as the platform would; a cursor is the count of messages read.
 */
class ChatComposerTest {
    private class Fake : ChatData {
        val threads = linkedMapOf<String, MutableList<ChatMessage>>()
        val blocked = mutableSetOf<String>()
        var posts = 0
        var clock = 10
        /** What the POST answers after it lands (null: the message does not land and [sendError] is returned). */
        var landsThen: ApiError? = null
        var sendError: ApiError? = null
        var readFails = 0
        var newThreadId = "t2"
        var listFails = 0
        var staffReplyOnNew = false
        /** A refusal every list or conversation read answers with, when set. */
        var listRefusal: ApiError? = null
        var threadRefusal: ApiError? = null

        fun at(): String = "2026-12-14T09:%02d:00Z".format(clock++)

        fun add(id: String, body: String, mine: Boolean): ChatMessage {
            val list = threads.getOrPut(id) { mutableListOf() }
            return ChatMessage("$id-m${list.size + 1}", body, mine, at(), null).also { list += it }
        }

        override suspend fun chats(): ApiResult<ChatList> = if (listRefusal != null) {
            ApiResult.Failed(listRefusal!!)
        } else if (listFails > 0) {
            listFails--
            ApiResult.Failed(ApiError.Offline)
        } else {
            list()
        }

        private fun list(): ApiResult<ChatList> = ApiResult.Ok(
            ChatList(
                threads.map { (id, ms) -> ChatThread(id, ChatState.OPEN, TEACHER, CHILD, ms.last().createdAt, ms.last().let { ChatPreview(it.body.take(3), it.mine) }, 0) },
                0, emptyList(), "School staff can read conversations here.",
            ),
        )

        override suspend fun chatContacts(): ApiResult<ChatList> = ApiResult.Ok(ChatList(emptyList(), 0, listOf(CONTACT), ""))

        override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> {
            threadRefusal?.let { return ApiResult.Failed(it) }
            if (readFails > 0) {
                readFails--
                return ApiResult.Failed(ApiError.Offline)
            }
            val ms = threads[id] ?: return ApiResult.Failed(ApiError.NotFound)
            val from = cursor?.toInt() ?: 0
            return ApiResult.Ok(ChatConversation(id, ChatState.OPEN, id in blocked, TEACHER, CHILD, ms.drop(from), "${ms.size}", false, null, false))
        }

        override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> = ApiResult.Ok(BlockResult(ChatState.OPEN, block))

        override suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent> {
            posts++
            sendError?.let { return ApiResult.Failed(it) }
            val id = when (to) {
                is ChatTarget.Reply -> to.threadId
                is ChatTarget.New -> threads.keys.firstOrNull { it in blocked } ?: newThreadId
            }
            if (id in blocked) return ApiResult.Failed(ApiError.Conflict("blocked"))
            val m = add(id, body, mine = true)
            if (to is ChatTarget.New && staffReplyOnNew) add(id, "Thanks, noted", mine = false)
            landsThen?.let { return ApiResult.Failed(it) }
            return ApiResult.Ok(ChatSent(m, id, "${threads.getValue(id).size}"))
        }
    }

    private fun model(fake: Fake) = ChatModel(fake, CoroutineScope(Dispatchers.Unconfined), { 0L }) { }

    private fun ChatModel.shown(): List<String> = (state.value.thread as Load.Ready).value.messages.map { it.id }

    private suspend fun openThread(fake: Fake, id: String = "t1"): ChatModel {
        val m = model(fake)
        m.refreshList()
        m.open(id)
        m.refreshThread()
        return m
    }

    @Test
    fun aStaffMessageWrittenBeforeTheSendIsNotSkipped() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello from school", mine = false) }
        val m = openThread(fake)
        // Staff write after the last read and before the guardian's send.
        fake.add("t1", "One more thing", mine = false)
        m.composer.edit("  Thank you  ")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertEquals(listOf("t1-m1", "t1-m2", "t1-m3"), m.shown())
        assertEquals("", m.state.value.draft)
        assertFalse(m.state.value.sending)
        // The next poll still sees what staff write after the send.
        fake.add("t1", "See you", mine = false)
        m.refreshThread()
        assertEquals(listOf("t1-m1", "t1-m2", "t1-m3", "t1-m4"), m.shown())
    }

    @Test
    fun anUncertainReplyThatLandedClearsTheDraft() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.landsThen = ApiError.Offline
        m.composer.edit("Thank you")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertNull(m.state.value.note)
        assertEquals("", m.state.value.draft)
        assertTrue("t1-m2" in m.shown())
    }

    @Test
    fun anUncertainReplyThatDidNotLandKeepsTheDraft() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.sendError = ApiError.Offline
        m.composer.edit("Thank you")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertEquals(SendNote.NOT_SENT, m.state.value.note)
        assertEquals("Thank you", m.state.value.draft)
    }

    @Test
    fun aLaterReadConfirmsWhatTheCheckCouldNotTell() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.landsThen = ApiError.Offline
        fake.readFails = 1
        m.composer.edit("Thank you")
        m.composer.send()
        // The check failed too: the app does not know, and does not say "Not sent".
        assertEquals(SendNote.UNCONFIRMED, m.state.value.note)
        assertEquals("Thank you", m.state.value.draft)
        // The next poll brings the guardian's own message: the line and the draft go, so it is not sent twice.
        m.refreshThread()
        assertNull(m.state.value.note)
        assertEquals("", m.state.value.draft)
        assertEquals(1, fake.posts)
    }

    @Test
    fun anUncertainNewMessageIsFoundEvenWhenStaffAlreadyReplied() = runBlocking {
        val fake = Fake().apply {
            landsThen = ApiError.Offline
            staffReplyOnNew = true
        }
        val m = model(fake)
        m.refreshList()
        m.composer.pick()
        m.composer.choose(CONTACT)
        m.composer.edit("Is the trip on Friday?")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertEquals("t2", m.state.value.openId)
        assertNull(m.state.value.note)
    }

    @Test
    fun anUnreadableNewConversationOpensWithTheDraftKeptUntilConfirmed() = runBlocking {
        val fake = Fake().apply { landsThen = ApiError.Offline }
        val m = model(fake)
        m.refreshList()
        m.composer.pick()
        m.composer.choose(CONTACT)
        m.composer.edit("Is the trip on Friday?")
        fake.readFails = 1
        m.composer.send()
        assertEquals("t2", m.state.value.openId)
        assertEquals(SendNote.UNCONFIRMED, m.state.value.note)
        assertEquals("Is the trip on Friday?", m.state.value.draft)
        assertEquals(1, fake.posts)
        // The conversation's first read shows the message: it did land, so the line and the draft go.
        m.refreshThread()
        assertNull(m.state.value.note)
        assertEquals("", m.state.value.draft)
        assertEquals(1, fake.posts)
    }

    @Test
    fun anUncertainNewMessageWithAnUnreadableListIsUnconfirmed() = runBlocking {
        val fake = Fake().apply { sendError = ApiError.Offline }
        val m = model(fake)
        m.refreshList()
        m.composer.pick()
        m.composer.choose(CONTACT)
        m.composer.edit("Is the trip on Friday?")
        fake.listFails = 1
        m.composer.send()
        assertEquals(SendNote.UNCONFIRMED, m.state.value.note)
        assertEquals("Is the trip on Friday?", m.state.value.draft)
        assertEquals(1, fake.posts)
    }

    @Test
    fun anUncertainNewMessageThatIsNotThereIsNotSent() = runBlocking {
        val fake = Fake().apply { sendError = ApiError.Offline }
        val m = model(fake)
        m.refreshList()
        m.composer.pick()
        m.composer.choose(CONTACT)
        m.composer.edit("Is the trip on Friday?")
        m.composer.send()
        // The list read worked and nothing moved: it is known not to have landed.
        assertEquals(SendNote.NOT_SENT, m.state.value.note)
        assertEquals("Is the trip on Friday?", m.state.value.draft)
    }

    @Test
    fun aNewMessageToABlockedConversationOffersUnblock() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        // The list is read before the conversation exists here, so the blocked one is only in a fresh read.
        m.refreshList()
        fake.add("t3", "Earlier", mine = true)
        fake.blocked += "t3"
        m.composer.pick()
        m.composer.choose(CONTACT)
        m.composer.edit("Hello again")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertEquals("t3", m.state.value.openId)
        assertTrue(m.state.value.asking)
        assertEquals("Hello again", m.state.value.draft)
    }

    @Test
    fun aReplyRefusedAsBlockedSaysNotSentWhenTheReadFails() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.blocked += "t1"
        fake.readFails = 1
        m.composer.edit("Thank you")
        m.composer.send()
        assertEquals(1, fake.posts)
        assertFalse(m.state.value.asking)
        assertEquals(SendNote.NOT_SENT, m.state.value.note)
        assertEquals("Thank you", m.state.value.draft)
    }

    @Test
    fun aClosedConversationGetsTheNeutralLine() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.sendError = ApiError.NotFound
        m.composer.edit("Thank you")
        m.composer.send()
        assertEquals(SendNote.CANT_SEND, m.state.value.note)
        assertEquals("", m.state.value.draft)
    }

    // ---- refusals (TEST-6) -------------------------------------------------------------------------

    @Test
    fun aRefusedListHidesChatAndIsReported() = runBlocking {
        for (refusal in listOf(ApiError.Forbidden("chat_disabled"), ApiError.Forbidden(null), ApiError.NotFound)) {
            val fake = Fake().apply { add("t1", "Hello", mine = false); listRefusal = refusal }
            val reported = mutableListOf<ApiError>()
            val m = ChatModel(fake, CoroutineScope(Dispatchers.Unconfined), { 0L }) { reported += it }
            m.refreshList()
            assertTrue(refusal.toString(), m.state.value.hidden)
            assertEquals(null, m.state.value.openId)
            assertEquals(listOf(refusal), reported)
        }
    }

    @Test
    fun aConversationRefusedOrMissingBehavesAsGone() = runBlocking {
        // Another school's conversation, or one taken away, reads as missing; nothing of it stays on screen.
        for (refusal in listOf(ApiError.NotFound, ApiError.Forbidden("not_participant"))) {
            val fake = Fake().apply { add("t1", "Hello", mine = false) }
            val m = openThread(fake)
            fake.threadRefusal = refusal
            m.refreshThread()
            assertTrue(refusal.toString(), m.state.value.gone)
        }
    }

    @Test
    fun aPassingFailureKeepsTheConversation() = runBlocking {
        val fake = Fake().apply { add("t1", "Hello", mine = false) }
        val m = openThread(fake)
        fake.readFails = 1
        m.refreshThread()
        assertFalse(m.state.value.gone)
        assertEquals(listOf("t1-m1"), m.shown())
    }
}
