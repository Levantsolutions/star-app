package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.data.StaffNoticesData
import com.starucation.core.model.CalendarDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The office's family notices on the approvals screen. Held in memory only, never saved, logged or put in a
 * notification (docs/SECURITY.md). [hidden] is set once the platform refused the list: the section then goes without
 * a word.
 */
data class StaffNoticesState(
    val list: Load<StaffNotices> = Load.Loading,
    val hidden: Boolean = false,
    val openId: String? = null,
    val sending: Boolean = false,
    val act: StepUpFlow.State<Unit> = StepUpFlow.State.Idle,
    val acted: StaffNoticeAction? = null,
) {
    override fun toString(): String = "StaffNoticesState(hidden=$hidden, openId=$openId, sending=$sending, act=$act)"
}

/**
 * Family notices to staff (wiring step 7b, D-092): today and the next 13 days, one notice's page, and acknowledge or
 * cancel with a fresh step-up. Each action is the person's own tap and is sent once; after an uncertain failure or a
 * 409 the list is read again instead.
 */
class StaffNoticesModel(
    private val source: StaffNoticesData,
    private val confirm: suspend (String) -> StepUpAnswer,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    /** The action held for a step-up: ids and the action only. */
    private class Act(val kind: NoticeKind, val id: String, val action: StaffNoticeAction) {
        override fun toString(): String = "Act(<redacted>)"
    }

    private val flow = StepUpFlow<Act, Unit>({ source.actOnStaffNotice(it.kind, it.id, it.action) }, { confirm(it) })
    private var page = 0
    private var reads = 0
    private val _state = MutableStateFlow(StaffNoticesState())
    val state: StateFlow<StaffNoticesState> = _state

    /** One read per screen open, for [today] and the next 13 days. A 403 hides the section. */
    suspend fun refresh(today: CalendarDate) {
        if (_state.value.hidden) return
        val (from, to) = StaffGates.noticeRange(today)
        val read = ++reads
        val r = guarded { source.staffNotices(from, to) }
        // Two reads can overlap (the screen's own and one after an action): only the latest one asked for is shown.
        if (read != reads) return
        if (r is ApiResult.Failed && r.error is ApiError.Forbidden) {
            _state.value = _state.value.copy(hidden = true, openId = null)
            return
        }
        _state.value = _state.value.copy(list = r.toLoad(_state.value.list))
    }

    fun opened(s: StaffNoticesState = _state.value): StaffNotice? {
        val id = s.openId ?: return null
        return (s.list as? Load.Ready)?.value?.notices?.firstOrNull { it.id == id }
    }

    fun open(id: String) {
        page++
        flow.open()
        _state.value = _state.value.copy(openId = id, act = StepUpFlow.State.Idle, acted = null)
    }

    fun close() {
        page++
        flow.close()
        // A write still on its way keeps `sending` until its answer lands, so no second write starts meanwhile.
        _state.value = _state.value.copy(openId = null, act = StepUpFlow.State.Idle, acted = null)
    }

    /** The person's own tap on acknowledge or cancel. Sent once; never retried by itself. */
    fun act(action: StaffNoticeAction, today: CalendarDate) {
        val s = _state.value
        val notice = opened(s) ?: return
        if (s.act is StepUpFlow.State.StepUp || s.act is StepUpFlow.State.Done || s.sending) return
        _state.value = s.copy(sending = true, acted = action, act = StepUpFlow.State.Idle)
        val asked = page
        scope.launch { settle(notice.id, asked, today, guardedAct { flow.start(Act(notice.kind, notice.id, action)) }) }
    }

    fun confirmStepUp(code: String, today: CalendarDate) {
        val s = _state.value
        val id = s.openId ?: return
        val prompt = s.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        _state.value = s.copy(act = StepUpFlow.State.StepUp(busy = true), sending = true)
        val asked = page
        scope.launch { settle(id, asked, today, guardedAct { flow.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without acting. Not while a code is on its way. */
    fun cancelStepUp() {
        val prompt = _state.value.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        flow.close()
        page++
        _state.value = _state.value.copy(act = StepUpFlow.State.Idle, sending = false, acted = null)
    }

    private suspend fun settle(id: String, asked: Int, today: CalendarDate, result: StepUpFlow.State<Unit>) {
        val error = ((result as? StepUpFlow.State.Refused)?.problem as? StepUpFlow.Problem.Error)?.error
        error?.let(onError)
        // The page moved on: drop the answer, but end this write so the next may start (only one is ever in flight).
        val problem = (result as? StepUpFlow.State.Refused)?.problem
        val reread = result is StepUpFlow.State.Done || problem == StepUpFlow.Problem.Changed ||
            problem == StepUpFlow.Problem.Gone || (error != null && StepUpFlow.uncertain(error))
        if (_state.value.openId != id || page != asked) {
            _state.value = _state.value.copy(sending = false)
            // The list is still read again, so it never shows an old status.
            if (reread) refresh(today)
            return
        }
        _state.value = _state.value.copy(act = result, sending = false)
        // The answer carries no notice, so the list is read again to show where it stands.
        if (reread) refresh(today)
    }

    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    private suspend fun guardedAct(call: suspend () -> StepUpFlow.State<Unit>): StepUpFlow.State<Unit> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            flow.close()
            StepUpFlow.State.Refused(StepUpFlow.Problem.Error(ApiError.Unexpected))
        }

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> {
            onError(error)
            if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)
        }
    }
}
