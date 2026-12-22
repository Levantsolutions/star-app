package com.starucation.app

import com.starucation.app.ui.screens.ExpensesModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.ClaimFlow
import com.starucation.core.expenses.DecideFlow
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val MATERIALS = ExpenseCategory("k-mat", "Materials")

private fun claim(id: String, status: ExpenseStatus = ExpenseStatus.DRAFT, mine: Boolean = true) = ExpenseClaim(
    id = id, title = "Glue sticks for the art club", amount = Money(1299, "CAD"), category = MATERIALS.name,
    incurred = CalendarDate(2026, 12, 1), status = status, mine = mine, claimant = if (mine) null else "Teacher One",
    currentStep = if (mine) null else "step-1", categoryId = MATERIALS.id,
)

private fun list(vararg claims: ExpenseClaim) = ExpenseClaims(claims.toList(), listOf(MATERIALS), "CAD", canApprove = true)

/** Expense claims (wiring step 7a): the model's wiring of the lists, a claim's page, its writes and a decision with step-up. */
class ExpensesModelTest {
    /** The flows themselves are tested in the shared core; this fake only answers and counts. */
    private class Fake : ExpensesData {
        var mine: ApiResult<ExpenseClaims> = ApiResult.Ok(list(claim("c1")))
        var queue: ApiResult<ExpenseClaims> = ApiResult.Ok(list(claim("q1", ExpenseStatus.IN_REVIEW, mine = false)))
        var mineReads = 0
        var queueReads = 0
        val details = mutableListOf<String>()
        var detail: (String) -> ApiResult<ExpenseClaim> = { ApiResult.Ok(claim(it)) }
        var onDetail: (String) -> Unit = {}
        var upload: ApiResult<String> = ApiResult.Ok("d-1")
        var create: ApiResult<ExpenseClaim> = ApiResult.Ok(claim("c2"))
        var replace: ApiResult<ExpenseClaim> = ApiResult.Ok(claim("c1"))
        var submit: ApiResult<ExpenseClaim> = ApiResult.Ok(claim("c2", ExpenseStatus.SUBMITTED))
        val submits = mutableListOf<String>()
        var onWrite: () -> Unit = {}
        val decisions = mutableListOf<Triple<String, ClaimDecision, String?>>()
        val decideAnswers = ArrayDeque<ApiResult<ExpenseClaim>>()
        val codes = mutableListOf<String>()

        override suspend fun expenses(): ApiResult<ExpenseClaims> { mineReads++; return mine }
        override suspend fun expenseQueue(): ApiResult<ExpenseClaims> { queueReads++; return queue }
        override suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim> { details += id; onDetail(id); return detail(id) }
        override fun receiptLimits(): ReceiptLimits = LIMITS
        override suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String> { onWrite(); return upload }
        override suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim> = create
        override suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim> = replace
        override suspend fun submitClaim(id: String): ApiResult<ExpenseClaim> { submits += id; onWrite(); return submit }
        override suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim> {
            decisions += Triple(id, decision, comment)
            return decideAnswers.removeFirst()
        }
        override suspend fun confirmClaimStepUp(code: String): StepUpAnswer {
            codes += code
            return StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-14T10:05:00Z")
        }
    }

    private val receipt = ReceiptFile("%PDF-1.4 made up".encodeToByteArray(), ReceiptType.PDF)
    private val newClaim = NewExpenseClaim("Glue sticks for the art club", Money(1299, "CAD"), MATERIALS.id, CalendarDate(2026, 12, 1))

