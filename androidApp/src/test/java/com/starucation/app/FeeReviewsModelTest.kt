package com.starucation.app

import com.starucation.app.ui.screens.FeeReviewsModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviewEvent
import com.starucation.core.data.FeeReviewFee
import com.starucation.core.data.FeeReviews
import com.starucation.core.data.FeeReviewsData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun event(id: String, title: String = "Science museum trip") = FeeReviewEvent(
    id = id, title = title, place = "City science museum", startsAt = "2027-01-15T14:00:00Z", endsAt = "2027-01-15T19:00:00Z",
    audience = "CLASS", className = "Grade 5A", groupName = null, capacity = 30,
    fee = FeeReviewFee(amountMinor = 1500, currency = "CAD", dueOn = "2027-01-08", proposedMinor = 2500, held = false),
)

private val REVIEWS = FeeReviews(listOf(event("fee-1"), event("fee-2", "Winter chess club")), truncated = false)

/** Event fee reviews (wiring step 7c): the list, a 403 hiding it, the reject note, the step-up settle and the re-read. */
class FeeReviewsModelTest {
    private class Fake : FeeReviewsData {
        val answers = ArrayDeque<ApiResult<FeeReviews>>()
        var reads = 0
        var onRead: suspend (Int) -> Unit = {}
        val reviews = mutableListOf<Triple<String, FeeDecision, String?>>()
        val reviewAnswers = ArrayDeque<ApiResult<FeeDecision>>()
        var onReview: () -> Unit = {}

        override suspend fun feeReviews(): ApiResult<FeeReviews> {
            reads++
            onRead(reads)
            return answers.removeFirstOrNull() ?: ApiResult.Ok(REVIEWS)
        }

        override suspend fun reviewFee(id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision> {
            reviews += Triple(id, decision, note)
            onReview()
            return reviewAnswers.removeFirst()
        }
    }

    private class Confirm {
        val codes = mutableListOf<String>()
        var answer: StepUpAnswer = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-14T10:05:00Z")
        var during: () -> Unit = {}
        suspend fun call(code: String): StepUpAnswer { codes += code; during(); return answer }
    }

    private fun model(source: FeeReviewsData, errors: MutableList<ApiError> = mutableListOf(), confirm: Confirm = Confirm()) =
        FeeReviewsModel(source, { confirm.call(it) }, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) { errors += it }

    private suspend fun ready(fake: Fake, errors: MutableList<ApiError> = mutableListOf(), confirm: Confirm = Confirm()) =
        model(fake, errors, confirm).also { it.refresh(); it.open("fee-1") }

    @Test
    fun `the list shows when it comes`() = runBlocking {
        val m = model(Fake())
        assertEquals(Load.Loading, m.state.value.list)
        m.refresh()
        assertEquals(Load.Ready(REVIEWS, 7L), m.state.value.list)
        m.open("fee-2")
        assertEquals("fee-2", m.opened()?.id)
        m.open("fee-9")
        assertNull(m.opened())
    }

    @Test
    fun `a 403 hides the section without a word and is not asked again`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = ready(fake, errors)
        fake.answers += ApiResult.Failed(ApiError.Forbidden(null))
        m.refresh()
        val s = m.state.value
        assertTrue(s.hidden)
        assertNull(s.openId)
        assertTrue(errors.isEmpty())
        m.refresh()
        assertEquals(2, fake.reads)
    }

