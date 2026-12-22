package com.starucation.core.fees

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.FeesData
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
import com.starucation.core.fees.CheckoutFlow.Problem
import com.starucation.core.fees.CheckoutFlow.State
import com.starucation.core.model.Money
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Wiring step 4b: the payment attempt, its key, the step-up and reading the result. */
class CheckoutFlowTest {

    /** Answers queued per call; records the key of every checkout sent and every result read. */
    private class Fees : FeesData {
        val checkouts = ArrayDeque<ApiResult<CheckoutStep>>()
        val results = ArrayDeque<ApiResult<CheckoutStatus>>()
        val keys = mutableListOf<String>()
        val reads = mutableListOf<Pair<String, String>>()

        override suspend fun fees(): ApiResult<List<Invoice>> = ApiResult.Ok(emptyList())
        override suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep> {
            keys += idempotencyKey
            return checkouts.removeFirst()
        }
        override suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus> {
            reads += ref to invoiceId
            return results.removeFirst()
        }
    }

    private val stepUps = ArrayDeque<StepUpAnswer>()
    private var counter = 0
    private fun flow(fees: Fees) = CheckoutFlow(fees, stepUp = { stepUps.removeFirst() }, newKey = { "attempt-key-${++counter}-padding" })

    private fun hosted(ref: String = REF) = ApiResult.Ok(CheckoutStep.Hosted(ref, URL))
    private fun failed(error: ApiError) = ApiResult.Failed(error)
    private val confirmed = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-07T10:05:00Z")

    @Test
    fun aStartedCheckoutOpensTheProvidersPage() = runSuspend {
        val fees = Fees().apply { checkouts += hosted() }
        val f = flow(fees)
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertTrue(f.hasCheckout("p1"))
        assertEquals(listOf("p1"), f.openCheckouts())
    }

