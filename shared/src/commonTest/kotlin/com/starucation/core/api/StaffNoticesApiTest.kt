package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.StaffNoticeAction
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

/** Wiring step 7b: the school office's family notices; range, listed fields only, exact bodies, refusals and gating. */
class StaffNoticesApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun notices(t: FakeTransport) = StaffNoticesApi(api(t))
    private val day: (String) -> CalendarDate? = { CalendarDate.parse(it.take(10)) }
    private val base = "https://app.starucation.com/api/v1/mobile/school/family-notices"
    private val from = CalendarDate(2026, 12, 14)
    private val to = CalendarDate(2026, 12, 27)

    private fun notice(id: String = "n1", kind: String = "pickup", grants: Boolean = true, extra: String = "") =
        """{"id":"$id","kind":"$kind","status":"OPEN","firstDay":"2026-12-15","lastDay":"2026-12-15","reason":null,
        "collectorName":"Collector One","collectorRelation":"RELATIVE","note":"After the club","acknowledgedAt":null,
        "cancelledAt":null,"createdAt":"2026-12-14T08:00:00Z","authorGrants":$grants,"student":{"id":"s1","name":"Child One"},
        "reportedBy":{"name":"Parent One","relation":"MOTHER"},"acknowledgedBy":null$extra}"""

    private fun list(vararg items: String) =
        """{"today":"2026-12-14","from":"2026-12-14","to":"2026-12-27","notices":[${items.joinToString(",")}]}"""

    @Test
    fun theListAsksForTheRangeOnly() = runSuspend {
        val t = FakeTransport(ok(list(notice())))
        val l = (notices(t).list("tok", from, to, day) as ApiResult.Ok).value
        assertEquals("$base?from=2026-12-14&to=2026-12-27", t.sent.single().url)
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals(CalendarDate(2026, 12, 14), l.today)
        assertEquals("StaffNotices(1 notices)", l.toString())
    }

    @Test
    fun aNoticeParsesExactlyTheListedFields() = runSuspend {
        val n = (notices(FakeTransport(ok(list(notice())))).list("tok", from, to, day) as ApiResult.Ok).value.notices.single()
        assertEquals(NoticeKind.PICKUP, n.kind)
        assertEquals(NoticeStatus.OPEN, n.status)
        assertTrue(n.open)
        assertEquals("Child One", n.studentName)
        assertEquals("s1", n.studentId)
        assertEquals("Collector One", n.collectorName)
        assertEquals("RELATIVE", n.collectorRelation)
        assertEquals("After the club", n.note)
        assertEquals("Parent One", n.reportedBy)
        assertEquals("MOTHER", n.reportedByRelation)
        assertNull(n.acknowledgedBy)
        assertTrue(n.authorGrants)
        assertEquals(CalendarDate(2026, 12, 14), n.created)
        val s = n.toString()
        listOf("Child One", "Collector One", "After the club", "Parent One", "RELATIVE").forEach { assertFalse(it in s, "no $it in $s") }
        val absence = notice(kind = "absence").replace("\"reason\":null", "\"reason\":\"ILLNESS\"")
            .replace("\"acknowledgedBy\":null", "\"acknowledgedBy\":{\"name\":\"Office One\"}")
        val a = (notices(FakeTransport(ok(list(absence)))).list("tok", from, to, day) as ApiResult.Ok).value.notices.single()
        assertEquals(AbsenceReason.ILLNESS, a.reason)
        assertEquals("Office One", a.acknowledgedBy)
    }

    @Test
    fun aBrokenNoticeIsUnexpected() = runSuspend {
        listOf(
            notice(kind = "early"),
            notice().replace("\"OPEN\"", "\"DONE\""),
            notice().replace("\"reason\":null", "\"reason\":\"HOLIDAY\""),
            notice().replace("\"lastDay\":\"2026-12-15\"", "\"lastDay\":\"2026-12-14\""),
            notice().replace("\"authorGrants\":true,", ""),
            notice().replace("\"student\":{\"id\":\"s1\",\"name\":\"Child One\"}", "\"student\":null"),
            notice().replace("\"reportedBy\":{\"name\":\"Parent One\",\"relation\":\"MOTHER\"}", "\"reportedBy\":{}"),
        ).forEach { broken ->
            assertEquals(ApiResult.Failed(ApiError.Unexpected), notices(FakeTransport(ok(list(broken)))).list("tok", from, to, day))
        }
    }

    @Test
    fun theRangeIsAtMost31Days() {
        assertTrue(StaffNoticesApi.fits(from, from))
        assertTrue(StaffNoticesApi.fits(from, CalendarDate(2027, 1, 13)), "31 days in all")
        assertFalse(StaffNoticesApi.fits(from, CalendarDate(2027, 1, 14)))
        assertFalse(StaffNoticesApi.fits(to, from))
    }

    @Test
    fun anActionSendsExactlyTheContractBodyOnce() = runSuspend {
        val t = FakeTransport(ok("""{"ok":true}"""))
        assertEquals(ApiResult.Ok(Unit), notices(t).act("tok", NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE))
        assertEquals(HttpMethod.PATCH, t.sent.single().method)
        assertEquals(base, t.sent.single().url)
        assertEquals("""{"kind":"absence","id":"n1","action":"acknowledge"}""", t.sent.single().body)
        val t2 = FakeTransport(ok("""{"ok":true}"""))
        notices(t2).act("tok", NoticeKind.PICKUP, "n2", StaffNoticeAction.CANCEL)
        assertEquals("""{"kind":"pickup","id":"n2","action":"cancel"}""", t2.sent.single().body)
        val t3 = FakeTransport(status(503), status(503))
        notices(t3).act("tok", NoticeKind.PICKUP, "n2", StaffNoticeAction.CANCEL)
        assertEquals(1, t3.sent.size, "never sent again by itself")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), notices(FakeTransport(ok("""{"ok":false}"""))).act("tok", NoticeKind.PICKUP, "n2", StaffNoticeAction.CANCEL))
    }

    @Test
    fun anIdOver40OrNotAnIdIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(t).act("tok", NoticeKind.PICKUP, "a".repeat(41), StaffNoticeAction.CANCEL))
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(t).act("tok", NoticeKind.PICKUP, "a b", StaffNoticeAction.CANCEL))
        assertTrue(t.sent.isEmpty())
        assertTrue(StaffNoticesApi.sendableId("a".repeat(40)))
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        val cases = listOf(
            status(403, """{"error":"x","code":"step_up_required"}""") to ApiError.StepUpRequired,
            status(403) to ApiError.Forbidden(null),
            status(404) to ApiError.NotFound,
            status(409) to ApiError.Conflict(null),
            status(400) to ApiError.Invalid(null),
            status(429, headers = mapOf("Retry-After" to "120")) to ApiError.TooManyRequests(120),
        )
        cases.forEach { (answer, error) ->
            assertEquals(ApiResult.Failed(error), notices(FakeTransport(answer)).act("tok", NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE))
        }
    }

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.3"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"STAFF",
        "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]},
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}""",
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noticesNeedApprovalsAndWritesNeedWriting() = runSuspend {
        val t = FakeTransport(ok(list()))
        val none = source(t, answer(""""leave":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.staffNotices(from, to))
        val reader = source(t, answer(""""approvals":{"read":true,"write":false}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.actOnStaffNotice(NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE))
        assertTrue(reader.staffNotices(from, CalendarDate(2027, 2, 1)) is ApiResult.Failed, "a range over 31 days is never sent")
        assertTrue(t.sent.isEmpty())
        assertTrue(reader.staffNotices(from, to) is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }
}
