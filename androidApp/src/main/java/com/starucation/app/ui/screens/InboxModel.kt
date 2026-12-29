package com.starucation.app.ui.screens

import com.starucation.core.state.ComposeModel
import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The pages of one folder loaded so far, joined. [page] is the last page loaded. */
data class MailList(val items: List<MailItem>, val total: Int, val unread: Int, val page: Int, val pageSize: Int) {
    val more: Boolean get() = page * pageSize < total && items.isNotEmpty()

    override fun toString() = "MailList(items=${items.size}, total=$total, page=$page)"

    companion object {
        fun of(p: MailPage) = MailList(p.items, p.total, p.unread, p.page, p.pageSize)
    }
}

/** What the inbox screen shows. Held in memory only; nothing of it is saved, logged or notified (docs/SECURITY.md). */
data class InboxState(
    val folder: MailFolder = MailFolder.INBOX,
    val list: Load<MailList> = Load.Loading,
    /** The next page is on its way; the button waits while it goes. */
    val loadingMore: Boolean = false,
    /** Why the next page did not come, or null. What is already on screen stays. */
    val moreProblem: ApiError? = null,
    /** The reply being written (wiring step 3d-4b), one at a time; kept across folders until sent or discarded. */
    val reply: ReplyDraft? = null,
    val sending: Boolean = false,
    /** Why the last send did not go through; the draft stays so nothing has to be written again. */
    val sendProblem: ApiError? = null,
    /** The school's answer to the last reply or new message, with its safeguarding notice when it flagged it. */
    val sent: MailSent? = null,
    /** [sent] answers a new message (D-119), not a reply. */
    val sentNew: Boolean = false,
) {
    override fun toString() = "InboxState(folder=$folder, loadingMore=$loadingMore, reply=$reply, sending=$sending, sent=$sent, sentNew=$sentNew)"
}

/**
 * A reply being written. Held in the shell's memory only: never in saved screen state, a log, a notification or a
 * file, and gone on send, on Discard and on sign-out. [toString] prints neither the text nor the message.
 */
data class ReplyDraft(
    val to: MailItem,
    val text: String = "",
    val tried: Boolean = false,
    val files: List<ReceiptFile> = emptyList(),
    /** A picked file is still being read: Send waits for it. */
    val reading: Boolean = false,
) {
    /** Send was tapped with nothing to send. */
    val empty: Boolean get() = tried && text.isBlank()

    /** Longer than the contract allows. The text is kept whole, never cut, and Send waits until it is shorter. */
    val tooLong: Boolean get() = text.trim().length > MailRules.MAX_BODY

    override fun toString() = "ReplyDraft(to=${to.id}, length=${text.length}, files=${files.size})"
}

/**
 * The school inbox (wiring steps 3d-4a and 3d-4b): one folder at a time, a page at a time, and a reply to a received
 * message. The contract has no message page or mark-read route, so the full message opens on the school's website.
 * Kept apart from [ShellModel] so each stays small; refusals go through [onError] as on every screen.
 */
