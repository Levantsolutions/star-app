package com.starucation.core.api

import com.starucation.core.data.FeeDecision
import kotlin.test.Test

/** Robustness of the fee, checkout and fee-review answers (F2). Bodies from FeesApiTest, FeesCheckoutTest and FeeReviewsApiTest. */
class ParserFuzzFeesTest {
    private val key = "test-key-0000-0000-0000"
    private val ref = "AbCdEfGhIjKlMnOpQr_-12"
    private val url = "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"

    private val fees = """{"items":[{"id":"p2","invoiceNumber":"INV-p2","description":"Museum trip","amountCents":4500,"currency":"CAD","status":"PAID",
        "paidMinor":4500,"adjustedMinor":0,"openMinor":0,"netPaidMinor":4500,"dueDate":"2026-12-08T07:00:00Z","paidAt":null,
        "createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":0,"canPay":false,
        "receipts":[{"id":"r1","number":"R-1"},{"id":"r2","number":"R-2"}]}],
        "summary":{"dueCents":4500,"overdueCents":0,"paidCents":0,"counts":{"PENDING":1}},"currency":"CAD"}"""

    private val started = """{"ref":"$ref","url":"$url","provider":"STRIPE","instructions":null}"""
    private val result = """{"ref":"$ref","status":"paid","paymentId":"p1"}"""

    private val fee = """{"amountMinor":1500,"currency":"CAD","dueOn":"2026-12-11","proposedMinor":2500,"held":false}"""
    private val reviews = """{"events":[{"id":"e1","title":"Science fair trip","place":"City museum","startsAt":"2026-12-18T16:00:00Z",
        "endsAt":"2026-12-18T22:00:00Z","audience":"CLASS","className":"Grade 5A","groupName":null,"capacity":40,"fee":$fee}],"truncated":false}"""
    private val review = """{"review":{"id":"r1","decision":"reject"}}"""

    @Test fun fees() = fuzz("fees", fees) { FeesApi(it).fees("tok") }

    @Test fun checkout() = fuzz("fees/checkout", started) { FeesApi(it).checkout("tok", "p1", key) }

    @Test fun checkoutStatus() = fuzz("fees/checkout/{ref}", result) { FeesApi(it).checkoutStatus("tok", ref, "p1") }

    @Test fun feeReviews() = fuzz("events/fee-reviews", reviews) { FeeReviewsApi(it).list("tok") }

    @Test fun feeReview() = fuzz("events/{id}/fee/review", review) { FeeReviewsApi(it).review("tok", "e1", FeeDecision.REJECT, "  Too high for a trip  ") }
}
