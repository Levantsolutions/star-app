package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableDays
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimetableApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun timetables(t: FakeTransport) = TimetableApi(api(t))

    private fun entry(id: String, period: String, day: Int, cls: String, room: String = "null", teacher: String = "null") =
        """{"id":"$id","periodId":"$period","day":$day,"classId":"$cls","className":"Class $cls","roomName":$room,
            "teacherName":$teacher,"mine":true,"extra":1}"""

    private val body = """{"timetable":{"id":"tt","name":"Main","days":[1,2,3,4,5],"termName":"Term 2","other":"x"},
        "periods":[{"id":"p2","label":"Lunch","startMin":720,"endMin":765,"isBreak":true},
                   {"id":"p1","label":"P1","startMin":525,"endMin":570,"isBreak":false}],
        "entries":[${entry("e1", "p1", 1, "k1", "\"R4\"", "\"Lead\"")},${entry("e2", "p1", 2, "k2")},${entry("e4", "gone", 1, "k1")}],
        "children":[{"id":"c1","name":"Child One","classIds":["k1"]},{"id":"c2","name":"Child Two","classIds":["k2"]}]}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsOnlyTheListedFieldsInTheDaysOrder() = runSuspend {
        val t = FakeTransport(ok(body))
        val tt = (timetables(t).timetable("tok") as ApiResult.Ok).value
        assertTrue(tt.published)
        assertEquals("Term 2", tt.termName)
        assertEquals(listOf(1, 2, 3, 4, 5), tt.days)
        assertEquals(listOf("p1", "p2"), tt.periods.map { it.id }, "periods in the order of the day")
        assertEquals(listOf("e1", "e2"), tt.entries.map { it.id }, "an entry whose period is not listed is left out")
        val e1 = tt.entries.first()
        assertEquals("R4", e1.roomName)
        assertEquals("Lead", e1.teacherName)
        assertNull(tt.entries[1].roomName)
        assertEquals(setOf("k1"), tt.children.first().classIds)
        assertEquals(listOf("e1"), tt.entriesOn(1, tt.children.first().classIds).map { it.id })
        assertEquals(emptyList(), tt.entriesOn(1, tt.children[1].classIds))
        assertEquals("https://app.starucation.com/api/v1/mobile/timetable", t.sent.single().url)
    }

    @Test
    fun noPublishedTimetableIsNotAnError() = runSuspend {
        val t = FakeTransport(ok("""{"timetable":null,"periods":[],"entries":[],"children":[{"id":"c1","name":"C","classIds":[]}]}"""))
        val tt = (timetables(t).timetable("tok") as ApiResult.Ok).value
        assertFalse(tt.published)
        assertEquals(Timetable.NONE.copy(children = tt.children), tt)
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val broken = listOf(
            """{"periods":[],"entries":[],"children":[]}""",
            body.replace("\"day\":1,", "\"day\":\"1\","),
            body.replace("\"isBreak\":true", "\"isBreak\":\"yes\""),
            body.replace("\"days\":[1,2,3,4,5]", "\"days\":[\"Mon\"]"),
            body.replace("\"days\":[1,2,3,4,5]", "\"days\":[1,2,3,4,5,9]"),
            body.replace("\"day\":2,", "\"day\":0,"),
            body.replace("\"classIds\":[\"k1\"]", "\"classIds\":[1]"),
        )
        broken.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), timetables(FakeTransport(ok(it))).timetable("t"), it) }
    }

    @Test
    fun clockTimesUseWesternDigitsAndStayInTheDay() {
        assertEquals("08:45", TimetableDays.clock(525))
        assertEquals("00:00", TimetableDays.clock(-5))
        assertEquals("23:59", TimetableDays.clock(2000))
        assertNull(TimetableDays.iso(0))
        assertEquals(7, TimetableDays.iso(7))
        assertEquals(listOf(7, 1, 2, 3, 4), TimetableDays.inWeekOrder(listOf(1, 2, 3, 4, 7), weekStart = 7), "a Sunday-to-Thursday school")
        assertEquals(listOf(1, 2, 3, 4, 5), TimetableDays.inWeekOrder(listOf(1, 2, 3, 4, 5), weekStart = 7))
        assertEquals(listOf(6, 7, 1, 2, 3), TimetableDays.inWeekOrder(listOf(1, 2, 3, 6, 7), weekStart = 6))
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), timetables(FakeTransport(status(401))).timetable("t"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            timetables(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).timetable("t"),
        )
        // A school with the module off answers 404, the same as anything missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), timetables(FakeTransport(status(404))).timetable("t"))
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
    fun noTimetableCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer("family", "announcements"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.timetable())
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.timetable())
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theFeatureOpensTheRouteAndTheArea() = runSuspend {
        val t = FakeTransport(ok(body))
        val s = source(t, answer("timetable"))
        s.capabilities()
        assertTrue((s.timetable() as ApiResult.Ok).value.published)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.childPage("c1"))
        assertEquals(1, t.sent.size)
        assertTrue(ContractV1.TIMETABLE in ContractV1.routes)
        assertTrue(Module.TIMETABLE in answer("timetable").features)
        assertFalse(Module.TIMETABLE in answer("family").features)
    }
}
