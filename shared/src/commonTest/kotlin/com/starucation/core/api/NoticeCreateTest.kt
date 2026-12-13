package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeProblem
import com.starucation.core.data.NoticeRules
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

/** Wiring step 3d-3b: a new absence notice or pickup change, its body, its errors, its gating and the local rules. */
class NoticeCreateTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun notices(t: FakeTransport) = NoticesApi(api(t))

    private val created = """{"notice":{"id":"n9","kind":"absence","studentId":"s1","status":"OPEN","firstDay":"2026-12-15",
        "lastDay":"2026-12-16","reason":"ILLNESS","collectorName":null,"collectorRelation":null,"note":"Fever",
        "acknowledgedAt":null,"createdAt":"2026-12-13T08:00:00Z","cancellable":true}}"""

    private val absence = NewNotice.Absence("s1", "2026-12-15", "2026-12-16", AbsenceReason.ILLNESS, "  Fever ")
    private val pickup = NewNotice.Pickup("s2", "2026-12-14", "  Collector Name ", CollectorRelation.GRANDPARENT, "   ")

    private fun sentJson(t: FakeTransport) = Json.parseToJsonElement(t.sent.single().body!!).jsonObject

    // ---- the body ------------------------------------------------------------------------------

    @Test
    fun anAbsenceSendsOnlyItsFields() = runSuspend {
        val t = FakeTransport(status(201, created))
        val n = (notices(t).create("tok", absence) as ApiResult.Ok).value
        assertEquals("n9", n.id)
        assertEquals(HttpMethod.POST, t.sent.single().method)
        assertEquals("https://app.starucation.com/api/v1/mobile/family/notices", t.sent.single().url)
        val json = sentJson(t)
        assertEquals(setOf("kind", "studentId", "firstDay", "lastDay", "reason", "note"), json.keys)
        assertEquals("absence", json["kind"]!!.jsonPrimitive.content)
        assertEquals("ILLNESS", json["reason"]!!.jsonPrimitive.content)
        assertEquals("Fever", json["note"]!!.jsonPrimitive.content)
    }

    @Test
    fun aPickupSendsOnlyItsFieldsAndAnEmptyNoteIsLeftOut() = runSuspend {
        val t = FakeTransport(status(201, created.replace("\"absence\"", "\"pickup\"")))
        assertTrue(notices(t).create("tok", pickup) is ApiResult.Ok)
        val json = sentJson(t)
        assertEquals(setOf("kind", "studentId", "day", "collectorName", "collectorRelation"), json.keys)
        assertEquals("pickup", json["kind"]!!.jsonPrimitive.content)
        assertEquals("Collector Name", json["collectorName"]!!.jsonPrimitive.content)
        assertEquals("GRANDPARENT", json["collectorRelation"]!!.jsonPrimitive.content)
    }

    @Test
    fun aBodyOutsideTheContractIsNeverSent() = runSuspend {
        val t = FakeTransport()
        val bad = listOf(
            pickup.copy(collectorName = "   "),
            pickup.copy(collectorName = "x".repeat(NoticeRules.MAX_NAME + 1)),
            absence.copy(note = "x".repeat(NoticeRules.MAX_NOTE + 1)),
            absence.copy(studentId = ""),
            absence.copy(studentId = "s".repeat(41)),
        )
        for (n in bad) assertEquals(ApiResult.Failed(ApiError.Invalid(null)), notices(t).create("tok", n), n.toString())
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aNewNoticeNeverPrintsNamesOrNotes() {
        val text = pickup.toString() + absence.toString()
        assertFalse(text.contains("Collector"))
        assertFalse(text.contains("Fever"))
        assertFalse(text.contains("s1"))
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun errorsFollowTheContract() = runSuspend {
        val outside = notices(FakeTransport(status(422, """{"error":"x","code":"outside_window"}"""))).create("tok", absence)
        assertTrue(outside is ApiResult.Failed && outside.error is ApiError.Invalid)
        val overlap = notices(FakeTransport(status(409, """{"error":"x","code":"overlap"}"""))).create("tok", absence)
        assertTrue(overlap is ApiResult.Failed && overlap.error is ApiError.Conflict)
        assertEquals(ApiResult.Failed(ApiError.NotFound), notices(FakeTransport(status(404, """{"error":"x"}"""))).create("tok", absence))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), notices(FakeTransport(status(401, """{"error":"x"}"""))).create("tok", absence))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), notices(FakeTransport(status(201, """{"notice":{"id":"n9"}}"""))).create("tok", absence))
    }

    @Test
    fun aSendIsNeverRetried() = runSuspend {
        val t = FakeTransport(status(503, """{"error":"x"}"""), status(201, created))
        assertTrue(notices(t).create("tok", absence) is ApiResult.Failed)
        assertEquals(1, t.sent.size)
    }

    // ---- gating --------------------------------------------------------------------------------

    private fun answer(write: Boolean) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{"notices":{"read":true,"write":$write}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun sendingNeedsWrite() = runSuspend {
        val t = FakeTransport(status(201, created))
        val readOnly = source(t, answer(false))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.sendNotice(absence))
        readOnly.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.sendNotice(absence))
        assertTrue(t.sent.isEmpty())
        val writer = source(t, answer(true))
        writer.capabilities()
        assertTrue(writer.sendNotice(absence) is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    // ---- local rules ---------------------------------------------------------------------------

    private val today = CalendarDate(2026, 12, 13)
    private fun away(first: String, last: String = first) = NewNotice.Absence("s1", first, last, AbsenceReason.OTHER, null)

    @Test
    fun absenceRules() {
        assertNull(NoticeRules.problem(away("2026-12-13"), today))
        assertNull(NoticeRules.problem(away("2026-12-01", "2026-12-14"), today), "14 days, ending in the future")
        assertEquals(NoticeProblem.TOO_LONG, NoticeRules.problem(away("2026-12-01", "2026-12-15"), today))
        assertEquals(NoticeProblem.ENDS_BEFORE_START, NoticeRules.problem(away("2026-12-15", "2026-12-14"), today))
        assertNull(NoticeRules.problem(away("2026-12-06"), today), "7 days back")
        assertEquals(NoticeProblem.TOO_FAR_BACK, NoticeRules.problem(away("2026-12-05"), today))
        assertNull(NoticeRules.problem(away("2027-02-11"), today), "60 days ahead")
        assertEquals(NoticeProblem.TOO_FAR_AHEAD, NoticeRules.problem(away("2027-02-12"), today))
        assertEquals(NoticeProblem.NO_DAY, NoticeRules.problem(away("2026-02-30"), today))
        assertEquals(NoticeProblem.NO_DAY, NoticeRules.problem(away(""), today))
    }

    @Test
    fun pickupRules() {
        val p = NewNotice.Pickup("s1", "2026-12-13", "A Collector", CollectorRelation.DRIVER, null)
        assertNull(NoticeRules.problem(p, today))
        assertEquals(NoticeProblem.PICKUP_PAST, NoticeRules.problem(p.copy(day = "2026-12-12"), today))
        assertEquals(NoticeProblem.NO_NAME, NoticeRules.problem(p.copy(collectorName = "  "), today))
        assertEquals(NoticeProblem.NAME_TOO_LONG, NoticeRules.problem(p.copy(collectorName = "x".repeat(121)), today))
        assertEquals(NoticeProblem.NOTE_TOO_LONG, NoticeRules.problem(p.copy(note = "x".repeat(301)), today))
        assertNull(NoticeRules.problem(p.copy(note = "x".repeat(300)), today))
    }

    @Test
    fun theKindsAreTheContracts() {
        assertEquals(listOf("absence", "pickup"), NoticeKind.entries.map { it.wire })
    }
}