    private fun model(source: ExpensesData, errors: MutableList<ApiError> = mutableListOf()) =
        ExpensesModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) { errors += it }

    @Test
    fun `the own list loads and the queue is read only when it is shown`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        m.refreshMine()
        assertEquals(Load.Ready(list(claim("c1")), 7L), m.state.value.mine)
        assertEquals(0, fake.queueReads)
        m.showQueue(true)
        assertTrue(m.state.value.showingQueue)
        assertEquals(listOf("q1"), (m.state.value.queue as Load.Ready).value.claims.map { it.id })
        m.showQueue(false)
        assertFalse(m.state.value.showingQueue)
        assertEquals(1, fake.queueReads)
        assertEquals(LIMITS, m.limits)
    }

    @Test
    fun `offline keeps the list, a refused queue shows and is passed on, a throw is a problem`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.refreshMine() }
        fake.mine = ApiResult.Failed(ApiError.Offline)
        m.refreshMine()
        assertEquals(Load.Ready(list(claim("c1")), 7L, problem = ApiError.Offline), m.state.value.mine)
        fake.queue = ApiResult.Failed(ApiError.Forbidden(null))
        m.refreshQueue()
        assertEquals(Load.Failed(ApiError.Forbidden(null)), m.state.value.queue)
        val throwing = model(object : ExpensesData by Fake() {
            override suspend fun expenses(): ApiResult<ExpenseClaims> = error("boom")
        }, errors).also { it.refreshMine() }
        assertEquals(Load.Failed(ApiError.Unexpected), throwing.state.value.mine)
        assertEquals(listOf(ApiError.Offline, ApiError.Forbidden(null), ApiError.Unexpected), errors)
    }

    @Test
    fun `a claim's page loads, another claim's never shows while the next loads, and a 404 is missing`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        m.open("c1")
        assertEquals(Load.Ready(claim("c1"), 7L), m.state.value.detail)
        val seen = mutableListOf<Load<ExpenseClaim>>()
        fake.onDetail = { seen += m.state.value.detail }
        fake.detail = { ApiResult.Failed(ApiError.NotFound) }
        m.open("c9")
        assertEquals(listOf<Load<ExpenseClaim>>(Load.Loading), seen)
        assertEquals(Load.Failed(ApiError.NotFound), m.state.value.detail)
        m.close()
        assertNull(m.state.value.openId)
        assertEquals(Load.Loading, m.state.value.detail)
    }

    @Test
    fun `a page answer that lands after the page was closed is dropped`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        fake.onDetail = { m.close() }
        m.open("c1")
        assertNull(m.state.value.openId)
        assertEquals(Load.Loading, m.state.value.detail)
    }

    @Test
    fun `a new claim is sent once, the list is read again and the answer decides whether the form closes`() {
        val cases = listOf(
            Fake() to (ClaimFlow.Outcome.Submitted(claim("c2", ExpenseStatus.SUBMITTED)) to true),
            Fake().apply { upload = ApiResult.Failed(ApiError.Invalid("type")) } to
                (ClaimFlow.Outcome.Refused(ClaimFlow.Problem.File(1, ApiError.Invalid("type"))) to false),
            Fake().apply { create = ApiResult.Failed(ApiError.Offline) } to (ClaimFlow.Outcome.Uncertain to true),
            Fake().apply { submit = ApiResult.Failed(ApiError.SignInAgain) } to
                (ClaimFlow.Outcome.Draft(claim("c2"), ClaimFlow.Problem.Error(ApiError.SignInAgain)) to true),
        )
        cases.forEach { (fake, expected) ->
            val errors = mutableListOf<ApiError>()
            val m = model(fake, errors)
            val closed = mutableListOf<Boolean>()
            m.send(newClaim, listOf(receipt)) { closed += it }
            val s = m.state.value
            assertEquals(expected.first, s.outcome)
            assertEquals(listOf(expected.second), closed)
            assertFalse(s.sending)
            assertEquals(1, fake.mineReads)
            val passedOn = if (expected.first is ClaimFlow.Outcome.Draft) listOf<ApiError>(ApiError.SignInAgain) else emptyList()
            assertEquals(passedOn, errors)
        }
    }

    @Test
    fun `a second send while one is on its way is ignored`() {
        val fake = Fake()
        val m = model(fake)
        val closed = mutableListOf<Boolean>()
        fake.onWrite = { fake.onWrite = {}; m.send(newClaim, listOf(receipt)) { closed += it } }
        m.send(newClaim, listOf(receipt)) { closed += it }
        assertEquals(listOf("c2"), fake.submits)
        assertEquals(listOf(true), closed)
    }

    @Test
    fun `submitting or replacing the open claim reads the list and the page again`() {
        val fake = Fake()
        val m = model(fake)
        m.open("c1")
        m.submitOpen()
        assertEquals(listOf("c1"), fake.submits)
        assertEquals(ClaimFlow.Outcome.Submitted(claim("c2", ExpenseStatus.SUBMITTED)), m.state.value.outcome)
        assertEquals(listOf("c1", "c1"), fake.details)
        assertEquals(1, fake.mineReads)
        val saved = mutableListOf<Boolean>()
        m.replaceOpen(listOf(receipt)) { saved += it }
        assertEquals(ClaimFlow.Outcome.Saved(claim("c1")), m.state.value.outcome)
        fake.replace = ApiResult.Failed(ApiError.Conflict(null))
        m.replaceOpen(listOf(receipt)) { saved += it }
        assertEquals(ClaimFlow.Outcome.Refused(ClaimFlow.Problem.Changed), m.state.value.outcome)
        assertEquals(listOf(true, false), saved)
        assertEquals(3, fake.mineReads)
        assertFalse(m.state.value.sending)
    }

    @Test
    fun `a write whose page was left frees the screen without touching the next page`() {
        val fake = Fake()
        val m = model(fake)
        m.open("c1")
        fake.onWrite = { m.close() }
        var called = false
        m.replaceOpen(listOf(receipt)) { called = true }
        val s = m.state.value
        assertNull(s.openId)
        assertNull(s.outcome)
        assertFalse(s.sending)
        assertFalse(called)
        assertEquals(1, fake.mineReads)
        m.submitOpen()
        assertTrue(fake.submits.isEmpty())
    }

    @Test
    fun `a decision asks for a code, is sent once more, and the page and queue are read again`() {
        val fake = Fake()
        val m = model(fake)
        val decided = claim("q1", ExpenseStatus.APPROVED, mine = false)
        fake.decideAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.decideAnswers += ApiResult.Ok(decided)
        m.open("q1")
        m.decide(ClaimDecision.APPROVED, "  ")
        assertEquals(DecideFlow.State.StepUp(), m.state.value.decide)
        assertFalse(m.state.value.sending)
        m.confirmStepUp(" 123456 ")
        assertEquals(listOf("123456"), fake.codes)
        assertEquals(List(2) { Triple("q1", ClaimDecision.APPROVED, null) }, fake.decisions)
        assertEquals(DecideFlow.State.Decided(decided), m.state.value.decide)
        assertEquals(listOf("q1", "q1"), fake.details)
        assertEquals(1, fake.queueReads)
    }

    @Test
    fun `a conflict, a gone claim or an uncertain failure reads again, a refusal does not`() {
        val cases = listOf(
            ApiError.Conflict(null) to (DecideFlow.Problem.Changed to 1),
            // The claim is gone (404): read again, so the queue stops showing it.
            ApiError.NotFound to (DecideFlow.Problem.Gone to 1),
            ApiError.Server(500) to (DecideFlow.Problem.Error(ApiError.Server(500)) to 1),
            ApiError.Forbidden(null) to (DecideFlow.Problem.NotYours to 0),
            ApiError.SignInAgain to (DecideFlow.Problem.Error(ApiError.SignInAgain) to 0),
        )
        cases.forEach { (error, expected) ->
            val fake = Fake()
            val errors = mutableListOf<ApiError>()
            val m = model(fake, errors)
            fake.decideAnswers += ApiResult.Failed(error)
            m.open("q1")
            m.decide(ClaimDecision.REJECTED, "No receipt for the second item.")
            assertEquals("$error", DecideFlow.State.Refused(expected.first), m.state.value.decide)
            assertEquals("$error", expected.second, fake.queueReads)
            assertEquals("$error", 1 + expected.second, fake.details.size)
            assertFalse("$error", m.state.value.sending)
            val passedOn = (expected.first as? DecideFlow.Problem.Error)?.let { listOf(it.error) } ?: emptyList()
            assertEquals("$error", passedOn, errors)
        }
    }

    @Test
    fun `a decision that needs a comment is never sent without one, and cancel drops a held decision`() {
        val fake = Fake()
        val m = model(fake)
        m.decide(ClaimDecision.APPROVED, null)
        m.open("q1")
        m.decide(ClaimDecision.ADJUSTMENT_REQUESTED, " ")
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NeedsComment), m.state.value.decide)
        assertTrue(fake.decisions.isEmpty())
        fake.decideAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        m.decide(ClaimDecision.APPROVED, null)
        m.cancelStepUp()
        assertEquals(DecideFlow.State.Idle, m.state.value.decide)
        m.confirmStepUp("123456")
        assertTrue(fake.codes.isEmpty())
        assertEquals(1, fake.decisions.size)
    }

    @Test
    fun `state text holds no titles or names`() = runBlocking {
        val m = model(Fake())
        m.refreshMine()
        m.open("q1")
        val text = "${m.state.value} ${(m.state.value.mine as Load.Ready).value} ${(m.state.value.detail as Load.Ready).value}"
        listOf("Glue sticks for the art club", "Teacher One").forEach { assertFalse(it, it in text) }
    }

    private companion object {
        val LIMITS = ReceiptLimits(maxBytes = 4_000_000, maxFiles = 10, types = setOf(ReceiptType.PDF))
    }
}
