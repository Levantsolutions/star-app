package com.starucation.core.forms

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.AnswerKind
import com.starucation.core.data.EarlierAnswers
import com.starucation.core.data.SlipValue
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

    private fun t(text: String) = AnswerInput.Typed(text)
    private val contact = FormField("q1", "Emergency phone", null, "TEXT", required = true, options = emptyList())
    private val notes = FormField("q2", "Anything else", "If any", "PARAGRAPH", required = false, options = emptyList())
    private val upload = FormField("q3", "Medical form", null, "FILE", required = false, options = emptyList())
    private val age = FormField("q4", "Age", null, "NUMBER", required = false, options = emptyList())
    private val day = FormField("q5", "Return day", null, "DATE", required = false, options = emptyList())
    private val lunch = FormField("q6", "Lunch", null, "CHOICE", required = false, options = listOf("Packed", "School"))
    private val needs = FormField("q7", "Needs", null, "CHECKBOX", required = false, options = listOf("Inhaler", "EpiPen", "Glasses"))
    private val all = listOf(contact, notes, upload, age, day, lunch, needs)

    @Test
    fun thePlatformsTypeWordsAreAnsweredAndOthersFailClosed() {
        val kinds = mapOf(
            "TEXT" to AnswerKind.SHORT, "PARAGRAPH" to AnswerKind.LONG, "NUMBER" to AnswerKind.NUMBER, "DATE" to AnswerKind.DATE,
            "CHOICE" to AnswerKind.ONE, "DROPDOWN" to AnswerKind.ONE, "CHECKBOX" to AnswerKind.MANY,
        )
        kinds.forEach { (word, kind) -> assertEquals(kind, contact.copy(type = word).answer, word) }
        for (word in listOf("FILE", "SIGNATURE", "TEXTAREA", "SELECT", "text", "", "TEXT ")) {
            assertNull(contact.copy(type = word).answer, "'$word' fails closed")
        }
        assertEquals(2_000, AnswerKind.SHORT.maxLength)
        assertEquals(8_000, AnswerKind.LONG.maxLength)
        val d = detail(fields = all)
        assertEquals(listOf("q1", "q2", "q4", "q5", "q6", "q7"), d.answerable.map { it.id })
        assertFalse(d.needsWeb, "FILE is optional here")
        assertTrue(detail(fields = listOf(upload.copy(required = true))).needsWeb)
        assertTrue(detail(fields = listOf(contact.copy(type = "SIGNATURE"))).needsWeb)
    }

    @Test
    fun eachTypeIsSentInItsOwnShape() {
        val d = detail(fields = all)
        val s = assertNotNull(
            SlipFlow.signature(
                d, both, "N", consent = true,
                answers = mapOf(
                    "q1" to t(" 0123 "), "q2" to t("Line one\nline two"), "q4" to t("3,5"), "q5" to t("2027-02-28"),
                    "q6" to t("School"), "q7" to AnswerInput.Picked(setOf("Glasses", "Inhaler")),
                ),
            ),
        )
        assertEquals(
            mapOf(
                "q1" to SlipValue.Text("0123"), "q2" to SlipValue.Text("Line one\nline two"), "q4" to SlipValue.Number(3.5),
                "q5" to SlipValue.Text("2027-02-28"), "q6" to SlipValue.Text("School"), "q7" to SlipValue.Texts(listOf("Inhaler", "Glasses")),
            ),
            s.answers,
        )
        assertEquals(listOf("q1", "q2", "q4", "q5", "q6", "q7"), s.answers.keys.toList(), "in the form's order; options in the form's order")
    }

    @Test
    fun eachProblemIsFoundBeforeSending() {
        val d = detail(fields = all)
        val base = mapOf<String, AnswerInput>("q1" to t("0123"))
        fun problem(id: String, input: AnswerInput) = SlipAnswers.check(d, base + (id to input))[id]
        assertEquals(AnswerProblem.MISSING, SlipAnswers.check(d, emptyMap())["q1"])
        assertEquals(AnswerProblem.MISSING, SlipAnswers.check(d, mapOf("q1" to t("   ")))["q1"])
        assertEquals(AnswerProblem.TOO_LONG, problem("q1", t("x".repeat(2_001))))
        assertNull(problem("q1", t("x".repeat(2_000))))
        assertEquals(AnswerProblem.TOO_LONG, problem("q2", t("y".repeat(8_001))))
        for (bad in listOf("12a", "1.2.3", "1e5", "1 000", "NaN", "Infinity", "--1")) assertEquals(AnswerProblem.NOT_A_NUMBER, problem("q4", t(bad)), bad)
        for (good in listOf("12", "-3", "+4", "0.25", "3,5")) assertNull(problem("q4", t(good)), good)
        for (bad in listOf("2027-02-29", "2027-13-01", "27-02-01", "2027-2-1", "tomorrow")) assertEquals(AnswerProblem.NOT_A_DATE, problem("q5", t(bad)), bad)
        assertNull(problem("q5", t("2028-02-29")), "a leap day")
        assertEquals(AnswerProblem.NOT_AN_OPTION, problem("q6", t("Pizza")))
        assertNull(problem("q7", AnswerInput.Picked(setOf("Inhaler"))))
        assertNull(SlipFlow.signature(d, both, "N", true, base + ("q4" to t("12a"))), "a wrong answer blocks the button")
        assertEquals(listOf("q1"), SlipAnswers.unanswered(d, emptyMap()))
    }

    @Test
    fun theEarlierAnswersStartThePageAndTheWholeSetIsSent() {
        val earlier = EarlierAnswers(
            mapOf(
                "q1" to SlipValue.Text("0100"), "q3" to SlipValue.Text("https://files.example/form.pdf"), "q4" to SlipValue.Number(7.0),
                "q5" to SlipValue.Text("2027-03-01T00:00:00.000Z"), "q6" to SlipValue.Text("Dropped option"),
                "q7" to SlipValue.Texts(listOf("EpiPen", "Gone")), "zz" to SlipValue.Text("not on the form"),
            ),
        )
        val d = detail(fields = all).copy(earlier = earlier)
        val start = SlipAnswers.prefill(d)
        assertEquals(mapOf("q1" to t("0100"), "q4" to t("7"), "q5" to t("2027-03-01"), "q7" to AnswerInput.Picked(setOf("EpiPen"))), start)
        val s = assertNotNull(SlipFlow.signature(d, both, "N", true, start))
        assertEquals(SlipValue.Text("https://files.example/form.pdf"), s.answers["q3"], "a FILE answer given on the web is sent back unchanged")
        assertNull(s.answers["zz"], "never a field the form does not ask")
        assertNull(s.answers["q6"], "an option no longer offered is not sent")
        val cleared = assertNotNull(SlipFlow.signature(d, both, "N", true, start - "q4"))
        assertNull(cleared.answers["q4"], "an answer the person cleared is left out of the new set")
    }

    @Test
    fun aCommaBeforeThreeDigitsIsRefusedNotGuessed() {
        assertNull(SlipAnswers.number("1,000"))
        assertNull(SlipAnswers.number("12,345"))
        assertEquals(3.5, SlipAnswers.number("3,5"))
        assertEquals(1.25, SlipAnswers.number("1,25"))
        assertEquals(1.0001, SlipAnswers.number("1,0001"))
        assertNull(SlipAnswers.number("1.000"), "a thousand in German, one in English: refused")
        assertEquals(1.5, SlipAnswers.number("1.5"))
    }

    @Test
    fun anEarlierNumberIsWrittenSoItCanBeSentAgain() {
        for (d in listOf(1e-5, 0.000123, 1.5e15, 2.5e20, -4.2e-7, 12.0, -3.25, 0.1, 0.25)) {
            val text = SlipAnswers.numberText(d)
            assertFalse('E' in text || 'e' in text, text)
            assertEquals(d, SlipAnswers.number(text), "$d written as $text")
        }
    }

    @Test
    fun anOptionIsComparedAndSentExactlyAsListed() {
        val spaced = lunch.copy(options = listOf(" Packed ", "School"))
        val d = detail(fields = listOf(contact, spaced))
        val s = assertNotNull(SlipFlow.signature(d, both, "N", true, mapOf("q1" to t("a"), "q6" to t(" Packed "))))
        assertEquals(SlipValue.Text(" Packed "), s.answers["q6"])
        assertEquals(AnswerProblem.NOT_AN_OPTION, SlipAnswers.check(d, mapOf("q1" to t("a"), "q6" to t("Packed")))["q6"])
    }

    @Test
    fun anEarlierAnswerTheAppCannotReadBackSendsTheSlipToTheWeb() {
        val answeredBefore = detail(fields = listOf(contact, upload)).copy(answered = true)
        assertTrue(answeredBefore.needsWeb, "a FILE answer given on the web might be wiped")
        val readBack = answeredBefore.copy(earlier = EarlierAnswers(mapOf("q3" to SlipValue.Text("https://files.example/f.pdf"))))
        assertFalse(readBack.needsWeb, "its value is sent back unchanged")
        assertFalse(detail(fields = listOf(contact, upload)).needsWeb, "nothing answered before, nothing to wipe")
        assertFalse(detail(slip(withdrawOnly = true), fields = listOf(contact, upload)).copy(answered = true).needsWeb, "a withdrawal sends no answers")
        val wrongShape = detail(fields = listOf(contact)).copy(answered = true, earlier = EarlierAnswers(mapOf("q1" to SlipValue.Texts(listOf("a")))))
        assertTrue(wrongShape.mightWipe, "an earlier answer the page cannot show would be wiped")
    }

    @Test
    fun aWithdrawalAsksNoQuestionsAndSendsNoAnswers() {
        val d = detail(slip(withdrawOnly = true), fields = listOf(contact))
        assertEquals(emptyList(), SlipAnswers.unanswered(d, emptyMap()))
        val s = assertNotNull(SlipFlow.signature(d, mapOf("s2" to SlipDecision.DECLINED), "N", true, mapOf("q1" to t("typed anyway"))))
        assertTrue(s.answers.isEmpty(), "on a closed slip the platform keeps the earlier answers")
    }

    @Test
    fun aSlipForTheWebIsNeverSignedHereWhateverThePageHolds() {
        val d = detail(fields = listOf(contact, upload.copy(required = true)))
        assertNull(SlipFlow.signature(d, both, "N", consent = true, answers = mapOf("q1" to t("a"))))
    }

    @Test
    fun answersNeverPrint() {
        val s = SlipSignature(listOf("s1" to SlipDecision.GRANTED), "Guardian Name", "abc", mapOf("q1" to SlipValue.Text("Peanut allergy")))
        assertFalse("Peanut" in s.toString())
        assertFalse("Guardian" in s.toString())
        assertFalse("Peanut" in t("Peanut").toString())
        assertFalse("Peanut" in SlipValue.Texts(listOf("Peanut")).toString())
        assertFalse("Peanut" in EarlierAnswers(mapOf("q" to SlipValue.Text("Peanut"))).toString())
        assertFalse("Peanut" in detail().copy(earlier = EarlierAnswers(mapOf("q" to SlipValue.Text("Peanut")))).toString())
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