class InboxModel(
    private val source: InboxData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(InboxState())
    val state: StateFlow<InboxState> = _state

    /** A new message (D-119): one is written at a time, and never while a reply is open. */
    val compose = ComposeModel(
        source, scope, now,
        mayStart = { _state.value.reply == null && !_state.value.sending },
        onSent = { sent ->
            _state.value = _state.value.copy(sent = sent, sentNew = true)
            // A new message is in Sent now: show what the school has.
            scope.launch { refresh() }
        },
        onError = onError,
        // The note about the last message sent goes once a new one is started, as it does for a reply.
        onStart = { _state.value = _state.value.copy(sent = null, sentNew = false) },
    )

    /** Switches folder. The other folder's messages never show while this one loads. */
    fun open(folder: MailFolder) {
        val current = _state.value
        if (current.folder != folder) {
            _state.value = InboxState(
                folder = folder, reply = current.reply, sending = current.sending, sendProblem = current.sendProblem, sent = current.sent,
                sentNew = current.sentNew,
            )
        }
        scope.launch { refresh() }
    }

    /** Loads the first page again; later pages are dropped, as a fresh look at the folder. */
    suspend fun refresh() {
        val folder = _state.value.folder
        val r = guarded { source.inbox(folder, 1) }
        if (_state.value.folder != folder) return
        val s = _state.value
        _state.value = when (r) {
            is ApiResult.Ok -> s.copy(list = Load.Ready(MailList.of(r.value), now()), moreProblem = null)
            is ApiResult.Failed -> {
                onError(r.error)
                // Offline: keep what is on screen rather than blanking it.
                s.copy(list = (s.list as? Load.Ready)?.takeIf { keepsScreen(r.error) }?.copy(problem = r.error) ?: Load.Failed(r.error))
            }
        }
    }

    /** The next page, after the person's tap. Never two at once. */
    fun more() {
        val current = _state.value
        val list = (current.list as? Load.Ready)?.value ?: return
        if (current.loadingMore || !list.more) return
        val folder = current.folder
        _state.value = current.copy(loadingMore = true, moreProblem = null)
        scope.launch {
            val r = guarded { source.inbox(folder, list.page + 1) }
            val s = _state.value
            if (s.folder != folder) return@launch
            _state.value = when (r) {
                is ApiResult.Ok -> {
                    val shown = (s.list as? Load.Ready)?.value ?: list
                    val seen = shown.items.map { it.id }.toSet()
                    val joined = shown.copy(
                        items = shown.items + r.value.items.filter { it.id !in seen },
                        total = r.value.total, unread = r.value.unread, page = r.value.page, pageSize = r.value.pageSize,
                    )
                    s.copy(list = Load.Ready(joined, now()), loadingMore = false)
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    s.copy(loadingMore = false, moreProblem = r.error)
                }
            }
        }
    }

    /**
     * Starts a reply to [item], when the app offers one there and no other reply is open. The draft then stays until
     * sent or discarded, and the screen shows it even when its message is no longer in the list.
     */
    fun startReply(item: MailItem) {
        val s = _state.value
        if (s.reply != null || s.sending || compose.state.value.open || !item.canReply(s.folder)) return
        _state.value = s.copy(reply = ReplyDraft(item), sendProblem = null, sent = null, sentNew = false)
    }

    fun editReply(text: String) {
        val s = _state.value
        val d = s.reply ?: return
        if (!s.sending) _state.value = s.copy(reply = d.copy(text = text), sendProblem = null)
    }

    /** The files attached to the reply (step 10a), in memory only; never while it is sending. */
    fun attach(files: List<ReceiptFile>) {
        val s = _state.value
        val d = s.reply ?: return
        if (!s.sending) _state.value = s.copy(reply = d.copy(files = files), sendProblem = null)
    }

    /** A picked file started ([on]) or finished being read. */
    fun readingFile(on: Boolean) {
        val s = _state.value
        val d = s.reply ?: return
        _state.value = s.copy(reply = d.copy(reading = on))
    }

    /** What a reply may carry. */
    val attachmentLimits: ReceiptLimits get() = source.attachmentLimits()

    fun discardReply() {
        if (!_state.value.sending) _state.value = _state.value.copy(reply = null, sendProblem = null)
    }

    /**
     * Sends the reply once, never retried. An empty or overlong reply is not sent; the field says so. Any success,
     * even one whose answer could not be read, ends the draft, so a message the school has is never offered again.
     */
    fun sendReply() {
        val s = _state.value
        val d = s.reply ?: return
        if (s.sending || d.reading) return
        if (MailRules.body(d.text) == null) {
            _state.value = s.copy(reply = d.copy(tried = true))
            return
        }
        _state.value = s.copy(reply = d.copy(tried = true), sending = true, sendProblem = null)
        scope.launch {
            when (val r = guarded { source.reply(d.to, d.text, d.files) }) {
                is ApiResult.Ok -> {
                    _state.value = _state.value.copy(reply = null, sending = false, sent = r.value, sentNew = false)
                    // The reply count changed: show what the school has now.
                    refresh()
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    _state.value = _state.value.copy(sending = false, sendProblem = r.error)
                }
            }
        }
    }

    /** Anything the client throws shows as a problem on screen, never a crash or an endless spinner. */
    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }
}
