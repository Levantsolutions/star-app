package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.SignField
import com.starucation.core.data.SignValue
import com.starucation.core.data.SignerStatus
import com.starucation.core.data.SigningApiCodes
import com.starucation.core.data.SigningData
import com.starucation.core.data.SigningList
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The document of the open envelope: its bytes in memory only, or why it cannot be shown. */
sealed interface SigningDoc {
    /** The envelope's document may not be viewed now (the session says so). */
    data object None : SigningDoc
    data object Loading : SigningDoc

    /** The PDF's bytes. Never printed, saved or compared by content. */
    class Ready(val bytes: ByteArray) : SigningDoc {
        override fun toString(): String = "Ready(${bytes.size} bytes)"
    }

    data class Failed(val problem: DocProblem) : SigningDoc
}

/** Why a document is not shown: declined, voided or expired (410); not a PDF or not drawable; or another failure. */
sealed interface DocProblem {
    data object Gone : DocProblem

    /** 404 or 403: not there for this person (another school's reads the same). */
    data object Missing : DocProblem
    data object Unreadable : DocProblem
    data class Error(val error: ApiError) : DocProblem
}

/**
 * What the page says after Sign: signed; read again and not signed (the values stay, and the person may tap again);
 * unconfirmed (the answer was uncertain and the read to check failed too, so Sign stays off until a read succeeds);
 * changed (409: someone else acted first, or the envelope closed; read again).
 */
enum class SignNote { SIGNED, NOT_SIGNED, UNCONFIRMED, CHANGED }

/**
 * The signing screens' state (wiring step 8c-2, D-097). Held in memory only, never saved, logged, put in a notification
 * or kept in the offline copy. [values] (typed names, drawn strokes, text and ticks) and [consent] belong to the open
 * envelope and go on close, on [SigningModel.leave] and with this model on sign-out. [pages] is how many pages the
 * viewer drew; [shown] the pages (from 1) that have been on screen. [drawing] is the field whose pad is open.
 */
data class SigningScreenState(
    val list: Load<SigningList> = Load.Loading,
    val hidden: Boolean = false,
    val openId: String? = null,
    val session: Load<SigningSession> = Load.Loading,
    val gone: Boolean = false,
    val doc: SigningDoc = SigningDoc.Loading,
    val pages: Int = 0,
    val shown: Set<Int> = emptySet(),
    val values: Map<String, SignValue> = emptyMap(),
    val drawing: String? = null,
    val consent: Boolean = false,
    val sending: Boolean = false,
    val act: StepUpFlow.State<SigningSession> = StepUpFlow.State.Idle,
    val note: SignNote? = null,
) {
    override fun toString(): String =
        "SigningScreenState(hidden=$hidden, openId=$openId, gone=$gone, doc=$doc, pages=$pages, shown=${shown.size}, " +
            "values=${values.size}, consent=$consent, sending=$sending, act=$act, note=$note)"
}

/**
 * Signing in real mode (wiring step 8c-2, D-097): the account's envelopes, one envelope's page with its document, and
 * Sign after a fresh step-up `consent.sign`. Sign is offered only while [SigningRules.canSign] holds and the person has
 * ticked the consent. A signature is the person's own tap and is sent once: after a confirmed code it is sent once more,
 * and after an uncertain failure or a 409 the envelope is read again instead, never sent again by itself.
 */
