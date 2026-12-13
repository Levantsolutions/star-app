package com.starucation.core.api

import com.starucation.core.data.Horizon
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.WorkType
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.parseObject
import com.starucation.core.model.CalendarDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The five ChildDetail lists of MOBILE-CONTRACT-2 (platform 21e0ab03): only the listed fields, unknown values safe. */
class ChildPartsTest {
    private val json = parseObject(
        """{
        "progress":[
          {"unitId":"u1","title":"Fractions","description":null,"orderIndex":1,"subject":{"id":"m","name":"Mathematics","colorHex":"#123456"},
           "lessons":6,"pct":140,"updatedAt":"2026-12-01T10:00:00Z","started":true},
          {"unitId":"u2","title":"Decimals","description":"d","orderIndex":2,"subject":{"id":"m","name":"Mathematics","colorHex":"#123456"},
           "lessons":4,"pct":30,"updatedAt":null,"started":false}],
        "gradedWork":[
          {"id":"g1","title":"Quiz 3","type":"QUIZ","className":"4A","unit":"Fractions","grade":17,"points":20,"pct":85.0,
           "feedback":"Well done","gradedAt":"2026-12-02T09:00:00Z","submittedAt":null,"dueAt":null,"status":"GRADED"},
          {"id":"g2","title":"Poster","type":"POSTER","className":"4A","unit":null,"grade":null,"points":10,"pct":null,
           "feedback":null,"gradedAt":null,"submittedAt":null,"dueAt":null,"status":"RETURNED"}],
        "attendance":{
          "rows":[{"date":"2026-12-03","status":"ABSENT","note":"Unwell","className":"4A"},
                  {"date":"2026-12-04","status":"SICK","note":null,"className":"4A"}],
          "counts":{"present":18,"absent":1,"late":1,"excused":0,"total":20,"pct":94.7},
          "calendar":[{"date":"2026-12-03","status":"ABSENT","schoolDay":true,"classes":["4A"],"notes":[]}]},
        "decisions":[
          {"id":"d1","horizon":"MONTHLY","decision":"PASS","note":null,"decidedAt":"2026-11-30T12:00:00Z","decidedBy":"Ms Head","className":"4A"},
          {"id":"d2","horizon":"TERMLY","decision":"FAIL","note":"n","decidedAt":"2026-11-01T12:00:00Z","decidedBy":null,"className":null},
          {"id":"d3","horizon":"DAILY","decision":"MAYBE","note":null,"decidedAt":"2026-11-01T12:00:00Z","decidedBy":null,"className":null}],
        "portfolio":[{"id":"p1","title":"My poem","body":"Text","className":null,"sharedAt":"2026-11-20T08:00:00Z"}]
        }"""
    )

    @Test
    fun progressIsClampedAndZeroUntilStarted() {
        val p = ChildParts.progress(json)
        assertEquals(listOf("Fractions", "Decimals"), p.map { it.title }, "the server's order")
        assertEquals("Mathematics", p[0].subject)
        assertEquals(100, p[0].pct)
        assertEquals(0, p[1].pct, "a unit not started shows 0 whatever is sent")
        assertFalse(p[1].started)
    }

    @Test
    fun aUnitWithoutASubjectStillShows() {
        val text = json.toString().replaceFirst("""{"id":"m","name":"Mathematics","colorHex":"#123456"}""", "null")
        val p = ChildParts.progress(parseObject(text))
        assertEquals(listOf("Fractions", "Decimals"), p.map { it.title })
        assertNull(p[0].subject)
        assertEquals("Mathematics", p[1].subject)
    }

    @Test
    fun gradedWorkRoundsAndKeepsUnknownTypes() {
        val g = ChildParts.gradedWork(json)
        assertEquals(85, g[0].pct)
        assertEquals(17, g[0].grade)
        assertEquals("Well done", g[0].feedback)
        assertFalse(g[0].returned)
        assertEquals(WorkType.OTHER, g[1].type, "an unknown type is shown as other, not dropped")
        assertNull(g[1].grade)
        assertNull(g[1].pct)
        assertTrue(g[1].returned)
    }

    @Test
    fun attendanceReadsCountsAndMarks() {
        val a = ChildParts.attendance(json)
        assertEquals(95, a.counts?.pct)
        assertEquals(20, a.counts?.total)
        assertEquals(CalendarDate(2026, 12, 3), a.marks[0].date)
        assertEquals(MarkStatus.ABSENT, a.marks[0].status)
        assertEquals("Unwell", a.marks[0].note)
        assertEquals(MarkStatus.OTHER, a.marks[1].status)
    }

    @Test
    fun attendanceCountsMayBeNull() {
        val a = ChildParts.attendance(parseObject("""{"attendance":{"rows":[],"counts":null,"calendar":[]}}"""))
        assertNull(a.counts)
        assertTrue(a.marks.isEmpty())
    }

    @Test
    fun anUnknownDecisionIsLeftOutNotGuessed() {
        val d = ChildParts.decisions(json)
        assertEquals(listOf("d1", "d2"), d.map { it.id })
        assertTrue(d[0].passed)
        assertFalse(d[1].passed)
        assertEquals(Horizon.MONTHLY, d[0].horizon)
        assertEquals(Horizon.OTHER, d[1].horizon)
        assertEquals("Ms Head", d[0].decidedBy)
    }

    @Test
    fun portfolioReadsTheSharedEntries() {
        val p = ChildParts.portfolio(json).single()
        assertEquals("My poem", p.title)
        assertNull(p.className)
    }

    @Test
    fun aBadDateOrMissingListIsAShapeError() {
        assertFailsWith<JsonShapeException> {
            ChildParts.attendance(parseObject("""{"attendance":{"rows":[{"date":"2026-12-03T00:00:00Z","status":"PRESENT","note":null,"className":"4A"}],"counts":null}}"""))
        }
        assertFailsWith<JsonShapeException> { ChildParts.portfolio(parseObject("{}")) }
    }
}
