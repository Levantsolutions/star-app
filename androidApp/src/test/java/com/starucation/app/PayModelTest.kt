package com.starucation.app

import com.starucation.app.ui.screens.PayModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.Invoice
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.fees.CheckoutFlow
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.fees.HeldCheckout
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Paying a fee from the app (wiring step 4b): the key is random and well formed, only Stripe's own checkout page opens,
 * "Pay" shows only to a guardian on a payable invoice, a double tap sends one request, and a throw never crashes.
 */
class PayModelTest {
    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private val demo by lazy { DemoSource(data, DemoProgress(Memory), "river-tch-3", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }) }

    /** A platform source whose checkout answers are queued by each test. */
    private inner class Fake : SchoolDataSource by demo {
        override val mode = SchoolDataSource.Mode.PLATFORM
        val keys = mutableListOf<String>()
        val checkouts = ArrayDeque<suspend () -> ApiResult<CheckoutStep>>()
        val statuses = ArrayDeque<ApiResult<CheckoutStatus>>()
        var stepUp: StepUpAnswer = StepUpAnswer.Confirmed(false, "2027-01-10T10:05:00Z")
        override suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep> {
            keys += idempotencyKey
            return checkouts.removeFirst()()
        }
        override suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus> = statuses.removeFirst()
        override suspend fun confirmStepUp(code: String): StepUpAnswer = stepUp
    }

    private var refreshed = 0
    private val errors = mutableListOf<ApiError>()
    private fun model(source: SchoolDataSource) =
        PayModel(source, CoroutineScope(Dispatchers.Unconfined), PayModel::newPaymentKey, CheckoutMemory.None, { 0L }, { errors += it }) { refreshed++ }

    private val hosted = ApiResult.Ok(CheckoutStep.Hosted("AbCdEfGhIjKlMnOpQr_-12", URL))

    @Test
    fun aKeyIsRandomAndWhatTheContractAccepts() {
        val keys = List(200) { PayModel.newPaymentKey() }
        assertTrue(keys.all { it.length == 32 && MobileApi.isIdempotencyKey(it) })
        assertEquals(keys.size, keys.toSet().size, "every attempt gets its own key")
    }

    @Test
    fun onlyStripesOwnCheckoutPageIsSafe() {
        assertTrue(PayModel.isSafeCheckout(URL))
        listOf(
            "http://checkout.stripe.com/c/pay/x", "https://checkout.stripe.com.evil.example/c", "https://evil.example/checkout.stripe.com",
            "https://user@checkout.stripe.com/c", "https://checkout.stripe.com:8443/c", "https://CHECKOUT.STRIPE.COM/c",
            "https://checkout.stripe.com/c pay", "https://checkout.stripe.com\\@evil.example/", "intent://checkout.stripe.com/#Intent;end",
            "javascript:alert(1)", "", "https://pay.stripe.com/c",
        ).forEach { assertFalse(PayModel.isSafeCheckout(it), it) }
    }

    @Test
    fun payShowsOnlyToAGuardianOnAPayableOwedInvoice() {
        val owed = Invoice("i1", "Trip", "Child One", Money(4500, "CAD"), null, null, FeeStatus.OVERDUE, canPay = true)
        val guardian = Me("u1", "A Guardian", Role.GUARDIAN, "School", null)
        assertTrue(PayModel.offersPay(owed, guardian, demo = false))
        assertFalse(PayModel.offersPay(owed, guardian.copy(role = Role.TEACHER), demo = false))
        assertFalse(PayModel.offersPay(owed, null, demo = false))
        assertFalse(PayModel.offersPay(owed.copy(canPay = false), guardian, demo = false))
        assertFalse(PayModel.offersPay(owed.copy(amount = Money(0, "CAD")), guardian, demo = false))
        assertFalse(PayModel.offersPay(owed.copy(status = FeeStatus.CANCELLED), guardian, demo = false))
        assertTrue(PayModel.offersPay(owed, null, demo = true), "the demo shows its simulated checkout")
    }

    @Test
    fun aDoubleTapSendsOneRequestAndThePageOpensOnce() = runBlocking {
        val source = Fake()
        val answer = CompletableDeferred<ApiResult<CheckoutStep>>()
        source.checkouts += { answer.await() }
        val opened = mutableListOf<String>()
        val pay = model(source)
        pay.pay("i1") { opened += it }
        assertTrue(pay.state.value.inFlight)
        pay.pay("i1") { opened += it }
        pay.pay("i2") { opened += it }
        assertEquals(1, source.keys.size, "nothing else is sent while a request is on its way")
        answer.complete(hosted)
        assertEquals(listOf(URL), opened)
        assertEquals(CheckoutFlow.State.Pending("i1"), pay.state.value.outcome)
        assertEquals(setOf("i1"), pay.state.value.open)
        assertFalse(pay.state.value.inFlight)
    }

    @Test
    fun aCheckoutKeptBeforeTheAppWasClosedIsCheckedWithoutReopeningItsPage() = runBlocking {
        val now = 1_765_000_000_000L
        val kept = object : CheckoutMemory {
            var text: String? = HeldCheckout.encode(listOf(HeldCheckout("AbCdEfGhIjKlMnOpQr_-12", "i1", now)))
            override fun load() = text
            override fun save(text: String) { this.text = text }
            override fun clear() { text = null }
        }
        val source = Fake()
        source.statuses += ApiResult.Ok(CheckoutStatus.PENDING)
        source.statuses += ApiResult.Ok(CheckoutStatus.PAID)
        val pay = PayModel(source, CoroutineScope(Dispatchers.Unconfined), PayModel::newPaymentKey, kept, { now }, { errors += it }) { refreshed++ }
        assertEquals(setOf("i1"), pay.state.value.open, "\"Check payment\" shows at once")
        val opened = mutableListOf<String>()
        pay.pay("i1") { opened += it }
        assertEquals(CheckoutFlow.State.Pending("i1"), pay.state.value.outcome)
        assertTrue(opened.isEmpty(), "the page is not reopened after a restart")
        pay.checkOpen()
        assertEquals(CheckoutFlow.State.Paid("i1"), pay.state.value.outcome)
        assertNull(kept.text, "settled: nothing is kept")
        assertEquals(1, refreshed)
    }

    @Test
    fun aPageThatIsNotStripesIsNeverOpened() = runBlocking {
        val source = Fake()
        source.checkouts += { ApiResult.Ok(CheckoutStep.Hosted("AbCdEfGhIjKlMnOpQr_-12", "https://checkout.stripe.com.evil.example/c")) }
        val opened = mutableListOf<String>()
        val pay = model(source)
        pay.pay("i1") { opened += it }
        assertTrue(opened.isEmpty())
        assertEquals(CheckoutFlow.State.Refused("i1", CheckoutFlow.Problem.CannotOpen), pay.state.value.outcome)
        assertTrue(pay.state.value.open.isEmpty(), "the attempt is forgotten")
    }

    @Test
    fun comingBackReadsTheResultAndOnlyPaidShowsAsPaid() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        source.statuses += ApiResult.Ok(CheckoutStatus.PENDING)
        source.statuses += ApiResult.Ok(CheckoutStatus.PAID)
        val pay = model(source)
        pay.pay("i1") { }
        pay.checkOpen()
        assertEquals(CheckoutFlow.State.Pending("i1"), pay.state.value.outcome)
        assertEquals(0, refreshed)
        pay.check("i1")
        assertEquals(CheckoutFlow.State.Paid("i1"), pay.state.value.outcome)
        assertEquals(1, refreshed, "the fee list is read again")
        assertTrue(pay.state.value.open.isEmpty())
    }

    @Test
    fun aStepUpPromptsThenTheCheckoutOpens() = runBlocking {
        val source = Fake()
        source.checkouts += { ApiResult.Failed(ApiError.StepUpRequired) }
        source.checkouts += { hosted }
        val opened = mutableListOf<String>()
        val pay = model(source)
        pay.pay("i1") { opened += it }
        assertTrue(pay.state.value.outcome is CheckoutFlow.State.StepUp)
        pay.pay("i2") { opened += it }
        assertEquals(1, source.keys.size, "Pay does nothing while the prompt shows")
        pay.confirmStepUp("123456") { opened += it }
        assertEquals(listOf(URL), opened)
        assertEquals(2, source.keys.size)
        assertEquals(1, source.keys.toSet().size, "the request after a step-up repeats the same key (D-122)")
    }

    @Test
    fun aThrowShowsAProblemAndFreesTheButton() = runBlocking {
        val source = Fake()
        source.checkouts += { error("boom") }
        val pay = model(source)
        pay.pay("i1") { }
        assertEquals(CheckoutFlow.State.Refused("i1", CheckoutFlow.Problem.Error(ApiError.Unexpected)), pay.state.value.outcome)
        assertFalse(pay.state.value.inFlight)
        assertEquals(listOf<ApiError>(ApiError.Unexpected), errors)
    }

    @Test
    fun signOutDropsEverything() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        val pay = model(source)
        pay.pay("i1") { }
        pay.clear()
        assertTrue(pay.state.value.open.isEmpty())
        assertEquals(CheckoutFlow.State.Idle, pay.state.value.outcome)
    }

    @Test
    fun leavingTheScreenDropsThePromptAndKeepsAStartedCheckout() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        source.checkouts += { ApiResult.Failed(ApiError.StepUpRequired) }
        val pay = model(source)
        pay.pay("i1") { }
        pay.dismiss()
        pay.pay("i2") { }
        assertTrue(pay.state.value.outcome is CheckoutFlow.State.StepUp)
        pay.leave()
        assertEquals(CheckoutFlow.State.Idle, pay.state.value.outcome)
        assertEquals(setOf("i1"), pay.state.value.open)
        pay.confirmStepUp("123456") { }
        assertEquals(2, source.keys.size, "nothing is sent from a prompt already left")
    }

    @Test
    fun comingBackFromTheAuthenticatorKeepsTheStepUpPrompt() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        source.checkouts += { ApiResult.Failed(ApiError.StepUpRequired) }
        val pay = model(source)
        pay.pay("i1") { }
        pay.dismiss()
        pay.pay("i2") { }
        val prompt = pay.state.value.outcome
        assertTrue(prompt is CheckoutFlow.State.StepUp)
        pay.checkOpen()
        assertEquals(prompt, pay.state.value.outcome, "no status is read and the prompt stays")
    }

    @Test
    fun backIsIgnoredWhileTheCodeIsChecked() = runBlocking {
        val source = Fake()
        val answer = CompletableDeferred<ApiResult<CheckoutStep>>()
        source.checkouts += { ApiResult.Failed(ApiError.StepUpRequired) }
        source.checkouts += { answer.await() }
        val opened = mutableListOf<String>()
        val pay = model(source)
        pay.pay("i1") { opened += it }
        pay.confirmStepUp("123456") { opened += it }
        pay.cancelStepUp()
        pay.pay("i2") { opened += it }
        assertEquals(2, source.keys.size, "nothing new is sent while the request after the step-up is on its way")
        answer.complete(hosted)
        assertEquals(listOf(URL), opened)
        assertFalse(pay.state.value.inFlight)
    }

    @Test
    fun noBrowserShowsAProblemAndKeepsTheCheckoutToCheck() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        val pay = model(source)
        pay.pay("i1") { throw IllegalStateException("no activity") }
        assertEquals(CheckoutFlow.State.Refused("i1", CheckoutFlow.Problem.CannotOpen), pay.state.value.outcome)
        assertEquals(setOf("i1"), pay.state.value.open, "Check payment still reads its result")
        assertFalse(pay.state.value.inFlight)
    }

    @Test
    fun comingBackShowsAPaymentBeforeOneStillPending() = runBlocking {
        val source = Fake()
        source.checkouts += { hosted }
        source.checkouts += { hosted }
        source.statuses += ApiResult.Ok(CheckoutStatus.PAID)
        source.statuses += ApiResult.Ok(CheckoutStatus.PENDING)
        val pay = model(source)
        pay.pay("i1") { }
        pay.pay("i2") { }
        pay.checkOpen()
        assertEquals(CheckoutFlow.State.Paid("i1"), pay.state.value.outcome)
        assertEquals(1, refreshed)
        assertEquals(setOf("i2"), pay.state.value.open)
    }

    private companion object {
        const val URL = "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"
    }
}
