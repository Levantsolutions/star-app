package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.data.PlatformSource
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 7a: expense claims and receipts; requests, parsing, errors, no repeats and gating. */
class ExpensesApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun expenses(t: FakeTransport) = ExpensesApi(api(t))
    private val day: (String) -> CalendarDate? = { CalendarDate.parse(it.take(10)) }
    private val base = "https://app.starucation.com/api/v1/mobile/expenses"

    private fun claim(id: String = "c1", mine: Boolean = true, status: String = "DRAFT", current: String = "null", extra: String = "") =
        """{"id":"$id","number":7,"title":"Printer paper","description":"For class","amountCents":4599,"currency":"CAD",
        "incurredAt":"2026-12-01T00:00:00Z","status":"$status","adjustmentNote":null,"submittedAt":null,"settledAt":"2026-12-09T00:00:00Z",
        "createdAt":"2026-12-01T10:00:00Z","updatedAt":"2026-12-01T10:00:00Z","receiptsCents":4599,"mine":$mine,
        "claimant":{"name":"Staff One"},"category":{"id":"k1","name":"Supplies","code":"SUP"},
        "receipts":[{"id":"r1","amountCents":4599,"note":null,"createdAt":"2026-12-01T10:00:00Z"}],
        "steps":[{"orderIndex":2,"label":"Principal","status":"PENDING","decidedAt":null,"comment":null,"approver":null},
                 {"orderIndex":1,"label":"Office","status":"APPROVED","decidedAt":"2026-12-02T09:00:00Z","comment":"Fine","approver":{"name":"Office One"}}],
        "currentStep":$current$extra}"""

    private fun list(items: String = claim(), canApprove: Boolean = false) =
        """{"items":[$items],"categories":[{"id":"k1","name":"Supplies","code":"SUP"}],"canApprove":$canApprove,"counts":{"mine":1,"queue":0}}"""

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val newClaim = NewExpenseClaim("  Printer paper ", Money(4599, "CAD"), "k1", CalendarDate(2026, 12, 1), description = " ")

    @Test
    fun theListAsksOnlyForTheScope() = runSuspend {
        val t = FakeTransport(ok(list()), ok(list()))
        assertTrue(expenses(t).list("tok", ExpensesApi.Scope.MINE, "CAD", day) is ApiResult.Ok)
        assertTrue(expenses(t).list("tok", ExpensesApi.Scope.QUEUE, "CAD", day) is ApiResult.Ok)
        assertEquals(listOf("$base?scope=mine", "$base?scope=queue"), t.sent.map { it.url })
        assertTrue(t.sent.all { it.method == HttpMethod.GET && it.body == null })
    }

    @Test
    fun aClaimParsesInMinorUnitsAndOnlyListedFields() = runSuspend {
        val l = (expenses(FakeTransport(ok(list(canApprove = true)))).list("tok", ExpensesApi.Scope.MINE, null, day) as ApiResult.Ok).value
        val c = l.claims.single()
        assertEquals(Money(4599, "CAD"), c.amount)
        assertEquals(Money(4599, "CAD"), c.receiptsAmount)
        assertEquals("CAD", l.currency, "the first claim's currency when the school's is not known")
        assertTrue(l.canApprove)
        assertEquals(1, l.mineCount)
        assertEquals("SUP", l.categories.single().code)
        assertEquals(CalendarDate(2026, 12, 1), c.incurred)
        assertEquals("Supplies", c.category)
        assertEquals("k1", c.categoryId)
        assertEquals(listOf(1, 2), c.steps.map { it.order }, "steps in order")
        assertEquals("Office One", c.steps.first().approver)
        assertTrue(c.editable)
        assertFalse(c.awaitsDecision)
    }

    @Test
    fun aBrokenClaimIsUnexpected() = runSuspend {
        listOf(
            claim().replace("\"CAD\"", "\"cad\""),
            claim().replace("\"DRAFT\"", "\"LOST\""),
            claim().replace("4599,\"currency\"", "-1,\"currency\""),
            claim().replace("\"amountCents\":4599,\"currency\"", "\"amountCents\":45.99,\"currency\""),
        ).forEach { bad ->
            assertEquals(ApiResult.Failed(ApiError.Unexpected), expenses(FakeTransport(ok(list(bad)))).list("tok", ExpensesApi.Scope.MINE, "CAD", day))
        }
    }

    @Test
    fun aBadIdIsNeverSent() = runSuspend {
        val t = FakeTransport()
        val e = expenses(t)
        assertEquals(ApiResult.Failed(ApiError.NotFound), e.claim("tok", "../x", day))
        assertEquals(ApiResult.Failed(ApiError.NotFound), e.submit("tok", "a/b", day))
        assertEquals(ApiResult.Failed(ApiError.NotFound), e.replaceReceipts("tok", "", listOf("r1"), day))
        assertEquals(ApiResult.Failed(ApiError.NotFound), e.decide("tok", "x?y", ClaimDecision.APPROVED, null, day))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aDraftSendsOnlyTheListedFieldsWithoutCurrency() = runSuspend {
        val t = FakeTransport(status(201, """{"claim":${claim()}}"""))
        assertTrue(expenses(t).create("tok", newClaim, listOf("d1", "d2"), day) is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals(base, sent.url)
        assertEquals(
            """{"title":"Printer paper","categoryId":"k1","amountCents":4599,"incurredAt":"2026-12-01","receipts":[{"documentId":"d1"},{"documentId":"d2"}]}""",
            sent.body,
        )
        assertNull(sent.headers["Idempotency-Key"], "the route offers none")
    }

    @Test
    fun replaceSubmitAndDecideHaveTheirRoutesAndBodies() = runSuspend {
        val one = """{"claim":${claim()}}"""
        val t = FakeTransport(ok(one), ok(one), ok(one))
        val e = expenses(t)
        e.replaceReceipts("tok", "c1", listOf("d3"), day)
        e.submit("tok", "c1", day)
        e.decide("tok", "c1", ClaimDecision.REJECTED, "  Wrong receipt ", day)
        assertEquals(listOf(HttpMethod.PATCH, HttpMethod.POST, HttpMethod.POST), t.sent.map { it.method })
        assertEquals(listOf("$base/c1", "$base/c1/submit", "$base/c1/decide"), t.sent.map { it.url })
        assertEquals(listOf("""{"receipts":[{"documentId":"d3"}]}""", "{}", """{"decision":"REJECTED","comment":"Wrong receipt"}"""), t.sent.map { it.body })
    }

    @Test
    fun aReceiptGoesAsOneNeutralFilePartWithItsLength() = runSuspend {
        val t = FakeTransport(status(201, """{"receipt":{"documentId":"d1"}}"""))
        assertEquals(ApiResult.Ok("d1"), expenses(t).uploadReceipt("tok", ReceiptFile(png, ReceiptType.PNG)))
        val sent = t.sent.single()
        assertEquals("$base/receipts", sent.url)
        val bytes = assertNotNull(sent.bytes)
        assertNull(sent.body)
        val type = assertNotNull(sent.headers["Content-Type"])
        assertTrue(type.startsWith("multipart/form-data; boundary=starucation"))
        assertEquals(bytes.size.toString(), sent.headers["Content-Length"])
        val text = bytes.decodeToString()
        assertTrue("name=\"file\"; filename=\"receipt.png\"" in text)
        assertTrue("Content-Type: image/png" in text)
        assertFalse(sent.toString().contains("receipt.png"), "toString leaks")
    }

    @Test
    fun aBadDocumentIdIsUnexpected() = runSuspend {
        val t = FakeTransport(status(201, """{"receipt":{"documentId":"../x"}}"""))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), expenses(t).uploadReceipt("tok", ReceiptFile(png, ReceiptType.PNG)))
    }

    @Test
    fun writesAreNeverRepeatedAndMapAsTheContractSays() = runSuspend {
        suspend fun write(code: Int, body: String = """{"error":"x"}""", call: suspend ExpensesApi.() -> ApiResult<*>): Pair<ApiResult<*>, Int> {
            val t = FakeTransport(status(code, body), status(code, body), status(code, body))
            return expenses(t).call() to t.sent.size
        }
        val submit: suspend ExpensesApi.() -> ApiResult<*> = { submit("tok", "c1", day) }
        val upload: suspend ExpensesApi.() -> ApiResult<*> = { uploadReceipt("tok", ReceiptFile(png, ReceiptType.PNG)) }
        val decide: suspend ExpensesApi.() -> ApiResult<*> = { decide("tok", "c1", ClaimDecision.APPROVED, null, day) }
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, write(422, call = submit))
        assertEquals(ApiResult.Failed(ApiError.Conflict(null)) to 1, write(409, call = submit))
        assertEquals(ApiResult.Failed(ApiError.NotFound) to 1, write(404, call = submit))
        assertEquals(1, write(500, call = submit).second)
        assertEquals(1, write(503, call = upload).second)
        assertEquals(ApiResult.Failed(ApiError.Invalid("too_large")) to 1, write(413, call = upload))
        assertEquals(ApiResult.Failed(ApiError.Invalid("storage_full")) to 1, write(413, """{"error":"x","code":"storage_full"}""", upload))
        assertEquals(ApiResult.Failed(ApiError.StepUpRequired) to 1, write(403, """{"error":"x","code":"step_up_required"}""", decide))
        assertEquals(ApiResult.Failed(ApiError.Forbidden(null)) to 1, write(403, call = decide))
    }

    // ---- gating --------------------------------------------------------------------------------

    private fun answer(features: String, uploads: String = """{"maxBytes":1048576,"maxFiles":3,"types":["image/png","application/pdf"]}""") =
        CapabilityAnswer.parse(
            """{"contract":{"version":1,"steps":["1.3","1.6"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"STAFF",
            "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":$uploads,
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}"""
        )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun claimsNeedTheFeatureAndWritesNeedWriting() = runSuspend {
        val t = FakeTransport(ok(list()))
        val none = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.expenses())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.expenseQueue())
        val reader = source(t, answer(""""expenses":{"read":true,"write":false}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.submitClaim("c1"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.uploadReceipt(ReceiptFile(png, ReceiptType.PNG)))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.decideClaim("c1", ClaimDecision.APPROVED, null))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.createClaim(newClaim, emptyList()))
        assertTrue(t.sent.isEmpty())
        assertTrue(reader.expenses() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun theLimitsFollowTheAnswerAndNothingOutsideThemIsSent() = runSuspend {
        val t = FakeTransport()
        val writer = source(t, answer(""""expenses":{"read":true,"write":true}"""))
        writer.capabilities()
        val limits = writer.receiptLimits()
        assertEquals(1_048_576L, limits.maxBytes)
        assertEquals(ReceiptLimits.CONTRACT_MAX_FILES, limits.maxFiles, "uploads.maxFiles is per request, not per claim")
        assertEquals(setOf(ReceiptType.PNG, ReceiptType.PDF), limits.types)
        val jpeg = byteArrayOf(-1, -40, -1, -38, 0, 2, 0x11, -1, -39)
        assertEquals(ApiResult.Failed(ApiError.Invalid("receipt")), writer.uploadReceipt(ReceiptFile(jpeg, ReceiptType.JPEG)), "not a listed type")
        assertEquals(ApiResult.Failed(ApiError.Invalid("receipt")), writer.uploadReceipt(ReceiptFile(png, ReceiptType.PDF)), "the label is not the bytes")
        val big = png + ByteArray(1_048_576)
        assertEquals(ApiResult.Failed(ApiError.Invalid("receipt")), writer.uploadReceipt(ReceiptFile(big, ReceiptType.PNG)), "too large")
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun printedTypesHoldNoContent() = runSuspend {
        val l = (expenses(FakeTransport(ok(list()))).list("tok", ExpensesApi.Scope.MINE, "CAD", day) as ApiResult.Ok).value
        val printed = listOf(l.toString(), l.claims.single().toString(), l.claims.single().steps.toString(), l.claims.single().receipts.toString(),
            newClaim.toString(), ReceiptFile(png, ReceiptType.PNG).toString())
        listOf("Printer", "Staff One", "Office One", "Fine", "4599", "45.99", "Supplies", "For class").forEach { secret ->
            printed.forEach { assertFalse(secret in it, "$secret in $it") }
        }
        assertEquals(ExpenseStatus.DRAFT, l.claims.single().status)
    }
}
