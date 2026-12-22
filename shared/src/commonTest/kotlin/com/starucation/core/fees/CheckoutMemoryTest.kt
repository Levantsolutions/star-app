package com.starucation.core.fees

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.FeesData
import com.starucation.core.data.Invoice
import com.starucation.core.fees.CheckoutFlow.State
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-113: a started checkout's ref is kept across the app being closed, and only that. */
class CheckoutMemoryTest {

    private class Box(var text: String? = null, val failing: Boolean = false) : CheckoutMemory {
        var writes = 0
        override fun load(): String? = if (failing) error("store unavailable") else text
        override fun save(text: String) {
            check(!failing) { "store unavailable" }
            writes++
            this.text = text
        }
        override fun clear() {
            check(!failing) { "store unavailable" }
            writes++
            text = null
        }
    }

    private class Fees : FeesData {
        val checkouts = ArrayDeque<ApiResult<CheckoutStep>>()
        val results = ArrayDeque<ApiResult<CheckoutStatus>>()
        val reads = mutableListOf<Pair<String, String>>()
        override suspend fun fees(): ApiResult<List<Invoice>> = ApiResult.Ok(emptyList())
        override suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep> = checkouts.removeFirst()
        override suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus> {
            reads += ref to invoiceId
            return results.removeFirst()
        }
    }

    private var now = START
    private var counter = 0
    private fun flow(fees: Fees, box: CheckoutMemory) = CheckoutFlow(
        fees, stepUp = { StepUpAnswer.WrongCode }, newKey = { "attempt-key-${++counter}-padding" }, memory = box, nowMillis = { now },
    )

    @Test
    fun aStartedCheckoutKeepsOnlyItsRefInvoiceAndStartTime() = runSuspend {
        val box = Box()
        val f = flow(Fees().apply { checkouts += ApiResult.Ok(CheckoutStep.Hosted(REF, URL)) }, box)
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        val text = box.text!!
        assertEquals(listOf(HeldCheckout(REF, "p1", START)), HeldCheckout.decode(text, now))
        assertFalse(text.contains("stripe"), "no page URL is kept")
        assertFalse(text.contains("attempt-key"), "no idempotency key is kept")
    }

    @Test
    fun aKeyNotYetAnsweredIsNeverKept() = runSuspend {
        val box = Box()
        val f = flow(Fees().apply { checkouts += ApiResult.Failed(ApiError.Offline) }, box)
        f.pay("p1")
        assertNull(box.text)
        assertEquals(0, box.writes)
    }

    @Test
    fun theResultIsReadAfterTheAppWasClosedWithoutReopeningThePage() = runSuspend {
        val box = Box(HeldCheckout.encode(listOf(HeldCheckout(REF, "p1", START))))
        now = START + HOUR
        val fees = Fees().apply { results += ApiResult.Ok(CheckoutStatus.PENDING); results += ApiResult.Ok(CheckoutStatus.PAID) }
        val f = flow(fees, box)
        assertEquals(listOf("p1"), f.openCheckouts())
        assertEquals(State.Pending("p1"), f.pay("p1"), "no URL after a restart: the page is not reopened")
        assertEquals(State.Paid("p1"), f.readResult("p1"))
        assertEquals(listOf(REF to "p1", REF to "p1"), fees.reads)
        assertNull(box.text, "settled: nothing is kept")
        assertTrue(f.openCheckouts().isEmpty())
    }

    @Test
    fun aClosedOrMissingCheckoutIsDropped() = runSuspend {
        val held = listOf(HeldCheckout(REF, "p1", START), HeldCheckout(OTHER_REF, "p2", START))
        val box = Box(HeldCheckout.encode(held))
        val fees = Fees().apply { results += ApiResult.Ok(CheckoutStatus.EXPIRED); results += ApiResult.Failed(ApiError.NotFound) }
        val f = flow(fees, box)
        assertEquals(State.Expired("p1"), f.readResult("p1"))
        assertEquals(listOf(HeldCheckout(OTHER_REF, "p2", START)), HeldCheckout.decode(box.text, now))
        f.readResult("p2")
        assertNull(box.text)
    }

    @Test
    fun aPendingOrUnansweredReadKeepsTheCheckout() = runSuspend {
        val box = Box(HeldCheckout.encode(listOf(HeldCheckout(REF, "p1", START))))
        val fees = Fees().apply { results += ApiResult.Ok(CheckoutStatus.PENDING); results += ApiResult.Failed(ApiError.Offline) }
        val f = flow(fees, box)
        f.readResult("p1")
        f.readResult("p1")
        assertEquals(0, box.writes, "unchanged: not written again")
        assertTrue(f.hasCheckout("p1"))
    }

