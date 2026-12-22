package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 7c: event fee reviews; listed fields only, exact bodies, note rules, refusals, step-up and gating. */
class FeeReviewsApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun reviews(t: FakeTransport) = FeeReviewsApi(api(t))
    private val listUrl = "https://app.starucation.com/api/v1/mobile/events/fee-reviews"
    private val reviewUrl = "https://app.starucation.com/api/v1/mobile/events/e1/fee/review"
    private val done = """{"review":{"id":"r1","decision":"approve"}}"""
    private val rejected = """{"review":{"id":"r1","decision":"reject"}}"""
    private val stepUp = status(403, """{"error":"x","code":"step_up_required"}""")

    private fun event(id: String = "e1", fee: String = FEE, extra: String = "") =
        """{"id":"$id","title":"Science fair trip","place":"City museum","startsAt":"2026-12-18T16:00:00Z",
        "endsAt":"2026-12-18T22:00:00Z","audience":"CLASS","className":"Grade 5A","groupName":null,"capacity":40,"fee":$fee$extra}"""

    private fun list(vararg items: String, truncated: Boolean = false) =
        """{"events":[${items.joinToString(",")}],"truncated":$truncated}"""

    @Test
    fun theListParsesExactlyTheListedFields() = runSuspend {
        val t = FakeTransport(ok(list(event())))
        val l = (reviews(t).list("tok") as ApiResult.Ok).value
        assertEquals(listUrl, t.sent.single().url)
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertFalse(l.truncated)
        val e = l.events.single()
        assertEquals("e1", e.id)
        assertEquals("Science fair trip", e.title)
        assertEquals("City museum", e.place)
        assertEquals("2026-12-18T16:00:00Z", e.startsAt)
        assertEquals("CLASS", e.audience)
        assertEquals("Grade 5A", e.className)
        assertNull(e.groupName)
        assertEquals(40, e.capacity)
        assertEquals(1500L, e.fee.amountMinor)
        assertEquals(2500L, e.fee.proposedMinor)
        assertEquals("CAD", e.fee.currency)
        assertEquals("2026-12-11", e.fee.dueOn)
        assertEquals(Money(1500, "CAD"), e.fee.inForce)
        assertEquals(Money(2500, "CAD"), e.fee.proposed)
        assertFalse(e.fee.held)
        listOf(l.toString(), e.toString(), e.fee.toString()).forEach { s ->
            listOf("Science", "museum", "Grade", "1500", "2500").forEach { assertFalse(it in s, "no $it in $s") }
        }
        assertEquals("FeeReviews(1 events, truncated=false)", l.toString())
        assertEquals("FeeReviewEvent(id=e1, held=false)", e.toString())
    }

    @Test
    fun unknownFieldsAreIgnoredAndTruncatedIsKept() = runSuspend {
        val extra = event(extra = ""","counts":{"going":3},"children":[{"name":"Child One"}],"description":"x"""")
        val l = (reviews(FakeTransport(ok(list(extra, event("e2"), event("e1"), truncated = true)))).list("tok") as ApiResult.Ok).value
        assertTrue(l.truncated)
        assertEquals(listOf("e1", "e2"), l.events.map { it.id }, "a repeated id shows once")
    }

    @Test
    fun aNewEventHasNoAmountInForceAndIsHeld() = runSuspend {
        val fresh = """{"amountMinor":null,"currency":"CAD","dueOn":null,"proposedMinor":1000,"held":true}"""
        val e = (reviews(FakeTransport(ok(list(event(fee = fresh))))).list("tok") as ApiResult.Ok).value.events.single()
        assertNull(e.fee.amountMinor)
        assertNull(e.fee.inForce)
        assertNull(e.fee.dueOn)
        assertEquals(Money(1000, "CAD"), e.fee.proposed)
        assertTrue(e.fee.held)
        val bare = """{"amountMinor":null,"currency":null,"dueOn":null,"proposedMinor":null,"held":false}"""
        val b = (reviews(FakeTransport(ok(list(event(fee = bare).replace("\"capacity\":40", "\"capacity\":null"))))).list("tok") as ApiResult.Ok)
            .value.events.single()
        assertNull(b.fee.proposed)
        assertNull(b.capacity)
        val odd = """{"amountMinor":100,"currency":"cad","dueOn":null,"proposedMinor":200,"held":false}"""
        val o = (reviews(FakeTransport(ok(list(event(fee = odd))))).list("tok") as ApiResult.Ok).value.events.single()
        assertNull(o.fee.proposed, "a currency code the app cannot show leaves the amount out, never guessed")
    }

    @Test
    fun aBrokenEventIsUnexpected() = runSuspend {
        listOf(
            event().replace("\"title\":\"Science fair trip\",", ""),
            event().replace("\"capacity\":40", "\"capacity\":\"40\""),
            event().replace("\"held\":false", "\"held\":null"),
            event().replace("\"amountMinor\":1500", "\"amountMinor\":15.5"),
            event(fee = "null"),
        ).forEach { broken ->
            assertEquals(ApiResult.Failed(ApiError.Unexpected), reviews(FakeTransport(ok(list(broken)))).list("tok"))
        }
        assertEquals(ApiResult.Failed(ApiError.Unexpected), reviews(FakeTransport(ok("""{"events":[]}"""))).list("tok"))
    }

    @Test
    fun aReviewSendsExactlyTheContractBodyOnce() = runSuspend {
        val t = FakeTransport(ok(done))
        assertEquals(ApiResult.Ok(FeeDecision.APPROVE), reviews(t).review("tok", "e1", FeeDecision.APPROVE, null))
        assertEquals(HttpMethod.POST, t.sent.single().method)
        assertEquals(reviewUrl, t.sent.single().url)
        assertEquals("""{"decision":"approve"}""", t.sent.single().body, "no note when there is none")
        assertNull(t.sent.single().headers.entries.firstOrNull { it.key.equals("Idempotency-Key", ignoreCase = true) })
        val blank = FakeTransport(ok(done))
        reviews(blank).review("tok", "e1", FeeDecision.APPROVE, "   ")
        assertEquals("""{"decision":"approve"}""", blank.sent.single().body, "an empty note is left out")
        val noted = FakeTransport(ok(rejected))
        assertEquals(ApiResult.Ok(FeeDecision.REJECT), reviews(noted).review("tok", "e1", FeeDecision.REJECT, "  Too high for a trip  "))
        assertEquals("""{"decision":"reject","note":"Too high for a trip"}""", noted.sent.single().body)
        val t3 = FakeTransport(status(503), status(503))
        reviews(t3).review("tok", "e1", FeeDecision.APPROVE, null)
        assertEquals(1, t3.sent.size, "never sent again by itself")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), reviews(FakeTransport(ok("""{"review":{"id":"r1","decision":"maybe"}}"""))).review("tok", "e1", FeeDecision.APPROVE, null))
    }

    @Test
    fun noteRulesFollowTheContract() = runSuspend {
        assertTrue(FeeDecision.noteFits(FeeDecision.APPROVE, null))
        assertTrue(FeeDecision.noteFits(FeeDecision.APPROVE, ""))
        assertTrue(FeeDecision.noteFits(FeeDecision.APPROVE, " " + "a".repeat(300) + " "), "trimmed before counting")
        assertFalse(FeeDecision.noteFits(FeeDecision.APPROVE, "a".repeat(301)))
        assertFalse(FeeDecision.noteFits(FeeDecision.REJECT, null))
        assertFalse(FeeDecision.noteFits(FeeDecision.REJECT, " a "))
        assertTrue(FeeDecision.noteFits(FeeDecision.REJECT, "ab"))
        assertTrue(FeeDecision.noteFits(FeeDecision.REJECT, "a".repeat(300)))
        assertFalse(FeeDecision.noteFits(FeeDecision.REJECT, "a".repeat(301)))
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), reviews(t).review("tok", "e1", FeeDecision.REJECT, " x "))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), reviews(t).review("tok", "e1", FeeDecision.APPROVE, "a".repeat(301)))
        assertTrue(t.sent.isEmpty(), "a note outside the rules is never sent")
    }

    @Test
    fun anIdTheAppWouldNotSendIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), reviews(t).review("tok", "a b", FeeDecision.APPROVE, null))
        assertEquals(ApiResult.Failed(ApiError.NotFound), reviews(t).review("tok", "../x", FeeDecision.APPROVE, null))
        assertEquals(ApiResult.Failed(ApiError.NotFound), reviews(t).review("tok", "a".repeat(65), FeeDecision.APPROVE, null))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        val cases = listOf(
            stepUp to ApiError.StepUpRequired,
            status(403) to ApiError.Forbidden(null),
            status(404) to ApiError.NotFound,
            status(409) to ApiError.Conflict(null),
            status(400) to ApiError.Invalid(null),
            status(429, headers = mapOf("Retry-After" to "120")) to ApiError.TooManyRequests(120),
        )
        cases.forEach { (answer, error) ->
            assertEquals(ApiResult.Failed(error), reviews(FakeTransport(answer)).review("tok", "e1", FeeDecision.APPROVE, null))
        }
        assertEquals(ApiResult.Failed(ApiError.Forbidden(null)), reviews(FakeTransport(status(403))).list("tok"))
    }

    @Test
    fun aStepUpSendsTheSameReviewOnceMoreAndNeverLoops() = runSuspend {
        val t = FakeTransport(stepUp, ok(rejected))
        val flow = StepUpFlow<String, FeeDecision>({ reviews(t).review("tok", "e1", FeeDecision.REJECT, it) }, { StepUpAnswer.Confirmed(false, "x") })
        assertEquals(StepUpFlow.State.StepUp(), flow.start("Too high"))
        assertEquals(StepUpFlow.State.Done(FeeDecision.REJECT), flow.confirmStepUp("123456"))
        assertEquals(2, t.sent.size)
        assertEquals(t.sent[0].body, t.sent[1].body, "the same request, sent exactly once more")
        val again = FakeTransport(stepUp, stepUp)
        val looped = StepUpFlow<String, FeeDecision>({ reviews(again).review("tok", "e1", FeeDecision.APPROVE, null) }, { StepUpAnswer.Confirmed(false, "x") })
        looped.start("")
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.StepUpNotAccepted), looped.confirmStepUp("123456"))
        assertEquals(2, again.sent.size, "no loop")
        val gone = StepUpFlow<String, FeeDecision>({ reviews(FakeTransport(status(404))).review("tok", "e1", FeeDecision.APPROVE, null) }, { StepUpAnswer.WrongCode })
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.Gone), gone.start(""))
        val changed = StepUpFlow<String, FeeDecision>({ reviews(FakeTransport(status(409))).review("tok", "e1", FeeDecision.APPROVE, null) }, { StepUpAnswer.WrongCode })
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.Changed), changed.start(""))
    }

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.3"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"PRINCIPAL",
        "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]},
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}""",
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun reviewsNeedEventsFeesAndWritesNeedWriting() = runSuspend {
        val t = FakeTransport(ok(list()))
        val none = source(t, answer(""""approvals":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.feeReviews())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.reviewFee("e1", FeeDecision.APPROVE, null))
        val reader = source(t, answer(""""events.fees":{"read":true,"write":false}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.reviewFee("e1", FeeDecision.APPROVE, null))
        assertTrue(t.sent.isEmpty())
        assertTrue(reader.feeReviews() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
        val writer = source(t, answer(""""events.fees":{"read":true,"write":true}"""))
        writer.capabilities()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), writer.reviewFee("e1", FeeDecision.REJECT, null))
        assertEquals(1, t.sent.size, "a reject without a note is never sent")
    }

    @Test
    fun onlyPrincipalsSeeTheSectionAndTheKeyOpensTheApprovalsArea() {
        assertTrue(StaffGates.mayReadFees(Role.PRINCIPAL, true))
        assertTrue(StaffGates.mayReadFees(Role.VICE_PRINCIPAL, true))
        listOf(Role.STAFF, Role.BOARD, Role.TEACHER, Role.GUARDIAN, Role.STUDENT, null).forEach { assertFalse(StaffGates.mayReadFees(it, true)) }
        assertFalse(StaffGates.mayReadFees(Role.PRINCIPAL, false))
        assertTrue(PlatformFeatures.EVENTS_FEES in PlatformFeatures.WIRED)
        val fees = CapabilityEngine(answer(""""events.fees":{"read":true,"write":true}"""))
        assertTrue(fees.isVisible(Module.APPROVALS), "a principal with only events.fees still reaches the approvals screen")
        assertTrue(fees.hasFeature(PlatformFeatures.EVENTS_FEES, Module.APPROVALS))
        assertFalse(fees.hasFeature(PlatformFeatures.APPROVALS, Module.APPROVALS), "the family notices stay closed without approvals")
        val paused = CapabilityEngine(answer(""""events.fees":{"read":true,"write":true}"""), com.starucation.core.capability.KillSwitches.of(Module.APPROVALS))
        assertFalse(paused.hasFeature(PlatformFeatures.EVENTS_FEES, Module.APPROVALS), "the kill switch still closes it")
        assertFalse(CapabilityEngine(answer("")).isVisible(Module.APPROVALS))
    }
}

private const val FEE = """{"amountMinor":1500,"currency":"CAD","dueOn":"2026-12-11","proposedMinor":2500,"held":false}"""