class SigningModel(
    private val source: SigningData,
    private val confirm: suspend (String) -> StepUpAnswer,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    /** The signature held for a step-up. Its values are the person's, so it never prints them. */
    private class Held(val id: String, val session: SigningSession, val values: Map<String, SignValue>) {
        override fun toString(): String = "Held(<redacted>)"
    }

    private val flow = StepUpFlow<Held, SigningSession>({ source.sign(it.id, it.session, it.values) }, { confirm(it) })
    private var page = 0
    private var listReads = 0
    private var sessionReads = 0
    private val store = MutableStateFlow(SigningScreenState())
    val state: StateFlow<SigningScreenState> = store

    /** One read of the list. A 403 or 404 hides the area. */
    suspend fun refreshList() {
        if (store.value.hidden) return
        val read = ++listReads
        val r = guarded { source.signingList() }
        if (read != listReads) return
        val e = (r as? ApiResult.Failed)?.error
        if (e is ApiError.Forbidden || e == ApiError.NotFound || e == ApiError.NotOpenToApp) {
            store.value = store.value.copy(hidden = true)
            return
        }
        store.value = store.value.copy(list = r.toLoad(store.value.list))
    }

    /** Opens one envelope: its session, then its document when it may be viewed. Nothing of another one is kept. */
    fun open(id: String) {
        page++
        flow.open()
        store.value = SigningScreenState(list = store.value.list, hidden = store.value.hidden, sending = store.value.sending, openId = id)
        val asked = page
        scope.launch { readSession(id, asked, withDocument = true) }
    }

    /** Closes the envelope: its values, consent and document go. A signature on its way keeps `sending` until answered. */
    fun close() {
        page++
        flow.close()
        store.value = SigningScreenState(list = store.value.list, hidden = store.value.hidden, sending = store.value.sending)
        scope.launch { refreshList() }
    }

    /** The screens closed: everything goes. */
    fun leave() {
        page++
        listReads++
        sessionReads++
        flow.close()
        store.value = SigningScreenState(sending = store.value.sending)
    }

    /** Reads the open envelope again (the person's tap after "couldn't confirm" or a failed read). */
    fun checkAgain() {
        val id = store.value.openId ?: return
        val asked = page
        scope.launch { readSession(id, asked, withDocument = store.value.doc !is SigningDoc.Ready) }
    }

    /** The viewer drew a document of [count] pages. */
    fun rendered(count: Int) {
        val s = store.value
        if (s.doc !is SigningDoc.Ready) return
        // A document with fewer pages than the envelope says could never be shown in full: the web is the way then.
        // Only while the person can sign; a read-only envelope still shows the pages it has.
        val expected = (s.session as? Load.Ready)?.value?.takeIf { SigningRules.open(it) }?.envelope?.pageCount ?: 0
        if (count < expected) renderFailed() else store.value = s.copy(pages = count.coerceAtLeast(0))
    }

    /** The viewer could not draw the bytes: never shown, and nothing can be signed. */
    fun renderFailed() {
        if (store.value.doc is SigningDoc.Ready) store.value = store.value.copy(doc = SigningDoc.Failed(DocProblem.Unreadable), pages = 0, shown = emptySet())
    }

    /** Page [number] (from 1) has been on screen. */
    fun pageShown(number: Int) {
        val s = store.value
        if (number in 1..s.pages && number !in s.shown) store.value = s.copy(shown = s.shown + number)
    }

    /** Sets one of the person's own fields; null, or an empty text, removes it. Not while a signature is on its way. */
    fun setValue(fieldId: String, value: SignValue?) {
        val s = store.value
        val field = fillable(s, fieldId) ?: return
        val kept = value?.let { cleaned(field, it) }
        store.value = s.copy(
            values = if (kept == null) s.values - fieldId else s.values + (fieldId to kept),
            note = if (s.note == SignNote.UNCONFIRMED) s.note else null,
        )
    }

    fun startDrawing(fieldId: String) {
        val s = store.value
        if (fillable(s, fieldId) != null) store.value = s.copy(drawing = fieldId)
    }

    fun stopDrawing() {
        store.value = store.value.copy(drawing = null)
    }

    fun agree(consent: Boolean) {
        if (!busy(store.value)) store.value = store.value.copy(consent = consent)
    }

    /** Whether Sign may be pressed now. */
    fun canSign(s: SigningScreenState = store.value): Boolean {
        val session = (s.session as? Load.Ready)?.value ?: return false
        return s.consent && !busy(s) && s.note != SignNote.UNCONFIRMED && s.doc is SigningDoc.Ready &&
            SigningRules.canSign(session, s.pages, s.shown, s.values)
    }

    /** The person's own tap on Sign. Sent once; never retried by itself. */
    fun sign() {
        val s = store.value
        val id = s.openId ?: return
        if (!canSign(s)) return
        val session = (s.session as Load.Ready).value
        store.value = s.copy(sending = true, act = StepUpFlow.State.Idle, note = null)
        val asked = page
        val held = Held(id, session, s.values)
        scope.launch { settle(id, asked, guardedAct { flow.start(held) }) }
    }

    fun confirmStepUp(code: String) {
        val s = store.value
        val id = s.openId ?: return
        val prompt = s.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        store.value = s.copy(act = StepUpFlow.State.StepUp(busy = true), sending = true)
        val asked = page
        scope.launch { settle(id, asked, guardedAct { flow.confirmStepUp(code) }) }
    }

    /** Leaves the step-up prompt without signing. Not while a code is on its way. The values stay on the page. */
    fun cancelStepUp() {
        val prompt = store.value.act as? StepUpFlow.State.StepUp ?: return
        if (prompt.busy) return
        flow.close()
        page++
        store.value = store.value.copy(act = StepUpFlow.State.Idle, sending = false)
    }

    private fun busy(s: SigningScreenState) = s.sending || s.act is StepUpFlow.State.StepUp || s.act is StepUpFlow.State.Done

    /** The field when [fieldId] is one the person fills in on an open envelope, and nothing is on its way. */
    private fun fillable(s: SigningScreenState, fieldId: String): SignField? {
        val session = (s.session as? Load.Ready)?.value ?: return null
        if (busy(s) || !SigningRules.open(session)) return null
        return SigningRules.toFill(session).firstOrNull { it.id == fieldId }
    }

    private suspend fun settle(id: String, asked: Int, result: StepUpFlow.State<SigningSession>) {
        val problem = (result as? StepUpFlow.State.Refused)?.problem
        val error = (problem as? StepUpFlow.Problem.Error)?.error
        error?.let(onError)
        val uncertain = error != null && StepUpFlow.uncertain(error)
        val changed = problem == StepUpFlow.Problem.Changed
        if (store.value.openId != id || page != asked) {
            // The page moved on: drop the answer, but end this signature so another may start (only one is ever in flight).
            store.value = store.value.copy(sending = false)
            scope.launch { refreshList() }
            return
        }
        store.value = when {
            result is StepUpFlow.State.Done -> store.value.copy(
                act = result, sending = false, session = Load.Ready(result.value, now()), values = emptyMap(), consent = false,
                drawing = null, note = SignNote.SIGNED,
            )
            uncertain -> store.value.copy(act = StepUpFlow.State.Idle, sending = false, note = SignNote.UNCONFIRMED)
            changed -> store.value.copy(act = StepUpFlow.State.Idle, sending = false, note = SignNote.CHANGED)
            // Another school's envelope, or one taken away, reads as missing (403 as 404).
            problem == StepUpFlow.Problem.Gone || problem == StepUpFlow.Problem.NotYours -> store.value.copy(
                act = StepUpFlow.State.Refused(StepUpFlow.Problem.Gone), sending = false, gone = true, values = emptyMap(), consent = false,
            )
            else -> store.value.copy(act = result, sending = false)
        }
        // The answer is the envelope as it now stands; it is read again so the page and the list show where it is.
        if (result is StepUpFlow.State.Done || uncertain || changed) readSession(id, asked, withDocument = false, afterSign = uncertain)
        refreshList()
    }

    /**
     * Reads the session. [afterSign] is a read to check an uncertain signature: if it shows the envelope still waiting
     * for this person, it did not land and the values stay ([SignNote.NOT_SIGNED]); if it moved on, it did.
     */
    private suspend fun readSession(id: String, asked: Int, withDocument: Boolean, afterSign: Boolean = false) {
        val read = ++sessionReads
        val r = guarded { source.signingSession(id) }
        if (read != sessionReads || page != asked || store.value.openId != id) return
        when (r) {
            is ApiResult.Ok -> {
                val session = r.value
                val stillMine = SigningRules.open(session)
                val s = store.value
                store.value = s.copy(
                    session = Load.Ready(session, now()), gone = false,
                    values = if (stillMine) s.values else emptyMap(), consent = s.consent && stillMine,
                    note = when {
                        afterSign || s.note == SignNote.UNCONFIRMED -> afterCheck(session, stillMine)
                        else -> s.note
                    },
                    doc = if (!session.documentAvailable) SigningDoc.None else s.doc,
                )
                if (session.documentAvailable && (withDocument || store.value.doc !is SigningDoc.Ready)) readDocument(id, asked)
            }
            is ApiResult.Failed -> sessionFailed(r.error)
        }
    }

    private fun sessionFailed(error: ApiError) {
        val s = store.value
        // Another school's envelope, or one taken away, reads as missing: the page says so without detail.
        if (error == ApiError.NotFound || error is ApiError.Forbidden) {
            store.value = s.copy(gone = true, values = emptyMap(), consent = false, doc = SigningDoc.None)
            return
        }
        onError(error)
        // A failed read keeps what was shown; "couldn't confirm" stays until a read succeeds.
        if (s.session !is Load.Ready) store.value = s.copy(session = Load.Failed(error))
    }

    private suspend fun readDocument(id: String, asked: Int) {
        store.value = store.value.copy(doc = SigningDoc.Loading, pages = 0, shown = emptySet())
        val r = guarded { source.signingDocument(id) }
        if (page != asked || store.value.openId != id) return
        store.value = store.value.copy(
            doc = when (r) {
                is ApiResult.Ok -> SigningDoc.Ready(r.value)
                is ApiResult.Failed -> SigningDoc.Failed(docProblem(r.error).also { if (it is DocProblem.Error) onError(r.error) })
            },
        )
    }

    private suspend fun guardedAct(call: suspend () -> StepUpFlow.State<SigningSession>): StepUpFlow.State<SigningSession> =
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

    companion object {
        /** The longest typed signature or initials the pad takes. */
        const val TYPED_MAX = 100

        /** The longest text field value the page takes. */
        const val TEXT_MAX = 500

        /** A value as kept: text capped (never splitting a character) and trimmed; null when there is nothing left. */
        internal fun cleaned(field: SignField, value: SignValue): SignValue? = when (value) {
            is SignValue.Typed -> cap(value.text, TYPED_MAX).takeIf { it.isNotBlank() }?.let { SignValue.Typed(it) }
            is SignValue.Text -> cap(value.text, TEXT_MAX).takeIf { it.isNotBlank() }?.let { SignValue.Text(it) }
            is SignValue.Drawn -> value.takeIf { v -> v.strokes.isNotEmpty() && v.strokes.sumOf { it.size } <= SigningRules.MAX_POINTS }
            SignValue.Checked -> value
        }?.takeIf { SigningRules.valid(field, it) }

        private fun cap(text: String, max: Int): String {
            var cut = text.take(max)
            if (cut.length < text.length && cut.lastOrNull()?.isHighSurrogate() == true) cut = cut.dropLast(1)
            return cut
        }
    }
}

/** What the page says after a read that checks an uncertain signature: only a signer marked signed counts as signed. */
private fun afterCheck(session: SigningSession, stillMine: Boolean): SignNote = when {
    stillMine -> SignNote.NOT_SIGNED
    session.signer.status == SignerStatus.SIGNED || session.state == SigningState.SIGNED || session.state == SigningState.COMPLETED -> SignNote.SIGNED
    else -> SignNote.CHANGED
}

private fun docProblem(error: ApiError): DocProblem = when {
    // Another school's document, or one taken away, reads as gone (403 as 404).
    error == ApiError.NotFound || error is ApiError.Forbidden -> DocProblem.Missing
    error is ApiError.Conflict && error.code == SigningApiCodes.GONE -> DocProblem.Gone
    error is ApiError.Invalid && error.code == SigningApiCodes.NOT_PDF -> DocProblem.Unreadable
    // 409: the stored file no longer matches the envelope, so it is never shown.
    error is ApiError.Conflict -> DocProblem.Unreadable
    else -> DocProblem.Error(error)
}

private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
    try {
        call()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (ignored: Exception) {
        ApiResult.Failed(ApiError.Unexpected)
    }
