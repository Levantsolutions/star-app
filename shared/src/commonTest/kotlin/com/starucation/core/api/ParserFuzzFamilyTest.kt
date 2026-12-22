package com.starucation.core.api

import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.MonthId
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipSignature
import kotlin.test.Test

/**
 * Robustness of the family answers (F2): overview, child, announcements, calendar, timetable, notices, events and forms.
 * Bodies from FamilyApiTest, ChildPartsTest, CalendarApiTest, TimetableApiTest, NoticesApiTest, NoticeCreateTest,
 * EventsApiTest and FormsApiTest. The fuzzer changes only the first element of a list, so a list whose elements differ
 * in kind is checked once with each kind first.
 */
class ParserFuzzFamilyTest {

    // ---- family overview, child page, announcements --------------------------------------------

    private val card = """{"id":"c1","name":"Child One","status":"ACTIVE","relation":"PARENT",
        "enrollments":[{"className":"Year 4 Maple","subject":{"id":"s","name":"Science","colorHex":"#000"}},
                       {"className":"Year 4 Maple"},{"className":"Choir"}],
        "progressPct":140,"attendancePct":null,
        "attendance30":{"present":18,"absent":1,"late":1,"excused":0,"total":20,"pct":92.6},
        "riskLevel":"LOW","latestDecision":null,"feesDueCents":0,"feesDueCount":0,"overdueCount":0,"unknown":true}"""

    private val detail = """{"child":{"id":"c1","name":"Child One","status":"ACTIVE","relation":"PARENT"},
        "enrollments":[
          {"className":"Year 4 Maple","subject":{"id":"s","name":"Science","colorHex":"#000"},
           "teachers":[{"name":"Assistant","isLead":false},{"name":"Lead","isLead":true}],"progressPct":71.4,"attendancePct":null},
          {"subject":{"id":"x","name":"No class"}}],
        "progress":[
          {"unitId":"u1","title":"Fractions","description":null,"orderIndex":1,"subject":{"id":"m","name":"Mathematics","colorHex":"#123456"},
           "lessons":6,"pct":140,"updatedAt":"2026-12-01T10:00:00Z","started":true}],
        "gradedWork":[
          {"id":"g1","title":"Quiz 3","type":"QUIZ","className":"4A","unit":"Fractions","grade":17,"points":20,"pct":85.0,
           "feedback":"Well done","gradedAt":"2026-12-02T09:00:00Z","submittedAt":null,"dueAt":null,"status":"GRADED"}],
        "attendance":{
          "rows":[{"date":"2026-12-03","status":"ABSENT","note":"Unwell","className":"4A"}],
          "counts":{"present":18,"absent":1,"late":1,"excused":0,"total":20,"pct":94.7},
          "calendar":[{"date":"2026-12-03","status":"ABSENT","schoolDay":true,"classes":["4A"],"notes":[]}]},
        "decisions":[
          {"id":"d1","horizon":"MONTHLY","decision":"PASS","note":null,"decidedAt":"2026-11-30T12:00:00Z","decidedBy":"Ms Head","className":"4A"}],
        "credentials":[{"id":"cr1","type":"BADGE","title":"Reading","verificationId":"v","issuedAt":"2026-11-01T09:00:00Z","revokedAt":null,"issuedBy":"S"}],
        "fees":[{"id":"f1","invoiceNumber":"1","description":"Term 2","amountCents":370000,"currency":"CAD","status":"OVERDUE",
                 "paidMinor":0,"adjustedMinor":0,"openMinor":370000,"netPaidMinor":0,"dueDate":"2026-12-01T05:00:00.000Z",
                 "paidAt":null,"createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":6,"canPay":false}],
        "portfolio":[{"id":"p1","title":"My poem","body":"Text","className":null,"sharedAt":"2026-11-20T08:00:00Z"}]}"""

    private val announcements = """{"items":[{"id":"a2","title":"T a2","body":"B","audience":"SCHOOL","className":null,"pinned":true,
        "publishedAt":"2026-12-02T08:00:00Z","expiresAt":null,"author":{"id":"u9","name":"Head","role":"ADMIN"}}]}"""

    @Test fun overview() = fuzz("family/overview", """{"children":[$card],"other":{}}""") { FamilyApi(it).children("tok") }

    @Test fun child() = fuzz("family/children/{id}", detail) { FamilyApi(it).child("tok", "c1") }

    @Test fun announcements() = fuzz("announcements", announcements) { FamilyApi(it).announcements("tok") }

    // ---- calendar ------------------------------------------------------------------------------

