package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveData
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.NewLeave
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class LeaveTab { MINE, TEAM, CALENDAR }

/** What became of a new request. Nothing is sent again by itself: after an uncertain failure the list is read again. */
sealed interface LeaveSent {
    data object Sent : LeaveSent
    /** 400: the days hold no working day, or the platform refused the request as written. */
    data object NoWorkingDays : LeaveSent
    /** 409: it overlaps another request, or the balance is not enough. */
    data object Overlap : LeaveSent
    data object Uncertain : LeaveSent
    data class TooMany(val seconds: Long) : LeaveSent
    data class Error(val error: ApiError) : LeaveSent
}

/**
 * What the leave screen shows. Held in memory only; nothing of it is saved (docs/SECURITY.md). [team] is null while the
 * person may not ask for it, or once the platform refused it (a 403 hides the tab without a word).
 */
data class LeaveState(
    val tab: LeaveTab = LeaveTab.MINE,
    val mine: Load<List<LeaveRequest>> = Load.Loading,
    val team: Load<List<LeaveRequest>>? = null,
    val year: Int = 0,
    val month: Int = 0,
    val calendar: Load<LeaveCalendar> = Load.Loading,
    /** The request whose page is open. */
    val openId: String? = null,
    /** A write in flight. */
    val sending: Boolean = false,
    val sent: LeaveSent? = null,
    val act: StepUpFlow.State<LeaveRequest> = StepUpFlow.State.Idle,
    /** The action the last [act] answered, for its confirmation line. */
    val acted: LeaveAction? = null,
) {
    override fun toString(): String = "LeaveState(tab=$tab, openId=$openId, sending=$sending, act=$act)"
}

/**
 * Leave (wiring step 7b, D-092): the person's own requests, their direct reports' for a manager, the month's calendar,
 * a new request, and approve, reject or cancel with a fresh step-up. Every write is the person's own tap and is sent
 * once; after an uncertain failure or a 409 the lists are read again instead.
 */
