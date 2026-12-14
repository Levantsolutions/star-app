package com.starucation.core.expenses

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 7a: receipt checks, making and sending a claim, deciding with step-up, and who may decide. */
class ExpenseFlowsTest {
    private val draft = ExpenseClaim("c1", "Paper", Money(4599, "CAD"), "Supplies", CalendarDate(2026, 12, 1), ExpenseStatus.DRAFT)
    private val sent = draft.copy(status = ExpenseStatus.SUBMITTED)
    private val theirs = draft.copy(id = "c2", mine = false, status = ExpenseStatus.IN_REVIEW, currentStep = "Principal")
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1)
    private val newClaim = NewExpenseClaim("Paper", Money(4599, "CAD"), "k1", CalendarDate(2026, 12, 1))

    private class Fake(
        val uploads: ArrayDeque<ApiResult<String>> = ArrayDeque(),
        val creates: ArrayDeque<ApiResult<ExpenseClaim>> = ArrayDeque(),
        val submits: ArrayDeque<ApiResult<ExpenseClaim>> = ArrayDeque(),
        val decides: ArrayDeque<ApiResult<ExpenseClaim>> = ArrayDeque(),
        val limits: ReceiptLimits = ReceiptLimits.CONTRACT,
    ) : ExpensesData {
        val calls = mutableListOf<String>()
        var stepUp: StepUpAnswer = StepUpAnswer.Confirmed(false, "2026-12-13T10:05:00Z")
        var during: () -> Unit = {}
        override suspend fun expenses(): ApiResult<ExpenseClaims> = error("not used")
        override suspend fun expenseQueue(): ApiResult<ExpenseClaims> = error("not used")
        override suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim> = error("not used")
        override fun receiptLimits() = limits
        override suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String> { calls += "upload"; return uploads.removeFirst() }
        override suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim> { calls += "create$receiptIds"; return creates.removeFirst() }
        override suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim> { calls += "replace$receiptIds"; return creates.removeFirst() }
        override suspend fun submitClaim(id: String): ApiResult<ExpenseClaim> { calls += "submit $id"; return submits.removeFirst() }
        override suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim> {
            calls += "decide $id ${decision.wire} $comment"; during(); return decides.removeFirst()
        }
        override suspend fun confirmClaimStepUp(code: String): StepUpAnswer { calls += "stepUp"; during(); return stepUp }
    }

    private fun <T> q(vararg v: T) = ArrayDeque(v.toList())
    private fun file() = ReceiptFile(png, ReceiptType.PNG)

    // ---- receipts ----------------------------------------------------------------------------

    @Test
    fun theTypeIsTheBytesNotTheName() {
        assertEquals(ReceiptType.PDF, ReceiptType.sniff("%PDF-1.7".encodeToByteArray()))
        assertEquals(ReceiptType.JPEG, ReceiptType.sniff(byteArrayOf(-1, -40, -1, -32)))
        assertEquals(ReceiptType.PNG, ReceiptType.sniff(png))
        assertEquals(ReceiptType.WEBP, ReceiptType.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".encodeToByteArray()))
        assertNull(ReceiptType.sniff("RIFF\u0000\u0000\u0000\u0000WAVE".encodeToByteArray()))
        assertNull(ReceiptType.sniff("GIF89a".encodeToByteArray()))
        assertNull(ReceiptType.sniff(ByteArray(0)))
        assertEquals(listOf("receipt.pdf", "receipt.jpg", "receipt.png", "receipt.webp"), ReceiptType.entries.map { it.partName })
    }

    private fun caps(uploads: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.6"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"STAFF",
        "features":{"expenses":{"read":true,"write":true}},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":$uploads,
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    @Test
    fun theAnswerNarrowsTheLimitsButNeverWidensThem() {
        val wide = ReceiptLimits.from(caps("""{"maxBytes":99999999,"maxFiles":50,"types":["image/png","image/gif","application/zip"]}"""))
        assertEquals(ReceiptLimits.CONTRACT_MAX_BYTES, wide.maxBytes)
        assertEquals(10, wide.maxFiles)
        assertEquals(setOf(ReceiptType.PNG), wide.types)
        val narrow = ReceiptLimits.from(caps("""{"maxBytes":1000,"maxFiles":3,"types":[]}"""))
        assertEquals(1000L, narrow.maxBytes)
        // uploads.maxFiles is per request; a receipt goes up alone, so a claim still holds the contract's 10.
        assertEquals(ReceiptLimits.CONTRACT_MAX_FILES, narrow.maxFiles)
        assertEquals(ReceiptType.entries.toSet(), narrow.types)
        assertTrue(narrow.roomFor(9))
        assertFalse(narrow.roomFor(10))
        assertFalse(narrow.fits(ByteArray(1001)))
        assertFalse(narrow.fits(ByteArray(0)))
    }

    @Test
    fun aJpegWithMetadataIsNeverSendable() {
        val clean = byteArrayOf(-1, -40, -1, -38, 0, 2, 0x11, -1, -39)
        val exif = byteArrayOf(-1, -40, -1, -31, 0, 8, 0x45, 0x78, 0x69, 0x66, 0, 0, -1, -38, 0, 2, 0x11, -1, -39)
        assertTrue(ReceiptLimits.CONTRACT.sendable(ReceiptFile(clean, ReceiptType.JPEG)))
        assertFalse(ReceiptLimits.CONTRACT.sendable(ReceiptFile(exif, ReceiptType.JPEG)))
        assertFalse(ReceiptLimits.CONTRACT.sendable(ReceiptFile(clean, ReceiptType.PNG)))
    }

    // ---- making and sending ------------------------------------------------------------------

    @Test
    fun aClaimIsUploadedMadeAndSubmittedOnce() = runSuspend {
        val f = Fake(q(ApiResult.Ok("d1"), ApiResult.Ok("d2")), q(ApiResult.Ok(draft)), q(ApiResult.Ok(sent)))
        assertEquals(ClaimFlow.Outcome.Submitted(sent), ClaimFlow(f).send(newClaim, listOf(file(), file())))
        assertEquals(listOf("upload", "upload", "create[d1, d2]", "submit c1"), f.calls)
    }

    @Test
    fun aRefusedFileIsNamedByItsPlaceAndNothingIsMade() = runSuspend {
        val f = Fake(q(ApiResult.Ok("d1"), ApiResult.Failed(ApiError.Invalid("too_large"))))
        assertEquals(
            ClaimFlow.Outcome.Refused(ClaimFlow.Problem.File(2, ApiError.Invalid("too_large"))),
            ClaimFlow(f).send(newClaim, listOf(file(), file(), file())),
        )
        assertEquals(listOf("upload", "upload"), f.calls)
    }

    @Test
    fun tooManyFilesAreRefusedBeforeAnyUpload() = runSuspend {
        val f = Fake(limits = ReceiptLimits.CONTRACT.copy(maxFiles = 2))
        val out = ClaimFlow(f).send(newClaim, listOf(file(), file(), file()))
        assertEquals(ClaimFlow.Outcome.Refused(ClaimFlow.Problem.File(3, ApiError.Invalid("count"))), out)
        assertTrue(f.calls.isEmpty())
    }

    @Test
    fun anUncertainWriteIsNeverSentAgain() = runSuspend {
        listOf(ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Unexpected, ApiError.Server(500)).forEach { e ->
            val made = Fake(q(), q(ApiResult.Failed(e)))
            assertEquals(ClaimFlow.Outcome.Uncertain, ClaimFlow(made).send(newClaim, emptyList()))
            assertEquals(listOf("create[]"), made.calls)
            val submitted = Fake(q(), q(ApiResult.Ok(draft)), q(ApiResult.Failed(e)))
            assertEquals(ClaimFlow.Outcome.Uncertain, ClaimFlow(submitted).send(newClaim, emptyList()))
            assertEquals(listOf("create[]", "submit c1"), submitted.calls)
        }
    }

    @Test
    fun aNotFoundOnCreateAsksForTheReceiptsAgain() = runSuspend {
        val f = Fake(q(ApiResult.Ok("d1")), q(ApiResult.Failed(ApiError.NotFound)))
        assertEquals(ClaimFlow.Outcome.Refused(ClaimFlow.Problem.ReceiptsRefused), ClaimFlow(f).send(newClaim, listOf(file())))
        assertEquals(listOf("upload", "create[d1]"), f.calls)
    }

    @Test
    fun aRefusedSubmitLeavesADraft() = runSuspend {
        val f = Fake(q(), q(ApiResult.Ok(draft)), q(ApiResult.Failed(ApiError.Invalid(null))))
        assertEquals(ClaimFlow.Outcome.Draft(draft, ClaimFlow.Problem.NeedsReceipt), ClaimFlow(f).send(newClaim, emptyList()))
        val g = Fake(submits = q(ApiResult.Failed(ApiError.Conflict(null)), ApiResult.Failed(ApiError.NotFound)))
        assertEquals(ClaimFlow.Outcome.Refused(ClaimFlow.Problem.Changed), ClaimFlow(g).submit("c1"))
        assertEquals(ClaimFlow.Outcome.Refused(ClaimFlow.Problem.Gone), ClaimFlow(g).submit("c1"))
    }

    @Test
    fun receiptsAreReplacedAfterTheirUpload() = runSuspend {
        val f = Fake(q(ApiResult.Ok("d9")), q(ApiResult.Ok(draft)))
        assertEquals(ClaimFlow.Outcome.Saved(draft), ClaimFlow(f).replaceReceipts("c1", listOf(file())))
        assertEquals(listOf("upload", "replace[d9]"), f.calls)
    }

    // ---- deciding ----------------------------------------------------------------------------

    private val stepUp: ApiResult<ExpenseClaim> = ApiResult.Failed(ApiError.StepUpRequired)
    private val decided = theirs.copy(status = ExpenseStatus.APPROVED, currentStep = null)

    @Test
    fun aStepUpIsAskedOnceAndTheSameDecisionSentOnceMore() = runSuspend {
        val f = Fake(decides = q(stepUp, ApiResult.Ok(decided)))
        val flow = DecideFlow(f)
        assertEquals(DecideFlow.State.StepUp(), flow.decide("c2", ClaimDecision.REJECTED, " Wrong "))
        assertTrue(flow.holdsDecision)
        assertEquals(DecideFlow.State.Decided(decided), flow.confirmStepUp(" 123456 "))
        assertFalse(flow.holdsDecision)
        assertEquals(listOf("decide c2 REJECTED Wrong", "stepUp", "decide c2 REJECTED Wrong"), f.calls)
    }

    @Test
    fun aSecondStepUpRefusalAsksToConfirmAgainWithoutALoop() = runSuspend {
        val f = Fake(decides = q(stepUp, stepUp))
        val flow = DecideFlow(f)
        flow.decide("c2", ClaimDecision.APPROVED, null)
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.StepUpNotAccepted), flow.confirmStepUp("1"))
        assertFalse(flow.holdsDecision)
        assertEquals(DecideFlow.State.Idle, flow.confirmStepUp("1"), "nothing is held, so nothing is sent")
        assertEquals(3, f.calls.size)
    }

    @Test
    fun aWrongCodeKeepsThePromptAndSendsNoDecision() = runSuspend {
        val f = Fake(decides = q(stepUp))
        f.stepUp = StepUpAnswer.WrongCode
        val flow = DecideFlow(f)
        flow.decide("c2", ClaimDecision.APPROVED, null)
        assertEquals(DecideFlow.State.StepUp(problem = DecideFlow.Problem.WrongCode), flow.confirmStepUp("1"))
        assertEquals(listOf("decide c2 APPROVED null", "stepUp"), f.calls)
        flow.close()
        assertFalse(flow.holdsDecision)
    }

    @Test
    fun aClosedPromptSendsNothingAfterTheCode() = runSuspend {
        val f = Fake(decides = q(stepUp))
        val flow = DecideFlow(f)
        flow.decide("c2", ClaimDecision.APPROVED, null)
        f.during = { flow.close() }
        assertEquals(DecideFlow.State.Idle, flow.confirmStepUp("1"))
        assertEquals(listOf("decide c2 APPROVED null", "stepUp"), f.calls)
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        fun flow(e: ApiError) = DecideFlow(Fake(decides = q(ApiResult.Failed(e))))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NotYours), flow(ApiError.Forbidden(null)).decide("c2", ClaimDecision.APPROVED, null))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.Gone), flow(ApiError.NotFound).decide("c2", ClaimDecision.APPROVED, null))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.Changed), flow(ApiError.Conflict(null)).decide("c2", ClaimDecision.APPROVED, null))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NeedsComment), flow(ApiError.Invalid(null)).decide("c2", ClaimDecision.APPROVED, null))
    }

    @Test
    fun aCommentIsNeededToRejectOrSendBackAndIsCheckedBeforeSending() = runSuspend {
        val f = Fake()
        val flow = DecideFlow(f)
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NeedsComment), flow.decide("c2", ClaimDecision.REJECTED, "  "))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NeedsComment), flow.decide("c2", ClaimDecision.ADJUSTMENT_REQUESTED, null))
        assertEquals(DecideFlow.State.Refused(DecideFlow.Problem.NeedsComment), flow.decide("c2", ClaimDecision.APPROVED, "x".repeat(1001)))
        assertTrue(f.calls.isEmpty())
        assertTrue(ClaimDecision.commentFits(ClaimDecision.APPROVED, null))
        assertTrue(ClaimDecision.commentFits(ClaimDecision.REJECTED, "x".repeat(1000)))
    }

    @Test
    fun onlyApproverRolesThatMayApproveSeeTheQueueAndDecide() {
        val may = ExpenseClaims(emptyList(), emptyList(), "CAD", canApprove = true)
        val mayNot = may.copy(canApprove = false)
        DecideFlow.APPROVER_ROLES.forEach { assertTrue(DecideFlow.mayOpenQueue(it, may), it.name) }
        Role.entries.filterNot { it in DecideFlow.APPROVER_ROLES }.forEach { assertFalse(DecideFlow.mayOpenQueue(it, may), it.name) }
        assertFalse(DecideFlow.mayOpenQueue(Role.TEACHER, may))
        assertFalse(DecideFlow.mayOpenQueue(Role.PRINCIPAL, mayNot))
        assertFalse(DecideFlow.mayOpenQueue(null, may))
        assertTrue(DecideFlow.mayDecide(Role.PRINCIPAL, may, canWrite = true, claim = theirs))
        assertFalse(DecideFlow.mayDecide(Role.PRINCIPAL, may, canWrite = false, claim = theirs))
        assertFalse(DecideFlow.mayDecide(Role.PRINCIPAL, may, canWrite = true, claim = theirs.copy(mine = true)), "never one's own")
        assertFalse(DecideFlow.mayDecide(Role.PRINCIPAL, may, canWrite = true, claim = theirs.copy(currentStep = null)), "no step waiting")
    }
}
