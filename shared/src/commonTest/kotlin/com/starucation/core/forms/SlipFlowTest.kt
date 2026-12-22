package com.starucation.core.forms

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.AnswerKind
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.FormSummary
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipChild
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipMine
import com.starucation.core.data.SlipResult
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipView
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlipFlowTest {
    private class Fake(vararg answers: ApiResult<SlipResult>) : FormsData {
        val signs = ArrayDeque(answers.toList())
        val sent = mutableListOf<SlipSignature>()
        var stepUp: StepUpAnswer = StepUpAnswer.Confirmed(false, "2026-12-13T10:05:00Z")
        val codes = mutableListOf<String>()
        /** Runs while a call is on its way, as a person leaving the page would. */
        var during: () -> Unit = {}
        override suspend fun forms(): ApiResult<List<FormSummary>> = error("not used")
        override suspend fun form(id: String): ApiResult<FormDetail> = error("not used")
        override suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult> { sent += signature; during(); return signs.removeFirst() }
        override suspend fun confirmStepUp(code: String): StepUpAnswer { codes += code; during(); return stepUp }
    }

    private val done = SlipResult(2, 1, 1, "2026-12-13T10:00:00Z")
    private val stepUpRequired: ApiResult<SlipResult> = ApiResult.Failed(ApiError.StepUpRequired)
    private val given = SlipMine(SlipDecision.GRANTED, "2026-12-02T09:00:00Z")

    private fun slip(withdrawOnly: Boolean = false, canSign: Boolean = true) = SlipView(
        "I give permission.", "abc123", "OPEN",
        listOf(SlipChild("s1", "Child One", null), SlipChild("s2", "Child Two", given)), canSign, withdrawOnly,
    )

    private fun detail(slip: SlipView? = slip(), fields: List<FormField> = emptyList()) = FormDetail(
        "f1", "Museum trip", null, "5A", "OPEN", null, permissionSlip = slip != null, fields = fields,
        answeredAt = null, answered = false, canRespond = true, slip = slip,
    )

    private val both = mapOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED)
    private val sig = SlipSignature(listOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED), "Guardian Name", "abc123")

    // ---- what may be signed --------------------------------------------------------------------

    @Test
    fun theButtonNeedsEveryDecisionTheNameAndConsent() {
        val d = detail()
        assertNull(SlipFlow.signature(d, both, "Guardian Name", consent = false))
        assertNull(SlipFlow.signature(d, both, "   ", consent = true))
        assertNull(SlipFlow.signature(d, mapOf("s1" to SlipDecision.GRANTED), "Guardian Name", consent = true))
        assertNull(SlipFlow.signature(d, both + ("s9" to SlipDecision.GRANTED), "Guardian Name", consent = true))
        val s = assertNotNull(SlipFlow.signature(d, both, "  Guardian Name ", consent = true))
        assertEquals("Guardian Name", s.typedName)
        assertEquals("abc123", s.formChecksum, "the checksum exactly as the detail gave it")
        assertEquals(listOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED), s.decisions)
    }

    @Test
    fun aWithdrawOnlySlipTakesOnlyWithdrawalsOfAPermissionGiven() {
        val d = detail(slip(withdrawOnly = true))
        assertEquals(setOf("s2"), SlipFlow.choosable(d.slip!!))
        assertNull(SlipFlow.signature(d, mapOf("s2" to SlipDecision.GRANTED), "N", true))
        assertNull(SlipFlow.signature(d, mapOf("s1" to SlipDecision.DECLINED), "N", true), "no permission was given for s1")
        assertEquals(listOf("s2" to SlipDecision.DECLINED), SlipFlow.signature(d, mapOf("s2" to SlipDecision.DECLINED), "N", true)?.decisions)
    }

    @Test
    fun signableOnlyWithWriteCanSignAndNoRequiredQuestion() {
        assertTrue(SlipFlow.signable(detail(), canWrite = true))
        assertFalse(SlipFlow.signable(detail(), canWrite = false))
        assertFalse(SlipFlow.signable(detail(slip(canSign = false)), canWrite = true))
        assertTrue(SlipFlow.signable(detail(slip(withdrawOnly = true, canSign = false)), canWrite = true), "a closed slip still takes withdrawals")
        assertFalse(SlipFlow.signable(detail(slip(withdrawOnly = true, canSign = false)), canWrite = false))
        assertFalse(SlipFlow.signable(detail(slip = null), canWrite = true))
        val required = FormField("a", "Allergies", null, "TEXT", required = true, options = emptyList())
        assertTrue(SlipFlow.signable(detail(fields = listOf(required)), canWrite = true), "a TEXT question is answered in the app (D-120)")
        val choice = FormField("c", "Meal", null, "SELECT", required = true, options = listOf("Halal", "Vegetarian"))
        assertFalse(SlipFlow.signable(detail(fields = listOf(required, choice)), canWrite = true), "a required question of another type: the web")
        assertTrue(SlipFlow.signable(detail(fields = listOf(required, choice.copy(required = false))), canWrite = true))
    }

    // ---- answers (D-120) -------------------------------------------------------------------------

    private val contact = FormField("q1", "Emergency phone", null, "TEXT", required = true, options = emptyList())
    private val notes = FormField("q2", "Anything else", "If any", "TEXTAREA", required = false, options = emptyList())
    private val meal = FormField("q3", "Meal", null, "SELECT", required = false, options = listOf("Halal"))

    @Test
    fun onlyTextAndTextareaAreAnsweredInTheApp() {
        assertEquals(AnswerKind.SHORT, contact.answer)
        assertEquals(AnswerKind.LONG, notes.answer)
        for (t in listOf("SELECT", "NUMBER", "CHECKBOX", "DATE", "text", "Textarea", "", "TEXT ")) {
            assertNull(contact.copy(type = t).answer, "'$t' fails closed")
        }
        val d = detail(fields = listOf(contact, notes, meal))
        assertEquals(listOf("q1", "q2"), d.answerable.map { it.id })
        assertFalse(d.needsWeb, "the unknown question is optional")
        assertTrue(detail(fields = listOf(meal.copy(required = true))).needsWeb)
    }

    @Test
    fun aRequiredAnswerIsNeededBeforeTheButtonWorks() {
        val d = detail(fields = listOf(contact, notes, meal))
        assertNull(SlipFlow.signature(d, both, "Guardian Name", consent = true))
        assertNull(SlipFlow.signature(d, both, "Guardian Name", consent = true, answers = mapOf("q1" to "   ")))
        assertEquals(listOf("q1"), SlipFlow.unanswered(d, mapOf("q2" to "x")))
        assertEquals(emptyList(), SlipFlow.unanswered(d, mapOf("q1" to "0123")))
        val s = assertNotNull(SlipFlow.signature(d, both, "Guardian Name", consent = true, answers = mapOf("q1" to " 0123 ", "q2" to "  ")))
        assertEquals(mapOf("q1" to "0123"), s.answers, "trimmed; an empty optional answer is left out")
    }

    @Test
    fun onlyAnswersToQuestionsTheAppAnswersAreSent() {
        val d = detail(fields = listOf(contact, notes, meal))
        val s = assertNotNull(
            SlipFlow.signature(d, both, "N", consent = true, answers = mapOf("q1" to "a", "q2" to "b", "q3" to "Halal", "zz" to "x")),
        )
        assertEquals(listOf("q1", "q2"), s.answers.keys.toList(), "in the form's order, never another field")
    }

    @Test
    fun anAnswerOverTheBoundIsNotSent() {
        val d = detail(fields = listOf(contact, notes))
        val long = "x".repeat(AnswerKind.SHORT.maxLength + 1)
        assertNull(SlipFlow.signature(d, both, "N", consent = true, answers = mapOf("q1" to long)))
        assertNotNull(SlipFlow.signature(d, both, "N", consent = true, answers = mapOf("q1" to long.drop(1))))
        assertNull(SlipFlow.signature(d, both, "N", true, mapOf("q1" to "a", "q2" to "y".repeat(AnswerKind.LONG.maxLength + 1))))
    }

    @Test
    fun aWithdrawalAsksNoQuestionsAndSendsNoAnswers() {
        val d = detail(slip(withdrawOnly = true), fields = listOf(contact))
        assertEquals(emptyList(), SlipFlow.unanswered(d, emptyMap()))
        val s = assertNotNull(SlipFlow.signature(d, mapOf("s2" to SlipDecision.DECLINED), "N", true, mapOf("q1" to "typed anyway")))
        assertTrue(s.answers.isEmpty(), "a withdrawal never overwrites answers given on the web")
    }

    @Test
    fun aSlipForTheWebIsNeverSignedHereWhateverThePageHolds() {
        val d = detail(fields = listOf(contact, meal.copy(required = true)))
        assertNull(SlipFlow.signature(d, both, "N", consent = true, answers = mapOf("q1" to "a", "q3" to "Halal")))
    }

    @Test
    fun answersNeverPrint() {
        val s = SlipSignature(listOf("s1" to SlipDecision.GRANTED), "Guardian Name", "abc", mapOf("q1" to "Peanut allergy"))
        assertFalse("Peanut" in s.toString())
        assertFalse("Guardian" in s.toString())
    }

    // ---- sending and step-up -------------------------------------------------------------------

    @Test
    fun signsAtOnceWithAFreshStepUp() = runSuspend {
        val f = Fake(ApiResult.Ok(done))
        val flow = SlipFlow(f)
        assertEquals(SlipFlow.State.Signed(done), flow.sign("f1", sig))
        assertFalse(flow.holdsSignature)
        assertTrue(f.codes.isEmpty())
    }

    @Test
    fun aStepUpRepeatsTheSameRequestOnce() = runSuspend {
        val f = Fake(stepUpRequired, ApiResult.Ok(done))
        val flow = SlipFlow(f)
        assertEquals(SlipFlow.State.StepUp(), flow.sign("f1", sig))
        assertTrue(flow.holdsSignature)
        assertEquals(SlipFlow.State.Signed(done), flow.confirmStepUp(" 123456 "))
        assertEquals(listOf("123456"), f.codes)
        assertEquals(2, f.sent.size)
        assertTrue(f.sent[0] === f.sent[1], "the same request, unchanged")
        assertFalse(flow.holdsSignature)
    }

    @Test
    fun aSecondStepUpRefusalIsNotLooped() = runSuspend {
        val f = Fake(stepUpRequired, stepUpRequired)
        val flow = SlipFlow(f)
        flow.sign("f1", sig)
        assertEquals(SlipFlow.State.Refused(SlipFlow.Problem.StepUpNotAccepted), flow.confirmStepUp("123456"))
        assertEquals(2, f.sent.size)
        assertFalse(flow.holdsSignature)
    }

    @Test
    fun aWrongCodeKeepsThePromptAndTheRequest() = runSuspend {
        val f = Fake(stepUpRequired, ApiResult.Ok(done))
        f.stepUp = StepUpAnswer.WrongCode
        val flow = SlipFlow(f)
        flow.sign("f1", sig)
        assertEquals(SlipFlow.State.StepUp(problem = SlipFlow.Problem.WrongCode), flow.confirmStepUp("000000"))
        assertTrue(flow.holdsSignature)
        assertEquals(1, f.sent.size)
        f.stepUp = StepUpAnswer.NoAuthenticator
        assertEquals(SlipFlow.State.Refused(SlipFlow.Problem.NoAuthenticator), flow.confirmStepUp("111111"))
        assertFalse(flow.holdsSignature)
    }

    @Test
    fun closingDropsTheTypedName() = runSuspend {
        val f = Fake(stepUpRequired)
        val flow = SlipFlow(f)
        flow.sign("f1", sig)
        flow.close()
        assertFalse(flow.holdsSignature)
        assertEquals(SlipFlow.State.Idle, flow.confirmStepUp("123456"), "nothing is sent after closing")
        assertEquals(1, f.sent.size)
    }

    @Test
    fun leavingWhileTheCodeIsCheckedSendsNothing() = runSuspend {
        val f = Fake(stepUpRequired, ApiResult.Ok(done))
        val flow = SlipFlow(f)
        flow.sign("f1", sig)
        f.during = { flow.close() }
        assertEquals(SlipFlow.State.Idle, flow.confirmStepUp("123456"))
        assertEquals(1, f.sent.size, "the slip is not sent after the person left")
        assertFalse(flow.holdsSignature)
    }

    @Test
    fun leavingWhileTheSlipIsSentHoldsNothing() = runSuspend {
        val f = Fake(stepUpRequired)
        val flow = SlipFlow(f)
        f.during = { flow.close(); flow.open() }
        assertEquals(SlipFlow.State.Idle, flow.sign("f1", sig))
        assertFalse(flow.holdsSignature, "a late step-up refusal does not hold the old name on a page opened again")
    }

    @Test
    fun signInOrUpdateOnStepUpEndsTheFlow() = runSuspend {
        for (error in listOf(ApiError.SignInAgain, ApiError.UpdateRequired)) {
            val f = Fake(stepUpRequired)
            f.stepUp = StepUpAnswer.Failed(error)
            val flow = SlipFlow(f)
            flow.sign("f1", sig)
            assertEquals(SlipFlow.State.Refused(SlipFlow.Problem.Error(error)), flow.confirmStepUp("123456"))
            assertFalse(flow.holdsSignature)
        }
    }

    @Test
    fun refusalsAreShownNotRetried() = runSuspend {
        val cases = listOf(
            ApiError.Conflict("changed") to SlipFlow.Problem.Changed,
            ApiError.Conflict(null) to SlipFlow.Problem.Changed,
            ApiError.Invalid(null) to SlipFlow.Problem.Error(ApiError.Invalid(null)),
            ApiError.NotFound to SlipFlow.Problem.Error(ApiError.NotFound),
            ApiError.TooManyRequests(60) to SlipFlow.Problem.Error(ApiError.TooManyRequests(60)),
            ApiError.SignInAgain to SlipFlow.Problem.Error(ApiError.SignInAgain),
        )
        cases.forEach { (error, problem) ->
            val f = Fake(ApiResult.Failed(error))
            assertEquals(SlipFlow.State.Refused(problem), SlipFlow(f).sign("f1", sig))
            assertEquals(1, f.sent.size)
        }
    }

    @Test
    fun nothingPrintsTheName() = runSuspend {
        val flow = SlipFlow(Fake(stepUpRequired))
        flow.sign("f1", sig)
        assertFalse("Guardian Name" in flow.toString())
        assertFalse("Guardian Name" in sig.toString())
    }
}
