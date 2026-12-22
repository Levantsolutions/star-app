package com.starucation.app

import com.starucation.app.ui.screens.FormsModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.AnswerKind
import com.starucation.core.data.EarlierAnswers
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.FormSummary
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipChild
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipResult
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipValue
import com.starucation.core.data.SlipView
import com.starucation.core.forms.AnswerInput
import com.starucation.core.forms.SlipFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The forms screen's state: the name starts empty and is dropped after signing, a step-up re-sends the same request
 * once, a changed slip is read again, and a throw never crashes.
 */
class FormsModelTest {
    private fun slipForm(checksum: String = "c1", fields: List<FormField> = emptyList()) = FormDetail(
        id = "f1", title = "Trip", description = null, className = null, status = "PUBLISHED", dueAt = null, permissionSlip = true,
        fields = fields, answeredAt = null, answered = false, canRespond = true,
        slip = SlipView(
            consentText = "I agree to the trip.", formChecksum = checksum, status = "OPEN",
            children = listOf(SlipChild("s1", "Child One", null), SlipChild("s2", "Child Two", null)), canSign = true, withdrawOnly = false,
        ),
    )

    private class Fake(var detail: FormDetail) : FormsData {
        val sent = mutableListOf<SlipSignature>()
        val codes = mutableListOf<String>()
        var answers = ArrayDeque<ApiResult<SlipResult>>()
        var stepUp: StepUpAnswer = StepUpAnswer.Confirmed(false, "2027-01-10T10:05:00Z")
        var reads = 0
        var offline = false
        override suspend fun forms(): ApiResult<List<FormSummary>> = ApiResult.Ok(emptyList())
        override suspend fun form(id: String): ApiResult<FormDetail> {
            reads++
            if (offline) return ApiResult.Failed(ApiError.Offline)
            return if (id == detail.id) ApiResult.Ok(detail) else ApiResult.Failed(ApiError.NotFound)
        }
        override suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult> {
            sent += signature
            return answers.removeFirst()
        }
        override suspend fun confirmStepUp(code: String): StepUpAnswer {
            codes += code
            return stepUp
        }
    }

    private class Throwing : FormsData {
        override suspend fun forms(): ApiResult<List<FormSummary>> = error("boom")
        override suspend fun form(id: String): ApiResult<FormDetail> = error("boom")
        override suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult> = error("boom")
        override suspend fun confirmStepUp(code: String): StepUpAnswer = error("boom")
    }

    private fun model(source: FormsData, errors: MutableList<ApiError>) =
        FormsModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    private fun FormsModel.fillIn() {
        choose("s1", SlipDecision.GRANTED)
        choose("s2", SlipDecision.DECLINED)
        typeName("  A Guardian ")
        agree(true)
    }

    private val ok = ApiResult.Ok(SlipResult(signed = 2, granted = 1, declined = 1, signedAt = "2027-01-10T10:00:00Z"))

    @Test
    fun theNameStartsEmptyAndNothingSendsUntilEverythingIsThere() = runBlocking {
        val fake = Fake(slipForm())
        val m = model(fake, mutableListOf())
        m.open("f1")
        assertEquals("", m.state.value.typedName)
        assertFalse(m.state.value.consent)
        m.choose("s1", SlipDecision.GRANTED)
        m.typeName("A Guardian")
        m.agree(true)
        m.sign()
        assertTrue("one child has no decision", fake.sent.isEmpty())
        m.choose("s2", SlipDecision.GRANTED)
        m.agree(false)
        m.sign()
        assertTrue("consent is not ticked", fake.sent.isEmpty())
    }

