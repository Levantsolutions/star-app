package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.AttemptState
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.TodayItem
import com.starucation.core.format.formatScore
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

/** Wiring step 5: the pupil routes (contract 21e0ab03, step pupil), their parsing, refusals and gating. */
class PupilApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun pupils(t: FakeTransport) = PupilApi(api(t))

    private val overview = """{"welcome":"Hello","clock":{"timeZone":"UTC","locale":"en"},"classes":[],
        "stats":{"overallAvg":88.5,"attendanceAvg":null,"todo":2,"awaiting":1,"gradedCount":3},
        "dueSoon":[{"id":"w2","title":"Plant cell diagram","type":"HOMEWORK","dueAt":"2026-12-09T20:00:00Z","className":"Grade 5A",
                    "points":10,"inProgress":false,"extra":1},
                   {"id":"w1","title":"Reading log","type":"HOMEWORK","dueAt":"2026-12-08T20:00:00Z","className":"Grade 5A","inProgress":true},
                   {"id":"w3","title":"No date","type":"QUIZ","dueAt":null,"className":"Grade 5A","inProgress":false},
                   {"id":"","title":"No id"},{"id":"w4","title":"  "}],
        "announcements":[],"generatedAt":"2026-12-07T10:00:00Z"}"""

    private fun task(id: String, submission: String, due: String = "\"2026-12-08T20:00:00Z\"") =
        """{"id":"$id","title":"Task $id","type":"HOMEWORK","status":"PUBLISHED","points":10,"dueAt":$due,"availableFrom":null,
            "durationMinutes":null,"className":"Grade 5A","subjectKey":"sci","subjectName":"Science","questionCount":3,"scope":"CLASS",
            "attemptsUsed":1,"maxAttempts":null,"submission":$submission}"""

    private val work = """{"tasks":[
        ${task("t1", "null")},
        ${task("t2", """{"status":"IN_PROGRESS","attempt":1,"grade":null,"feedback":null,"submittedAt":null,"gradedAt":null}""")},
        ${task("t3", """{"status":"SUBMITTED","attempt":1,"grade":null,"feedback":null,"submittedAt":"2026-12-06T10:00:00Z","gradedAt":null}""", "null")},
        ${task("t4", """{"status":"GRADED","attempt":2,"grade":9,"feedback":"Good","submittedAt":"2026-12-05T10:00:00Z","gradedAt":"2026-12-06T09:00:00Z"}""")}
        ],"generatedAt":"2026-12-07T10:00:00Z"}"""

    private val progress = """{"overallAvg":84.25,"graded":[
        {"id":"g1","assignmentId":"a1","grade":18.5,"total":20,"feedback":"Careful work.","type":"QUIZ","task":"Spelling test",
         "className":"Grade 5A","gradedAt":"2026-12-06T09:00:00Z"},
        {"id":"g2","assignmentId":"a2","grade":null,"total":null,"feedback":"  ","type":"HOMEWORK","task":"Weather diary",
         "className":"Grade 5A","gradedAt":null},
        {"id":"g3","assignmentId":"a3","grade":1,"total":2,"task":""}],"generatedAt":"2026-12-07T10:00:00Z"}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun theOverviewGivesOnlyTheWorkDueSoon() = runSuspend {
        val t = FakeTransport(ok(overview))
        val due = (pupils(t).dueSoon("tok") as ApiResult.Ok).value
        assertEquals(listOf("w2", "w1", "w3"), due.map { it.id }, "an item without an id or a title is left out")
        assertEquals("Grade 5A", due.first().className)
        assertNull(due[2].dueAt)
        assertEquals("https://app.starucation.com/api/v1/mobile/pupil/overview", t.sent.single().url)
    }

    @Test
    fun theLatestAttemptIsReadFromItsTimesOnly() = runSuspend {
        val t = FakeTransport(ok(work))
        val tasks = (pupils(t).work("tok") as ApiResult.Ok).value
        assertEquals(
            listOf(AttemptState.NONE, AttemptState.STARTED, AttemptState.HANDED_IN, AttemptState.MARKED),
            tasks.map { it.attempt },
        )
        assertEquals("Science", tasks.first().subjectName)
        assertNull(tasks[2].dueAt)
        assertEquals("https://app.starucation.com/api/v1/mobile/pupil/work", t.sent.single().url)
    }

    @Test
    fun progressKeepsTheOrderAndDropsBlankFeedback() = runSuspend {
        val t = FakeTransport(ok(progress))
        val p = (pupils(t).progress("tok") as ApiResult.Ok).value
        assertEquals(84.25, p.overallAvg)
        assertEquals(listOf("g1", "g2"), p.graded.map { it.id }, "newest first as sent; an item without a task name is left out")
        assertEquals(18.5, p.graded.first().grade)
        assertEquals(20.0, p.graded.first().total)
        assertEquals("Careful work.", p.graded.first().feedback)
        assertNull(p.graded[1].feedback, "blank feedback is not shown")
        assertNull(p.graded[1].grade)
        assertEquals("https://app.starucation.com/api/v1/mobile/pupil/progress", t.sent.single().url)
    }

    @Test
    fun anAverageOfNullIsNotAnError() = runSuspend {
        val p = (pupils(FakeTransport(ok("""{"overallAvg":null,"graded":[],"generatedAt":"x"}"""))).progress("t") as ApiResult.Ok).value
        assertNull(p.overallAvg)
        assertTrue(p.graded.isEmpty())
    }

    @Test
    fun thePupilTimetableHasTheFamilyShapeWithNoChildren() = runSuspend {
        val body = """{"timetable":{"id":"tt","name":"Main","days":[1,2,3,4,5],"termName":"Term 2"},
            "periods":[{"id":"p1","label":"P1","startMin":525,"endMin":570,"isBreak":false}],
            "entries":[{"id":"e1","periodId":"p1","day":1,"classId":"k1","className":"Grade 5A","roomName":null,"teacherName":"A Teacher","mine":true}],
            "children":[]}"""
        val t = FakeTransport(ok(body))
        val tt = (pupils(t).timetable("tok") as ApiResult.Ok).value
        assertTrue(tt.published)
        assertEquals(listOf("e1"), tt.entries.map { it.id })
        assertTrue(tt.children.isEmpty())
        assertEquals("https://app.starucation.com/api/v1/mobile/pupil/timetable", t.sent.single().url)
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val brokenWork = listOf(
            """{"generatedAt":"x"}""",
            work.replace(""""id":"t1",""", ""),
            work.replace(""","submission":null""", ""),
            work.replace(""""submittedAt":"2026-12-06T10:00:00Z"""", """"submittedAt":5"""),
        )
        brokenWork.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), pupils(FakeTransport(ok(it))).work("t"), it) }
        val brokenProgress = listOf(
            """{"graded":[],"generatedAt":"x"}""",
            progress.replace("\"overallAvg\":84.25", "\"overallAvg\":\"84\""),
            progress.replace("\"grade\":18.5", "\"grade\":\"A\""),
        )
        brokenProgress.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), pupils(FakeTransport(ok(it))).progress("t"), it) }
        assertEquals(ApiResult.Failed(ApiError.Unexpected), pupils(FakeTransport(ok("""{"welcome":null}"""))).dueSoon("t"))
    }

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), pupils(FakeTransport(status(401, """{"error":"x","code":"signed_out"}"""))).work("t"))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), pupils(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).progress("t"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), pupils(FakeTransport(status(404, """{"error":"x"}"""))).dueSoon("t"))
    }

    @Test
    fun marksUseWesternDigitsAndOneDecimalAtMost() {
        assertEquals("18", formatScore(18.0))
        assertEquals("18.5", formatScore(18.5))
        assertEquals("84.3", formatScore(84.25000001))
        assertEquals("0", formatScore(0.04))
        assertEquals("-2.5", formatScore(-2.5))
    }

    @Test
    fun theGradedDayIsTheSchoolsDay() = runSuspend {
        val t = FakeTransport(ok(progress))
        val s = source(t, answer("STUDENT", "pupil"))
        s.capabilities()
        val graded = (s.progress() as ApiResult.Ok).value.graded
        assertEquals(CalendarDate(2026, 12, 6), graded.first().gradedOn)
        assertNull(graded[1].gradedOn)
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(role: String, vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","pupil"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"$role",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":false}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"UTC","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noPupilCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer("GUARDIAN", "family", "timetable"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.homework(), "before the answer is read")
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.homework())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.progress())
        assertTrue(t.sent.isEmpty(), "a guardian never calls a pupil route")
    }

    @Test
    fun thePupilFeatureOpensWorkGradesAndTheTimetable() = runSuspend {
        val a = answer("STUDENT", "notifications", "pupil")
        assertTrue(Module.HOMEWORK in a.features)
        assertTrue(Module.GRADES in a.features)
        assertTrue(Module.TIMETABLE in a.features)
        assertFalse(Module.MESSAGES in a.features, "a pupil's token reaches no inbox")
        assertFalse(Module.FEES in a.features)
    }

    @Test
    fun aPupilsWorkIsReadOnlyAndShowsWhereItStands() = runSuspend {
        val t = FakeTransport(ok(work))
        val s = source(t, answer("STUDENT", "pupil"))
        s.capabilities()
        val list = (s.homework() as ApiResult.Ok).value
        assertTrue(list.none { it.canSubmit }, "handing in stays on the web")
        assertEquals(listOf(false, false, true, true), list.map { it.submitted })
        assertEquals(listOf(false, false, false, true), list.map { it.marked })
        assertEquals(CalendarDate(2026, 12, 8), list.first().due)
        assertNull(list[2].due, "no due date is shown as none, not guessed")
        assertNull(list.first().childName)
        assertEquals("/api/v1/mobile/pupil/work", t.sent.single().url.substringAfter(".com"))
    }

    @Test
    fun aPupilsTimetableComesFromThePupilRoute() = runSuspend {
        val t = FakeTransport(ok("""{"timetable":null,"periods":[],"entries":[],"children":[]}"""))
        val s = source(t, answer("STUDENT", "pupil"))
        s.capabilities()
        assertFalse((s.timetable() as ApiResult.Ok).value.published)
        assertEquals("/api/v1/mobile/pupil/timetable", t.sent.single().url.substringAfter(".com"))
    }

    @Test
    fun aPupilsTodayShowsTheWorkDueSoonSoonestFirst() = runSuspend {
        val t = FakeTransport(ok("""{"items":[],"unread":2,"next":null}"""), ok(overview))
        val s = source(t, answer("STUDENT", "notifications", "pupil"))
        s.capabilities()
        val items = (s.today(null) as ApiResult.Ok).value.items
        assertEquals(TodayItem.Kind.UNREAD_NOTIFICATIONS, items.first().kind)
        val due = items.drop(1)
        assertEquals(listOf("w1", "w2", "w3"), due.map { it.id }, "soonest first; no date last")
        assertTrue(due.all { it.kind == TodayItem.Kind.HOMEWORK_DUE && it.target == Module.HOMEWORK })
        assertEquals(CalendarDate(2026, 12, 8), due.first().due)
        assertEquals(listOf("/api/v1/mobile/notifications", "/api/v1/mobile/pupil/overview"), t.sent.map { it.url.substringAfter(".com").substringBefore("?") })
    }

    @Test
    fun aRefusedOverviewIsTheTodayError() = runSuspend {
        val t = FakeTransport(ok("""{"items":[],"unread":0,"next":null}"""), status(403, """{"error":"x","code":"forbidden"}"""))
        val s = source(t, answer("STUDENT", "pupil"))
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), s.today(null))
    }

    @Test
    fun aRepeatedIdIsShownOnceNeverTwice() = runSuspend {
        val t = FakeTransport(
            ok("""{"overallAvg":null,"graded":[{"id":"g1","task":"Quiz"},{"id":"g1","task":"Quiz again"}]}"""),
            ok("""{"tasks":[{"id":"t1","title":"Read","submission":null},{"id":"t1","title":"Read again","submission":null}]}"""),
        )
        assertEquals(listOf("Quiz"), (pupils(t).progress("tok") as ApiResult.Ok).value.graded.map { it.task })
        assertEquals(listOf("Read"), (pupils(t).work("tok") as ApiResult.Ok).value.map { it.title })
    }
}
