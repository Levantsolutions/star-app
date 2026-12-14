package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.Mark
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.RegisterChange
import com.starucation.core.host.ApiHost
import com.starucation.core.json.parseObject
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 6a: the teacher's classes, roster and register routes (contract 21e0ab03, step 1.4). */
class TeacherApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun teacher(t: FakeTransport) = TeacherApi(api(t))
    private val day = CalendarDate(2026, 12, 7)

    private val classes = """{"items":[
        {"id":"c1","name":"Grade 5A","gradeLevel":5,"section":"A","room":"R12","schedule":"Mon 09:00","capacity":30,"students":24,
         "assignments":3,"subject":{"id":"s1","name":"Science","color":"#123456"},"term":{"id":"t"},"teachers":[{"name":"A Colleague","isLead":true}]},
        {"id":"c2","name":"Grade 6B","gradeLevel":6,"section":"B","room":null,"schedule":"  ","capacity":30,"students":0,
         "assignments":0,"subject":null,"term":null,"teachers":[]},
        {"id":"c1","name":"Repeated","students":1}]}"""

    private val roster = """{"items":[
        {"enrollmentId":"e1","studentId":"p1","name":"Child One","classId":"c1","className":"Grade 5A","progressPct":40,"attendancePct":92.5,"risk":"HIGH"},
        {"enrollmentId":"e2","studentId":"p2","name":"Child Two","classId":"c1","className":"Grade 5A"}]}"""

    private val register = """{"class":{"id":"c1","name":"Grade 5A"},"date":"2026-12-07","month":"2026-12","windowDays":30,"rows":[
        {"enrollmentId":"e1","studentId":"p1","name":"Child One","status":"PRESENT","note":"Left at noon","attendancePct":92.5,"risk":"HIGH",
         "notice":{"kind":"ABSENCE","reason":"private","collector":"someone"}},
        {"enrollmentId":"e2","studentId":"p2","name":"Child Two","status":null,"note":null,"notice":null},
        {"enrollmentId":"e3","studentId":"p3","name":"Child Three","status":"EXCUSED","notice":null},
        {"enrollmentId":"e4","studentId":"p4","name":"Child Four","status":"SOMETHING_NEW","notice":null}],
        "monthly":{"days":[]}}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun classesKeepOnlyWhatTheScreenShows() = runSuspend {
        val t = FakeTransport(ok(classes))
        val list = (teacher(t).classes("tok") as ApiResult.Ok).value
        assertEquals(listOf("c1", "c2"), list.map { it.id }, "a repeated id is kept once")
        assertEquals("Science", list[0].subjectName)
        assertEquals("R12", list[0].room)
        assertEquals("Mon 09:00", list[0].schedule)
        assertEquals(24, list[0].students)
        assertNull(list[1].subjectName); assertNull(list[1].room); assertNull(list[1].schedule)
        assertFalse("Colleague" in list.toString() || "Grade" in list.toString(), "toString prints ids only")
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/classes", t.sent.single().url)
    }

    @Test
    fun theRosterReadsNoProgressOrRisk() = runSuspend {
        val t = FakeTransport(ok(roster))
        val list = (teacher(t).roster("tok", "c1") as ApiResult.Ok).value
        assertEquals(listOf("e1", "e2"), list.map { it.enrollmentId })
        assertEquals(92.5, list[0].attendancePct)
        assertNull(list[1].attendancePct)
        assertFalse("Child" in list.toString())
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/roster?classId=c1", t.sent.single().url)
    }

    @Test
    fun theRegisterShowsOnlyThatAFamilyNoticeExists() = runSuspend {
        val t = FakeTransport(ok(register))
        val r = (teacher(t).register("tok", "c1", null) as ApiResult.Ok).value
        assertEquals(day, r.date)
        assertEquals("Grade 5A", r.className)
        assertEquals(listOf(Mark.PRESENT, null, Mark.EXCUSED, null), r.rows.map { it.mark }, "an unknown status reads as not taken")
        assertEquals("Left at noon", r.rows[0].note)
        assertTrue(r.rows[0].familyNotice)
        assertFalse(r.rows[1].familyNotice)
        assertFalse(listOf("private", "someone", "Child", "noon").any { it in r.toString() }, "toString prints ids and counts only")
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/attendance?classId=c1", t.sent.single().url, "today: no date sent")
        val t2 = FakeTransport(ok(register))
        teacher(t2).register("tok", "c 1&x", CalendarDate(2026, 12, 4))
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/attendance?classId=c%201%26x&date=2026-12-04", t2.sent.single().url)
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        listOf(
            """{"rows":[]}""",
            register.replace(""""date":"2026-12-07",""", ""),
            register.replace(""","notice":null}""", "}"),
            register.replace(""""enrollmentId":"e1",""", ""),
        ).forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), teacher(FakeTransport(ok(it))).register("t", "c1", null), it) }
        assertEquals(ApiResult.Failed(ApiError.Unexpected), teacher(FakeTransport(ok("""{"items":[{"id":"c1"}]}"""))).classes("t"))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), teacher(FakeTransport(ok("""{"items":[{"enrollmentId":"e1"}]}"""))).roster("t", "c1"))
    }

    // ---- saving --------------------------------------------------------------------------------

    @Test
    fun onlyChangedRowsAreSentEachWithItsLoadedNote() = runSuspend {
        val loaded = (teacher(FakeTransport(ok(register))).register("t", "c1", null) as ApiResult.Ok).value
        // e1 changed (has a note), e2 newly marked (no note), e3 set to what it already was, e9 is not on this register.
        val changes = loaded.changes(mapOf("e1" to Mark.ABSENT, "e2" to Mark.LATE, "e3" to Mark.EXCUSED, "e9" to Mark.PRESENT))
        assertEquals(listOf(RegisterChange("e1", Mark.ABSENT, "Left at noon"), RegisterChange("e2", Mark.LATE, null)), changes)

        val saved = """{"saved":2,"date":"2026-12-07","counts":{},"rows":[
            {"enrollmentId":"e1","status":"ABSENT","note":"Left at noon","attendancePct":90},
            {"enrollmentId":"e2","status":"LATE","note":null}]}"""
        val t = FakeTransport(ok(saved))
        val rows = (teacher(t).save("tok", "c1", day, changes) as ApiResult.Ok).value
        val sent = t.sent.single()
        assertEquals(HttpMethod.PUT, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/attendance", sent.url)
        val body = parseObject(sent.body!!)
        assertEquals(setOf("classId", "date", "rows"), body.keys, "no other field")
        assertEquals(JsonPrimitive("c1"), body["classId"])
        assertEquals(JsonPrimitive("2026-12-07"), body["date"])
        val bodyRows = body["rows"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("e1", "e2"), bodyRows.map { (it["enrollmentId"] as JsonPrimitive).content }, "untouched rows are never sent")
        assertEquals(setOf("enrollmentId", "status", "note"), bodyRows[0].keys)
        assertEquals(JsonPrimitive("ABSENT"), bodyRows[0]["status"])
        assertEquals(JsonPrimitive("Left at noon"), bodyRows[0]["note"], "the loaded note goes back exactly")
        assertEquals(JsonNull, bodyRows[1]["note"])

        // The answer's rows become the new state; rows not sent stay as loaded.
        val after = loaded.withSaved(rows)
        assertEquals(listOf(Mark.ABSENT, Mark.LATE, Mark.EXCUSED, null), after.rows.map { it.mark })
        assertEquals(90.0, after.rows[0].attendancePct)
        assertEquals("Left at noon", after.rows[0].note)
        assertTrue(after.rows[0].familyNotice, "the notice tag is not part of a save")
    }

    @Test
    fun anImpossibleSaveIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), teacher(t).save("tok", "c1", day, emptyList()))
        val twice = listOf(RegisterChange("e1", Mark.PRESENT, null), RegisterChange("e1", Mark.ABSENT, null))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), teacher(t).save("tok", "c1", day, twice))
        val many = (1..301).map { RegisterChange("e$it", Mark.PRESENT, null) }
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), teacher(t).save("tok", "c1", day, many))
        assertTrue(t.sent.isEmpty())
        assertTrue(TeacherApi.saveBody("c1", day, (1..300).map { RegisterChange("e$it", Mark.PRESENT, null) }) != null)
    }

    // ---- refusals ------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        val one = listOf(RegisterChange("e1", Mark.PRESENT, null))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), teacher(FakeTransport(status(401, """{"error":"x","code":"signed_out"}"""))).classes("t"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("school_suspended")),
            teacher(FakeTransport(status(403, """{"error":"x","code":"school_suspended"}"""))).save("t", "c1", day, one),
        )
        assertEquals(ApiResult.Failed(ApiError.NotFound), teacher(FakeTransport(status(404, """{"error":"x"}"""))).roster("t", "other"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), teacher(FakeTransport(status(404, """{"error":"x"}"""))).register("t", "other", null))
        val invalid = teacher(FakeTransport(status(400, """{"error":"x","code":"invalid"}"""))).save("t", "c1", day, one)
        assertTrue(invalid is ApiResult.Failed && invalid.error is ApiError.Invalid, "a 400 is reported, not retried")
    }

    @Test
    fun aSaveRefusedAsInvalidIsSentOnce() = runSuspend {
        val t = FakeTransport(status(400, """{"error":"x","code":"invalid"}"""), ok("""{"rows":[]}"""))
        teacher(t).save("t", "c1", day, listOf(RegisterChange("e1", Mark.PRESENT, null)))
        assertEquals(1, t.sent.size)
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(role: String, vararg features: Pair<String, Boolean>) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.4"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"$role",
            "features":{${features.joinToString(",") { "\"${it.first}\":{\"read\":true,\"write\":${it.second}}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"UTC","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { day }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun guardiansAndPupilsNeverCallTeacherRoutes() = runSuspend {
        val one = listOf(RegisterChange("e1", Mark.PRESENT, null))
        for (a in listOf(answer("GUARDIAN", "family" to false, "inbox" to true), answer("STUDENT", "pupil" to false))) {
            val t = FakeTransport()
            val s = source(t, a)
            s.capabilities()
            t.sent.clear()
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.teachingClasses())
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.roster("c1"))
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.register("c1", null))
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.saveRegister("c1", day, one))
            assertTrue(t.sent.isEmpty())
        }
    }

    @Test
    fun eachRouteNeedsItsOwnKeyAndSavingNeedsWrite() = runSuspend {
        val one = listOf(RegisterChange("e1", Mark.PRESENT, null))
        val t = FakeTransport()
        val classesOnly = source(t, answer("TEACHER", "teacher.classes" to false))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), classesOnly.teachingClasses(), "before the answer is read")
        classesOnly.capabilities()
        t.sent.clear()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), classesOnly.register("c1", null))
        assertTrue(t.sent.isEmpty())

        val readOnly = source(t, answer("PRINCIPAL", "teacher.attendance" to false))
        readOnly.capabilities()
        t.sent.clear()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.saveRegister("c1", day, one))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.teachingClasses())
        assertTrue(t.sent.isEmpty())

        val bad = source(t, answer("TEACHER", "teacher.attendance" to true, "teacher.classes" to false))
        bad.capabilities()
        t.sent.clear()
        assertEquals(ApiResult.Failed(ApiError.NotFound), bad.register("", null))
        assertEquals(ApiResult.Failed(ApiError.NotFound), bad.roster("x".repeat(65)))
        assertTrue(t.sent.isEmpty(), "an id the platform could never have given is not sent")
    }

    @Test
    fun aTeacherWithTheKeysReachesTheRoutes() = runSuspend {
        val t = FakeTransport(ok(classes), ok(register), ok("""{"saved":1,"date":"2026-12-07","counts":{},"rows":[{"enrollmentId":"e2","status":"LATE"}]}"""))
        val s = source(t, answer("VICEPRINCIPAL", "teacher.classes" to false, "teacher.attendance" to true))
        s.capabilities()
        t.sent.clear()
        assertTrue(s.teachingClasses() is ApiResult.Ok)
        assertTrue(s.register("c1", null) is ApiResult.Ok)
        val saved = (s.saveRegister("c1", day, listOf(RegisterChange("e2", Mark.LATE, null))) as ApiResult.Ok).value
        assertEquals(Mark.LATE, saved.single().mark)
        assertNull(saved.single().note)
        assertEquals(3, t.sent.size)
    }
}
