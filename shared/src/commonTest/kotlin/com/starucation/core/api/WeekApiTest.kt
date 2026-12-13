package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.TodayItem
import com.starucation.core.data.WorkState
import com.starucation.core.data.WorkType
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeekApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun weeks(t: FakeTransport) = WeekApi(api(t))

    private val fractions = """{"id":"h1","title":"Fractions","type":"ASSIGNMENT","classId":"k1","className":"5A","subjectName":"Maths",
        "dueAt":"2026-12-09T23:00:00Z","state":"todo","late":false,"extra":1}"""
    private val quiz = """{"id":"h2","title":"Spelling quiz","type":"QUIZ","classId":"k1","className":"5A","subjectName":null,
        "dueAt":"2026-12-08T08:00:00Z","state":"missing","late":true}"""
    private val handedIn = """{"id":"h3","title":"Poem","type":"PROJECT","classId":"k2","className":"5B","subjectName":"English",
        "dueAt":"2026-12-07T15:00:00Z","state":"handedIn","late":false}"""
    private val oddState = """{"id":"h4","title":"Map","type":"FIELDWORK","classId":"k2","className":"5B","subjectName":null,
        "dueAt":"2026-12-10T15:00:00Z","state":"lost","late":false}"""
    private val oddType = """{"id":"h5","title":"Map","type":"FIELDWORK","classId":"k2","className":"5B","subjectName":null,
        "dueAt":"2026-12-10T15:00:00Z","state":"started","late":false}"""
    private val tuition = """{"id":"i1","invoiceNumber":"INV-7","description":"Term 2 tuition","currency":"CAD","status":"OVERDUE",
        "openMinor":125050,"dueDate":"2026-12-01T12:00:00Z","daysOverdue":6,"canPay":true}"""
    private val paid = """{"id":"i2","invoiceNumber":"INV-8","description":"Trip","currency":"CAD","status":"PAID",
        "openMinor":0,"dueDate":"2026-12-11T12:00:00Z","daysOverdue":0,"canPay":false}"""

    private val body = """{"window":{"from":"2026-12-07","to":"2026-12-13"},"children":[
        {"id":"c1","homework":[$fractions,$quiz,$handedIn,$oddState,$oddType],"payments":[$tuition,$paid]},
        {"id":"c2","homework":[],"payments":[]}],"generatedAt":"2026-12-07T09:00:00Z","other":"x"}"""

    private val unread = """{"items":[],"unread":3,"next":null}"""
    private val noneUnread = """{"items":[],"unread":0,"next":null}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsTheListedFields() = runSuspend {
        val t = FakeTransport(ok(body))
        val w = (weeks(t).week("tok") as ApiResult.Ok).value
        assertEquals("2026-12-07", w.from)
        assertEquals("2026-12-13", w.to)
        assertEquals("2026-12-07T09:00:00Z", w.generatedAt)
        assertEquals(listOf("c1", "c2"), w.children.map { it.id })
        val c1 = w.children[0]
        assertEquals(listOf("h1", "h2", "h3", "h5"), c1.homework.map { it.id }, "a state the contract does not list is left out")
        val h1 = c1.homework[0]
        assertEquals(WorkType.ASSIGNMENT, h1.type)
        assertEquals("Maths", h1.subjectName)
        assertEquals(WorkState.TODO, h1.state)
        assertFalse(h1.late)
        val h2 = c1.homework[1]
        assertNull(h2.subjectName)
        assertTrue(h2.late)
        assertEquals(WorkType.OTHER, c1.homework[3].type, "a type the contract does not list reads as other")
        assertEquals(listOf(true, true, false, true), c1.homework.map { it.open })
        val p = c1.payments[0]
        assertEquals(Money(125050, "CAD"), p.open)
        assertEquals("INV-7", p.invoiceNumber)
        assertEquals(6, p.daysOverdue)
        assertTrue(p.canPay)
        assertEquals("https://app.starucation.com/api/v1/mobile/family/week", t.sent.single().url)
        assertEquals(com.starucation.core.net.HttpMethod.GET, t.sent.single().method)
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val broken = listOf(
            body.replace("\"window\":{\"from\":\"2026-12-07\",\"to\":\"2026-12-13\"},", ""),
            body.replace(",\"generatedAt\":\"2026-12-07T09:00:00Z\"", ""),
            body.replace("\"homework\":[],", ""),
            body.replace("\"openMinor\":125050", "\"openMinor\":\"125050\""),
            body.replace("\"daysOverdue\":6", "\"daysOverdue\":null"),
            body.replace("\"late\":true", "\"late\":\"yes\""),
            body.replace("\"className\":\"5A\",\"subjectName\":\"Maths\"", "\"subjectName\":\"Maths\""),
            body.replace("\"currency\":\"CAD\",\"status\":\"OVERDUE\"", "\"status\":\"OVERDUE\""),
        )
        broken.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), weeks(FakeTransport(ok(it))).week("t"), it) }
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), weeks(FakeTransport(status(401))).week("t"))
        // Another role's token is the platform's 403.
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            weeks(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).week("t"),
        )
        // A school with the module off answers 404, the same as anything missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), weeks(FakeTransport(status(404))).week("t"))
    }

    // ---- Today and permission gating -----------------------------------------------------------

    private fun answer(vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":false}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"Asia/Qatar","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer, schoolDay: ((String, String?) -> CalendarDate?)? = null) =
        if (schoolDay == null) {
            PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })
        } else {
            PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) }, schoolDay = schoolDay)
        }

    @Test
    fun withoutTheFeatureTodayMakesNoWeekCall() = runSuspend {
        val t = FakeTransport(ok(unread))
        val s = source(t, answer("calendar"))
        s.capabilities()
        val items = (s.today(null) as ApiResult.Ok).value.items
        assertEquals(listOf(TodayItem.Kind.UNREAD_NOTIFICATIONS), items.map { it.kind })
        assertEquals(1, t.sent.size)
        assertFalse(t.sent.any { it.url.endsWith("/family/week") })
    }

    @Test
    fun withTheFeatureTodayShowsTheFirstChildsOpenWork() = runSuspend {
        val t = FakeTransport(ok(noneUnread), ok(body))
        val s = source(t, answer("family"))
        s.capabilities()
        val items = (s.today(null) as ApiResult.Ok).value.items
        assertEquals(listOf("h2", "h1", "h5", "i1"), items.map { it.id }, "open homework soonest first, then what is left to pay")
        val quiz = items[0]
        assertEquals(TodayItem.Kind.HOMEWORK_DUE, quiz.kind)
        assertEquals("5A", quiz.detail, "no subject: the class name")
        assertEquals(CalendarDate(2026, 12, 8), quiz.due)
        assertEquals(Module.CALENDAR, quiz.target)
        assertEquals("Maths", items[1].detail)
        val pay = items[3]
        assertEquals(TodayItem.Kind.TO_PAY, pay.kind)
        assertEquals("Term 2 tuition", pay.title)
        assertEquals(Money(125050, "CAD"), pay.amount)
        assertEquals(Module.FEES, pay.target)
        assertEquals(CalendarDate(2026, 12, 1), pay.due)
        assertEquals("https://app.starucation.com/api/v1/mobile/family/week", t.sent[1].url)
    }

    @Test
    fun theChosenChildIsFollowed() = runSuspend {
        val t = FakeTransport(ok(unread), ok(body), ok(noneUnread), ok(body))
        val s = source(t, answer("family"))
        s.capabilities()
        assertEquals(listOf(TodayItem.Kind.UNREAD_NOTIFICATIONS), (s.today("c2") as ApiResult.Ok).value.items.map { it.kind })
        assertTrue((s.today("gone") as ApiResult.Ok).value.items.isEmpty(), "a child the week does not list shows nothing")
    }

    @Test
    fun daysFollowTheSchoolZone() = runSuspend {
        val zones = mutableListOf<String?>()
        val t = FakeTransport(ok(noneUnread), ok(body))
        val s = source(t, answer("family")) { iso, zone ->
            zones += zone
            if (iso.startsWith("2026-12-09T23")) CalendarDate(2026, 12, 10) else CalendarDate.parse(iso.take(10))
        }
        s.capabilities()
        val fractions = (s.today(null) as ApiResult.Ok).value.items.single { it.id == "h1" }
        assertEquals(CalendarDate(2026, 12, 10), fractions.due, "23:00 UTC is the next day in Qatar")
        assertTrue(zones.isNotEmpty() && zones.all { it == "Asia/Qatar" })
    }

    @Test
    fun withoutAZoneConverterOnlyAUtcInstantGivesADay() = runSuspend {
        val offset = body.replace("\"dueAt\":\"2026-12-08T08:00:00Z\"", "\"dueAt\":\"2026-12-08T11:00:00+03:00\"")
        val s = source(FakeTransport(ok(noneUnread), ok(offset)), answer("family"))
        s.capabilities()
        val items = (s.today(null) as ApiResult.Ok).value.items
        assertNull(items.single { it.id == "h2" }.due, "no guessed day")
        assertEquals(CalendarDate(2026, 12, 9), items.single { it.id == "h1" }.due)
    }

    @Test
    fun aWeekRefusalReachesToday() = runSuspend {
        val s = source(FakeTransport(ok(unread), status(401)), answer("family"))
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), s.today(null))
        val f = source(FakeTransport(ok(unread), status(403, """{"error":"x","code":"forbidden"}""")), answer("family"))
        f.capabilities()
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), f.today(null))
    }

    @Test
    fun theRouteIsInTheContract() {
        assertTrue(ContractV1.FAMILY_WEEK in ContractV1.routes)
        assertFalse(Module.FEES in answer("family").features, "a payment line opens Fees, which stays not available until step 4")
    }
}
