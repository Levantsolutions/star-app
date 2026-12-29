package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.EventList
import com.starucation.core.data.EventReplyResult
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.EventsData
import com.starucation.core.data.SchoolEvent
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the events screen shows. Held in memory only; nothing of it is saved (docs/SECURITY.md). */
data class EventsState(
    val window: EventWindow = EventWindow.UPCOMING,
    val list: Load<EventList> = Load.Loading,
    /** The event whose page is open, and that page. */
    val openId: String? = null,
    val detail: Load<SchoolEvent> = Load.Loading,
    /** The child whose reply is on its way; the reply buttons wait while it goes. */
    val sending: String? = null,
    /** Why the last reply did not go through, or null. */
    val replyProblem: ApiError? = null,
    /** Invoice numbers the last reply released, as the platform lists them. */
    val released: List<String> = emptyList(),
)

/**
 * Events (wiring step 3d-1): the upcoming or past list, one event's page, and a reply for one child at a time. Kept
 * apart from [ShellModel] and [FamilyModel] so each stays small; refusals go through [onError] as on every screen.
 */
class EventsModel(
    private val source: EventsData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(EventsState())
    val state: StateFlow<EventsState> = _state

    /** Switches between upcoming and past. The other list never shows while this one loads. */
    fun showWindow(window: EventWindow) {
        val current = _state.value
        if (current.window != window) _state.value = current.copy(window = window, list = Load.Loading)
        scope.launch { refreshList() }
    }

    suspend fun refreshList() {
        val window = _state.value.window
        val r = guarded { source.events(window) }
        if (_state.value.window != window) return
        _state.value = _state.value.copy(list = r.toLoad(_state.value.list))
    }

    /** Opens one event's page. Another event's page never shows while this one loads. */
    fun open(id: String) {
        val current = _state.value
        if (current.openId != id) {
            _state.value = current.copy(openId = id, detail = Load.Loading, replyProblem = null, released = emptyList(), sending = null)
        }
        scope.launch { refreshDetail(id) }
    }

    /** Closing the page drops it from memory. */
    fun close() {
        _state.value = _state.value.copy(openId = null, detail = Load.Loading, replyProblem = null, released = emptyList(), sending = null)
    }

    suspend fun refreshDetail(id: String) {
        val r = guarded { source.event(id) }
        if (_state.value.openId != id) return
        _state.value = _state.value.copy(detail = r.toLoad(_state.value.detail))
    }

    /** One child's reply, after the person's own tap. Never sent twice at once, never retried by itself. */
    fun reply(studentId: String, response: EventResponse) {
        val current = _state.value
        val id = current.openId ?: return
        if (current.sending != null) return
        _state.value = current.copy(sending = studentId, replyProblem = null, released = emptyList())
        scope.launch {
            val r = guarded { source.replyEvent(id, studentId, response) }
            if (_state.value.openId != id) return@launch
            _state.value = when (r) {
                is ApiResult.Ok -> {
                    val s = _state.value
                    s.copy(
                        sending = null,
                        detail = (s.detail as? Load.Ready)?.let { Load.Ready(it.value.after(studentId, r.value), now()) } ?: s.detail,
                        list = (s.list as? Load.Ready)?.let { l ->
                            Load.Ready(l.value.copy(events = l.value.events.map { if (it.id == id) it.after(studentId, r.value) else it }), l.refreshedAtMillis)
                        } ?: s.list,
                        released = r.value.released.map { it.invoiceNumber },
                    )
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    _state.value.copy(sending = null, replyProblem = r.error)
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

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> {
            onError(error)
            // Offline: keep what is on screen rather than blanking it.
            if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)
        }
    }
}

/** The event as the reply's answer leaves it: the child's answer and charge, and the new counts. */
internal fun SchoolEvent.after(studentId: String, r: EventReplyResult): SchoolEvent = copy(
    counts = r.counts,
    children = children.map { if (it.studentId == studentId) it.copy(response = r.response, charge = r.charge) else it },
)
