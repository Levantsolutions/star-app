package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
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
) {
    override fun toString() = "InboxState(folder=$folder, loadingMore=$loadingMore)"
}

/**
 * The school inbox (wiring step 3d-4a): one folder at a time, a page at a time. Read only: the contract has no
 * message page or mark-read route, so the full message opens on the school's website. Kept apart from [ShellModel]
 * so each stays small; refusals go through [onError] as on every screen.
 */
class InboxModel(
    private val source: InboxData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(InboxState())
    val state: StateFlow<InboxState> = _state

    /** Switches folder. The other folder's messages never show while this one loads. */
    fun open(folder: MailFolder) {
        val current = _state.value
        if (current.folder != folder) _state.value = InboxState(folder = folder)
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
                s.copy(list = if (s.list is Load.Ready && r.error == ApiError.Offline) s.list else Load.Failed(r.error))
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
