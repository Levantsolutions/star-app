package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.parseObject
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 6b: the teacher's assessments and grading queue, read only (contract 21e0ab03, step 1.4). */
class TeacherWorkApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun work(t: FakeTransport) = TeacherWorkApi(api(t))

    private val assignments = """{"items":[
        {"id":"a1","title":"Plant cells","type":"HOMEWORK","status":"PUBLISHED","points":20,"dueAt":"2026-12-09T15:00:00.000Z",
         "availableFrom":null,"durationMinutes":null,"maxAttempts":1,"autoGrade":false,"classId":"c1","className":"Grade 5A",
         "unitTitle":"Living things","submissions":12,"graded":5,"pending":7,"scope":"GROUPS","createdAt":"2026-12-01T09:00:00.000Z",
         "updatedAt":"2026-12-01T09:00:00.000Z","groups":[{"id":"g1","name":"Group One"}],"instructions":"never read","risk":"HIGH"},
        {"id":"a2","title":"Fractions","type":"QUIZ","status":"DRAFT","points":null,"dueAt":null,"availableFrom":null,
         "durationMinutes":20,"maxAttempts":null,"autoGrade":true,"classId":"c2","className":"Grade 6B","unitTitle":null,
         "submissions":-1,"graded":0,"pending":0,"scope":"CLASS","createdAt":"2026-12-01T09:00:00.000Z","updatedAt":"2026-12-01T09:00:00.000Z","groups":[]},
        {"id":"a1","title":"Repeated","classId":"c1","className":"x","submissions":0,"graded":0,"pending":0}]}"""

    private val queue = """{"items":[
        {"id":"s1","status":"SUBMITTED","attempt":1,"submittedAt":"2026-12-08T10:00:00.000Z","hasText":true,"hasFile":true,
         "hasAnswers":false,"hasAiDraft":true,"autoScore":null,"total":20,"late":true,"student":{"id":"p1","name":"Child One"},
         "assignment":{"id":"a1","title":"Plant cells","type":"HOMEWORK","classId":"c1","className":"Grade 5A","autoGrade":false,"dueAt":null},
         "group":null,"text":"never read","aiDraft":"never read","progressPct":40},
        {"id":"s2","status":"SUBMITTED","attempt":2,"submittedAt":null,"hasText":false,"hasFile":false,"hasAnswers":true,
         "hasAiDraft":false,"autoScore":8,"total":10,"late":false,"student":{"id":"p2","name":"Child Two"},
         "assignment":{"id":"a2","title":"Fractions","type":"QUIZ","classId":"c2","className":"Grade 6B","autoGrade":true,"dueAt":null},
         "group":{"groupSubmissionId":"gs1","name":"Group One","submittedBy":"Child Two","members":[{"studentId":"p2","name":"Child Two","status":"x"}]}}]}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun assignmentsKeepOnlyWhatTheScreenShows() = runSuspend {
        val t = FakeTransport(ok(assignments))
        val list = (work(t).assignments("tok") as ApiResult.Ok).value
        assertEquals(listOf("a1", "a2"), list.map { it.id }, "a repeated id is kept once")
        assertEquals("Plant cells", list[0].title)
        assertEquals("Grade 5A", list[0].className)
        assertEquals("2026-12-09T15:00:00.000Z", list[0].dueAt)
        assertEquals(Triple(12, 5, 7), Triple(list[0].submissions, list[0].graded, list[0].pending))
        assertNull(list[1].dueAt)
        assertEquals(0, list[1].submissions, "a count below zero reads as zero")
        val printed = list.toString()
        assertFalse("Plant" in printed || "Grade" in printed || "Group" in printed, "toString prints ids and counts only")
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/assignments", t.sent.single().url, "no class id, so no 404 loop")
    }

    @Test
    fun theQueueReadsNamesAndFlagsButNeverTheWork() = runSuspend {
        val t = FakeTransport(ok(queue))
        val list = (work(t).gradingQueue("tok") as ApiResult.Ok).value
        assertEquals(listOf("s1", "s2"), list.map { it.id })
        assertEquals("Child One", list[0].pupilName)
        assertEquals("Plant cells", list[0].assignmentTitle)
        assertEquals("Grade 5A", list[0].className)
        assertTrue(list[0].late)
        assertNull(list[0].groupName)
        assertNull(list[1].submittedAt)
        assertEquals("Group One", list[1].groupName)
        val printed = list.toString()
        assertFalse("Child" in printed || "Plant" in printed || "Group" in printed || "never" in printed, "toString prints ids only")
        assertEquals("https://app.starucation.com/api/v1/mobile/teacher/grading-queue", t.sent.single().url)
    }

    @Test
    fun missingRequiredFieldsAreAShapeError() {
        assertFailsWith<JsonShapeException> { TeacherWorkApi.parseAssignments(parseObject("""{"items":[{"id":"a1","title":"T"}]}""")) }
        assertFailsWith<JsonShapeException> {
            TeacherWorkApi.parseQueue(parseObject("""{"items":[{"id":"s1","late":false,"assignment":{"title":"T","className":"C"}}]}"""))
        }
        assertFailsWith<JsonShapeException> { TeacherWorkApi.parseQueue(parseObject("""{"nothing":[]}""")) }
    }

    @Test
    fun atMostThreeHundredAssignmentsAreKept() {
        val many = (1..310).joinToString(",") { """{"id":"a$it","title":"T","classId":"c","className":"C","submissions":0,"graded":0,"pending":0}""" }
        assertEquals(TeacherWorkApi.MAX_ASSIGNMENTS, TeacherWorkApi.parseAssignments(parseObject("""{"items":[$many]}""")).size)
    }

    // ---- refusals ------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), work(FakeTransport(status(401, """{"error":"x","code":"signed_out"}"""))).assignments("t"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("school_suspended")),
            work(FakeTransport(status(403, """{"error":"x","code":"school_suspended"}"""))).gradingQueue("t"),
        )
        assertEquals(ApiResult.Failed(ApiError.NotFound), work(FakeTransport(status(404, """{"error":"x"}"""))).assignments("t"))
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(role: String, vararg features: Pair<String, Boolean>) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.4"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"$role",
            "features":{${features.joinToString(",") { "\"${it.first}\":{\"read\":true,\"write\":${it.second}}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"UTC","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun guardiansAndPupilsNeverCallTheseRoutes() = runSuspend {
        for (a in listOf(answer("GUARDIAN", "family" to false, "inbox" to true), answer("STUDENT", "pupil" to false))) {
            val t = FakeTransport()
            val s = source(t, a)
            s.capabilities()
            t.sent.clear()
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.assignments())
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.gradingQueue())
            assertTrue(t.sent.isEmpty())
        }
    }

    @Test
    fun eachRouteNeedsItsOwnKey() = runSuspend {
        val t = FakeTransport(ok(queue))
        val s = source(t, answer("TEACHER", "teacher.grading" to false))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.gradingQueue(), "before the answer is read")
        s.capabilities()
        t.sent.clear()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.assignments())
        assertTrue(t.sent.isEmpty())
        assertTrue(s.gradingQueue() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun aPrincipalWhoTeachesReachesTheAssignments() = runSuspend {
        val t = FakeTransport(ok(assignments))
        val s = source(t, answer("PRINCIPAL", "teacher.assignments" to false))
        s.capabilities()
        t.sent.clear()
        assertTrue(s.assignments() is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun theKeysOpenHomeworkGradesAndTheInboxForTeachers() {
        val engine = CapabilityEngine(answer("TEACHER", "teacher.assignments" to false, "teacher.grading" to false, "inbox" to true))
        assertTrue(engine.isVisibleFor(Role.TEACHER, Module.HOMEWORK))
        assertTrue(engine.isVisibleFor(Role.TEACHER, Module.GRADES))
        assertTrue(engine.isVisibleFor(Role.TEACHER, Module.MESSAGES))
        val none = CapabilityEngine(answer("TEACHER", "teacher.classes" to false))
        assertFalse(none.isVisibleFor(Role.TEACHER, Module.HOMEWORK))
        assertFalse(none.isVisibleFor(Role.TEACHER, Module.GRADES))
        assertFalse(none.isVisibleFor(Role.TEACHER, Module.MESSAGES))
    }
}
