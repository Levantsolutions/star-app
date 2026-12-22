package com.starucation.core.api

import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterChange
import com.starucation.core.model.CalendarDate
import kotlin.test.Test

/**
 * Robustness of the teacher and pupil answers (F2). Bodies from TeacherApiTest, TeacherWorkApiTest and PupilApiTest.
 * The fuzzer changes only the first element of a list, so the fullest element comes first.
 */
class ParserFuzzTeachingTest {

    // ---- teacher: classes, roster, register ----------------------------------------------------

    private val classes = """{"items":[
        {"id":"c1","name":"Grade 5A","gradeLevel":5,"section":"A","room":"R12","schedule":"Mon 09:00","capacity":30,"students":24,
         "assignments":3,"subject":{"id":"s1","name":"Science","color":"#123456"},"term":{"id":"t"},"teachers":[{"name":"A Colleague","isLead":true}]},
        {"id":"c2","name":"Grade 6B","gradeLevel":6,"section":"B","room":null,"schedule":"  ","capacity":30,"students":0,
         "assignments":0,"subject":null,"term":null,"teachers":[]}]}"""

    private val roster = """{"items":[
        {"enrollmentId":"e1","studentId":"p1","name":"Child One","classId":"c1","className":"Grade 5A","progressPct":40,"attendancePct":92.5,"risk":"HIGH"},
        {"enrollmentId":"e2","studentId":"p2","name":"Child Two","classId":"c1","className":"Grade 5A"}]}"""

    private val register = """{"class":{"id":"c1","name":"Grade 5A"},"date":"2026-12-07","month":"2026-12","windowDays":30,"rows":[
        {"enrollmentId":"e1","studentId":"p1","name":"Child One","status":"PRESENT","note":"Left at noon","attendancePct":92.5,"risk":"HIGH",
         "notice":{"kind":"ABSENCE","reason":"private","collector":"someone"}},
        {"enrollmentId":"e2","studentId":"p2","name":"Child Two","status":null,"note":null,"notice":null}],
        "monthly":{"days":[]}}"""

    private val saved = """{"saved":2,"date":"2026-12-07","counts":{},"rows":[
        {"enrollmentId":"e1","status":"ABSENT","note":"Left at noon","attendancePct":90},
        {"enrollmentId":"e2","status":"LATE","note":null}]}"""

    @Test fun classes() = fuzz("teacher/classes", classes) { TeacherApi(it).classes("tok") }

    @Test fun roster() = fuzz("teacher/roster", roster) { TeacherApi(it).roster("tok", "c1") }

    @Test fun register() = fuzz("teacher/attendance", register) { TeacherApi(it).register("tok", "c1", null) }

    @Test fun saveRegister() = fuzz("teacher/attendance save", saved) {
        TeacherApi(it).save("tok", "c1", CalendarDate(2026, 12, 7), listOf(RegisterChange("e1", Mark.ABSENT, "Left at noon"), RegisterChange("e2", Mark.LATE, null)))
    }

    // ---- teacher: assessments and grading queue ------------------------------------------------

    private val assignments = """{"items":[
        {"id":"a1","title":"Plant cells","type":"HOMEWORK","status":"PUBLISHED","points":20,"dueAt":"2026-12-09T15:00:00.000Z",
         "availableFrom":null,"durationMinutes":null,"maxAttempts":1,"autoGrade":false,"classId":"c1","className":"Grade 5A",
         "unitTitle":"Living things","submissions":12,"graded":5,"pending":7,"scope":"GROUPS","createdAt":"2026-12-01T09:00:00.000Z",
         "updatedAt":"2026-12-01T09:00:00.000Z","groups":[{"id":"g1","name":"Group One"}],"instructions":"never read","risk":"HIGH"},
        {"id":"a2","title":"Fractions","type":"QUIZ","status":"DRAFT","points":null,"dueAt":null,"availableFrom":null,
         "durationMinutes":20,"maxAttempts":null,"autoGrade":true,"classId":"c2","className":"Grade 6B","unitTitle":null,
         "submissions":-1,"graded":0,"pending":0,"scope":"CLASS","createdAt":"2026-12-01T09:00:00.000Z","updatedAt":"2026-12-01T09:00:00.000Z","groups":[]}]}"""

