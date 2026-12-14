package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Wiring step 4b: the card checkout and its result; the requests, the checks on each answer, errors and gating. */
class FeesCheckoutTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun fees(t: FakeTransport) = FeesApi(api(t))

    private fun started(ref: String = REF, url: String = URL, provider: String = "STRIPE") =
        """{"ref":"$ref","url":"$url","provider":"$provider","instructions":null}"""

    private fun result(status: String, ref: String = REF, paymentId: String = "p1") =
        """{"ref":"$ref","status":"$status","paymentId":"$paymentId"}"""

    @Test
    fun theCheckoutSendsTheExactBodyWithTheKeyInItsHeaderOnly() = runSuspend {
        val t = FakeTransport(ok(started()))
        val got = fees(t).checkout("tok", "p1", KEY)
        assertEquals(ApiResult.Ok(CheckoutStep.Hosted(REF, URL)), got)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/fees/checkout", sent.url)
        assertEquals("""{"paymentId":"p1","provider":"STRIPE"}""", sent.body)
        assertEquals(KEY, sent.headers["Idempotency-Key"])
        assertFalse(KEY in sent.url)
        assertFalse(KEY in sent.toString())
    }

    @Test
    fun aKeyOutsideTheContractIsNeverSent() = runSuspend {
        assertTrue(MobileApi.isIdempotencyKey(KEY))
        for (bad in listOf("short", "a".repeat(65), "has space in it 123", "slash/slash/slash/1", "dots.dots.dots.dots")) {
            assertFalse(MobileApi.isIdempotencyKey(bad), bad)
            val t = FakeTransport(ok(started()))
            assertFailsWith<IllegalStateException> { fees(t).checkout("tok", "p1", bad) }
            assertTrue(t.sent.isEmpty())
        }
    }

    @Test
    fun aPostIsNeverRepeatedOnItsOwn() = runSuspend {
        val offline = FakeTransport(NetworkUnavailable())
        assertEquals(ApiResult.Failed(ApiError.Offline), fees(offline).checkout("tok", "p1", KEY))
        assertEquals(1, offline.sent.size)
        val busy = FakeTransport(status(503, """{"error":"x","code":"checkout_failed"}"""))
        assertEquals(ApiResult.Failed(ApiError.Server(503)), fees(busy).checkout("tok", "p1", KEY))
        assertEquals(1, busy.sent.size)
        val limited = FakeTransport(status(429, headers = mapOf("Retry-After" to "2")))
        assertEquals(ApiResult.Failed(ApiError.TooManyRequests(2)), fees(limited).checkout("tok", "p1", KEY))
        assertEquals(1, limited.sent.size)
    }

    @Test
    fun thePaymentResultIsNeverRepeatedOnItsOwnEither() = runSuspend {
        val limited = FakeTransport(status(429, headers = mapOf("Retry-After" to "2")))
        assertEquals(ApiResult.Failed(ApiError.TooManyRequests(2)), fees(limited).checkoutStatus("tok", REF, "p1"))
        assertEquals(1, limited.sent.size, "429 says try again shortly, with no wait and retry")
        val busy = FakeTransport(status(503))
        assertEquals(ApiResult.Failed(ApiError.Server(503)), fees(busy).checkoutStatus("tok", REF, "p1"))
        assertEquals(1, busy.sent.size)
        val offline = FakeTransport(NetworkUnavailable())
        assertEquals(ApiResult.Failed(ApiError.Offline), fees(offline).checkoutStatus("tok", REF, "p1"))
        assertEquals(1, offline.sent.size)
    }

    @Test
    fun onlyStripesOwnCheckoutPageIsAccepted() = runSuspend {
        val refused = listOf(
            "http://checkout.stripe.com/c/pay/cs_1",
            "https://checkout.stripe.com.evil.example/c/pay/cs_1",
            "https://evil.example/checkout.stripe.com/",
            "https://checkout.stripe.com@evil.example/",
            "https://user@checkout.stripe.com/c/pay/cs_1",
            "https://checkout.stripe.com:8443/c/pay/cs_1",
            "https://CHECKOUT.stripe.com/c/pay/cs_1",
            "HTTPS://checkout.stripe.com/c/pay/cs_1",
            "https://checkout.stripe.com",
            "https://pay.stripe.com/c/pay/cs_1",
            "https://checkout.stripe.com/c/pay/cs 1",
            "https://checkout.stripe.com/\\\\evil.example",
            "https://checkout.stripe.com/c/pay/cs_1\\n",
            "javascript:alert(1)",
            "intent://checkout.stripe.com/#Intent;end",
            "",
        )
        for (url in refused) {
            assertFalse(FeesApi.isCardCheckoutUrl(url.replace("\\n", "\n")), url)
            assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(started(url = url)))).checkout("tok", "p1", KEY), url)
        }
        assertFalse(FeesApi.isCardCheckoutUrl(URL + "x".repeat(2048)), "too long")
        assertTrue(FeesApi.isCardCheckoutUrl("https://checkout.stripe.com/c/pay/cs_live_a1#fidkdWxOYHwnPyd1blpxYHZxWjA0"))
    }

    @Test
    fun aMalformedRefOrAnotherProviderOpensNothing() = runSuspend {
        for (ref in listOf("short", REF + "x", "abcdefghij/klmnopqrstu", "abcdefghij klmnopqrstu")) {
            assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(started(ref = ref)))).checkout("tok", "p1", KEY), ref)
        }
        for (provider in listOf("ACH", "WIRE", "stripe", "PAYPAL")) {
            assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(started(provider = provider)))).checkout("tok", "p1", KEY))
        }
        val noUrl = """{"ref":"$REF","provider":"STRIPE","instructions":null}"""
        assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(noUrl))).checkout("tok", "p1", KEY))
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        suspend fun pay(code: Int, body: String) = fees(FakeTransport(status(code, body))).checkout("tok", "p1", KEY)
        assertEquals(ApiResult.Failed(ApiError.StepUpRequired), pay(403, """{"error":"x","code":"step_up_required"}"""))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), pay(403, """{"error":"x","code":"forbidden"}"""))
        for (c in listOf("checkout_in_progress", "checkout_abandoned", "idempotency_key_reused")) {
            assertEquals(ApiResult.Failed(ApiError.Conflict(c)), pay(409, """{"error":"x","code":"$c"}"""))
        }
        assertEquals(ApiResult.Failed(ApiError.Conflict(null)), pay(409, """{"error":"paid"}"""))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), pay(400, """{"error":"x"}"""))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), pay(422, """{"error":"x"}"""))
        assertEquals(ApiResult.Failed(ApiError.NotFound), pay(404, """{"error":"x"}"""))
        assertEquals(ApiResult.Failed(ApiError.Server(502)), pay(502, """{"error":"x","code":"checkout_failed"}"""))
    }

    @Test
    fun theResultIsReadForThatRefAndInvoiceOnly() = runSuspend {
        val t = FakeTransport(ok(result("pending")), ok(result("paid")), ok(result("expired")))
        assertEquals(ApiResult.Ok(CheckoutStatus.PENDING), fees(t).checkoutStatus("tok", REF, "p1"))
        assertEquals(ApiResult.Ok(CheckoutStatus.PAID), fees(t).checkoutStatus("tok", REF, "p1"))
        assertEquals(ApiResult.Ok(CheckoutStatus.EXPIRED), fees(t).checkoutStatus("tok", REF, "p1"))
        assertEquals(HttpMethod.GET, t.sent[0].method)
        assertEquals("https://app.starucation.com/api/v1/mobile/fees/checkout/$REF", t.sent[0].url)
        for (wrong in listOf(result("PAID"), result("succeeded"), result("paid", ref = OTHER_REF), result("paid", paymentId = "p2"))) {
            assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(wrong))).checkoutStatus("tok", REF, "p1"), wrong)
        }
        assertEquals(ApiResult.Failed(ApiError.NotFound), fees(FakeTransport(status(404))).checkoutStatus("tok", REF, "p1"))
        val never = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), fees(never).checkoutStatus("tok", "../fees", "p1"))
        assertTrue(never.sent.isEmpty())
    }

    @Test
    fun printingACheckoutShowsNoRefOrUrl() {
        val text = CheckoutStep.Hosted(REF, URL).toString()
        assertFalse(REF in text)
        assertFalse("stripe" in text)
    }

    // ---- real mode: gating ---------------------------------------------------------------------------

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2","1.5"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) = PlatformSource(
        api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) },
        schoolDay = { _, _ -> CalendarDate(2026, 12, 20) },
    )

    private fun item(id: String, status: String = "PENDING", open: Long = 4500, canPay: Boolean = true) =
        """{"id":"$id","invoiceNumber":"INV-$id","description":"Museum trip","amountCents":4500,"currency":"CAD","status":"$status",
        "paidMinor":0,"adjustedMinor":0,"openMinor":$open,"netPaidMinor":0,"dueDate":"2026-12-20T20:00:00Z","paidAt":null,
        "createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":0,"canPay":$canPay,"receipts":[]}"""

    private fun list(vararg items: String) =
        """{"items":[${items.joinToString(",")}],"summary":{"dueCents":0,"overdueCents":0,"paidCents":0,"counts":{}},"currency":"CAD"}"""

    private val canCheckout = """"fees":{"read":true,"write":false},"fees.checkout":{"read":true,"write":true}"""

    @Test
    fun payIsOfferedOnlyForAnOwedPayableInvoiceWithCheckoutWrite() = runSuspend {
        val body = list(
            item("ok"), item("late", "OVERDUE"), item("hint", canPay = false), item("zero", open = 0),
            item("paid", "PAID", open = 0, canPay = true), item("later", "DISPUTED"), item("cancelled", "CANCELLED", canPay = true),
        )
        val s = source(FakeTransport(ok(body)), answer(canCheckout))
        s.capabilities()
        val payable = (s.fees() as ApiResult.Ok).value.filter { it.canPay }.map { it.id }.toSet()
        assertEquals(setOf("ok", "late"), payable)
        for (features in listOf(""""fees":{"read":true,"write":false}""", """"fees":{"read":true,"write":false},"fees.checkout":{"read":true,"write":false}""")) {
            val without = source(FakeTransport(ok(list(item("ok")))), answer(features))
            without.capabilities()
            assertFalse((without.fees() as ApiResult.Ok).value.single().canPay, features)
        }
    }

    @Test
    fun noCheckoutIsSentWithoutCheckoutWriteAndNoResultReadWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val readOnly = source(t, answer(""""fees":{"read":true,"write":true},"fees.checkout":{"read":true,"write":false}"""))
        readOnly.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.checkout("p1", KEY))
        val none = source(t, answer(""""fees":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.checkout("p1", KEY))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.checkoutStatus(REF, "p1"))
        assertTrue(t.sent.isEmpty())
        val open = FakeTransport(ok(started()), ok(result("paid")))
        val s = source(open, answer(canCheckout))
        s.capabilities()
        assertTrue(s.checkout("p1", KEY) is ApiResult.Ok)
        assertEquals(ApiResult.Ok(CheckoutStatus.PAID), s.checkoutStatus(REF, "p1"))
        assertEquals(2, open.sent.size)
    }

    companion object {
        const val KEY = "Zk3_q-9TnVw2LbXy0aRc4dEf"
        const val REF = "AbCdEfGhIjKlMnOpQr_-12"
        const val OTHER_REF = "zzzzzzzzzzzzzzzzzzzzzz"
        const val URL = "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"
    }
}
