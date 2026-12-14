package com.starucation.app

import com.starucation.app.SigningFixtures.Fake
import com.starucation.app.SigningFixtures.ID
import com.starucation.app.SigningFixtures.field
import com.starucation.app.SigningFixtures.session
import com.starucation.app.ui.screens.DocProblem
import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.SignNote
import com.starucation.app.ui.screens.SigningDoc
import com.starucation.app.ui.screens.SigningModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.SignFieldType
import com.starucation.core.data.SignValue
import com.starucation.core.data.SigningData
import com.starucation.core.data.SigningList
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import com.starucation.core.data.StrokePoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The signing screens' model (wiring step 8c-2, D-097): gating, step-up, the one resend, and what is kept in memory. */
class SigningModelTest {
    private val confirmed = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-14T10:05:00Z")
    private val errors = mutableListOf<ApiError>()
    private val codes = mutableListOf<String>()

    private fun model(fake: SigningData, answer: StepUpAnswer = confirmed) =
        SigningModel(fake, { codes += it; answer }, CoroutineScope(Dispatchers.Unconfined), { 1L }) { errors += it }

    /** Opens the envelope, draws two pages, shows both, types the signature and ticks the consent. */
    private fun ready(fake: Fake, answer: StepUpAnswer = confirmed): SigningModel = model(fake, answer).apply {
        open(ID)
        rendered(2)
        pageShown(1)
        pageShown(2)
        setValue("sig", SignValue.Typed("Parent One"))
        agree(true)
    }

    @Test
    fun `a 403, 404 or closed area hides the list`() = runBlocking {
        listOf<ApiError>(ApiError.Forbidden(null), ApiError.NotFound, ApiError.NotOpenToApp).forEach { e ->
            val fake = Fake().apply { listAnswer = ApiResult.Failed(e) }
            val m = model(fake)
            m.refreshList()
            assertTrue("$e", m.state.value.hidden)
        }
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `the list loads, and offline keeps the last one`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        m.refreshList()
        assertEquals(3, ((m.state.value.list as Load.Ready<SigningList>).value.items.size))
        fake.listAnswer = ApiResult.Failed(ApiError.Offline)
        m.refreshList()
        assertTrue(m.state.value.list is Load.Ready)
    }

    @Test
    fun `open reads the session and then the document`() {
        val fake = Fake()
        val m = model(fake)
        m.open(ID)
        val s = m.state.value
        assertEquals(ID, s.openId)
        assertTrue(s.session is Load.Ready)
        assertTrue(s.doc is SigningDoc.Ready)
        assertEquals(1, fake.documentReads)
    }

    @Test
    fun `a session that may not show the document reads no document`() {
        val fake = Fake().apply { lastSession = ApiResult.Ok(session(documentAvailable = false)) }
        val m = model(fake)
        m.open(ID)
        assertEquals(SigningDoc.None, m.state.value.doc)
        assertEquals(0, fake.documentReads)
    }

