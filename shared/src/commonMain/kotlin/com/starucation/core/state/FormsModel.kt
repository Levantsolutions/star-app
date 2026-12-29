package com.starucation.core.state

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormSummary
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.AnswerKind
import com.starucation.core.forms.AnswerInput
import com.starucation.core.forms.SlipAnswers
import com.starucation.core.forms.SlipFlow
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the forms screen shows. Held in memory only; nothing of it is saved (docs/SECURITY.md). The typed name starts
 * empty for every slip; the answers start as the guardian's own earlier answers. Both are dropped once the slip is
 * signed, changed or closed.
 */
data class FormsState(
    val list: Load<List<FormSummary>> = Load.Loading,
    /** The form whose page is open, and that page. */
    val openId: String? = null,
    val detail: Load<FormDetail> = Load.Loading,
    /** The decision chosen for each child on the open slip. Never pre-filled. */
    val decisions: Map<String, SlipDecision> = emptyMap(),
    val typedName: String = "",
    /**
     * The person's answers to the slip's questions, by field id (D-120). They start as the guardian's own earlier
     * answers, because the platform replaces the whole earlier response with what is sent.
     */
    val answers: Map<String, AnswerInput> = emptyMap(),
    val consent: Boolean = false,
    /**
     * True after a signature or a 409 until the slip has been read again: the answers start again from the platform's
     * copy, and signing from an old read could send a partial set that wipes earlier answers (D-120).
     */
    val needsRead: Boolean = false,
    val sign: SlipFlow.State = SlipFlow.State.Idle,
) {
    override fun toString(): String = "FormsState(openId=$openId, decisions=${decisions.size}, answers=${answers.size}, sign=$sign, name=<redacted>)"
}

/**
 * Forms (wiring step 3d-2): the list, one form's page, and signing a permission slip with the name the person types.
 * Kept apart from [ShellModel] so each stays small; refusals go through [onError] as on every screen.
 */