    private val calendarItems = listOf(
        """{"kind":"event","key":"event:e1","id":"e1","days":["2026-12-09","2026-12-10"],"childIds":["c1","c2"],
        "title":"Science fair","place":"Hall","startsAt":"2026-12-09T16:00:00Z","endsAt":"2026-12-10T18:00:00Z","cancelled":false,
        "className":null,"extra":1}""",
        """{"kind":"homework","key":"homework:h1","id":"h1","days":["2026-12-08"],"childIds":["c1","c2"],
        "title":"Fractions","dueAt":"2026-12-08T23:00:00Z","className":"5A","subjectName":"Maths",
        "states":[{"childId":"c1","state":"handedIn"},{"childId":"c2","state":"todo"},{"childId":"c3","state":"lost"}]}""",
        """{"kind":"payment","key":"payment:i1","id":"i1","days":["2026-12-21"],"childIds":["c1"],
        "invoiceNumber":"INV-7","description":"Term 2 tuition","dueDate":"2026-12-21T12:00:00Z","openMinor":125050,
        "currency":"CAD","canPay":true}""",
        """{"kind":"absence","key":"absence:a1","id":"a1","days":["2026-12-14","2026-12-15"],"childIds":["c2"],
        "firstDay":"2026-12-14","lastDay":"2026-12-15","reason":null,"status":"reported"}""",
        """{"kind":"pickup","key":"pickup:p1","id":"p1","days":["2026-12-11"],"childIds":["c1"],
        "day":"2026-12-11","collectorName":"Aunt","collectorRelation":null,"status":"approved"}""",
    )

    private fun calendar(first: Int): String {
        val items = listOf(calendarItems[first]) + calendarItems.filterIndexed { i, _ -> i != first }
        return """{"month":"2026-12","today":"2026-12-07","from":"2026-12-01","to":"2026-12-31",
            "items":[${items.joinToString(",")}],"truncated":false,"other":"x"}"""
    }

    @Test fun calendar() = calendarItems.indices.forEach { first ->
        fuzz("calendar (kind $first first)", calendar(first)) { CalendarApi(it).calendar("tok", MonthId(2026, 12)) }
    }

    // ---- timetable -----------------------------------------------------------------------------

    private val timetable = """{"timetable":{"id":"tt","name":"Main","days":[1,2,3,4,5],"termName":"Term 2","other":"x"},
        "periods":[{"id":"p2","label":"Lunch","startMin":720,"endMin":765,"isBreak":true},
                   {"id":"p1","label":"P1","startMin":525,"endMin":570,"isBreak":false}],
        "entries":[{"id":"e1","periodId":"p1","day":1,"classId":"k1","className":"Class k1","roomName":"R4","teacherName":"Lead","mine":true,"extra":1},
                   {"id":"e2","periodId":"p1","day":2,"classId":"k2","className":"Class k2","roomName":null,"teacherName":null,"mine":true,"extra":1}],
        "children":[{"id":"c1","name":"Child One","classIds":["k1"]},{"id":"c2","name":"Child Two","classIds":["k2"]}]}"""

    @Test fun timetable() = fuzz("family/timetable", timetable) { TimetableApi(it).timetable("tok") }

    // ---- notices -------------------------------------------------------------------------------

    private val absence = """{"id":"n1","kind":"absence","studentId":"s1","status":"OPEN","firstDay":"2026-12-15","lastDay":"2026-12-16",
        "reason":"ILLNESS","collectorName":null,"collectorRelation":null,"note":"Fever","acknowledgedAt":null,
        "createdAt":"2026-12-13T08:00:00Z","cancellable":true,"extra":1}"""

    private val pickup = """{"id":"n2","kind":"pickup","studentId":"s2","status":"ACKNOWLEDGED","firstDay":"2026-12-14",
        "lastDay":"2026-12-14","reason":null,"collectorName":"Collector Name","collectorRelation":"GRANDPARENT","note":null,
        "acknowledgedAt":"2026-12-13T09:00:00Z","createdAt":"2026-12-12T08:00:00Z","cancellable":false}"""

    @Test fun notices() {
        fuzz("family/notices (absence first)", """{"today":"2026-12-13","notices":[$absence,$pickup],"other":"x"}""") {
            NoticesApi(it).notices("tok")
        }
        fuzz("family/notices (pickup first)", """{"today":"2026-12-13","notices":[$pickup,$absence]}""") {
            NoticesApi(it).notices("tok")
        }
    }

    @Test fun cancelNotice() = fuzz("family/notices/{id} cancel", """{"notice":$absence}""") {
        NoticesApi(it).cancel("tok", "n1", NoticeKind.ABSENCE)
    }

    @Test fun createNotice() {
        fuzz("family/notices create (absence)", """{"notice":$absence}""") {
            NoticesApi(it).create("tok", NewNotice.Absence("s1", "2026-12-15", "2026-12-16", AbsenceReason.ILLNESS, "  Fever "))
        }
        fuzz("family/notices create (pickup)", """{"notice":$pickup}""") {
            NoticesApi(it).create("tok", NewNotice.Pickup("s2", "2026-12-14", "  Collector Name ", CollectorRelation.GRANDPARENT, "   "))
        }
    }

    // ---- events --------------------------------------------------------------------------------