    private val queue = """{"items":[
        {"id":"s2","status":"SUBMITTED","attempt":2,"submittedAt":null,"hasText":false,"hasFile":false,"hasAnswers":true,
         "hasAiDraft":false,"autoScore":8,"total":10,"late":false,"student":{"id":"p2","name":"Child Two"},
         "assignment":{"id":"a2","title":"Fractions","type":"QUIZ","classId":"c2","className":"Grade 6B","autoGrade":true,"dueAt":null},
         "group":{"groupSubmissionId":"gs1","name":"Group One","submittedBy":"Child Two","members":[{"studentId":"p2","name":"Child Two","status":"x"}]}},
        {"id":"s1","status":"SUBMITTED","attempt":1,"submittedAt":"2026-12-08T10:00:00.000Z","hasText":true,"hasFile":true,
         "hasAnswers":false,"hasAiDraft":true,"autoScore":null,"total":20,"late":true,"student":{"id":"p1","name":"Child One"},
         "assignment":{"id":"a1","title":"Plant cells","type":"HOMEWORK","classId":"c1","className":"Grade 5A","autoGrade":false,"dueAt":null},
         "group":null,"text":"never read","aiDraft":"never read","progressPct":40}]}"""

    @Test fun assignments() = fuzz("teacher/assignments", assignments) { TeacherWorkApi(it).assignments("tok") }

    @Test fun gradingQueue() = fuzz("teacher/grading-queue", queue) { TeacherWorkApi(it).gradingQueue("tok") }

    // ---- pupil ---------------------------------------------------------------------------------

    private val overview = """{"welcome":"Hello","clock":{"timeZone":"UTC","locale":"en"},"classes":[],
        "stats":{"overallAvg":88.5,"attendanceAvg":null,"todo":2,"awaiting":1,"gradedCount":3},
        "dueSoon":[{"id":"w2","title":"Plant cell diagram","type":"HOMEWORK","dueAt":"2026-12-09T20:00:00Z","className":"Grade 5A",
                    "points":10,"inProgress":false,"extra":1},
                   {"id":"w3","title":"No date","type":"QUIZ","dueAt":null,"className":"Grade 5A","inProgress":false}],
        "announcements":[],"generatedAt":"2026-12-07T10:00:00Z"}"""

    private fun task(id: String, submission: String, due: String = "\"2026-12-08T20:00:00Z\"") =
        """{"id":"$id","title":"Task $id","type":"HOMEWORK","status":"PUBLISHED","points":10,"dueAt":$due,"availableFrom":null,
            "durationMinutes":null,"className":"Grade 5A","subjectKey":"sci","subjectName":"Science","questionCount":3,"scope":"CLASS",
            "attemptsUsed":1,"maxAttempts":null,"submission":$submission}"""

    private val work = """{"tasks":[
        ${task("t4", """{"status":"GRADED","attempt":2,"grade":9,"feedback":"Good","submittedAt":"2026-12-05T10:00:00Z","gradedAt":"2026-12-06T09:00:00Z"}""")},
        ${task("t1", "null")}
        ],"generatedAt":"2026-12-07T10:00:00Z"}"""

    private val progress = """{"overallAvg":84.25,"graded":[
        {"id":"g1","assignmentId":"a1","grade":18.5,"total":20,"feedback":"Careful work.","type":"QUIZ","task":"Spelling test",
         "className":"Grade 5A","gradedAt":"2026-12-06T09:00:00Z"},
        {"id":"g2","assignmentId":"a2","grade":null,"total":null,"feedback":"  ","type":"HOMEWORK","task":"Weather diary",
         "className":"Grade 5A","gradedAt":null}],"generatedAt":"2026-12-07T10:00:00Z"}"""

    private val timetable = """{"timetable":{"id":"tt","name":"Main","days":[1,2,3,4,5],"termName":"Term 2"},
        "periods":[{"id":"p1","label":"P1","startMin":525,"endMin":570,"isBreak":false}],
        "entries":[{"id":"e1","periodId":"p1","day":1,"classId":"k1","className":"Grade 5A","roomName":null,"teacherName":"A Teacher","mine":true}],
        "children":[]}"""

    @Test fun pupilOverview() = fuzz("pupil/overview", overview) { PupilApi(it).dueSoon("tok") }

    @Test fun pupilWork() = fuzz("pupil/work", work) { PupilApi(it).work("tok") }

    @Test fun pupilProgress() = fuzz("pupil/progress", progress) { PupilApi(it).progress("tok") }

    @Test fun pupilTimetable() = fuzz("pupil/timetable", timetable) { PupilApi(it).timetable("tok") }
}
