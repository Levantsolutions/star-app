package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.ClaimFlow
import com.starucation.core.expenses.DecideFlow
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the expenses screen shows. Held in memory only; nothing of it is saved (docs/SECURITY.md). Receipts are never
 * part of it: they live in the screen's own state until sent, and are dropped then.
 */
data class ExpensesState(
    val mine: Load<ExpenseClaims> = Load.Loading,
    /** The claims waiting for this approver; read only when the person may open the queue. */
    val queue: Load<ExpenseClaims> = Load.Loading,
    val showingQueue: Boolean = false,
    /** The claim whose page is open, and that page. */
    val openId: String? = null,
    val detail: Load<ExpenseClaim> = Load.Loading,
    /** A write in flight (upload, make, submit, replace). */
    val sending: Boolean = false,
    /** The last outcome of a write, for its line on screen; cleared on the next action. */
    val outcome: ClaimFlow.Outcome? = null,
    val decide: DecideFlow.State = DecideFlow.State.Idle,
) {
    override fun toString(): String = "ExpensesState(openId=$openId, queue=$showingQueue, sending=$sending, decide=$decide)"
}

/**
 * Expense claims (wiring step 7a): the person's own claims, the queue for approvers, one claim's page, a new claim with
 * its receipts, and deciding with step-up. Every write is the person's own tap and is sent once. After an uncertain
 * failure the list is read again instead of sending anything again. Kept apart from [ShellModel] so each stays small.
 */