class FormsModel(
    private val source: FormsData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val flow = SlipFlow(source)

    /** Moves on at every open and close, so an answer for a page that was left never lands on a page opened later. */
    private var page = 0
    private val _state = MutableStateFlow(FormsState())
    val state: StateFlow<FormsState> = _state

    suspend fun refreshList() {
        val r = guarded { source.forms() }
        _state.value = _state.value.copy(list = r.toLoad(_state.value.list))
    }

    /** Opens one form's page. Another form's page never shows while this one loads. */
    fun open(id: String) {
        if (_state.value.openId != id) {
            page++
            flow.open()
            _state.value = _state.value.copy(openId = id, detail = Load.Loading).cleared()
        }
        scope.launch { refreshDetail(id) }
    }

    /** Closing the page drops it from memory, with any typed name and a signature held for a step-up. */
    fun close() {
        page++
        flow.close()
        _state.value = _state.value.copy(openId = null, detail = Load.Loading).cleared()
    }

    suspend fun refreshDetail(id: String, startAgain: Boolean = false) {
        val r = guarded { source.form(id) }
        if (_state.value.openId != id) return
        val held = (_state.value.detail as? Load.Ready)?.value
        val fresh = (r as? ApiResult.Ok)?.value
        // Read again with other wording or other questions: nothing chosen or typed for the old slip is kept, so it can
        // never be sent under the new checksum.
        val changed = held != null && fresh != null && (held.slip?.formChecksum != fresh.slip?.formChecksum || held.fields != fresh.fields)
        // The page starts from the guardian's earlier answers: when it first loads, when the slip changed, and after a
        // signature (the platform now holds what was sent).
        val prefill = fresh != null && (startAgain || _state.value.needsRead || held == null || changed || held.answeredAt != fresh.answeredAt)
        if (changed) {
            // A request or step-up still on its way belongs to the old wording: it is dropped, and its answer can no
            // longer land on this page.
            flow.close()
            page++
        }
        val base = if (changed) _state.value.cleared() else _state.value
        val withAnswers = if (prefill && fresh != null) base.copy(answers = SlipAnswers.prefill(fresh), needsRead = false) else base
        _state.value = withAnswers.copy(detail = r.toLoad(_state.value.detail))
    }

    /** Chooses a decision for one child; choosing the same one again takes it back. */
    fun choose(childId: String, decision: SlipDecision) = edit {
        it.copy(decisions = if (it.decisions[childId] == decision) it.decisions - childId else it.decisions + (childId to decision))
    }

    fun typeName(name: String) = edit { it.copy(typedName = name.take(TYPED_NAME_MAX)) }

    /**
     * Types an answer, a number or a day (`yyyy-MM-dd`), or chooses the one option, for a question the app answers;
     * capped at that question's length. An empty text clears the answer.
     */
    fun answer(fieldId: String, text: String) = edit {
        val q = answerable(it, fieldId) ?: return@edit it
        val kind = q.answer ?: return@edit it
        if (kind == AnswerKind.MANY) return@edit it
        if (kind == AnswerKind.ONE && text.isNotEmpty() && text !in q.options) return@edit it
        it.copy(answers = if (text.isEmpty()) it.answers - fieldId else it.answers + (fieldId to AnswerInput.Typed(text.take(kind.maxLength))))
    }

    /** Ticks or unticks one option of a `CHECKBOX` question. */
    fun toggle(fieldId: String, option: String) = edit {
        val q = answerable(it, fieldId) ?: return@edit it
        if (q.answer != AnswerKind.MANY || option !in q.options) return@edit it
        val now = (it.answers[fieldId] as? AnswerInput.Picked)?.options.orEmpty()
        val next = if (option in now) now - option else now + option
        it.copy(answers = if (next.isEmpty()) it.answers - fieldId else it.answers + (fieldId to AnswerInput.Picked(next)))
    }

    private fun answerable(s: FormsState, fieldId: String) = (s.detail as? Load.Ready)?.value?.answerable?.firstOrNull { f -> f.id == fieldId }

    fun agree(consent: Boolean) = edit { it.copy(consent = consent) }

    /** The person's own tap on Sign. Sent once; never retried by itself. */
    fun sign() {
        val s = _state.value
        val id = s.openId ?: return
        val detail = (s.detail as? Load.Ready)?.value ?: return
        if (s.sign == SlipFlow.State.Sending || s.sign is SlipFlow.State.StepUp || s.needsRead) return
        val signature = SlipFlow.signature(detail, s.decisions, s.typedName, s.consent, s.answers) ?: return
        _state.value = s.copy(sign = SlipFlow.State.Sending)
        val asked = page
        scope.launch { settle(id, asked, guardedSign { flow.sign(id, signature) }) }
    }

    /** The code typed into the step-up prompt. */
    fun confirmStepUp(code: String) {
        val s = _state.value
        val id = s.openId ?: return
        if (s.sign !is SlipFlow.State.StepUp || s.sign.busy) return
        _state.value = s.copy(sign = SlipFlow.State.StepUp(busy = true))
        val asked = page
        scope.launch { settle(id, asked, guardedSign { flow.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without signing: the held signature is dropped. */
    fun cancelStepUp() {
        if (_state.value.sign !is SlipFlow.State.StepUp) return
        flow.close()
        page++
        _state.value = _state.value.copy(sign = SlipFlow.State.Idle)
    }

    private suspend fun settle(id: String, asked: Int, result: SlipFlow.State) {
        if (_state.value.openId != id || page != asked) {
            // Left meanwhile: only a sign-in or update refusal still matters, and it goes to the shell.
            ((result as? SlipFlow.State.Refused)?.problem as? SlipFlow.Problem.Error)?.let { onError(it.error) }
            return
        }
        when (result) {
            is SlipFlow.State.Signed -> {
                _state.value = _state.value.cleared().copy(sign = result, needsRead = true)
                refreshDetail(id, startAgain = true)
            }
            is SlipFlow.State.Refused -> {
                (result.problem as? SlipFlow.Problem.Error)?.let { onError(it.error) }
                if (result.problem == SlipFlow.Problem.Changed) {
                    // The wording changed or the slip closed: it is read again, and chosen again from nothing.
                    _state.value = _state.value.cleared().copy(sign = result, needsRead = true)
                    refreshDetail(id, startAgain = true)
                } else {
                    _state.value = _state.value.copy(sign = result)
                }
            }
            else -> _state.value = _state.value.copy(sign = result)
        }
    }

    private fun edit(change: (FormsState) -> FormsState) {
        val s = _state.value
        if (s.openId == null || s.sign == SlipFlow.State.Sending || s.sign is SlipFlow.State.StepUp) return
        // A new choice clears the last outcome, so an old "signed" or problem never sits under new choices.
        _state.value = change(s).copy(sign = SlipFlow.State.Idle)
    }

    private fun FormsState.cleared() =
        copy(decisions = emptyMap(), typedName = "", answers = emptyMap(), consent = false, sign = SlipFlow.State.Idle, needsRead = false)

    /** Anything the client throws shows as a problem on screen, never a crash or an endless spinner. */
    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    private suspend fun guardedSign(call: suspend () -> SlipFlow.State): SlipFlow.State =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            flow.close()
            SlipFlow.State.Refused(SlipFlow.Problem.Error(ApiError.Unexpected))
        }

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> {
            onError(error)
            // Offline: keep what is on screen rather than blanking it.
            if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)
        }
    }

    companion object {
        /** A sanity bound on the typed field only; the contract sets no length. */
        const val TYPED_NAME_MAX = 200
    }
}
