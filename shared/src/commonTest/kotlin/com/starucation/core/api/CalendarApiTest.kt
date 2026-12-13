package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.MonthId
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.WorkState
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun calendars(t: FakeTransport) = CalendarApi(api(t))

    private val event = """{"kind":"event","key":"event:e1","id":"e1","days":["2026-12-09","2026-12-10"],"childIds":["c1","c2"],
        "title":"Science fair","place":"Hall","startsAt":"2026-12-09T16:00:00Z","endsAt":"2026-12-10T18:00:00Z","cancelled":false,
        "className":null,"extra":1}"""
    private val homework = """{"kind":"homework","key":"homework:h1","id":"h1","days":["2026-12-08"],"childIds":["c1","c2"],
        "title":"Fractions","dueAt":"2026-12-08T23:00:00Z","className":"5A","subjectName":"Maths",
        "states":[{"childId":"c1","state":"handedIn"},{"childId":"c2","state":"todo"},{"childId":"c3","state":"lost"}]}"""
    private val payment = """{"kind":"payment","key":"payment:i1","id":"i1","days":["2026-12-21"],"childIds":["c1"],
        "invoiceNumber":"INV-7","description":"Term 2 tuition","dueDate":"2026-12-21T12:00:00Z","openMinor":125050,
        "currency":"CAD","canPay":true}"""
    private val absence = """{"kind":"absence","key":"absence:a1","id":"a1","days":["2026-12-14","2026-12-15"],"childIds":["c2"],
        "firstDay":"2026-12-14","lastDay":"2026-12-15","reason":null,"status":"reported"}"""
    private val pickup = """{"kind":"pickup","key":"pickup:p1","id":"p1","days":["2026-12-11"],"childIds":["c1"],
        "day":"2026-12-11","collectorName":"Aunt","collectorRelation":null,"status":"approved"}"""
    private val unknown = """{"kind":"trip","key":"trip:t1","id":"t1","days":["2026-12-12"],"childIds":[]}"""

    private val body = """{"month":"2026-12","today":"2026-12-07","from":"2026-12-01","to":"2026-12-31",
        "items":[$event,$homework,$payment,$absence,$pickup,$unknown],"truncated":false,"other":"x"}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsEveryKindWithItsListedFields() = runSuspend {
        val t = FakeTransport(ok(body))
        val m = (calendars(t).calendar("tok", MonthId(2026, 12)) as ApiResult.Ok).value
        assertEquals(MonthId(2026, 12), m.month)
        assertEquals(CalendarDate(2026, 12, 7), m.today)
        assertFalse(m.truncated)
        assertEquals(listOf("event:e1", "homework:h1", "payment:i1", "absence:a1", "pickup:p1"), m.items.map { it.key }, "an unknown kind is left out")
        val e = m.items[0] as CalendarItem.Event
        assertEquals(listOf(CalendarDate(2026, 12, 9), CalendarDate(2026, 12, 10)), e.days)
        assertEquals("Hall", e.place)
        assertNull(e.className)
        val h = m.items[1] as CalendarItem.Homework
        assertEquals(listOf(WorkState.HANDED_IN, WorkState.TODO), h.states.map { it.state }, "a state the contract does not list is left out")
        assertEquals(WorkState.TODO, h.stateFor("c2"))
        assertNull(h.stateFor(null), "two children and none chosen")
        val p = m.items[2] as CalendarItem.Payment
        assertEquals(Money(125050, "CAD"), p.open)
        assertTrue(p.canPay)
        val a = m.items[3] as CalendarItem.Absence
        assertEquals(CalendarDate(2026, 12, 15), a.lastDay)
        assertNull(a.reason)
        val k = m.items[4] as CalendarItem.Pickup
        assertEquals("Aunt", k.collectorName)
        assertNull(k.collectorRelation)
        assertEquals("https://app.starucation.com/api/v1/mobile/calendar?month=2026-12", t.sent.single().url)
    }

    @Test
    fun withoutAMonthTheSchoolChooses() = runSuspend {
        val t = FakeTransport(ok(body))
        calendars(t).calendar("tok", null)
        assertEquals("https://app.starucation.com/api/v1/mobile/calendar", t.sent.single().url)
    }

    @Test
    fun theAgendaGroupsByDayAndFollowsTheChosenChild() = runSuspend {
        val m = (calendars(FakeTransport(ok(body))).calendar("tok", null) as ApiResult.Ok).value
        val all = m.agenda(null)
        assertEquals(all.map { it.first }, all.map { it.first }.sorted(), "days in order")
        assertEquals(7, all.sumOf { it.second.size }, "a two-day item shows on both days")
        val c2 = m.agenda("c2").flatMap { it.second }.map { it.key }.distinct()
        assertEquals(listOf("homework:h1", "event:e1", "absence:a1"), c2)
    }

    @Test
    fun aRepeatedKeyIsLeftOut() = runSuspend {
        val twice = body.replace("$pickup,", "$pickup,$pickup,")
        val m = (calendars(FakeTransport(ok(twice))).calendar("tok", null) as ApiResult.Ok).value
        assertEquals(1, m.items.count { it.key == "pickup:p1" })
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val broken = listOf(
            body.replace("\"truncated\":false,", ""),
            body.replace("\"month\":\"2026-12\"", "\"month\":\"2026-13\""),
            body.replace("\"today\":\"2026-12-07\"", "\"today\":\"2026-12-07T00:00:00Z\""),
            body.replace("\"days\":[\"2026-12-08\"]", "\"days\":[\"8 Dec\"]"),
            body.replace("\"childIds\":[\"c2\"]", "\"childIds\":[2]"),
            body.replace("\"openMinor\":125050", "\"openMinor\":\"125050\""),
            body.replace("\"cancelled\":false", "\"cancelled\":\"no\""),
            body.replace("\"place\":\"Hall\",", ""),
            body.replace("\"firstDay\":\"2026-12-14\"", "\"firstDay\":null"),
            body.replace("\"status\":\"approved\"", "\"status\":null"),
            body.replace(",\"key\":\"pickup:p1\"", ""),
        )
        broken.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), calendars(FakeTransport(ok(it))).calendar("t", null), it) }
    }

    @Test
    fun monthsCountAcrossYears() {
        assertEquals(MonthId(2027, 1), MonthId(2026, 12).plus(1))
        assertEquals(MonthId(2025, 12), MonthId(2026, 12).plus(-12))
        assertEquals(MonthId(2026, 11), MonthId(2027, 1).plus(-2))
        assertEquals(12, MonthId(2026, 12).monthsUntil(MonthId(2027, 12)))
        assertEquals(-13, MonthId(2026, 12).monthsUntil(MonthId(2025, 11)))
        assertEquals("2026-03", MonthId.parse("2026-03").iso())
        assertFailsWith<IllegalArgumentException> { MonthId.parse("2026-3") }
        assertEquals(MonthId(2026, 2), MonthId.of(CalendarDate(2026, 2, 28)))
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), calendars(FakeTransport(status(401))).calendar("t", null))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            calendars(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).calendar("t", null),
        )
        // A school with the module off answers 404, the same as anything missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), calendars(FakeTransport(status(404))).calendar("t", null))
        // A month out of range is the platform's 400.
        assertEquals(
            ApiResult.Failed(ApiError.Invalid("invalid_month")),
            calendars(FakeTransport(status(400, """{"error":"x","code":"invalid_month"}"""))).calendar("t", MonthId(2030, 1)),
        )
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":false}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noCalendarCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer("family", "timetable"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.calendar(null))
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.calendar(MonthId(2026, 12)))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theFeatureOpensTheRouteAndTheArea() = runSuspend {
        val t = FakeTransport(ok(body))
        val s = source(t, answer("calendar"))
        s.capabilities()
        assertEquals(5, (s.calendar(null) as ApiResult.Ok).value.items.size)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.timetable())
        assertEquals(1, t.sent.size)
        assertTrue(ContractV1.CALENDAR in ContractV1.routes)
        assertTrue(Module.CALENDAR in answer("calendar").features)
        assertFalse(Module.CALENDAR in answer("family").features)
    }
}
