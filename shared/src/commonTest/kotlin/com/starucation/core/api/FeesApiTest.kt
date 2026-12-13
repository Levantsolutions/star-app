package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 4a: the fee list; its request, parsing, errors and gating. Paying is step 4b. */
class FeesApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun fees(t: FakeTransport) = FeesApi(api(t))

    private fun item(
        id: String = "p1", status: String = "PENDING", open: Long = 4500, paid: Long = 0, due: String = "2026-12-08T07:00:00Z",
        receipts: String = "", canPay: Boolean = true,
    ) = """{"id":"$id","invoiceNumber":"INV-$id","description":"Museum trip","amountCents":4500,"currency":"CAD","status":"$status",
        "paidMinor":$paid,"adjustedMinor":0,"openMinor":$open,"netPaidMinor":$paid,"dueDate":"$due","paidAt":null,
        "createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":0,"canPay":$canPay,
        "receipts":[$receipts]}"""

    private fun list(vararg items: String) =
        """{"items":[${items.joinToString(",")}],"summary":{"dueCents":4500,"overdueCents":0,"paidCents":0,"counts":{"PENDING":1}},"currency":"CAD"}"""

    @Test
    fun theRequestHasNoQueryAndNoBody() = runSuspend {
        val t = FakeTransport(ok(list(item())))
        assertTrue(fees(t).fees("tok") is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.GET, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/fees", sent.url)
        assertNull(sent.body)
    }

    @Test
    fun anItemParses() = runSuspend {
        val f = (fees(FakeTransport(ok(list(item())))).fees("tok") as ApiResult.Ok).value.single()
        assertEquals("p1", f.id)
        assertEquals("INV-p1", f.number)
        assertEquals("Museum trip", f.description)
        assertEquals("Child One", f.childName)
        assertEquals(FeeStatus.PENDING, f.status)
        assertEquals(Money(4500, "CAD"), f.open)
        assertEquals(Money(0, "CAD"), f.paid)
        assertEquals("2026-12-08T07:00:00Z", f.dueAt)
        assertTrue(f.receipts.isEmpty())
        assertTrue(f.canPay)
    }

    @Test
    fun receiptsAndEveryStatusParse() = runSuspend {
        val paid = item("p2", "PAID", open = 0, paid = 4500, receipts = """{"id":"r1","number":"R-1"},{"id":"r2","number":"R-2"}""", canPay = false)
        val body = list(paid, item("p3", "OVERDUE"), item("p4", "CANCELLED", open = 0), item("p5", "REFUNDED", open = 0), item("p6", "LATER"))
        val got = (fees(FakeTransport(ok(body))).fees("tok") as ApiResult.Ok).value
        assertEquals(listOf("R-1", "R-2"), got[0].receipts)
        assertEquals(
            listOf(FeeStatus.PAID, FeeStatus.OVERDUE, FeeStatus.CANCELLED, FeeStatus.REFUNDED, FeeStatus.OTHER),
            got.map { it.status },
        )
    }

    @Test
    fun anEmptyListParses() = runSuspend {
        val body = """{"items":[],"summary":{"dueCents":0,"overdueCents":0,"paidCents":0,"counts":{}},"currency":null}"""
        assertEquals(ApiResult.Ok(emptyList()), fees(FakeTransport(ok(body))).fees("tok"))
    }

    @Test
    fun anItemMissingAFieldMakesTheAnswerUnexpected() = runSuspend {
        val broken = item().replace("\"openMinor\":4500,", "")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(list(broken)))).fees("tok"))
        val noReceipts = item().replace(",\n        \"receipts\":[]", "")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), fees(FakeTransport(ok(list(noReceipts)))).fees("tok"))
    }

    @Test
    fun errorsMapAsTheContractSays() = runSuspend {
        suspend fun read(code: Int, body: String = """{"error":"x"}""") = fees(FakeTransport(status(code, body))).fees("tok")
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), read(401))
        assertEquals(ApiResult.Failed(ApiError.NotFound), read(404))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), read(403, """{"error":"x","code":"forbidden"}"""))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), read(422), "a total too large to answer")
    }

    // ---- real mode: gating and what the screen gets ------------------------------------------------

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{$features},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    /** Dates instants as the app does, with the school's zone: 07:00 UTC on 8 December is still 7 December in Vancouver. */
    private fun source(t: FakeTransport, answer: CapabilityAnswer) = PlatformSource(
        api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) },
        schoolDay = { iso, zone -> if (zone == "America/Vancouver" && iso == "2026-12-08T07:00:00Z") CalendarDate(2026, 12, 7) else null },
    )

    @Test
    fun theListNeedsItsFeature() = runSuspend {
        val t = FakeTransport(ok(list(item())))
        val without = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        without.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), without.fees())
        assertTrue(t.sent.isEmpty())
        val unreadable = source(t, answer(""""fees":{"read":false,"write":false}"""))
        unreadable.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), unreadable.fees())
        assertTrue(t.sent.isEmpty())
        val with = source(t, answer(""""fees":{"read":true,"write":false}"""))
        with.capabilities()
        assertTrue(with.fees() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun nothingIsPaidFromTheAppYet() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer(""""fees":{"read":true,"write":true},"fees.checkout":{"read":true,"write":true}"""))
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.checkout("p1"))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theScreenGetsOpenInvoicesFirstDatedInTheSchoolsZone() = runSuspend {
        val paid = item("p2", "PAID", open = 0, paid = 4500, due = "2026-11-01T07:00:00Z", receipts = """{"id":"r1","number":"R-1"},{"id":"r2","number":"R-2"}""")
        val body = list(paid, item("p4", "CANCELLED", open = 0), item("p1"), item("p3", "OVERDUE", due = "2026-11-20T07:00:00Z"))
        val s = source(FakeTransport(ok(body)), answer(""""fees":{"read":true,"write":false}"""))
        s.capabilities()
        val got = (s.fees() as ApiResult.Ok).value
        assertEquals(listOf("p1", "p3", "p4", "p2"), got.map { it.id }, "open first, then by due day, undated last within each group")
        val open = got[0]
        assertEquals(CalendarDate(2026, 12, 7), open.due)
        assertEquals("Museum trip", open.title)
        assertEquals("Child One", open.childName)
        assertEquals("INV-p1", open.number)
        assertEquals(Money(4500, "CAD"), open.amount)
        assertTrue(open.open)
        assertFalse(open.canPay, "the platform says it can be paid, but paying is not wired yet")
        assertNull(open.receipt)
        val settled = got[3]
        assertTrue(settled.paid)
        assertEquals("R-2", settled.receipt?.reference, "the latest receipt")
        assertEquals(Money(4500, "CAD"), settled.receipt?.amount)
        val cancelled = got[2]
        assertEquals(FeeStatus.CANCELLED, cancelled.status)
        assertFalse(cancelled.open)
        assertFalse(cancelled.paid)
        assertNull(cancelled.receipt)
    }
}