    @Test
    fun signingSendsTheTypedNameAndThenDropsIt() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ok) }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.open("f1")
        m.fillIn()
        m.sign()
        val sent = fake.sent.single()
        assertEquals("A Guardian", sent.typedName)
        assertEquals("c1", sent.formChecksum)
        assertEquals(listOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED), sent.decisions)
        val s = m.state.value
        assertTrue(s.sign is SlipFlow.State.Signed)
        assertEquals("", s.typedName)
        assertFalse(s.consent)
        assertTrue(s.decisions.isEmpty())
        assertEquals("the page is read again", 2, fake.reads)
        assertFalse("the state never prints the name", s.toString().contains("Guardian"))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun aStepUpSendsTheSameRequestOnceMore() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ApiResult.Failed(ApiError.StepUpRequired)); answers.add(ok) }
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.sign()
        assertTrue(m.state.value.sign is SlipFlow.State.StepUp)
        m.typeName("Someone Else")
        assertEquals("choices are locked during the step-up", "A Guardian", m.state.value.typedName.trim())
        m.confirmStepUp("123456")
        assertEquals(listOf("123456"), fake.codes)
        assertEquals(2, fake.sent.size)
        assertTrue(fake.sent[0] === fake.sent[1])
        assertTrue(m.state.value.sign is SlipFlow.State.Signed)
    }

    @Test
    fun leavingTheStepUpDropsTheHeldSignature() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ApiResult.Failed(ApiError.StepUpRequired)) }
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.sign()
        m.cancelStepUp()
        assertEquals(SlipFlow.State.Idle, m.state.value.sign)
        m.confirmStepUp("123456")
        assertTrue("no code goes once the prompt is left", fake.codes.isEmpty())
        m.close()
        assertEquals("", m.state.value.typedName)
        assertEquals(null, m.state.value.openId)
    }

    @Test
    fun choosingTheSameDecisionAgainTakesItBack() = runBlocking {
        val m = model(Fake(slipForm()), mutableListOf())
        m.open("f1")
        m.choose("s1", SlipDecision.GRANTED)
        m.choose("s1", SlipDecision.GRANTED)
        assertTrue(m.state.value.decisions.isEmpty())
    }

    @Test
    fun anUpdateRequiredOnStepUpGoesToTheShell() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ApiResult.Failed(ApiError.StepUpRequired)); stepUp = StepUpAnswer.Failed(ApiError.UpdateRequired) }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.open("f1")
        m.fillIn()
        m.sign()
        m.confirmStepUp("123456")
        assertEquals(listOf<ApiError>(ApiError.UpdateRequired), errors)
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun aChangedSlipIsReadAgainAndChosenAgain() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ApiResult.Failed(ApiError.Conflict("changed"))) }
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.sign()
        val s = m.state.value
        assertEquals(SlipFlow.State.Refused(SlipFlow.Problem.Changed), s.sign)
        assertEquals("", s.typedName)
        assertTrue(s.decisions.isEmpty())
        assertEquals(2, fake.reads)
    }

    @Test
    fun signInAgainGoesToTheShell() = runBlocking {
        val fake = Fake(slipForm()).apply { answers.add(ApiResult.Failed(ApiError.SignInAgain)) }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.open("f1")
        m.fillIn()
        m.sign()
        assertEquals(listOf<ApiError>(ApiError.SignInAgain), errors)
    }

    @Test
    fun aThrowShowsAsAProblem() = runBlocking {
        val m = model(Throwing(), mutableListOf())
        m.refreshList()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.list)
        m.open("f1")
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.detail)
    }

    @Test
    fun anotherFormsPageNeverShows() = runBlocking {
        val fake = Fake(slipForm())
        val m = model(fake, mutableListOf())
        m.open("other")
        assertEquals(Load.Failed(ApiError.NotFound), m.state.value.detail)
        m.choose("s1", SlipDecision.GRANTED)
        m.open("f1")
        assertTrue("a new page starts with nothing chosen", m.state.value.decisions.isEmpty())
    }

    // ---- answers on a slip (D-120) ----------------------------------------------------------------

    private val questions = listOf(
        FormField("q1", "Emergency phone", null, "TEXT", required = true, options = emptyList()),
        FormField("q2", "Anything else", null, "PARAGRAPH", required = false, options = emptyList()),
        FormField("q3", "Medical form", null, "FILE", required = false, options = emptyList()),
    )

    @Test
    fun answersStartEmptyAndARequiredOneIsNeededToSign() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ok
        val m = model(fake, mutableListOf())
        m.open("f1")
        assertTrue(m.state.value.answers.isEmpty())
        m.fillIn()
        m.sign()
        assertTrue("the required answer is missing", fake.sent.isEmpty())
        m.answer("q1", "0100 000 000")
        m.answer("q2", "Line one\nline two")
        m.answer("q3", "Halal")
        m.answer("zz", "x")
        assertEquals(setOf("q1", "q2"), m.state.value.answers.keys)
        m.sign()
        assertEquals(mapOf("q1" to SlipValue.Text("0100 000 000"), "q2" to SlipValue.Text("Line one\nline two")), fake.sent.single().answers)
        assertTrue("answers are dropped after signing", m.state.value.answers.isEmpty())
    }

    @Test
    fun anAnswerIsCappedAtItsLength() = runBlocking {
        val m = model(Fake(slipForm(fields = questions)), mutableListOf())
        m.open("f1")
        m.answer("q1", "9".repeat(AnswerKind.SHORT.maxLength + 50))
        assertEquals(AnswerKind.SHORT.maxLength, (m.state.value.answers.getValue("q1") as AnswerInput.Typed).text.length)
    }

    @Test
    fun closingOrAChangedSlipDropsTheAnswers() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ApiResult.Failed(ApiError.Conflict("changed"))
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        assertTrue("a 409 clears every answer", m.state.value.answers.isEmpty())
        m.answer("q1", "0100")
        m.close()
        assertTrue(m.state.value.answers.isEmpty())
    }

    @Test
    fun theStepUpResendsTheSameAnswers() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.answers += ok
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        m.answer("q1", "changed while the prompt is open")
        m.confirmStepUp("123456")
        assertEquals(listOf(mapOf("q1" to SlipValue.Text("0100")), mapOf("q1" to SlipValue.Text("0100"))), fake.sent.map { it.answers })
    }

    @Test
    fun theStateNeverPrintsAnswers() = runBlocking {
        val m = model(Fake(slipForm(fields = questions)), mutableListOf())
        m.open("f1")
        m.answer("q1", "Peanut allergy")
        assertFalse(m.state.value.toString().contains("Peanut"))
    }

    @Test
    fun aReadWithOtherWordingDropsEverythingHeld() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        fake.detail = slipForm(checksum = "c2", fields = questions)
        m.open("f1")
        assertTrue(m.state.value.answers.isEmpty())
        assertTrue(m.state.value.decisions.isEmpty())
        assertEquals("", m.state.value.typedName)
        assertFalse(m.state.value.consent)
    }

    @Test
    fun aReadWithTheSameSlipKeepsWhatWasTyped() = runBlocking {
        val m = model(Fake(slipForm(fields = questions)), mutableListOf())
        m.open("f1")
        m.answer("q1", "0100")
        m.open("f1")
        assertEquals(mapOf<String, AnswerInput>("q1" to AnswerInput.Typed("0100")), m.state.value.answers)
    }

    @Test
    fun aSlipForTheWebSendsNothingEvenWithAnswersTyped() = runBlocking {
        val fake = Fake(slipForm(fields = questions.map { if (it.id == "q3") it.copy(required = true) else it }))
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        assertTrue(fake.sent.isEmpty())
    }

    @Test
    fun aRefusedSlipKeepsTheAnswersToCorrect() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ApiResult.Failed(ApiError.Invalid(null))
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        assertTrue(m.state.value.sign is SlipFlow.State.Refused)
        assertEquals(mapOf<String, AnswerInput>("q1" to AnswerInput.Typed("0100")), m.state.value.answers)
    }

    @Test
    fun afterLeavingTheStepUpSignSendsAFreshRequest() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.answers += ApiResult.Failed(ApiError.StepUpRequired)
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        m.cancelStepUp()
        m.answer("q1", "0200")
        m.sign()
        assertEquals(listOf(SlipValue.Text("0100"), SlipValue.Text("0200")), fake.sent.map { it.answers["q1"] })
        assertTrue(fake.codes.isEmpty())
    }

    @Test
    fun aReadWithOtherWordingDuringTheStepUpDropsTheHeldRequest() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ApiResult.Failed(ApiError.StepUpRequired)
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        assertTrue(m.state.value.sign is SlipFlow.State.StepUp)
        fake.detail = slipForm(checksum = "c2", fields = questions)
        m.open("f1")
        assertEquals(SlipFlow.State.Idle, m.state.value.sign)
        m.confirmStepUp("123456")
        assertEquals("nothing held is re-sent", 1, fake.sent.size)
        assertTrue(fake.codes.isEmpty())
    }

    @Test
    fun thePageStartsFromTheEarlierAnswersAndSendsTheWholeSet() = runBlocking {
        val asked = listOf(
            FormField("q1", "Emergency phone", null, "TEXT", required = true, options = emptyList()),
            FormField("q3", "Medical form", null, "FILE", required = false, options = emptyList()),
            FormField("q6", "Lunch", null, "DROPDOWN", required = false, options = listOf("Packed", "School")),
            FormField("q7", "Needs", null, "CHECKBOX", required = false, options = listOf("Inhaler", "Glasses")),
        )
        val earlier = EarlierAnswers(mapOf("q1" to SlipValue.Text("0100"), "q3" to SlipValue.Text("https://files.example/f.pdf")))
        val fake = Fake(slipForm(fields = asked).copy(earlier = earlier))
        fake.answers += ok
        val m = model(fake, mutableListOf())
        m.open("f1")
        assertEquals(mapOf<String, AnswerInput>("q1" to AnswerInput.Typed("0100")), m.state.value.answers)
        m.answer("q6", "Pizza")
        assertTrue("an option the field does not offer is ignored", "q6" !in m.state.value.answers)
        m.answer("q6", "School")
        m.toggle("q7", "Glasses")
        m.toggle("q7", "Inhaler")
        m.toggle("q7", "Glasses")
        m.fillIn()
        m.sign()
        assertEquals(
            mapOf(
                "q1" to SlipValue.Text("0100"), "q3" to SlipValue.Text("https://files.example/f.pdf"),
                "q6" to SlipValue.Text("School"), "q7" to SlipValue.Texts(listOf("Inhaler")),
            ),
            fake.sent.single().answers,
        )
    }

    @Test
    fun afterSigningTheSlipMustBeReadAgainBeforeSigningAgain() = runBlocking {
        val fake = Fake(slipForm(fields = questions))
        fake.answers += ok
        fake.answers += ok
        val m = model(fake, mutableListOf())
        m.open("f1")
        m.fillIn()
        m.answer("q1", "0100")
        m.answer("q2", "optional note")
        val reads = fake.reads
        fake.offline = true
        m.sign()
        assertEquals(reads + 1, fake.reads)
        assertTrue("the re-read failed, so the page waits for a fresh one", m.state.value.needsRead)
        m.fillIn()
        m.answer("q1", "0100")
        m.sign()
        assertEquals("nothing that could wipe the optional answer is sent", 1, fake.sent.size)
        fake.offline = false
        m.open("f1")
        assertFalse(m.state.value.needsRead)
    }
}