    @Test
    fun `another school's envelope reads as gone`() {
        val m = model(Fake())
        m.open("not-ours")
        assertTrue(m.state.value.gone)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `a gone document, or one that is not a PDF, is never shown`() {
        val gone = Fake().apply { document = ApiResult.Failed(ApiError.Conflict("gone")) }
        model(gone).apply { open(ID) }.state.value.let { assertEquals(SigningDoc.Failed(DocProblem.Gone), it.doc) }
        val notPdf = Fake().apply { document = ApiResult.Failed(ApiError.Invalid("not_pdf")) }
        model(notPdf).apply { open(ID) }.state.value.let { assertEquals(SigningDoc.Failed(DocProblem.Unreadable), it.doc) }
        val other = Fake().apply { document = ApiResult.Failed(ApiError.Conflict("other")) }
        model(other).apply { open(ID) }.state.value.let { assertEquals(SigningDoc.Failed(DocProblem.Unreadable), it.doc) }
    }

    @Test
    fun `a document the viewer cannot draw keeps Sign off`() {
        val m = ready(Fake())
        assertTrue(m.canSign())
        m.renderFailed()
        assertEquals(SigningDoc.Failed(DocProblem.Unreadable), m.state.value.doc)
        assertFalse(m.canSign())
    }

    @Test
    fun `Sign waits for every page, the consent and a valid signature`() {
        val m = model(Fake())
        m.open(ID)
        m.rendered(2)
        m.setValue("sig", SignValue.Typed("Parent One"))
        m.agree(true)
        assertFalse("no page shown", m.canSign())
        m.pageShown(1)
        assertFalse("page 2 not shown", m.canSign())
        m.pageShown(2)
        assertTrue(m.canSign())
        m.pageShown(3)
        assertEquals(setOf(1, 2), m.state.value.shown)
        m.agree(false)
        assertFalse("no consent", m.canSign())
        m.agree(true)
        m.setValue("sig", SignValue.Typed("   "))
        assertNull(m.state.value.values["sig"])
        assertFalse("no signature", m.canSign())
    }

    @Test
    fun `a field that is not the person's to fill takes no value`() {
        val m = model(Fake())
        m.open(ID)
        m.setValue("date", SignValue.Text("2026-12-14"))
        m.setValue("nope", SignValue.Checked)
        m.setValue("agree", SignValue.Text("yes"))
        assertTrue(m.state.value.values.isEmpty())
        m.setValue("agree", SignValue.Checked)
        assertEquals(SignValue.Checked, m.state.value.values["agree"])
    }

    @Test
    fun `values and consent go on close and on leave`() {
        val m = ready(Fake())
        m.close()
        assertTrue(m.state.value.values.isEmpty())
        assertFalse(m.state.value.consent)
        assertNull(m.state.value.openId)
        val n = ready(Fake())
        n.startDrawing("sig")
        n.leave()
        val s = n.state.value
        assertTrue(s.values.isEmpty())
        assertNull(s.drawing)
        assertFalse(s.consent)
        assertTrue(s.doc is SigningDoc.Loading)
    }

    @Test
    fun `step-up then one resend signs`() {
        val fake = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.StepUpRequired)
            signAnswers += ApiResult.Ok(session(state = SigningState.SIGNED, turn = false))
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Ok(session(state = SigningState.SIGNED, turn = false))
        }
        val m = ready(fake)
        m.sign()
        assertTrue(m.state.value.act is StepUpFlow.State.StepUp)
        assertFalse("no values may change during step-up", m.canSign())
        m.confirmStepUp(" 123456 ")
        assertEquals(listOf("123456"), codes)
        assertEquals(2, fake.sent.size)
        val s = m.state.value
        assertEquals(SignNote.SIGNED, s.note)
        assertTrue(s.values.isEmpty())
        assertFalse(s.sending)
    }

    @Test
    fun `a second step-up after a confirmed code is refused, not looped`() {
        val fake = Fake()
        val m = ready(fake)
        m.sign()
        m.confirmStepUp("123456")
        assertEquals(2, fake.sent.size)
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.StepUpNotAccepted), m.state.value.act)
    }

    @Test
    fun `a wrong code sends nothing more`() {
        val fake = Fake()
        val m = ready(fake, StepUpAnswer.WrongCode)
        m.sign()
        m.confirmStepUp("000000")
        assertEquals(1, fake.sent.size)
        assertEquals(StepUpFlow.State.StepUp(problem = StepUpFlow.Problem.WrongCode), m.state.value.act)
    }

    @Test
    fun `cancelling step-up keeps the values and sends nothing`() {
        val fake = Fake()
        val m = ready(fake)
        m.sign()
        m.cancelStepUp()
        assertEquals(StepUpFlow.State.Idle, m.state.value.act)
        assertEquals(1, m.state.value.values.size)
        m.confirmStepUp("123456")
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun `an uncertain failure reads again and never sends again`() {
        val fake = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.Offline)
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Ok(session())
        }
        val m = ready(fake)
        m.sign()
        assertEquals(1, fake.sent.size)
        assertEquals(SignNote.NOT_SIGNED, m.state.value.note)
        assertEquals("values stay for another tap", 1, m.state.value.values.size)
        val landed = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.Server(503))
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Ok(session(state = SigningState.SIGNED, turn = false))
        }
        val n = ready(landed)
        n.sign()
        assertEquals(1, landed.sent.size)
        assertEquals(SignNote.SIGNED, n.state.value.note)
        assertTrue(n.state.value.values.isEmpty())
    }

    @Test
    fun `an uncertain failure whose check fails too keeps Sign off until a read succeeds`() {
        val fake = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.Offline)
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Failed(ApiError.Offline)
            sessions += ApiResult.Ok(session())
        }
        val m = ready(fake)
        m.sign()
        assertEquals(SignNote.UNCONFIRMED, m.state.value.note)
        assertFalse(m.canSign())
        m.checkAgain()
        assertEquals(SignNote.NOT_SIGNED, m.state.value.note)
        assertTrue(m.canSign())
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun `a 409 says changed and reads again`() {
        val fake = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.Conflict("not_your_turn"))
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Ok(session(state = SigningState.WAITING, turn = false))
        }
        val m = ready(fake)
        m.sign()
        assertEquals(SignNote.CHANGED, m.state.value.note)
        assertTrue("not the person's turn any more", m.state.value.values.isEmpty())
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun `a check that finds the envelope voided says changed, never signed`() {
        val fake = Fake().apply {
            signAnswers += ApiResult.Failed(ApiError.Offline)
            sessions += ApiResult.Ok(session())
            sessions += ApiResult.Ok(session(state = SigningState.VOIDED, turn = false))
        }
        val m = ready(fake)
        m.sign()
        assertEquals(SignNote.CHANGED, m.state.value.note)
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun `a 403 on Sign reads as missing and clears the values`() {
        val fake = Fake().apply { signAnswers += ApiResult.Failed(ApiError.Forbidden(null)) }
        val m = ready(fake)
        m.sign()
        val s = m.state.value
        assertTrue(s.gone)
        assertTrue(s.values.isEmpty())
        assertFalse(s.consent)
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.Gone), s.act)
    }

    @Test
    fun `a 404 or 403 on the document reads as missing, with no error`() {
        listOf<ApiError>(ApiError.NotFound, ApiError.Forbidden(null)).forEach { e ->
            val fake = Fake().apply { document = ApiResult.Failed(e) }
            assertEquals("$e", SigningDoc.Failed(DocProblem.Missing), model(fake).apply { open(ID) }.state.value.doc)
        }
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `a document shorter than the envelope is never offered for signing`() {
        val m = model(Fake().apply { lastSession = ApiResult.Ok(session(pages = 3)) })
        m.open(ID)
        m.rendered(2)
        assertEquals(SigningDoc.Failed(DocProblem.Unreadable), m.state.value.doc)
        assertFalse(m.canSign())
    }

    @Test
    fun `a read-only envelope still shows a shorter document`() {
        val m = model(Fake().apply { lastSession = ApiResult.Ok(session(state = SigningState.WAITING, turn = false, pages = 3)) })
        m.open(ID)
        m.rendered(2)
        assertTrue(m.state.value.doc is SigningDoc.Ready)
        assertEquals(2, m.state.value.pages)
    }

    @Test
    fun `a source that throws reads as an error, not a crash`() = runBlocking {
        val throwing = object : SigningData {
            override suspend fun signingList(): ApiResult<SigningList> = error("boom")
            override suspend fun signingSession(id: String): ApiResult<SigningSession> = error("boom")
            override suspend fun signingDocument(id: String): ApiResult<ByteArray> = error("boom")
            override suspend fun sign(id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession> =
                error("boom")
        }
        val m = model(throwing)
        m.refreshList()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.list)
        m.open(ID)
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.session)
    }

    @Test
    fun `cleaned caps text without splitting a character`() {
        val sig = field("s", SignFieldType.SIGNATURE)
        val text = field("t", SignFieldType.TEXT)
        val typed = SigningModel.cleaned(sig, SignValue.Typed("a".repeat(150))) as SignValue.Typed
        assertEquals(SigningModel.TYPED_MAX, typed.text.length)
        val long = SigningModel.cleaned(text, SignValue.Text("b".repeat(900))) as SignValue.Text
        assertEquals(SigningModel.TEXT_MAX, long.text.length)
        val emoji = "a".repeat(SigningModel.TYPED_MAX - 1) + "😀"
        val cut = SigningModel.cleaned(sig, SignValue.Typed(emoji)) as SignValue.Typed
        assertFalse(cut.text.last().isHighSurrogate())
        assertNull(SigningModel.cleaned(sig, SignValue.Typed("  ")))
        assertNull(SigningModel.cleaned(text, SignValue.Typed("x")))
    }

    @Test
    fun `a drawn value needs a stroke and stays under the point cap`() {
        val sig = field("s", SignFieldType.SIGNATURE)
        val stroke = listOf(StrokePoint(1.0, 1.0, 0), StrokePoint(5.0, 5.0, 12))
        assertTrue(SigningModel.cleaned(sig, SignValue.Drawn(300.0, 100.0, listOf(stroke))) is SignValue.Drawn)
        assertNull(SigningModel.cleaned(sig, SignValue.Drawn(300.0, 100.0, emptyList())))
        val tooMany = List(5001) { StrokePoint(1.0, 1.0, it.toLong()) }
        assertNull(SigningModel.cleaned(sig, SignValue.Drawn(300.0, 100.0, listOf(tooMany))))
    }

    @Test
    fun `printing the state shows counts, never values`() {
        val m = ready(Fake())
        val printed = m.state.value.toString()
        assertFalse(printed.contains("Parent One"))
        assertFalse(printed.contains("Field trip"))
        assertTrue(printed.contains("values=1"))
    }
}