    private val fair = """{"id":"e1","title":"Science fair","description":"Projects in the hall","place":"Hall",
        "startsAt":"2026-12-16T15:00:00Z","endsAt":"2026-12-16T17:00:00Z","audience":"SCHOOL","className":null,"groupName":null,
        "capacity":null,"cancelledAt":null,"counts":{"going":12,"maybe":3,"notGoing":1},"myResponse":"GOING",
        "children":[{"studentId":"s1","name":"Child One","response":"GOING","charge":null},
                    {"studentId":"s2","name":"Child Two","response":null,"charge":null}],"fee":null,"extra":1}"""
    private val trip = """{"id":"e2","title":"Museum trip","description":"","place":"City museum",
        "startsAt":"2027-01-12T08:00:00Z","endsAt":"2027-01-12T14:00:00Z","audience":"CLASS","className":"5A","groupName":"Year 5",
        "capacity":30,"cancelledAt":"2026-12-10T09:00:00Z","counts":{"going":0,"maybe":0,"notGoing":0},"myResponse":null,
        "children":[{"studentId":"s1","name":"Child One","response":"MAYBE","charge":{"invoiceNumber":"INV-9","status":"OPEN"}}],
        "fee":{"amountMinor":1500,"currency":"CAD","dueOn":"2027-01-05","awaitingApproval":false}}"""
    private val reply = """{"response":"NOT_GOING","counts":{"going":11,"maybe":3,"notGoing":2},"studentId":"s1","charge":null,
        "released":[{"invoiceNumber":"INV-9","kind":"VOIDED"}]}"""

    @Test fun events() {
        fuzz("events (fair first)", """{"events":[$fair,$trip],"truncated":true,"other":"x"}""") {
            EventsApi(it).events("tok", EventWindow.UPCOMING)
        }
        fuzz("events (trip first)", """{"events":[$trip,$fair],"truncated":false}""") {
            EventsApi(it).events("tok", EventWindow.PAST)
        }
    }

    @Test fun event() {
        fuzz("events/{id} (fair)", """{"event":$fair}""") { EventsApi(it).event("tok", "e1") }
        fuzz("events/{id} (trip)", """{"event":$trip}""") { EventsApi(it).event("tok", "e2") }
    }

    @Test fun eventReply() = fuzz("events/{id}/reply", reply) { EventsApi(it).reply("tok", "e2", "s1", EventResponse.NOT_GOING) }

    // ---- forms ---------------------------------------------------------------------------------

    private val forms = """{"items":[
        {"id":"f1","title":"Museum trip","description":null,"audience":"CLASS","className":"5A","status":"OPEN",
         "dueAt":"2026-12-20T17:00:00Z","permissionSlip":true,"fieldCount":0,"answered":false,"answeredAt":null,"extra":1},
        {"id":"f2","title":"Dietary needs","description":"Once a year","audience":"SCHOOL","className":null,"status":"OPEN",
         "dueAt":null,"permissionSlip":false,"fieldCount":2,"answered":true,"answeredAt":"2026-12-01T10:00:00Z"}],"other":"x"}"""

    private val slipDetail = """{"form":{"id":"f1","title":"Museum trip","description":"Coach trip","className":"5A","status":"OPEN",
        "dueAt":"2026-12-20T17:00:00Z","permissionSlip":true,"fields":[]},
        "myResponse":null,"canRespond":true,
        "slip":{"consentText":"I give permission.","formChecksum":"abc123","status":"OPEN","canSign":true,"withdrawOnly":false,
          "children":[{"id":"s2","name":"Child Two","mine":{"decision":"GRANTED","signedAt":"2026-12-02T09:00:00Z"}},
                      {"id":"s1","name":"Child One","mine":null}]}}"""

    private fun formDetail(fields: String) = """{"form":{"id":"f2","title":"Dietary needs","description":null,"className":null,"status":"OPEN",
        "dueAt":null,"permissionSlip":false,"fields":[$fields]},
        "myResponse":{"answers":{"a":"none"},"submittedAt":"2026-12-01T10:00:00Z"},"canRespond":false,"slip":null}"""
    private val text = """{"id":"a","label":"Allergies","helpText":"If any","type":"TEXT","required":true,"options":[]}"""
    private val select = """{"id":"b","label":"Meal","helpText":null,"type":"SELECT","required":false,"options":["Halal","Vegetarian"]}"""

    private val signed = """{"signed":2,"granted":1,"declined":1,"signedAt":"2026-12-13T10:00:00Z"}"""

    @Test fun forms() = fuzz("forms", forms) { FormsApi(it).forms("tok") }

    @Test fun form() {
        fuzz("forms/{id} (slip)", slipDetail) { FormsApi(it).form("tok", "f1") }
        fuzz("forms/{id} (text field first)", formDetail("$text,$select")) { FormsApi(it).form("tok", "f2") }
        fuzz("forms/{id} (select field first)", formDetail("$select,$text")) { FormsApi(it).form("tok", "f2") }
    }

    @Test fun signSlip() = fuzz("forms/{id}/slip", signed) {
        FormsApi(it).signSlip("tok", "f1", SlipSignature(listOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED), "Guardian Name", "abc123"))
    }
}
