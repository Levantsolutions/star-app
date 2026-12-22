package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviewEvent
import com.starucation.core.data.FeeReviews
import com.starucation.core.data.FeeReviewsData
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Event fee reviews on the approvals screen. Held in memory only, never saved, logged or put in a notification
 * (docs/SECURITY.md). [hidden] is set once the platform refused the list: the section then goes without a word.
 * [note] is the reviewer's own text for the open event; [asking] is the question before a reject.
 */
data class FeeReviewsState(
    val list: Load<FeeReviews> = Load.Loading,
    val hidden: Boolean = false,
    val openId: String? = null,
    val note: String = "",
    val noteError: Boolean = false,
    val asking: Boolean = false,
    val sending: Boolean = false,
    val act: StepUpFlow.State<FeeDecision> = StepUpFlow.State.Idle,
    val decided: FeeDecision? = null,
) {
    override fun toString(): String = "FeeReviewsState(hidden=$hidden, openId=$openId, sending=$sending, act=$act)"
}

/**
 * Event fee reviews (wiring step 7c, D-093): the events whose proposed fee waits, one event's page, and approve or
 * reject with a fresh step-up (`event.fee_approve`). A reject asks first and needs a note. Each review is the person's
 * own tap and is sent once; after an uncertain failure, a 404 or a 409 the list is read again instead.
 */
class FeeReviewsModel(
    private val source: FeeReviewsData,
    private val confirm: suspend (String) -> StepUpAnswer,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    /** The review held for a step-up. The note is the reviewer's text, so it never prints. */
    private class Review(val id: String, val decision: FeeDecision, val note: String?) {
        override fun toString(): String = "Review(<redacted>)"
    }

    private val flow = StepUpFlow<Review, FeeDecision>({ source.reviewFee(it.id, it.decision, it.note) }, { confirm(it) })
    private var page = 0
    private var reads = 0
    private val _state = MutableStateFlow(FeeReviewsState())
    val state: StateFlow<FeeReviewsState> = _state

    /** One read per screen open. A 403 hides the section. */
    suspend fun refresh() {
        if (_state.value.hidden) return
        val read = ++reads
        val r = guarded { source.feeReviews() }
        // Two reads can overlap (the screen's own and one after a review): only the latest one asked for is shown.
        if (read != reads) return
        if (r is ApiResult.Failed && r.error is ApiError.Forbidden) {
            _state.value = _state.value.copy(hidden = true, openId = null, asking = false)
            return
        }
        _state.value = _state.value.copy(list = r.toLoad(_state.value.list))
    }

    fun opened(s: FeeReviewsState = _state.value): FeeReviewEvent? {
        val id = s.openId ?: return null
        return (s.list as? Load.Ready)?.value?.events?.firstOrNull { it.id == id }
    }

    fun open(id: String) {
        page++
        flow.open()
        _state.value = _state.value.copy(openId = id, note = "", noteError = false, asking = false, act = StepUpFlow.State.Idle, decided = null)
    }

    fun close() {
        page++
        flow.close()
        // A review still on its way keeps `sending` until its answer lands, so no second one starts meanwhile.
        _state.value = _state.value.copy(openId = null, note = "", noteError = false, asking = false, act = StepUpFlow.State.Idle, decided = null)
    }

    fun editNote(text: String) {
        var cut = text.take(FeeDecision.NOTE_MAX)
        // Never split a character made of two UTF-16 units at the cap.
        if (cut.length < text.length && cut.lastOrNull()?.isHighSurrogate() == true) cut = cut.dropLast(1)
        _state.value = _state.value.copy(note = cut, noteError = false)
    }

    /** Reject asks first, and only once the note says why (2 to 300 characters after trimming). */
    fun askReject() {
        val s = _state.value
        if (s.sending || s.act is StepUpFlow.State.Done || opened(s) == null) return
        _state.value = if (FeeDecision.noteFits(FeeDecision.REJECT, s.note)) s.copy(asking = true) else s.copy(noteError = true)
    }

    fun dismissReject() {
        _state.value = _state.value.copy(asking = false)
    }

    /** The person's own tap on approve, or on reject once asked. Sent once; never retried by itself. */
    fun review(decision: FeeDecision) {
        val s = _state.value
        val event = opened(s) ?: return
        // Once reviewed, the page shows the answer only: no second review from it.
        if (s.act is StepUpFlow.State.StepUp || s.act is StepUpFlow.State.Done || s.sending) return
        if (!FeeDecision.noteFits(decision, s.note)) {
            _state.value = s.copy(noteError = true, asking = false)
            return
        }
        _state.value = s.copy(sending = true, asking = false, decided = decision, act = StepUpFlow.State.Idle)
        val asked = page
        val held = Review(event.id, decision, FeeDecision.cleanNote(s.note))
        scope.launch { settle(event.id, asked, guardedAct { flow.start(held) }) }
    }

    fun confirmStepUp(code: String) {
        val s = _state.value
        val id = s.openId ?: return
        val prompt = s.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        _state.value = s.copy(act = StepUpFlow.State.StepUp(busy = true), sending = true)
        val asked = page
        scope.launch { settle(id, asked, guardedAct { flow.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without reviewing. Not while a code is on its way. */
    fun cancelStepUp() {
        val prompt = _state.value.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        flow.close()
        page++
        _state.value = _state.value.copy(act = StepUpFlow.State.Idle, sending = false, decided = null)
    }

    private suspend fun settle(id: String, asked: Int, result: StepUpFlow.State<FeeDecision>) {
        val problem = (result as? StepUpFlow.State.Refused)?.problem
        val error = (problem as? StepUpFlow.Problem.Error)?.error
        error?.let(onError)
        val reread = result is StepUpFlow.State.Done || problem == StepUpFlow.Problem.Changed ||
            problem == StepUpFlow.Problem.Gone || (error != null && StepUpFlow.uncertain(error))
        if (_state.value.openId != id || page != asked) {
            // The page moved on: drop the answer, but end this review so the next may start (only one is ever in flight).
            _state.value = _state.value.copy(sending = false)
            if (reread) refresh()
            return
        }
        val done = result is StepUpFlow.State.Done
        _state.value = _state.value.copy(act = result, sending = false, note = if (done) "" else _state.value.note)
        // The answer carries no event, so the list is read again to show where it stands.
        if (reread) refresh()
    }

    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    private suspend fun guardedAct(call: suspend () -> StepUpFlow.State<FeeDecision>): StepUpFlow.State<FeeDecision> =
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