    @Test
    fun theKeyIsReusedOnlyWhileTheSameAttemptIsInProgressOrUnanswered() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.Conflict("checkout_in_progress"))
            checkouts += failed(ApiError.Offline)
            checkouts += failed(ApiError.ServiceUnreachable)
            checkouts += failed(ApiError.Server(500))
            checkouts += hosted()
        }
        val f = flow(fees)
        assertEquals(State.Refused("p1", Problem.StillPreparing), f.pay("p1"))
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Offline)), f.pay("p1"))
        assertEquals(State.Refused("p1", Problem.Error(ApiError.ServiceUnreachable)), f.pay("p1"))
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Server(500))), f.pay("p1"))
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(1, fees.keys.toSet().size, "the same attempt: the same key")
    }

    @Test
    fun aSecondServerErrorEndsTheAttemptSoTheInvoiceIsNotStuck() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.Server(500))
            checkouts += failed(ApiError.Server(504))
            checkouts += hosted()
        }
        val f = flow(fees)
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Server(500))), f.pay("p1"))
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Server(504))), f.pay("p1"))
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(fees.keys[0], fees.keys[1], "one resend with the same key")
        assertTrue(fees.keys[2] != fees.keys[1], "then a new attempt")
    }

    @Test
    fun leavingTheScreenDropsUnansweredKeysAndThePromptButKeepsAStartedCheckout() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.Offline)
            checkouts += hosted()
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += hosted()
        }
        val f = flow(fees)
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Offline)), f.pay("p1"))
        assertEquals(State.Open("p2", URL), f.pay("p2"))
        assertEquals(State.StepUp("p3"), f.pay("p3"))
        f.leave()
        assertEquals(listOf("p2"), f.openCheckouts(), "the started checkout stays to check")
        assertEquals(State.Idle, f.confirmStepUp("123456"), "the prompt is gone")
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(4, fees.keys.size)
        assertTrue(fees.keys[3] != fees.keys[0], "the unanswered key was dropped: a new one")
    }

    @Test
    fun theKeyIsNeverSentAgainOnceTheCheckoutStarted() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += ApiResult.Ok(CheckoutStatus.PENDING)
            results += ApiResult.Ok(CheckoutStatus.EXPIRED)
            checkouts += hosted()
        }
        val f = flow(fees)
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(State.Open("p1", URL), f.pay("p1"), "pending: the same page, nothing sent")
        assertEquals(1, fees.keys.size)
        assertEquals(State.Open("p1", URL), f.pay("p1"), "expired: a new attempt")
        assertEquals(2, fees.keys.toSet().size)
    }

    @Test
    fun everyOtherAnswerEndsTheAttemptSoTheNextTapHasANewKey() = runSuspend {
        val ending = listOf(
            failed(ApiError.Conflict("checkout_abandoned")) to State.Refused("p1", Problem.Error(ApiError.Conflict("checkout_abandoned")), true),
            failed(ApiError.Conflict("idempotency_key_reused")) to
                State.Refused("p1", Problem.Error(ApiError.Conflict("idempotency_key_reused")), true),
            failed(ApiError.Server(502)) to State.Refused("p1", Problem.Error(ApiError.Server(502))),
            failed(ApiError.Server(503)) to State.Refused("p1", Problem.Error(ApiError.Server(503))),
            failed(ApiError.TooManyRequests(30)) to State.Refused("p1", Problem.TryShortly),
            failed(ApiError.Conflict(null)) to State.Refused("p1", Problem.NotPayable, refresh = true),
            failed(ApiError.Invalid(null)) to State.Refused("p1", Problem.NotPayable, refresh = true),
            failed(ApiError.NotFound) to State.Refused("p1", Problem.NotPayable, refresh = true),
            failed(ApiError.Unexpected) to State.Refused("p1", Problem.CannotOpen),
        )
        val fees = Fees()
        val f = flow(fees)
        for ((answer, expected) in ending) {
            fees.checkouts += answer
            assertEquals(expected, f.pay("p1"))
            assertFalse(f.hasCheckout("p1"))
        }
        assertEquals(ending.size, fees.keys.toSet().size, "a new key after each: ${fees.keys}")
    }

    @Test
    fun aStepUpSendsTheRequestOnceMoreWithTheSameKeyAndNeverLoops() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += failed(ApiError.StepUpRequired)
        }
        stepUps += StepUpAnswer.WrongCode
        stepUps += confirmed
        val f = flow(fees)
        assertEquals(State.StepUp("p1"), f.pay("p1"))
        assertEquals(State.StepUp("p1", problem = Problem.WrongCode), f.confirmStepUp("000000"))
        assertEquals(State.Refused("p1", Problem.StepUpNotAccepted), f.confirmStepUp("123456"))
        assertEquals(2, fees.keys.size, "no third request")
        assertEquals(fees.keys[0], fees.keys[1], "the same attempt, so the same Idempotency-Key (PLANNED-STEPS, SEC-4)")
        assertEquals(State.Idle, f.confirmStepUp("123456"), "nothing is waiting any more")
        assertEquals(2, fees.keys.size)
    }

    @Test
    fun aConfirmedStepUpOpensTheCheckout() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += hosted()
        }
        stepUps += confirmed
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Open("p1", URL), f.confirmStepUp(" 123456 "))
    }

    @Test
    fun leavingTheStepUpDropsTheKeySoTheNextTapIsANewAttempt() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += failed(ApiError.StepUpRequired)
        }
        val f = flow(fees)
        f.pay("p1")
        f.cancelStepUp()
        f.pay("p1")
        assertEquals(2, fees.keys.size)
        assertTrue(fees.keys[0] != fees.keys[1], "the person started again, so a new attempt")
    }

    @Test
    fun payDuringThePromptNeverHoldsAKeyWithoutItsPrompt() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += failed(ApiError.StepUpRequired)
        }
        stepUps += confirmed
        val f = flow(fees)
        assertEquals(State.StepUp("p1"), f.pay("p1"))
        assertEquals(State.StepUp("p1"), f.pay("p1"), "the same invoice: the prompt again, nothing sent")
        assertEquals(1, fees.keys.size)
        assertEquals(State.StepUp("p2"), f.pay("p2"), "another invoice leaves p1's prompt")
        f.cancelStepUp()
        f.pay("p1")
        assertEquals(3, fees.keys.toSet().size, "p1's next tap is a new attempt with a new key")
    }

    @Test
    fun aCodeCheckThatThrowsDropsTheHeldAttempt() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.StepUpRequired)
            checkouts += failed(ApiError.StepUpRequired)
        }
        val f = CheckoutFlow(fees, stepUp = { error("network stack failed") }, newKey = { "attempt-key-${++counter}-padding" })
        f.pay("p1")
        assertTrue(runCatching { f.confirmStepUp("123456") }.isFailure)
        assertEquals(State.Idle, f.confirmStepUp("123456"), "the prompt is gone")
        f.pay("p1")
        assertTrue(fees.keys[0] != fees.keys[1])
    }

    @Test
    fun leavingTheStepUpOrSigningOutSendsNothingMore() = runSuspend {
        val fees = Fees().apply { checkouts += failed(ApiError.StepUpRequired) }
        stepUps += confirmed
        val f = flow(fees)
        f.pay("p1")
        f.cancelStepUp()
        assertEquals(State.Idle, f.confirmStepUp("123456"))
        assertEquals(1, fees.keys.size)

        val held = Fees().apply { checkouts += hosted() }
        val g = flow(held)
        g.pay("p1")
        g.clear()
        assertFalse(g.hasCheckout("p1"))
        assertEquals(State.Idle, g.readResult("p1"))
        assertTrue(held.reads.isEmpty())
    }

    @Test
    fun noAuthenticatorOrASignOutDuringTheStepUpEndsTheAttempt() = runSuspend {
        val fees = Fees().apply { checkouts += failed(ApiError.StepUpRequired); checkouts += failed(ApiError.StepUpRequired) }
        stepUps += StepUpAnswer.NoAuthenticator
        stepUps += StepUpAnswer.Failed(ApiError.SignInAgain)
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Refused("p1", Problem.NoAuthenticator), f.confirmStepUp("1"))
        f.pay("p1")
        assertEquals(State.Refused("p1", Problem.Error(ApiError.SignInAgain)), f.confirmStepUp("1"))
    }

    @Test
    fun paidComesOnlyFromTheResultSayingPaid() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += ApiResult.Ok(CheckoutStatus.PENDING)
            results += ApiResult.Ok(CheckoutStatus.PAID)
        }
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Pending("p1"), f.readResult("p1"), "back from the browser tab is not paid")
        assertTrue(f.hasCheckout("p1"))
        assertEquals(State.Paid("p1"), f.readResult("p1"))
        assertFalse(f.hasCheckout("p1"))
        assertEquals(listOf(REF to "p1", REF to "p1"), fees.reads)
    }

    @Test
    fun payAgainOnAPendingCheckoutOpensTheSamePageWithoutANewOne() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += ApiResult.Ok(CheckoutStatus.PENDING)
        }
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(1, fees.keys.size, "one checkout per invoice")
    }

    @Test
    fun anExpiredCheckoutIsDroppedAndTheNextPayStartsANewAttempt() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += ApiResult.Ok(CheckoutStatus.EXPIRED)
            checkouts += hosted(OTHER_REF)
            results += ApiResult.Ok(CheckoutStatus.EXPIRED)
        }
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Expired("p1"), f.readResult("p1"))
        assertFalse(f.hasCheckout("p1"))
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(State.Expired("p1"), f.readResult("p1"))
        assertEquals(2, fees.keys.toSet().size)
        assertEquals(listOf(REF to "p1", OTHER_REF to "p1"), fees.reads)
    }

    @Test
    fun aPayTapOnAnExpiredHeldCheckoutStartsANewAttempt() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += ApiResult.Ok(CheckoutStatus.EXPIRED)
            checkouts += hosted(OTHER_REF)
        }
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Open("p1", URL), f.pay("p1"))
        assertEquals(2, fees.keys.toSet().size)
    }

    @Test
    fun readingAMissingResultDropsTheCheckoutAndOtherFailuresKeepIt() = runSuspend {
        val fees = Fees().apply {
            checkouts += hosted()
            results += failed(ApiError.Offline)
            results += failed(ApiError.TooManyRequests(5))
            results += failed(ApiError.NotFound)
        }
        val f = flow(fees)
        f.pay("p1")
        assertEquals(State.Refused("p1", Problem.Error(ApiError.Offline)), f.readResult("p1"))
        assertTrue(f.hasCheckout("p1"))
        assertEquals(State.Refused("p1", Problem.TryShortly), f.readResult("p1"))
        assertTrue(f.hasCheckout("p1"))
        assertEquals(State.Refused("p1", Problem.NotPayable, refresh = true), f.readResult("p1"))
        assertFalse(f.hasCheckout("p1"))
    }

    @Test
    fun eachInvoiceHasItsOwnAttempt() = runSuspend {
        val fees = Fees().apply {
            checkouts += failed(ApiError.Conflict("checkout_in_progress"))
            checkouts += hosted()
            checkouts += hosted(OTHER_REF)
        }
        val f = flow(fees)
        f.pay("p1")
        f.pay("p2")
        f.pay("p1")
        assertEquals(fees.keys[0], fees.keys[2])
        assertTrue(fees.keys[1] != fees.keys[0])
        assertEquals(setOf("p1", "p2"), f.openCheckouts().toSet())
    }

    @Test
    fun aDemoPaymentFinishesAtOnce() = runSuspend {
        val receipt = Receipt("DEMO-P1", Money(4500, "CAD"))
        val fees = Fees().apply { checkouts += ApiResult.Ok(CheckoutStep.Simulated(receipt)) }
        val f = flow(fees)
        assertEquals(State.Simulated("p1", receipt), f.pay("p1"))
        assertFalse(f.hasCheckout("p1"))
    }

    @Test
    fun printingTheOpenStateShowsNoUrl() {
        assertFalse("stripe" in State.Open("p1", URL).toString())
    }

    private companion object {
        const val REF = "AbCdEfGhIjKlMnOpQr_-12"
        const val OTHER_REF = "zzzzzzzzzzzzzzzzzzzzzz"
        const val URL = "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"
    }

    @Test
    fun aStepUpAnswerForAPromptAlreadyLeftShowsNothing() = runSuspend {
        val fees = Fees().apply { checkouts += failed(ApiError.StepUpRequired) }
        lateinit var f: CheckoutFlow
        f = CheckoutFlow(fees, stepUp = { f.cancelStepUp(); StepUpAnswer.WrongCode }, newKey = { "attempt-key-${++counter}-padding" })
        assertEquals(State.StepUp("p1"), f.pay("p1"))
        assertEquals(State.Idle, f.confirmStepUp("123456"), "the prompt was left while the code was checked")
        assertEquals(State.Idle, f.confirmStepUp("123456"), "nothing is waiting any more")
        assertEquals(1, fees.keys.size)
    }
}