    @Test
    fun aCheckoutIsKeptForTwentyFourHoursAtMost() = runSuspend {
        val box = Box(HeldCheckout.encode(listOf(HeldCheckout(REF, "p1", START))))
        now = START + HeldCheckout.MAX_AGE_MILLIS - 1
        val fees = Fees()
        val f = flow(fees, box)
        assertTrue(f.hasCheckout("p1"))
        now = START + HeldCheckout.MAX_AGE_MILLIS
        assertFalse(f.hasCheckout("p1"))
        assertEquals(State.Idle, f.readResult("p1"))
        assertTrue(fees.reads.isEmpty(), "an old ref is never sent")
        assertNull(box.text)
        val old = Box(HeldCheckout.encode(listOf(HeldCheckout(REF, "p1", START))))
        assertTrue(flow(Fees(), old).openCheckouts().isEmpty())
        assertNull(old.text, "an old entry is removed from the store as soon as it is read")
    }

    @Test
    fun whatIsNotAsWrittenIsRemovedFromTheStore() {
        val odd = Box("{\"v\":2}")
        assertTrue(flow(Fees(), odd).openCheckouts().isEmpty())
        assertNull(odd.text)
    }

    @Test
    fun leavingTheFeesScreenKeepsTheCheckoutAndSignOutDropsIt() = runSuspend {
        val box = Box()
        val f = flow(Fees().apply { checkouts += ApiResult.Ok(CheckoutStep.Hosted(REF, URL)) }, box)
        f.pay("p1")
        f.leave()
        assertEquals(1, HeldCheckout.decode(box.text, now).size)
        f.clear()
        assertNull(box.text)
    }

    @Test
    fun aFailingStoreChangesNothingElse() = runSuspend {
        val fees = Fees().apply { checkouts += ApiResult.Ok(CheckoutStep.Hosted(REF, URL)); results += ApiResult.Ok(CheckoutStatus.PAID) }
        val f = flow(fees, Box(failing = true))
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(State.Paid("p1"), f.readResult("p1"))
        f.clear()
    }

    @Test
    fun onlyWhatEncodeWritesIsReadBack() {
        val good = HeldCheckout.encode(listOf(HeldCheckout(REF, "p1", START)))
        assertEquals(1, HeldCheckout.decode(good, START).size)
        val bad = listOf(
            null, "", "not json", "[]", "{}",
            """{"v":2,"held":[{"ref":"$REF","invoice":"p1","at":$START}]}""",
            """{"v":1,"held":[{"ref":"short","invoice":"p1","at":$START}]}""",
            """{"v":1,"held":[{"ref":"../$REF","invoice":"p1","at":$START}]}""",
            """{"v":1,"held":[{"ref":"$REF","invoice":"","at":$START}]}""",
            """{"v":1,"held":[{"ref":"$REF","invoice":"p1","at":"$START"}]}""",
            """{"v":1,"held":[{"ref":"$REF","invoice":"p1"}]}""",
            """{"v":1,"held":[{"ref":"$REF","invoice":"p1","at":$START},7]}""",
        )
        bad.forEach { assertTrue(HeldCheckout.decode(it, START).isEmpty(), "not read back: $it") }
    }

    @Test
    fun aClockMovedBackDropsTheCheckoutAndAtMostTenAreKept() {
        assertTrue(HeldCheckout(REF, "p1", START).expired(START - 1))
        val many = (1..12).map { HeldCheckout(REF, "p$it", START + it) }
        val kept = HeldCheckout.decode(HeldCheckout.encode(many), START + 20)
        assertEquals(HeldCheckout.MAX_HELD, kept.size)
        assertEquals("p12", kept.last().invoiceId, "the newest are kept")
    }

    @Test
    fun aHeldCheckoutNeverPrintsItsRef() {
        assertFalse(HeldCheckout(REF, "p1", START).toString().contains(REF))
    }

    private companion object {
        const val START = 1_765_000_000_000L
        const val HOUR = 60L * 60 * 1000
        const val REF = "AbCdEfGhIjKlMnOpQr_-12"
        const val OTHER_REF = "zzzzzzzzzzzzzzzzzzzzzz"
        const val URL = "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"
    }

    @Test
    fun aKeyHeldForAStepUpIsNeverWrittenAndTheStartedOneHasNoKey() = runSuspend {
        val box = Box()
        val fees = Fees().apply {
            checkouts += ApiResult.Failed(com.starucation.core.api.ApiError.StepUpRequired)
            checkouts += ApiResult.Ok(CheckoutStep.Hosted(REF, URL))
        }
        val f = CheckoutFlow(
            fees, stepUp = { StepUpAnswer.Confirmed(false, "2026-12-13T10:05:00Z") }, newKey = { "attempt-key-${++counter}-padding" },
            memory = box, nowMillis = { now },
        )
        f.pay("p1")
        assertEquals(0, box.writes, "nothing written while the prompt holds the key")
        assertEquals(null, box.text)
        f.confirmStepUp("123456")
        val saved = box.text!!
        assertEquals(listOf(HeldCheckout(REF, "p1", START)), HeldCheckout.decode(saved, now), "the started checkout is kept")
        assertFalse("attempt-key" in saved, "the saved checkout carries no key")
        assertFalse(URL in saved)
    }
}
