package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewLeave
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 7b: leave requests and the month; requests, parsing, errors, limits, no repeats and gating. */
class LeaveApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun leave(t: FakeTransport) = LeaveApi(api(t))
    private val day: (String) -> CalendarDate? = { CalendarDate.parse(it.take(10)) }
    private val base = "https://app.starucation.com/api/v1/mobile/leave"

    private fun item(id: String = "l1", status: String = "PENDING", days: String = "3", extra: String = "") =
        """{"id":"$id","type":"ANNUAL","startDate":"2026-12-16","endDate":"2026-12-18","days":$days,"reason":"Family visit",
        "status":"$status","decidedAt":null,"comment":null,"createdAt":"2026-12-10T10:00:00Z","canDecide":true,"canCancel":false,
        "employee":{"name":"Staff One","department":"Office"},"decidedBy":null$extra}"""

    private fun list(vararg items: String) = """{"items":[${items.joinToString(",")}]}"""

    private val month = """{"month":"2026-12","from":"2026-12-01","to":"2026-12-31","scope":"team",
        "days":[{"date":"2026-12-05","weekend":true},{"date":"2026-12-07","weekend":false}],
        "entries":[{"id":"l1","name":"Staff One","department":null,"type":"SICK","status":"APPROVED","startDate":"2026-12-07",
        "endDate":"2026-12-08","days":1.5},{"id":"l2","name":"Staff Two","department":"Office","type":"NEW_KIND","status":"PENDING",
        "startDate":"2026-12-09","endDate":"2026-12-09","days":1}]}"""

    @Test
    fun theListAsksOnlyForTheScopeAndNeverForAll() = runSuspend {
        val t = FakeTransport(ok(list(item())), ok(list()))
        assertTrue(leave(t).list("tok", LeaveApi.Scope.MINE, day) is ApiResult.Ok)
        assertTrue(leave(t).list("tok", LeaveApi.Scope.TEAM, day) is ApiResult.Ok)
        assertEquals(listOf("$base?scope=mine", "$base?scope=team"), t.sent.map { it.url })
        assertTrue(t.sent.all { it.method == HttpMethod.GET && it.body == null })
        assertEquals(listOf("MINE", "TEAM"), LeaveApi.Scope.entries.map { it.name }, "no scope=all")
    }

    @Test
    fun aRequestParsesTheListedFieldsOnly() = runSuspend {
        val r = (leave(FakeTransport(ok(list(item(days = "2.5"))))).list("tok", LeaveApi.Scope.MINE, day) as ApiResult.Ok).value.single()
        assertEquals(LeaveType.ANNUAL, r.type)
        assertEquals(CalendarDate(2026, 12, 16), r.start)
        assertEquals(CalendarDate(2026, 12, 18), r.end)
        assertEquals(25, r.daysTenths, "a half day stays exact, as tenths")
        assertEquals(LeaveStatus.PENDING, r.status)
        assertEquals(CalendarDate(2026, 12, 10), r.created)
        assertNull(r.decided)
        assertTrue(r.canDecide)
        assertFalse(r.canCancel)
        assertEquals("Staff One", r.employee)
        assertEquals("Office", r.department)
        assertNull(r.decidedBy)
        assertEquals("LeaveRequest(id=l1, type=ANNUAL, status=PENDING, days=25/10)", r.toString(), "ids and counts only")
    }

    @Test
    fun aBrokenRequestIsUnexpected() = runSuspend {
        listOf(
            item().replace("\"ANNUAL\"", "\"HOLIDAY\""),
            item(status = "DONE"),
            item(days = "-1"),
            item(days = "\"3\""),
            item().replace("\"startDate\":\"2026-12-16\"", "\"startDate\":\"2026-12-19\""),
            item().replace("\"2026-12-16\"", "\"16/12/2026\""),
            item().replace("\"canDecide\":true,", ""),
            item().replace("\"employee\":{\"name\":\"Staff One\",\"department\":\"Office\"}", "\"employee\":null"),
        ).forEach { broken ->
            assertEquals(ApiResult.Failed(ApiError.Unexpected), leave(FakeTransport(ok(list(broken)))).list("tok", LeaveApi.Scope.MINE, day))
        }
    }

    @Test
    fun theMonthParsesAndKeepsUnknownWordsAsUnknown() = runSuspend {
        val t = FakeTransport(ok(month))
        val c = (leave(t).calendar("tok", 2026, 12) as ApiResult.Ok).value
        assertEquals("$base/calendar?month=2026-12", t.sent.single().url)
        assertEquals(2026 to 12, c.year to c.month)
        assertFalse(c.wholeSchool)
        assertEquals(listOf(true, false), c.days.map { it.weekend })
        assertEquals(15, c.entries.first().daysTenths)
        assertNull(c.entries.last().type, "a type this app does not know shows as other, never fails the month")
        assertEquals("LeaveCalendar(2026-12, 2 days, 2 entries)", c.toString())
        listOf(month.replace("\"team\"", "\"everyone\""), month.replace("\"2026-12\",\"from\"", "\"2026-13\",\"from\"")).forEach {
            assertEquals(ApiResult.Failed(ApiError.Unexpected), leave(FakeTransport(ok(it))).calendar("tok", 2026, 12))
        }
    }

    @Test
    fun aNewRequestSendsExactlyTheContractBody() = runSuspend {
        val t = FakeTransport(created("""{"item":${item()}}"""))
        val r = leave(t).create("tok", NewLeave(LeaveType.SICK, CalendarDate(2026, 12, 16), CalendarDate(2026, 12, 18), "  Unwell  "), day)
        assertTrue(r is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals(base, sent.url)
        assertEquals("""{"type":"SICK","startDate":"2026-12-16","endDate":"2026-12-18","reason":"Unwell"}""", sent.body)
        val t2 = FakeTransport(created("""{"item":${item()}}"""))
        leave(t2).create("tok", NewLeave(LeaveType.ANNUAL, CalendarDate(2026, 12, 16), CalendarDate(2026, 12, 16), " "), day)
        assertEquals("""{"type":"ANNUAL","startDate":"2026-12-16","endDate":"2026-12-16"}""", t2.sent.single().body, "no empty reason")
    }

    @Test
    fun aNewRequestIsCheckedBeforeSending() {
        val d = CalendarDate(2026, 12, 16)
        assertEquals(NewLeave.Problem.DATES, NewLeave(LeaveType.ANNUAL, d, CalendarDate(2026, 12, 15)).problem())
        assertEquals(NewLeave.Problem.REASON, NewLeave(LeaveType.ANNUAL, d, d, "x".repeat(1001)).problem())
        assertNull(NewLeave(LeaveType.ANNUAL, d, d, " " + "x".repeat(1000) + " ").problem(), "1000 after trimming fits")
        assertEquals("NewLeave(type=ANNUAL)", NewLeave(LeaveType.ANNUAL, d, d, "Private").toString())
    }

    @Test
    fun anActionSendsExactlyTheContractBodyAndIsNeverRepeated() = runSuspend {
        val t = FakeTransport(ok("""{"item":${item(status = "APPROVED")}}"""))
        assertTrue(leave(t).act("tok", "l1", LeaveAction.APPROVE, "  Fine ", day) is ApiResult.Ok)
        assertEquals(HttpMethod.PATCH, t.sent.single().method)
        assertEquals(base, t.sent.single().url)
        assertEquals("""{"id":"l1","action":"approve","comment":"Fine"}""", t.sent.single().body)
        val t2 = FakeTransport(ok("""{"item":${item(status = "CANCELLED")}}"""))
        leave(t2).act("tok", "l1", LeaveAction.CANCEL, null, day)
        assertEquals("""{"id":"l1","action":"cancel"}""", t2.sent.single().body)
        listOf(500, 503).forEach { code ->
            val t3 = FakeTransport(status(code), status(code), status(code))
            leave(t3).act("tok", "l1", LeaveAction.REJECT, null, day)
            assertEquals(1, t3.sent.size, "a PATCH is never sent again by itself")
        }
        val t4 = FakeTransport(status(503), status(503))
        leave(t4).create("tok", NewLeave(LeaveType.ANNUAL, CalendarDate(2026, 12, 16), CalendarDate(2026, 12, 16)), day)
        assertEquals(1, t4.sent.size, "a POST is never sent again by itself")
    }

    @Test
    fun theCommentLimitIsTheContracts500() {
        assertTrue(LeaveAction.commentFits("x".repeat(500)))
        assertFalse(LeaveAction.commentFits("x".repeat(501)))
        assertTrue(LeaveAction.commentFits("  "))
        assertNull(LeaveAction.commentOf("   "))
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        val step = """{"error":"x","code":"step_up_required"}"""
        val cases = listOf(
            status(403, step) to ApiError.StepUpRequired,
            status(403, """{"error":"x","code":"forbidden"}""") to ApiError.Forbidden("forbidden"),
            status(404) to ApiError.NotFound,
            status(409, """{"error":"x","code":"conflict"}""") to ApiError.Conflict("conflict"),
            status(400, """{"error":"x","code":"invalid"}""") to ApiError.Invalid("invalid"),
            status(429, headers = mapOf("Retry-After" to "60")) to ApiError.TooManyRequests(60),
        )
        cases.forEach { (answer, error) ->
            assertEquals(ApiResult.Failed(error), leave(FakeTransport(answer)).act("tok", "l1", LeaveAction.APPROVE, null, day))
        }
    }

    @Test
    fun anIdThatCannotBeSentIsMissing() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), leave(t).act("tok", "../x", LeaveAction.CANCEL, null, day))
        assertTrue(t.sent.isEmpty())
    }

    private fun answer(features: String, role: String = "STAFF") = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.3"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"$role",
        "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]},
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}""",
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun leaveNeedsTheFeatureAndWritesNeedWriting() = runSuspend {
        val t = FakeTransport(ok(list()))
        val none = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.leave())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.teamLeave())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.leaveCalendar(2026, 12))
        val reader = source(t, answer(""""leave":{"read":true,"write":false}"""))
        reader.capabilities()
        val d = CalendarDate(2026, 12, 16)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.requestLeave(NewLeave(LeaveType.ANNUAL, d, d)))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.actOnLeave("l1", LeaveAction.CANCEL, null))
        assertTrue(t.sent.isEmpty(), "nothing is sent without the feature")
        assertTrue(reader.leave() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun aRequestOutsideTheContractIsNeverSent() = runSuspend {
        val t = FakeTransport()
        val writer = source(t, answer(""""leave":{"read":true,"write":true}"""))
        writer.capabilities()
        val d = CalendarDate(2026, 12, 16)
        assertTrue(writer.requestLeave(NewLeave(LeaveType.ANNUAL, d, CalendarDate(2026, 12, 1))) is ApiResult.Failed)
        assertTrue(writer.actOnLeave("l1", LeaveAction.REJECT, "x".repeat(501)) is ApiResult.Failed)
        assertTrue(t.sent.isEmpty())
    }
}

private fun created(body: String) = com.starucation.core.net.HttpResponse(201, com.starucation.core.PLATFORM, body = body)