    @Test
    fun `offline keeps the list, and a 404 or a throw with nothing shown is a problem`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.refresh() }
        fake.answers += ApiResult.Failed(ApiError.Offline)
        m.refresh()
        assertEquals(Load.Ready(REVIEWS, 7L, problem = ApiError.Offline), m.state.value.list)
        val missing = Fake().apply { answers += ApiResult.Failed(ApiError.NotFound) }
        val n = model(missing, errors).also { it.refresh() }
        assertEquals(Load.Failed(ApiError.NotFound), n.state.value.list)
        assertFalse(n.state.value.hidden)
        val throwing = model(object : FeeReviewsData by Fake() {
            override suspend fun feeReviews(): ApiResult<FeeReviews> = error("boom")
        }, errors).also { it.refresh() }
        assertEquals(Load.Failed(ApiError.Unexpected), throwing.state.value.list)
        assertEquals(listOf(ApiError.Offline, ApiError.NotFound, ApiError.Unexpected), errors)
    }

    @Test
    fun `only the latest of two overlapping reads is shown`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        val later = FeeReviews(listOf(event("fee-3")), truncated = true)
        fake.answers += ApiResult.Ok(REVIEWS)
        fake.onRead = { n -> if (n == 1) { fake.answers.clear(); fake.answers += ApiResult.Ok(later); m.refresh() } }
        m.refresh()
        assertEquals(Load.Ready(later, 7L), m.state.value.list)
    }

    @Test
    fun `reject asks only once the note says why`() = runBlocking {
        val m = ready(Fake())
        m.askReject()
        assertTrue(m.state.value.noteError)
        assertFalse(m.state.value.asking)
        m.editNote("  x ")
        assertFalse(m.state.value.noteError)
        m.askReject()
        assertTrue(m.state.value.noteError)
        m.editNote("Over the trip budget.")
        m.askReject()
        assertTrue(m.state.value.asking)
        m.dismissReject()
        assertFalse(m.state.value.asking)
        m.close()
        m.askReject()
        assertFalse(m.state.value.asking)
        assertEquals("", m.state.value.note)
    }

    @Test
    fun `the note stops at its cap without splitting a character`() = runBlocking {
        val m = ready(Fake())
        m.editNote("a".repeat(FeeDecision.NOTE_MAX - 1) + "\uD83D\uDE00")
        assertEquals("a".repeat(FeeDecision.NOTE_MAX - 1), m.state.value.note)
        m.editNote("b".repeat(FeeDecision.NOTE_MAX + 5))
        assertEquals(FeeDecision.NOTE_MAX, m.state.value.note.length)
    }

    @Test
    fun `a reject without a fitting note is never sent`() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.editNote(" ")
        m.review(FeeDecision.REJECT)
        assertTrue(fake.reviews.isEmpty())
        assertTrue(m.state.value.noteError)
        assertFalse(m.state.value.sending)
    }

    @Test
    fun `an approval asks for a code, is sent once more, and the list is read again`() = runBlocking {
        val fake = Fake()
        val confirm = Confirm()
        val errors = mutableListOf<ApiError>()
        val m = ready(fake, errors, confirm)
        fake.reviewAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.reviewAnswers += ApiResult.Ok(FeeDecision.APPROVE)
        m.editNote("  Agreed with the office.  ")
        m.review(FeeDecision.APPROVE)
        assertEquals(StepUpFlow.State.StepUp(), m.state.value.act)
        assertEquals(FeeDecision.APPROVE, m.state.value.decided)
        assertFalse(m.state.value.sending)
        m.confirmStepUp(" 123456 ")
        assertEquals(listOf("123456"), confirm.codes)
        assertEquals(List(2) { Triple("fee-1", FeeDecision.APPROVE, "Agreed with the office.") }, fake.reviews)
        val s = m.state.value
        assertEquals(StepUpFlow.State.Done(FeeDecision.APPROVE), s.act)
        assertEquals("", s.note)
        assertFalse(s.sending)
        assertEquals(2, fake.reads)
        assertTrue(errors.isEmpty())
        // Once reviewed, the page shows the answer only.
        m.review(FeeDecision.APPROVE)
        m.askReject()
        assertEquals(2, fake.reviews.size)
        assertFalse(m.state.value.asking)
    }

    @Test
    fun `a conflict, a missing event or an uncertain failure reads the list again, not yours does not`() = runBlocking {
        val cases = listOf(
            ApiError.Conflict(null) to (StepUpFlow.Problem.Changed to 2),
            ApiError.NotFound to (StepUpFlow.Problem.Gone to 2),
            ApiError.Server(503) to (StepUpFlow.Problem.Error(ApiError.Server(503)) to 2),
            ApiError.Forbidden(null) to (StepUpFlow.Problem.NotYours to 1),
            ApiError.SignInAgain to (StepUpFlow.Problem.Error(ApiError.SignInAgain) to 1),
        )
        cases.forEach { (error, expected) ->
            val fake = Fake()
            val errors = mutableListOf<ApiError>()
            val m = ready(fake, errors)
            fake.reviewAnswers += ApiResult.Failed(error)
            m.editNote("Over the trip budget.")
            m.review(FeeDecision.REJECT)
            assertEquals("$error", StepUpFlow.State.Refused(expected.first), m.state.value.act)
            assertEquals("$error", expected.second, fake.reads)
            assertEquals("$error", "Over the trip budget.", m.state.value.note)
            val passedOn = (expected.first as? StepUpFlow.Problem.Error)?.let { listOf(it.error) } ?: emptyList()
            assertEquals("$error", passedOn, errors)
        }
    }

    @Test
    fun `an answer for a page that was left is dropped but the list is still read again`() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        fake.reviewAnswers += ApiResult.Ok(FeeDecision.APPROVE)
        fake.onReview = { m.close() }
        m.review(FeeDecision.APPROVE)
        val s = m.state.value
        assertNull(s.openId)
        assertEquals(StepUpFlow.State.Idle, s.act)
        assertFalse(s.sending)
        assertEquals(2, fake.reads)
    }

    @Test
    fun `cancel drops the held review, but not while a code is on its way`() = runBlocking {
        val fake = Fake()
        val confirm = Confirm()
        val m = ready(fake, confirm = confirm)
        fake.reviewAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        m.review(FeeDecision.APPROVE)
        confirm.answer = StepUpAnswer.WrongCode
        confirm.during = { m.cancelStepUp() }
        m.confirmStepUp("000000")
        assertEquals(StepUpFlow.State.StepUp(problem = StepUpFlow.Problem.WrongCode), m.state.value.act)
        confirm.during = {}
        m.cancelStepUp()
        assertEquals(StepUpFlow.State.Idle, m.state.value.act)
        assertNull(m.state.value.decided)
        m.confirmStepUp("123456")
        assertEquals(1, confirm.codes.size)
        assertEquals(1, fake.reviews.size)
    }

    @Test
    fun `state text holds no titles or notes`() = runBlocking {
        val m = ready(Fake())
        m.editNote("Over the trip budget.")
        val text = "${m.state.value} ${m.opened()} ${(m.state.value.list as Load.Ready).value}"
        listOf("Science museum trip", "City science museum", "Grade 5A", "Over the trip budget.").forEach { assertFalse(it, it in text) }
    }
}
