package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormSummary
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipDecision
import com.starucation.core.forms.SlipFlow
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the forms screen shows. Held in memory only; nothing of it is saved (docs/SECURITY.md). The typed name and the
 * answers start empty for every slip and are dropped once the slip is signed, changed or closed.
 */
data class FormsState(
    val list: Load<List<FormSummary>> = Load.Loading,
    /** The form whose page is open, and that page. */
    val openId: String? = null,
    val detail: Load<FormDetail> = Load.Loading,
    /** The decision chosen for each child on the open slip. Never pre-filled. */
    val decisions: Map<String, SlipDecision> = emptyMap(),
    val typedName: String = "",
    /** The person's answers to the slip's questions, by field id (D-120). Never pre-filled. */
    val answers: Map<String, String> = emptyMap(),
    val consent: Boolean = false,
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

    suspend fun refreshDetail(id: String) {
        val r = guarded { source.form(id) }
        if (_state.value.openId != id) return
        val held = (_state.value.detail as? Load.Ready)?.value
        val fresh = (r as? ApiResult.Ok)?.value
        // Read again with other wording or other questions: nothing chosen or typed for the old slip is kept, so it can
        // never be sent under the new checksum.
        val changed = held != null && fresh != null && (held.slip?.formChecksum != fresh.slip?.formChecksum || held.fields != fresh.fields)
        if (changed) {
            // A request or step-up still on its way belongs to the old wording: it is dropped, and its answer can no
            // longer land on this page.
            flow.close()
            page++
        }
        val base = if (changed) _state.value.cleared() else _state.value
        _state.value = base.copy(detail = r.toLoad(_state.value.detail))
    }

    /** Chooses a decision for one child; choosing the same one again takes it back. */
    fun choose(childId: String, decision: SlipDecision) = edit {
        it.copy(decisions = if (it.decisions[childId] == decision) it.decisions - childId else it.decisions + (childId to decision))
    }

    fun typeName(name: String) = edit { it.copy(typedName = name.take(NAME_MAX)) }

    /** Types an answer to one of the slip's questions the app answers; capped at that question's length. */
    fun answer(fieldId: String, text: String) = edit {
        val q = (it.detail as? Load.Ready)?.value?.answerable?.firstOrNull { f -> f.id == fieldId } ?: return@edit it
        val kind = q.answer ?: return@edit it
        it.copy(answers = it.answers + (fieldId to text.take(kind.maxLength)))
    }

    fun agree(consent: Boolean) = edit { it.copy(consent = consent) }

    /** The person's own tap on Sign. Sent once; never retried by itself. */
    fun sign() {
        val s = _state.value
        val id = s.openId ?: return
        val detail = (s.detail as? Load.Ready)?.value ?: return
        if (s.sign == SlipFlow.State.Sending || s.sign is SlipFlow.State.StepUp) return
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
                _state.value = _state.value.cleared().copy(sign = result)
                refreshDetail(id)
            }
            is SlipFlow.State.Refused -> {
                (result.problem as? SlipFlow.Problem.Error)?.let { onError(it.error) }
                if (result.problem == SlipFlow.Problem.Changed) {
                    // The wording changed or the slip closed: it is read again, and chosen again from nothing.
                    _state.value = _state.value.cleared().copy(sign = result)
                    refreshDetail(id)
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

    private fun FormsState.cleared() = copy(decisions = emptyMap(), typedName = "", answers = emptyMap(), consent = false, sign = SlipFlow.State.Idle)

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
            if (previous is Load.Ready && error == ApiError.Offline) previous else Load.Failed(error)
        }
    }

    companion object {
        /** A sanity bound on the typed field only; the contract sets no length. */
        const val NAME_MAX = 200
    }
}
