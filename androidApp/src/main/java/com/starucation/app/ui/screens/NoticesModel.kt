package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeProblem
import com.starucation.core.data.NoticeRules
import com.starucation.core.data.NoticesData
import com.starucation.core.model.CalendarDate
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
    /** The notice being written (wiring step 3d-3b), one at a time. */
    val draft: NoticeDraft? = null,
    /** Send was tapped once, so what is missing shows. */
    val tried: Boolean = false,
    val sending: Boolean = false,
    /** Why the last send did not go through; the draft stays so nothing has to be written again. */
    val sendProblem: ApiError? = null,
    /** The child whose notice was just sent, for the confirmation line. */
    val sentFor: String? = null,
) {
    override fun toString() =
        "NoticesState(list=${list::class.simpleName}, asking=$asking, cancelling=$cancelling, draft=${draft?.kind}, sending=$sending)"
}

/**
 * A notice being written (wiring step 3d-3b). Held in the shell's memory only: never in saved screen state, a log or a
 * file, and gone on send, on Discard and on sign-out. [toString] never prints a name or a note.
 */
data class NoticeDraft(
    val childId: String,
    val kind: NoticeKind,
    /** The absence's first day, or the pickup's day. */
    val firstDay: CalendarDate? = null,
    /** The absence's last day; null means the same as the first. */
    val lastDay: CalendarDate? = null,
    val reason: AbsenceReason? = null,
    val collectorName: String = "",
    val relation: CollectorRelation? = null,
    val note: String = "",
) {
    /** What would be sent, or null while a choice is still missing. */
    fun toNew(): NewNotice? {
        val first = firstDay ?: return null
        val n = note.trim().ifEmpty { null }
        return when (kind) {
            NoticeKind.ABSENCE -> NewNotice.Absence(childId, first.iso(), (lastDay ?: first).iso(), reason ?: return null, n)
            NoticeKind.PICKUP -> NewNotice.Pickup(childId, first.iso(), collectorName.trim(), relation ?: return null, n)
        }
    }

    /** The first thing to fix before sending, on the school's [today]; null when it may be sent. */
    fun problem(today: CalendarDate): DraftProblem? = when {
        firstDay == null -> DraftProblem.Rule(NoticeProblem.NO_DAY)
        kind == NoticeKind.ABSENCE && reason == null -> DraftProblem.NoReason
        kind == NoticeKind.PICKUP && collectorName.isBlank() -> DraftProblem.Rule(NoticeProblem.NO_NAME)
        kind == NoticeKind.PICKUP && relation == null -> DraftProblem.NoRelation
        else -> toNew()?.let { NoticeRules.problem(it, today) }?.let { DraftProblem.Rule(it) }
    }

    override fun toString() = "NoticeDraft(kind=$kind, firstDay=$firstDay, lastDay=$lastDay)"
}

/** What a draft still needs: one of the contract's rules, or a choice the form asks for. */
sealed interface DraftProblem {
    data class Rule(val problem: NoticeProblem) : DraftProblem
    data object NoReason : DraftProblem
    data object NoRelation : DraftProblem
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
                    if (previous is Load.Ready && keepsScreen(r.error)) previous.copy(problem = r.error) else Load.Failed(r.error)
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

    /** The school's today, from the last list; nothing can be written before the list has come. */
    fun today(): CalendarDate? = (_state.value.list as? Load.Ready)?.value?.today?.let {
        try {
            CalendarDate.parse(it)
        } catch (expected: IllegalArgumentException) {
            null
        }
    }

    /** Starts a new absence notice or pickup change for one child. */
    fun write(childId: String, kind: NoticeKind) {
        if (_state.value.sending) return
        _state.value = _state.value.copy(draft = NoticeDraft(childId, kind), tried = false, sendProblem = null, sentFor = null)
    }

    fun edit(change: (NoticeDraft) -> NoticeDraft) {
        val s = _state.value
        val d = s.draft ?: return
        if (!s.sending) _state.value = s.copy(draft = change(d), sendProblem = null)
    }

    fun discard() {
        if (!_state.value.sending) _state.value = _state.value.copy(draft = null, tried = false, sendProblem = null)
    }

    fun dismissSent() {
        _state.value = _state.value.copy(sentFor = null)
    }

    /** Sends the draft once, never retried. Checked first, so a notice the school would surely refuse is not sent. */
    fun send() {
        val s = _state.value
        val d = s.draft ?: return
        val today = today() ?: return
        if (s.sending) return
        val notice = d.toNew()
        if (d.problem(today) != null || notice == null) {
            _state.value = s.copy(tried = true)
            return
        }
        _state.value = s.copy(tried = true, sending = true, sendProblem = null)
        scope.launch {
            when (val r = guarded { source.sendNotice(notice) }) {
                is ApiResult.Ok -> {
                    val list = _state.value.list
                    val updated = if (list is Load.Ready) {
                        Load.Ready(list.value.copy(notices = list.value.notices.filterNot { it.id == r.value.id } + r.value), now())
                    } else {
                        list
                    }
                    _state.value = _state.value.copy(list = updated, draft = null, tried = false, sending = false, sentFor = d.childId)
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    _state.value = _state.value.copy(sending = false, sendProblem = r.error)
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
