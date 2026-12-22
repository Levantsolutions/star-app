package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoticesApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun notices(t: FakeTransport) = NoticesApi(api(t))

    private val absence = """{"id":"n1","kind":"absence","studentId":"s1","status":"OPEN","firstDay":"2026-12-15","lastDay":"2026-12-16",
        "reason":"ILLNESS","collectorName":null,"collectorRelation":null,"note":"Fever","acknowledgedAt":null,
        "createdAt":"2026-12-13T08:00:00Z","cancellable":true,"extra":1}"""

    private val pickup = """{"id":"n2","kind":"pickup","studentId":"s2","status":"ACKNOWLEDGED","firstDay":"2026-12-14",
        "lastDay":"2026-12-14","reason":null,"collectorName":"Collector Name","collectorRelation":"GRANDPARENT","note":null,
        "acknowledgedAt":"2026-12-13T09:00:00Z","createdAt":"2026-12-12T08:00:00Z","cancellable":false}"""

    private val list = """{"today":"2026-12-13","notices":[$absence,$pickup],"other":"x"}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsTheNotices() = runSuspend {
        val t = FakeTransport(ok(list))
        val r = (notices(t).notices("tok") as ApiResult.Ok).value
        assertEquals("2026-12-13", r.today)
        val (a, p) = r.notices
        assertEquals(NoticeKind.ABSENCE, a.kind)
        assertEquals(NoticeStatus.OPEN, a.status)
        assertEquals(AbsenceReason.ILLNESS, a.reason)
        assertEquals("2026-12-16", a.lastDay)
        assertEquals("Fever", a.note)
        assertTrue(a.cancellable)
        assertNull(a.collectorName)
        assertEquals(NoticeKind.PICKUP, p.kind)
        assertEquals(CollectorRelation.GRANDPARENT, p.collectorRelation)
        assertEquals("Collector Name", p.collectorName)
        assertEquals("2026-12-13T09:00:00Z", p.acknowledgedAt)
        assertFalse(p.cancellable)
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals("https://app.starucation.com/api/v1/mobile/family/notices", t.sent.single().url)
    }

    @Test
    fun noNoticesIsAnEmptyList() = runSuspend {
        val r = notices(FakeTransport(ok("""{"today":"2026-12-13","notices":[]}"""))).notices("tok")
        assertEquals(emptyList(), (r as ApiResult.Ok).value.notices)
    }

    @Test
    fun anUnlistedValueIsAShapeError() = runSuspend {
        for (bad in listOf(""""status":"OPEN"""" to """"status":"DONE"""", """"kind":"absence"""" to """"kind":"late"""",
            """"reason":"ILLNESS"""" to """"reason":"HOLIDAY"""")) {
            val r = notices(FakeTransport(ok("""{"today":"2026-12-13","notices":[${absence.replace(bad.first, bad.second)}]}"""))).notices("tok")
            assertEquals(ApiResult.Failed(ApiError.Unexpected), r, bad.second)
        }
        val badRelation = pickup.replace("GRANDPARENT", "NEIGHBOUR")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), notices(FakeTransport(ok("""{"today":"x","notices":[$badRelation]}"""))).notices("tok"))
    }

    @Test
    fun aMissingFieldIsAShapeError() = runSuspend {
        val r = notices(FakeTransport(ok("""{"today":"2026-12-13","notices":[${absence.replace(""""cancellable":true,""", "")}]}"""))).notices("tok")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), r)
    }

    @Test
    fun aNoticeNeverPrintsNamesOrNotes() = runSuspend {
        val r = (notices(FakeTransport(ok(list))).notices("tok") as ApiResult.Ok).value
        val text = r.notices.joinToString()
        assertFalse("Collector Name" in text)
        assertFalse("Fever" in text)
    }

    // ---- cancel --------------------------------------------------------------------------------

    @Test
    fun cancelSendsExactlyKindAndAction() = runSuspend {
        val t = FakeTransport(ok("""{"notice":${absence.replace("\"OPEN\"", "\"CANCELLED\"").replace("\"cancellable\":true", "\"cancellable\":false")}}"""))
        val n = (notices(t).cancel("tok", "n1", NoticeKind.ABSENCE) as ApiResult.Ok).value
        assertEquals(NoticeStatus.CANCELLED, n.status)
        val sent = t.sent.single()
        assertEquals(HttpMethod.PATCH, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/family/notices/n1", sent.url)
        val json = Json.parseToJsonElement(sent.body!!).jsonObject
        assertEquals(setOf("kind", "action"), json.keys)
        assertEquals("absence", json["kind"]!!.jsonPrimitive.content)
        assertEquals("cancel", json["action"]!!.jsonPrimitive.content)
    }

    @Test
    fun aBadIdIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(t).cancel("tok", "../x", NoticeKind.PICKUP))
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(t).cancel("tok", "a".repeat(41), NoticeKind.PICKUP))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun cancelErrorsFollowTheContract() = runSuspend {
        val conflict = notices(FakeTransport(status(409, """{"error":"started","code":"not_cancellable"}"""))).cancel("tok", "n1", NoticeKind.ABSENCE)
        assertTrue(conflict is ApiResult.Failed && conflict.error is ApiError.Conflict)
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(FakeTransport(status(404, """{"error":"x"}"""))).cancel("tok", "n1", NoticeKind.ABSENCE))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), notices(FakeTransport(status(401, """{"error":"x"}"""))).cancel("tok", "n1", NoticeKind.ABSENCE))
    }

    @Test
    fun aCancelIsNeverRetried() = runSuspend {
        val t = FakeTransport(status(503, """{"error":"x"}"""), ok("""{"notice":$absence}"""))
        val r = notices(t).cancel("tok", "n1", NoticeKind.ABSENCE)
        assertTrue(r is ApiResult.Failed)
        assertEquals(1, t.sent.size)
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(write: Boolean, vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":$write}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noNoticeCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer(true, "family", "forms"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.familyNotices())
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.familyNotices())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.cancelNotice("n1", NoticeKind.ABSENCE))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun readingWithoutWriteNeverCancels() = runSuspend {
        val t = FakeTransport(ok(list))
        val s = source(t, answer(false, "notices"))
        s.capabilities()
        assertEquals(2, (s.familyNotices() as ApiResult.Ok).value.notices.size)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.cancelNotice("n1", NoticeKind.ABSENCE))
        assertEquals(1, t.sent.size)
        assertTrue(answer(false, "notices").has("notices"))
        // Notices open no area of their own: they show on home and the child page.
        assertTrue(answer(true, "notices").features.keys.none { it == Module.NOTIFICATIONS })
    }

    @Test
    fun writeOpensCancel() = runSuspend {
        val t = FakeTransport(ok("""{"notice":$absence}"""))
        val s = source(t, answer(true, "notices"))
        s.capabilities()
        assertTrue(s.cancelNotice("n1", NoticeKind.ABSENCE) is ApiResult.Ok)
        assertTrue(t.sent.single().url.endsWith("/api/v1/mobile/family/notices/n1"))
    }

    // ---- read refusals (TEST-7) ------------------------------------------------------------------

    @Test
    fun aReadRefusalIsPassedOnAsTheContractSays() = runSuspend {
        // 401: sign in again. 403: refused, with its code. 404: missing (another school's data reads as missing).
        // 426: update the app. A server error is a server error.
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), notices(FakeTransport(status(401))).notices("tok"))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("not_guardian")),
            notices(FakeTransport(status(403, """{"error":"x","code":"not_guardian"}"""))).notices("tok"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(FakeTransport(status(404))).notices("tok"))
        assertEquals(ApiResult.Failed(ApiError.UpdateRequired), notices(FakeTransport(status(426))).notices("tok"))
        // A read is tried again after a server error; when every try fails, the error is passed on.
        val busy = FakeTransport(*Array(5) { status(503) })
        assertEquals(ApiResult.Failed(ApiError.Server(503)), notices(busy).notices("tok"))
        assertTrue(busy.sent.size > 1)
    }

    @Test
    fun aReadRefusalNeverCarriesTheBody() = runSuspend {
        // A refusal's text from the platform is not shown or kept: only its code.
        val r = notices(FakeTransport(status(403, """{"error":"Ava Hughes is not yours","code":"not_guardian"}"""))).notices("tok")
        assertFalse("Ava" in r.toString(), r.toString())
    }
}