class LeaveModel(
    private val source: LeaveData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val today: () -> CalendarDate,
    private val onError: (ApiError) -> Unit,
) {
    /** The action held for a step-up. A person's comment is in it, so it never prints it. */
    private class Act(val id: String, val action: LeaveAction, val comment: String?) {
        override fun toString(): String = "Act(<redacted>)"
    }

    private val flow = StepUpFlow<Act, LeaveRequest>({ source.actOnLeave(it.id, it.action, it.comment) }, { source.confirmApprovalStepUp(it) })

    /** Moves on at every open and close, so an answer for a page that was left never lands on a page opened later. */
    private var page = 0
    private val _state = MutableStateFlow(LeaveState())
    val state: StateFlow<LeaveState> = _state

    /**
     * The screen opened: the person's own requests, and for a manager's role one read of the team. That read is never
     * repeated on its own; a 403 hides the tab.
     */
    fun enter(role: Role?) {
        val t = today()
        _state.value = _state.value.copy(year = t.year, month = t.month)
        scope.launch { refreshMine() }
        if (StaffGates.mayAskTeam(role)) {
            _state.value = _state.value.copy(team = Load.Loading)
            scope.launch { refreshTeam() }
        }
    }

    suspend fun refreshMine() {
        val r = guarded { source.leave() }
        _state.value = _state.value.copy(mine = r.toLoad(_state.value.mine))
    }

    suspend fun refreshTeam() {
        val held = _state.value.team ?: return
        val r = guarded { source.teamLeave() }
        if (r is ApiResult.Failed && r.error is ApiError.Forbidden) {
            // Not a manager here: the tab goes, with no message.
            val s = _state.value
            _state.value = s.copy(team = null, tab = if (s.tab == LeaveTab.TEAM) LeaveTab.MINE else s.tab)
            return
        }
        _state.value = _state.value.copy(team = r.toLoad(held))
    }

    fun show(tab: LeaveTab) {
        if (tab == LeaveTab.TEAM && _state.value.team == null) return
        _state.value = _state.value.copy(tab = tab, sent = null)
        if (tab == LeaveTab.CALENDAR) scope.launch { refreshCalendar() }
    }

    /** The month before or after the one on screen. */
    fun moveMonth(by: Int) {
        val s = _state.value
        val index = s.year * MONTHS + (s.month - 1) + by
        _state.value = s.copy(year = index / MONTHS, month = index % MONTHS + 1, calendar = Load.Loading)
        scope.launch { refreshCalendar() }
    }

    suspend fun refreshCalendar() {
        val s = _state.value
        val r = guarded { source.leaveCalendar(s.year, s.month) }
        if (_state.value.year != s.year || _state.value.month != s.month) return
        _state.value = _state.value.copy(calendar = r.toLoad(_state.value.calendar))
    }

    /** The open request, from whichever list holds it. */
    fun opened(s: LeaveState = _state.value): LeaveRequest? {
        val id = s.openId ?: return null
        return listOf(s.mine, s.team).firstNotNullOfOrNull { (it as? Load.Ready)?.value?.firstOrNull { r -> r.id == id } }
    }

    fun open(id: String) {
        page++
        flow.open()
        _state.value = _state.value.copy(openId = id, sent = null, act = StepUpFlow.State.Idle, acted = null)
    }

    /** Closing the page drops it, with any action held for a step-up. */
    fun close() {
        page++
        flow.close()
        // A write still on its way keeps `sending` until its answer lands, so no second write starts meanwhile.
        _state.value = _state.value.copy(openId = null, act = StepUpFlow.State.Idle, acted = null)
    }

    /** Sends a new request once. [done] says whether the form may close. */
    fun request(leave: NewLeave, done: (Boolean) -> Unit) {
        if (_state.value.sending || leave.problem() != null) return
        _state.value = _state.value.copy(sending = true, sent = null)
        scope.launch {
            val r = try {
                source.requestLeave(leave)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                ApiResult.Failed(ApiError.Unexpected)
            }
            val out = sentOf(r)
            (out as? LeaveSent.Error)?.let { onError(it.error) }
            _state.value = _state.value.copy(sending = false, sent = out)
            refreshMine()
            done(out == LeaveSent.Sent || out == LeaveSent.Uncertain)
        }
    }

    /** The person's own tap on approve, reject or cancel. Sent once; never retried by itself. */
    fun act(action: LeaveAction, comment: String?) {
        val s = _state.value
        val id = s.openId ?: return
        if (s.act is StepUpFlow.State.StepUp || s.sending || !LeaveAction.commentFits(comment)) return
        _state.value = s.copy(sending = true, acted = action, act = StepUpFlow.State.Idle)
        val asked = page
        scope.launch { settle(id, asked, guardedAct { flow.start(Act(id, action, LeaveAction.commentOf(comment))) }) }
    }

    /** The code typed into the step-up prompt. */
    fun confirmStepUp(code: String) {
        val s = _state.value
        val id = s.openId ?: return
        val prompt = s.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        _state.value = s.copy(act = StepUpFlow.State.StepUp(busy = true), sending = true)
        val asked = page
        scope.launch { settle(id, asked, guardedAct { flow.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without acting: the held action is dropped. Not while a code is on its way. */
    fun cancelStepUp() {
        val prompt = _state.value.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        flow.close()
        page++
        _state.value = _state.value.copy(act = StepUpFlow.State.Idle, sending = false, acted = null)
    }

    private suspend fun settle(id: String, asked: Int, result: StepUpFlow.State<LeaveRequest>) {
        val error = ((result as? StepUpFlow.State.Refused)?.problem as? StepUpFlow.Problem.Error)?.error
        error?.let(onError)
        // The page moved on: drop the answer, but end this write so the next may start (only one is ever in flight).
        val problem = (result as? StepUpFlow.State.Refused)?.problem
        val reread = result is StepUpFlow.State.Done || problem == StepUpFlow.Problem.Changed ||
            problem == StepUpFlow.Problem.Gone || (error != null && StepUpFlow.uncertain(error))
        if (_state.value.openId != id || page != asked) {
            _state.value = _state.value.copy(sending = false)
            // Still read the lists again after a write that landed (or may have), so they never show an old status.
            if (reread) rereadLists()
            return
        }
        _state.value = _state.value.copy(act = result, sending = false)
        when {
            result is StepUpFlow.State.Done -> { replace(result.value); rereadLists() }
            // Something changed first, or it is gone: read again, so the page shows what the school holds.
            problem == StepUpFlow.Problem.Changed || problem == StepUpFlow.Problem.Gone -> rereadLists()
            error != null && StepUpFlow.uncertain(error) -> rereadLists()
        }
    }

    private suspend fun rereadLists() {
        refreshMine()
        refreshTeam()
    }

    private fun replace(updated: LeaveRequest) {
        fun Load<List<LeaveRequest>>.swapped(): Load<List<LeaveRequest>> =
            if (this is Load.Ready) copy(value = value.map { if (it.id == updated.id) updated else it }) else this
        val s = _state.value
        _state.value = s.copy(mine = s.mine.swapped(), team = s.team?.swapped())
    }

    private fun sentOf(r: ApiResult<LeaveRequest>): LeaveSent = when (r) {
        is ApiResult.Ok -> LeaveSent.Sent
        is ApiResult.Failed -> when (val e = r.error) {
            is ApiError.Invalid -> LeaveSent.NoWorkingDays
            is ApiError.Conflict -> LeaveSent.Overlap
            is ApiError.TooManyRequests -> LeaveSent.TooMany(e.retryAfterSeconds)
            else -> if (StepUpFlow.uncertain(e)) LeaveSent.Uncertain else LeaveSent.Error(e)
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

    private suspend fun guardedAct(call: suspend () -> StepUpFlow.State<LeaveRequest>): StepUpFlow.State<LeaveRequest> =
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

    private companion object {
        const val MONTHS = 12
    }
}