class ExpensesModel(
    private val source: ExpensesData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val claims = ClaimFlow(source)
    private val decisions = DecideFlow(source)

    /** Moves on at every open and close, so an answer for a page that was left never lands on a page opened later. */
    private var page = 0
    private val _state = MutableStateFlow(ExpensesState())
    val state: StateFlow<ExpensesState> = _state

    /** The receipt limits in force, for the picker and its checks. */
    val limits: ReceiptLimits get() = source.receiptLimits()

    suspend fun refreshMine() {
        val r = guarded { source.expenses() }
        _state.value = _state.value.copy(mine = r.toLoad(_state.value.mine))
    }

    suspend fun refreshQueue() {
        val r = guarded { source.expenseQueue() }
        _state.value = _state.value.copy(queue = r.toLoad(_state.value.queue))
    }

    fun showQueue(queue: Boolean) {
        _state.value = _state.value.copy(showingQueue = queue, outcome = null)
        if (queue) scope.launch { refreshQueue() }
    }

    /** Opens one claim's page. Another claim's page never shows while this one loads. */
    fun open(id: String) {
        if (_state.value.openId != id) {
            page++
            decisions.open()
            _state.value = _state.value.copy(openId = id, detail = Load.Loading, outcome = null, decide = DecideFlow.State.Idle)
        }
        scope.launch { refreshDetail(id) }
    }

    /** Closing the page drops it, with any decision held for a step-up. */
    fun close() {
        page++
        decisions.close()
        _state.value = _state.value.copy(openId = null, detail = Load.Loading, outcome = null, decide = DecideFlow.State.Idle)
    }

    suspend fun refreshDetail(id: String) {
        val r = guarded { source.expenseClaim(id) }
        if (_state.value.openId != id) return
        _state.value = _state.value.copy(detail = r.toLoad(_state.value.detail))
    }

    /** Uploads [files], makes the draft and submits it. [done] says whether the form may close. */
    fun send(claim: NewExpenseClaim, files: List<ReceiptFile>, done: (Boolean) -> Unit) {
        if (_state.value.sending) return
        _state.value = _state.value.copy(sending = true, outcome = null)
        scope.launch {
            val out = guardedWrite { claims.send(claim, files) }
            settleWrite(out)
            refreshMine()
            // The form closes once something was made: a submitted claim, or a draft the person finishes from the list.
            done(out is ClaimFlow.Outcome.Submitted || out is ClaimFlow.Outcome.Draft || out == ClaimFlow.Outcome.Uncertain)
        }
    }

    /** Submits the open claim (the person's own draft or sent-back claim). */
    fun submitOpen() = writeOpen({ claims.submit(it) })

    /** Replaces the open claim's receipts with [files]. [done] says whether they were saved, so the screen drops them. */
    fun replaceOpen(files: List<ReceiptFile>, done: (Boolean) -> Unit) = writeOpen({ claims.replaceReceipts(it, files) }, done)

    private fun writeOpen(call: suspend (String) -> ClaimFlow.Outcome, done: (Boolean) -> Unit = {}) {
        val s = _state.value
        val id = s.openId ?: return
        if (s.sending) return
        _state.value = s.copy(sending = true, outcome = null)
        val asked = page
        scope.launch {
            val out = guardedWrite { call(id) }
            refreshMine()
            if (_state.value.openId != id || page != asked) { _state.value = _state.value.copy(sending = false); return@launch }
            settleWrite(out)
            refreshDetail(id)
            done(out is ClaimFlow.Outcome.Saved || out is ClaimFlow.Outcome.Submitted)
        }
    }

    private fun settleWrite(out: ClaimFlow.Outcome) {
        errorOf(out)?.let(onError)
        _state.value = _state.value.copy(sending = false, outcome = out)
    }

    /** The person's own tap on a decision. Sent once; never retried by itself. */
    fun decide(decision: ClaimDecision, comment: String?) {
        val s = _state.value
        val id = s.openId ?: return
        if (s.decide is DecideFlow.State.StepUp || s.sending) return
        _state.value = s.copy(sending = true, outcome = null)
        val asked = page
        scope.launch { settleDecision(id, asked, guardedDecide { decisions.decide(id, decision, comment) }) }
    }

    /** The code typed into the step-up prompt. */
    fun confirmStepUp(code: String) {
        val s = _state.value
        val id = s.openId ?: return
        val prompt = s.decide as? DecideFlow.State.StepUp ?: return
        if (prompt.busy) return
        _state.value = s.copy(decide = DecideFlow.State.StepUp(busy = true))
        val asked = page
        scope.launch { settleDecision(id, asked, guardedDecide { decisions.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without deciding: the held decision is dropped. */
    fun cancelStepUp() {
        // While a typed code is on its way the prompt stays: its answer decides whether the decision went through.
        val prompt = _state.value.decide as? DecideFlow.State.StepUp ?: return
        if (prompt.busy) return
        decisions.close()
        page++
        _state.value = _state.value.copy(decide = DecideFlow.State.Idle, sending = false)
    }

    private suspend fun settleDecision(id: String, asked: Int, result: DecideFlow.State) {
        val error = ((result as? DecideFlow.State.Refused)?.problem as? DecideFlow.Problem.Error)?.error
        error?.let(onError)
        // The page closed or moved on: drop the answer, but free the screen for the next write.
        if (_state.value.openId != id || page != asked) { _state.value = _state.value.copy(sending = false); return }
        _state.value = _state.value.copy(decide = result, sending = false)
        when {
            result is DecideFlow.State.Decided -> { refreshDetail(id); refreshQueue() }
            // Another decision landed first, or the claim is gone: read again, so the page shows what the school holds.
            result == DecideFlow.State.Refused(DecideFlow.Problem.Changed) || result == DecideFlow.State.Refused(DecideFlow.Problem.Gone) -> {
                refreshDetail(id); refreshQueue()
            }
            error != null && ClaimFlow.uncertain(error) -> { refreshDetail(id); refreshQueue() }
        }
    }

    private fun errorOf(out: ClaimFlow.Outcome): ApiError? {
        val problem = when (out) {
            is ClaimFlow.Outcome.Refused -> out.problem
            is ClaimFlow.Outcome.Draft -> out.problem
            else -> null
        }
        return (problem as? ClaimFlow.Problem.Error)?.error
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

    /** A throw during a write may have come after it reached the platform, so it counts as uncertain. */
    private suspend fun guardedWrite(call: suspend () -> ClaimFlow.Outcome): ClaimFlow.Outcome =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ClaimFlow.Outcome.Uncertain
        }

    private suspend fun guardedDecide(call: suspend () -> DecideFlow.State): DecideFlow.State =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            decisions.close()
            DecideFlow.State.Refused(DecideFlow.Problem.Error(ApiError.Unexpected))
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
