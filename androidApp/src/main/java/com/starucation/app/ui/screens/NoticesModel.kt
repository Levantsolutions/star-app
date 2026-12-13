package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NoticesData
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What home and the child page show of the guardian's notices (wiring step 3d-3a). Held in memory only; nothing of it is
 * saved (docs/SECURITY.md), and [toString] never prints a collector's name or a note.
 */
data class NoticesState(
    val list: Load<FamilyNotices> = Load.Loading,
    /** The notice whose cancel waits for the person's second tap. */
    val asking: String? = null,
    /** The notice being cancelled now; one at a time. */
    val cancelling: String? = null,
    /** Why the last cancel did not go through, shown on that notice. */
    val problem: Pair<String, ApiError>? = null,
) {
    override fun toString() = "NoticesState(list=${list::class.simpleName}, asking=$asking, cancelling=$cancelling)"
}

/**
 * The family notices part of the shell. A cancel takes two taps, is sent once and never retried; a refusal re-reads the
 * list, so what shows is what the school has. Refusals reach [onError], so sign-in and update screens still follow.
 */
class NoticesModel(
    private val source: NoticesData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(NoticesState())
    val state: StateFlow<NoticesState> = _state

    suspend fun refresh() {
        val r = guarded { source.familyNotices() }
        val previous = _state.value.list
        _state.value = _state.value.copy(
            list = when (r) {
                is ApiResult.Ok -> Load.Ready(r.value, now())
                is ApiResult.Failed -> {
                    onError(r.error)
                    if (previous is Load.Ready && r.error == ApiError.Offline) previous else Load.Failed(r.error)
                }
            },
        )
    }

    /** The first tap: asks before anything is sent. */
    fun ask(id: String) {
        val s = _state.value
        if (s.cancelling != null || find(id)?.cancellable != true) return
        _state.value = s.copy(asking = id, problem = null)
    }

    fun keep() {
        if (_state.value.cancelling == null) _state.value = _state.value.copy(asking = null)
    }

    /** The second tap. Sent once; the answer replaces the notice in the list. */
    fun cancel(id: String) {
        val s = _state.value
        val notice = find(id) ?: return
        if (s.asking != id || s.cancelling != null || !notice.cancellable) return
        _state.value = s.copy(cancelling = id, problem = null)
        scope.launch {
            when (val r = guarded { source.cancelNotice(id, notice.kind) }) {
                is ApiResult.Ok -> {
                    val list = _state.value.list
                    val updated = if (list is Load.Ready) {
                        Load.Ready(list.value.copy(notices = list.value.notices.map { if (it.id == id) r.value else it }), now())
                    } else {
                        list
                    }
                    _state.value = _state.value.copy(list = updated, asking = null, cancelling = null)
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    _state.value = _state.value.copy(asking = null, cancelling = null, problem = id to r.error)
                    // The notice started, closed or is gone: show what the school has now.
                    if (r.error is ApiError.Conflict || r.error == ApiError.NotFound) refresh()
                }
            }
        }
    }

    private fun find(id: String): FamilyNotice? = (_state.value.list as? Load.Ready)?.value?.notices?.firstOrNull { it.id == id }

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
