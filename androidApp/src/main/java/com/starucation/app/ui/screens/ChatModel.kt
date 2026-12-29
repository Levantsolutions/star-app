package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatMessage
import com.starucation.core.data.ChatPolling
import com.starucation.core.data.ChatText
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The chat screens' state. Held in memory only, never saved, logged, put in a notification or kept in the offline copy
 * (docs/SECURITY.md, D-094); [ChatModel.leave] drops it when the screens close. [hidden] is set once the platform
 * refused the list (403, or 404 with the school's add-on off); [gone] once it answered 404 for the open conversation.
 * [listStale] and [threadStale] say polling stopped after three failed reads in a row, until a manual refresh.
 * [askedBlock] is the action the open question asks (true to block), fixed when it was asked. [notice] is the last
 * monitoring line the list gave, kept for the conversation. [draft] is the message being written (wiring step 8b): in
 * memory only, never in saved state, and gone on a send that landed, on closing its page, on [ChatModel.leave] and with
 * this model on sign-out. [picking] shows the contact picker and [composeTo] the page that writes to one contact.
 * [firstRead] is set only when a new conversation opens after an uncertain send that could not be checked.
 */
data class ChatScreenState(
    val list: Load<ChatList> = Load.Loading,
    val hidden: Boolean = false,
    val listStale: Boolean = false,
    val openId: String? = null,
    val thread: Load<ChatConversation> = Load.Loading,
    val threadStale: Boolean = false,
    val gone: Boolean = false,
    val loadingOlder: Boolean = false,
    val asking: Boolean = false,
    val askedBlock: Boolean = true,
    val notice: String? = null,
    val sending: Boolean = false,
    val problem: ApiError? = null,
    val pollRun: Int = 0,
    val draft: String = "",
    val note: SendNote? = null,
    val picking: Boolean = false,
    val contacts: Load<List<ChatContact>> = Load.Loading,
    val composeTo: ChatContact? = null,
    val firstRead: FirstRead? = null,
) {
    override fun toString(): String =
        "ChatScreenState(hidden=$hidden, openId=$openId, gone=$gone, sending=$sending, listStale=$listStale, threadStale=$threadStale, " +
            "draft=${draft.length} chars, note=$note, picking=$picking, composeTo=${composeTo?.id})"
}

/**
 * A new conversation opened with "couldn't confirm" before any of it was shown: its first read may confirm the message
 * if it holds one of the guardian's own with the kept text, newer than [after] (that conversation's last message time
 * before the send; null when it had none).
 */
data class FirstRead(val after: String?)

/**
 * What the composer says after a send that did not go through: not sent (a read showed it is not there; the draft stays),
 * unconfirmed (the answer was uncertain and the read to check failed too, so the app does not know; the draft stays),
 * the limit, or the neutral line.
 */
enum class SendNote { NOT_SENT, UNCONFIRMED, LIMIT, CANT_SEND }

/**
 * Guardian chat, read and block (wiring step 8a, D-094); writing is in [composer] (8b, D-095). The screen polls through [pollList] and [pollThread] only while
 * it is in front (lifecycle STARTED): an open conversation every 15 s, the list every 60 s, with the contract's GETs and
 * nothing else. Three failed reads in a row stop the polling until [refreshNow]; a 429 adds 60 s to the interval and counts as a
 * failure. A block or unblock is the person's own tap, sent once; after an uncertain failure or a 409 the conversation
 * is read again instead.
 */
class ChatModel(
    private val source: ChatData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    /** How one read went, for the polling loop. */
    internal enum class Tick { OK, FAILED, RATE_LIMITED, SUPERSEDED, END }

    private var listReads = 0
    internal var threadReads = 0
    internal var page = 0
    internal val store = MutableStateFlow(ChatScreenState())
    val state: StateFlow<ChatScreenState> = store

    /** Writing: the draft, a reply, a new conversation with a contact (wiring step 8b, D-095). */
    val composer = ChatComposer(this, source, scope, now, onError)

    /** Reads the list now, then every 60 s while the screen is in front. Returns when polling stops. */
    suspend fun pollList() = poll(ChatPolling.LIST_MS, { it.copy(listStale = true) }) { readList() }

    /** Reads the open conversation now, then what arrived every 15 s while it is in front. Returns when polling stops. */
    suspend fun pollThread(id: String) = poll(ChatPolling.THREAD_MS, { it.copy(threadStale = true) }) { readThread(id, fresh = false) }

    private suspend fun poll(intervalMs: Long, stale: (ChatScreenState) -> ChatScreenState, read: suspend () -> Tick) {
        var fails = 0
        while (true) {
            val tick = read()
            if (tick == Tick.END) return
            // A read a newer one overtook (a manual or post-block read) neither counts nor stops the polling.
            if (tick == Tick.OK) fails = 0 else if (tick != Tick.SUPERSEDED) fails++
            if (ChatPolling.shouldStop(fails)) {
                store.value = stale(store.value)
                return
            }
            delay(ChatPolling.nextDelay(intervalMs, tick == Tick.RATE_LIMITED))
        }
    }

    /** One read of the list, outside polling (a screen that does not poll, such as the screenshots). */
    suspend fun refreshList() {
        readList()
    }

    /** One read of the open conversation, outside polling. */
    suspend fun refreshThread() {
        store.value.openId?.let { readThread(it, fresh = false) }
    }

    /** The manual refresh after polling stopped: clears the line and starts polling again (the screen keys on [ChatScreenState.pollRun]). */
    fun refreshNow() {
        val s = store.value
        store.value = s.copy(listStale = false, threadStale = false, pollRun = s.pollRun + 1)
    }

    private suspend fun readList(): Tick {
        if (store.value.hidden) return Tick.END
        val read = ++listReads
        val r = guarded { source.chats() }
        // A read that a newer one overtook is dropped and polling goes on; the screen closing cancels the polling itself.
        if (store.value.hidden) return Tick.END
        if (read != listReads) return Tick.SUPERSEDED
        val s = store.value
        return when (r) {
            is ApiResult.Ok -> {
                store.value = s.copy(list = Load.Ready(r.value, now()), notice = r.value.notice.takeIf { it.isNotBlank() } ?: s.notice)
                Tick.OK
            }
            is ApiResult.Failed -> {
                onError(r.error)
                if (r.error is ApiError.Forbidden || r.error == ApiError.NotFound) {
                    store.value = s.copy(hidden = true, openId = null)
                    return Tick.END
                }
                store.value = s.copy(list = keepOnPoll(s.list, r.error))
                tickFor(r.error)
            }
        }
    }

    /** Reads [id]: the latest page when [fresh] or nothing is shown yet, else what arrived after the cursor. */
    internal suspend fun readThread(id: String, fresh: Boolean): Tick {
        val before = store.value
        if (before.openId != id || before.gone) return Tick.END
        val shown = (before.thread as? Load.Ready)?.value
        val cursor = if (fresh) null else shown?.cursor
        val read = ++threadReads
        val r = guarded { source.chat(id, cursor, null) }
        if (store.value.openId != id || store.value.gone) return Tick.END
        if (read != threadReads) return Tick.SUPERSEDED
        val s = store.value
        return when (r) {
            is ApiResult.Ok -> {
                val held = (s.thread as? Load.Ready)?.value
                store.value = confirmLate(s.copy(thread = Load.Ready(if (held == null) r.value else newer(held, r.value), now())), held, r.value)
                Tick.OK
            }
            is ApiResult.Failed -> threadFailed(s, r.error)
        }
    }

    /**
     * "Not sent" or "couldn't confirm" was shown after an uncertain answer. A later read that brings a new
     * message of the guardian's own with exactly the kept text means it did land: the line and the draft go, so the same
     * text is not sent twice.
     */
    private fun confirmLate(s: ChatScreenState, held: ChatConversation?, page: ChatConversation): ChatScreenState {
        // Only messages new to a page already shown; on a first read, only after an unchecked send (see [FirstRead]).
        val first = s.firstRead
        val t = if (first != null) s.copy(firstRead = null) else s
        if ((s.note != SendNote.NOT_SENT && s.note != SendNote.UNCONFIRMED) || s.sending) return t
        val body = ChatText.prepare(s.draft) ?: return t
        val landed = if (held != null) {
            val seen = held.messages.map { it.id }.toSet()
            page.messages.any { it.mine && it.id !in seen && it.body.trim() == body }
        } else {
            // A first read counts only for a conversation opened after an unchecked send, and only for a message newer
            // than that conversation's last one before the send.
            val since = first?.after?.let { instant(it) }
            first != null && page.messages.any { it.mine && it.body.trim() == body && (since == null || instant(it.createdAt) > since) }
        }
        return if (landed) t.copy(note = null, draft = "") else t
    }

    private fun threadFailed(s: ChatScreenState, error: ApiError): Tick {
        onError(error)
        // Another school's conversation, or one taken away, behaves as missing.
        if (error == ApiError.NotFound || error is ApiError.Forbidden) {
            store.value = s.copy(gone = true, asking = false)
            return Tick.END
        }
        store.value = s.copy(thread = keepOnPoll(s.thread, error))
        return tickFor(error)
    }

    /** Shows the page before the earliest message. Asked once at a time. */
    fun loadOlder() {
        val s = store.value
        val id = s.openId ?: return
        val shown = (s.thread as? Load.Ready)?.value ?: return
        val earliest = shown.earliest
        if (s.loadingOlder || !shown.more || earliest == null) return
        store.value = s.copy(loadingOlder = true)
        val asked = page
        scope.launch {
            val r = guarded { source.chat(id, null, earliest) }
            val cur = store.value
            if (page != asked || cur.openId != id) {
                store.value = cur.copy(loadingOlder = false)
                return@launch
            }
            val held = (cur.thread as? Load.Ready)?.value
            store.value = when {
                r is ApiResult.Ok && held != null -> cur.copy(thread = Load.Ready(older(held, r.value), now()), loadingOlder = false)
                r is ApiResult.Failed -> {
                    onError(r.error)
                    cur.copy(loadingOlder = false, problem = r.error)
                }
                else -> cur.copy(loadingOlder = false)
            }
        }
    }

    fun open(id: String) {
        page++
        threadReads++
        val s = store.value
        store.value = s.copy(
            openId = id, thread = Load.Loading, threadStale = false, gone = false, loadingOlder = false, asking = false, problem = null,
            draft = "", note = null, firstRead = null, picking = false, composeTo = null, contacts = Load.Loading,
        )
    }

    /** A reply kept from before a sign-in again (D-131): the conversation opens with it, and is read as usual. */
    fun restore(threadId: String, draft: String) {
        open(threadId)
        store.value = store.value.copy(draft = ChatText.cut(draft))
    }

    /** Closes the conversation: its messages go, and the list polling starts again with a read. */
    fun close() {
        page++
        threadReads++
        val s = store.value
        // A block still on its way keeps `sending` until its answer lands, so no second one starts meanwhile.
        // The draft goes with the conversation.
        store.value = s.copy(
            openId = null, thread = Load.Loading, threadStale = false, gone = false, loadingOlder = false, asking = false, problem = null,
            draft = "", note = null, firstRead = null,
        )
    }

    /** The screens closed: everything read and the draft go from memory. A write on its way keeps `sending` until it lands. */
    fun leave() {
        page++
        listReads++
        threadReads++
        store.value = ChatScreenState(sending = store.value.sending)
    }

    fun askBlock() {
        val s = store.value
        if (s.sending || s.openId == null || s.thread !is Load.Ready) return
        store.value = s.copy(asking = true, askedBlock = !(s.thread as Load.Ready).value.blockedByMe, problem = null)
    }

    fun dismissAsk() {
        store.value = store.value.copy(asking = false)
    }

    /** The person's own confirmed tap. Sent once and never repeated by itself; the button is off while it is on its way. */
    fun block(block: Boolean) {
        val s = store.value
        val id = s.openId ?: return
        if (s.sending || s.thread !is Load.Ready) return
        store.value = s.copy(sending = true, asking = false, problem = null)
        val asked = page
        // A read already on its way may answer after the block and would put the old state back: drop it.
        threadReads++
        scope.launch { settleBlock(id, asked, guarded { source.blockChat(id, block) }) }
    }

    private suspend fun settleBlock(id: String, asked: Int, r: ApiResult<BlockResult>) {
        threadReads++
        val s = store.value
        val here = s.openId == id && page == asked
        val held = (s.thread as? Load.Ready)?.value
        if (r is ApiResult.Ok) {
            val updated = held?.copy(state = r.value.state, blockedByMe = r.value.blockedByMe)
            store.value = if (here && updated != null) s.copy(sending = false, thread = Load.Ready(updated, now())) else s.copy(sending = false)
            return
        }
        val error = (r as ApiResult.Failed).error
        onError(error)
        if (!here) {
            store.value = s.copy(sending = false)
            return
        }
        if (error == ApiError.NotFound) {
            store.value = s.copy(sending = false, gone = true)
            return
        }
        // 409 (already as asked) and an answer that may or may not have landed: read where it stands, never send again.
        val reread = error is ApiError.Conflict || StepUpFlow.uncertain(error)
        store.value = s.copy(sending = false, problem = if (error is ApiError.Conflict) null else error)
        if (reread) readThread(id, fresh = true)
    }

    private fun tickFor(error: ApiError): Tick = when (error) {
        is ApiError.TooManyRequests -> Tick.RATE_LIMITED
        ApiError.SignInAgain, ApiError.UpdateRequired, ApiError.NotOpenToApp -> Tick.END
        else -> Tick.FAILED
    }

    /** A failed poll keeps what is on screen; only a first read that fails shows the failure. */
    private fun <T> keepOnPoll(previous: Load<T>, error: ApiError): Load<T> = if (previous is Load.Ready) previous else Load.Failed(error)

    internal suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    companion object {
        /** What arrived after the cursor, merged in: the conversation's state is the newest, the older pages stay. */
        internal fun newer(held: ChatConversation, page: ChatConversation): ChatConversation = page.copy(
            messages = merge(held.messages, page.messages),
            cursor = page.cursor ?: held.cursor,
            more = held.more,
            earliest = held.earliest,
        )

        /** The page before the earliest message, merged in: only the paging toward older messages changes. */
        internal fun older(held: ChatConversation, page: ChatConversation): ChatConversation = held.copy(
            messages = merge(page.messages, held.messages),
            more = page.more,
            earliest = page.earliest,
        )

        /** One list by id, the later copy winning (its read time may be newer), oldest first. */
        internal fun merge(first: List<ChatMessage>, second: List<ChatMessage>): List<ChatMessage> =
            (first + second).associateBy { it.id }.values.sortedBy { instant(it.createdAt) }

        private fun instant(iso: String): Long = runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(Long.MIN_VALUE)
    }
}
