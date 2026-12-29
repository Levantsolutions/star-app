package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatSent
import com.starucation.core.data.ChatTarget
import com.starucation.core.data.ChatText
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Writing in chat (wiring step 8b, D-095): a reply in the open conversation, or a new conversation with one of the
 * contacts the platform listed (never a typed recipient). The draft lives in [ChatModel]'s state, in memory only.
 *
 * Each tap sends one POST, with no Idempotency-Key, and nothing is ever sent again by itself. While it is on its way the
 * field is read only and Send is off. After an answer that may or may not have landed, the conversation (or, for a new
 * one, the list) is read again with the cursor held when the send started: a message of the guardian's own with exactly
 * the sent text that was not there before means it landed, and the draft goes. A read that worked and shows it is not
 * there says "Not sent"; a read that failed says it couldn't confirm. Either way the draft stays for the person to decide.
 */
class ChatComposer internal constructor(
    private val chat: ChatModel,
    private val source: ChatData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    /** One send, as it stood when it started: what it may land as, and what was already there. */
    private class Attempt(
        val body: String,
        val to: ChatTarget,
        val page: Int,
        val run: Int,
        val seen: Set<String>,
        val cursor: String?,
        val lastAt: Map<String, String>?,
    )

    // The picker and the page that writes to one contact: a newer opening drops an older answer.
    private var run = 0

    private val store get() = chat.store

    /** The person typed: kept as typed, cut at 4000 characters without splitting an emoji. Ignored while a send is on its way. */
    fun edit(text: String) {
        val s = store.value
        if (s.sending) return
        store.value = s.copy(draft = ChatText.cut(text))
    }

    /** "New message": the contact picker, read from the list with `contacts=1`. */
    fun pick() {
        val s = store.value
        if (s.hidden || s.sending) return
        val asked = ++run
        store.value = s.copy(picking = true, contacts = Load.Loading, composeTo = null, draft = "", note = null)
        scope.launch {
            val r = chat.guarded { source.chatContacts() }
            val cur = store.value
            if (asked != run || !cur.picking) return@launch
            store.value = contactsRead(cur, r)
        }
    }

    private fun contactsRead(cur: ChatScreenState, r: ApiResult<ChatList>): ChatScreenState = when (r) {
        is ApiResult.Ok -> cur.copy(contacts = Load.Ready(r.value.contacts, now()), notice = r.value.notice.takeIf { it.isNotBlank() } ?: cur.notice)
        // As on the list: a 403, or a 404 with the add-on off, hides chat.
        is ApiResult.Failed -> {
            onError(r.error)
            val hide = r.error is ApiError.Forbidden || r.error == ApiError.NotFound
            if (hide) cur.copy(hidden = true, picking = false) else cur.copy(contacts = Load.Failed(r.error))
        }
    }

    /** A contact from the picker: the page that writes to them. */
    fun choose(contact: ChatContact) {
        val s = store.value
        if (!s.picking || s.sending) return
        run++
        store.value = s.copy(composeTo = contact, draft = "", note = null)
    }

    /** Back from the page that writes (to the picker) or from the picker (to the list). The draft goes. */
    fun back() {
        val s = store.value
        run++
        store.value = if (s.composeTo != null) s.copy(composeTo = null, draft = "", note = null) else s.copy(picking = false, contacts = Load.Loading)
    }

    /** The person's tap on Send: one POST, never repeated. Does nothing while one is on its way or the text does not fit. */
    fun send() {
        val s = store.value
        if (s.sending || s.hidden) return
        val body = ChatText.prepare(s.draft) ?: return
        val held = (s.thread as? Load.Ready)?.value
        val to: ChatTarget = when {
            s.openId != null && held != null && !s.gone -> ChatTarget.Reply(s.openId)
            s.openId == null && s.composeTo != null -> ChatTarget.New(s.composeTo.id, s.composeTo.child?.id)
            else -> return
        }
        val lastAt = (s.list as? Load.Ready)?.value?.threads?.associate { it.id to it.lastMessageAt }
        val attempt = Attempt(body, to, chat.page, run, held?.messages?.map { it.id }?.toSet().orEmpty(), held?.cursor, lastAt)
        store.value = s.copy(sending = true, note = null, problem = null)
        // A read already on its way is dropped, as for a block; messages merge by id either way.
        chat.threadReads++
        scope.launch { settle(attempt, chat.guarded { source.sendChat(body, to) }) }
    }

    /** True while the screen still shows the page the send started on. */
    private fun here(a: Attempt, s: ChatScreenState): Boolean = when (val to = a.to) {
        is ChatTarget.Reply -> s.openId == to.threadId && chat.page == a.page
        is ChatTarget.New -> s.openId == null && s.composeTo?.id == to.withId && run == a.run
    }

    private suspend fun settle(a: Attempt, r: ApiResult<ChatSent>) {
        chat.threadReads++
        val s = store.value
        if (!here(a, s)) {
            if (r is ApiResult.Failed) onError(r.error)
            store.value = s.copy(sending = false)
            return
        }
        when (r) {
            is ApiResult.Ok -> {
                landed(a, r.value)
                // What staff wrote between the held cursor and this send comes in with it; merged by id, nothing twice.
                if (a.to is ChatTarget.Reply) chat.refreshThread()
            }
            is ApiResult.Failed -> failed(a, s, r.error)
        }
    }

    /**
     * Sent: the draft goes, and the message joins the conversation (or the new conversation opens). The cursor stays where
     * it was, never the one in the answer: a staff message written after the last read but before this send would
     * otherwise fall behind it and not be shown until the conversation is opened again.
     */
    private fun landed(a: Attempt, sent: ChatSent) {
        if (a.to is ChatTarget.New) {
            chat.open(sent.threadId)
            store.value = store.value.copy(sending = false)
            return
        }
        val s = store.value
        val held = (s.thread as? Load.Ready)?.value
        val thread = held?.let { Load.Ready(it.copy(messages = ChatModel.merge(it.messages, listOf(sent.message))), now()) }
        store.value = s.copy(sending = false, draft = "", note = null, thread = thread ?: s.thread)
    }

    private suspend fun failed(a: Attempt, s: ChatScreenState, error: ApiError) {
        onError(error)
        when {
            // As in 8a: a 403 hides chat.
            error is ApiError.Forbidden -> store.value = s.copy(sending = false, hidden = true, openId = null, picking = false, composeTo = null, draft = "")
            // Anyone the guardian may not reach, a staff block among them: the neutral line, and no composer.
            error == ApiError.NotFound -> store.value = s.copy(sending = false, note = SendNote.CANT_SEND, draft = "")
            error is ApiError.Conflict -> blockedByMe(a, s)
            error is ApiError.TooManyRequests -> store.value = s.copy(sending = false, note = SendNote.LIMIT)
            StepUpFlow.uncertain(error) -> if (a.to is ChatTarget.Reply) recheckReply(a) else recheckNew(a)
            else -> store.value = s.copy(sending = false, note = SendNote.NOT_SENT)
        }
    }

    /**
     * 409: the guardian blocked this conversation. The conversation is read again and Unblock is offered through the
     * usual question; the draft stays. For a new message the conversation is found in the list and opened.
     */
    private suspend fun blockedByMe(a: Attempt, s: ChatScreenState) {
        val to = a.to
        val id = if (to is ChatTarget.Reply) to.threadId else blockedThread(a, to)
        if (id == null) {
            val cur = store.value
            store.value = if (here(a, cur)) cur.copy(sending = false, note = SendNote.NOT_SENT) else cur.copy(sending = false)
            return
        }
        if (to is ChatTarget.New) chat.open(id)
        store.value = store.value.copy(sending = false, draft = s.draft)
        val opened = chat.page
        chat.readThread(id, fresh = true)
        val cur = store.value
        // Closed, or closed and opened again, while the read was on its way: nothing is written onto the newer page.
        if (cur.openId != id || chat.page != opened) return
        val read = (cur.thread as? Load.Ready)?.value
        // Unblock is offered only when the read shows the block; otherwise "Not sent", so the next tap is not the same 409 again.
        store.value = if (read?.blockedByMe == true) cur.copy(asking = true, askedBlock = false) else cur.copy(note = SendNote.NOT_SENT)
    }

    /** The blocked conversation with this contact about this child, from a fresh read of the list (the one held may predate it). */
    private suspend fun blockedThread(a: Attempt, to: ChatTarget): String? {
        val r = chat.guarded { source.chats() }
        if (r is ApiResult.Failed) onError(r.error)
        val s = store.value
        if (!here(a, s)) return null
        val list = (r as? ApiResult.Ok)?.value ?: return null
        store.value = s.copy(list = Load.Ready(list, now()))
        return list.threads.firstOrNull { matches(it.with.id, it.child?.id, to) }?.id
    }

    /** An answer that may or may not have landed: read the conversation after the cursor held when the send started. */
    private suspend fun recheckReply(a: Attempt) {
        val id = (a.to as ChatTarget.Reply).threadId
        val r = chat.guarded { source.chat(id, a.cursor, null) }
        val s = store.value
        if (!here(a, s)) {
            store.value = s.copy(sending = false)
            return
        }
        val page = (r as? ApiResult.Ok)?.value
        if (r is ApiResult.Failed) onError(r.error)
        val arrived = page?.messages?.any { it.mine && it.body.trim() == a.body && it.id !in a.seen } == true
        val held = (s.thread as? Load.Ready)?.value
        val thread = if (page != null && held != null) Load.Ready(ChatModel.newer(held, page), now()) else s.thread
        // Not there after a read that worked: not sent. The read failed too: the app does not know, and says so.
        val note = when {
            arrived -> null
            page == null -> SendNote.UNCONFIRMED
            else -> SendNote.NOT_SENT
        }
        store.value = s.copy(sending = false, thread = thread, draft = if (arrived) "" else s.draft, note = note)
    }

    /**
     * The same for a new conversation: the list is read, and the conversation with this contact about this child whose
     * last message time moved since the send started is read in full. A message of the guardian's own with exactly the
     * sent text, newer than that conversation's last message before the send, means it landed. The list preview alone is
     * not trusted: it may be shortened, or staff may already have replied. "Not sent" only when a list read that worked,
     * from a list held before the send, shows it is not there; otherwise the screen says it couldn't confirm.
     */
    private suspend fun recheckNew(a: Attempt) {
        val to = a.to as ChatTarget.New
        val r = chat.guarded { source.chats() }
        val s = store.value
        if (!here(a, s)) {
            store.value = s.copy(sending = false)
            return
        }
        if (r is ApiResult.Failed) onError(r.error)
        val list = (r as? ApiResult.Ok)?.value
        if (list != null) store.value = s.copy(list = Load.Ready(list, now()))
        val before = a.lastAt
        val moved = list?.threads?.firstOrNull { t -> matches(t.with.id, t.child?.id, to) && before != null && before[t.id] != t.lastMessageAt }
        val landed = moved?.let { landedIn(it.id, before?.get(it.id), a) }
        val cur = store.value
        if (!here(a, cur)) {
            store.value = cur.copy(sending = false)
            return
        }
        if (moved == null || landed == false) {
            // Only a list read that worked, from a list held before the send, can say the message is not there.
            val known = list != null && before != null
            store.value = cur.copy(sending = false, note = if (known) SendNote.NOT_SENT else SendNote.UNCONFIRMED)
            return
        }
        chat.open(moved.id)
        // Landed: the conversation opens. Moved but could not be read: it opens with "couldn't confirm" and the draft kept,
        // so the guardian sees it and the next read can still confirm the message (and clear both) before any resend.
        val opened = store.value
        store.value = if (landed == true) {
            opened.copy(sending = false)
        } else {
            opened.copy(sending = false, note = SendNote.UNCONFIRMED, draft = cur.draft, firstRead = FirstRead(before?.get(moved.id)))
        }
    }

    /** Whether conversation [id] holds a message of the guardian's own with the sent text, newer than [after]; null when it could not be read. */
    private suspend fun landedIn(id: String, after: String?, a: Attempt): Boolean? {
        val r = chat.guarded { source.chat(id, null, null) }
        if (r is ApiResult.Failed) onError(r.error)
        val messages = (r as? ApiResult.Ok)?.value?.messages ?: return null
        val since = after?.let { instant(it) }
        return messages.any { it.mine && it.body.trim() == a.body && (since == null || (instant(it.createdAt) ?: return@any false) > since) }
    }

    private fun instant(iso: String): Long? = runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()

    private fun matches(withId: String, childId: String?, to: ChatTarget): Boolean =
        to is ChatTarget.New && withId == to.withId && childId == to.childId
}
