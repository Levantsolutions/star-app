package com.starucation.core.privacy

import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.AttendanceMark
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.ChildDecision
import com.starucation.core.data.ChildPage
import com.starucation.core.data.Enrollment
import com.starucation.core.data.EventChild
import com.starucation.core.data.EventResponse
import com.starucation.core.data.GradedWork
import com.starucation.core.data.HomeworkTask
import com.starucation.core.data.Horizon
import com.starucation.core.data.Lesson
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.PortfolioEntry
import com.starucation.core.data.SignRequest
import com.starucation.core.data.SlipChild
import com.starucation.core.data.TimetableChild
import com.starucation.core.data.TimetableEntry
import com.starucation.core.data.WorkType
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.Role
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** SEC-8: names and user text never print. */
class RedactionTest {
    @Test
    fun aChildsPageNeverPrintsTheName() {
        val page = ChildPage("c1", "Ava Hughes", emptyList(), emptyList(), emptyList())
        assertFalse("Ava" in page.toString())
        assertTrue("c1" in page.toString())
    }

    @Test
    fun thePersonNeverPrintsTheirNameOrSchool() {
        val me = Me("u1", "Sam Guardian", Role.GUARDIAN, "River School", null)
        assertFalse("Sam" in me.toString())
        assertFalse("River" in me.toString())
    }

    @Test
    fun aNotificationNeverPrintsItsBody() {
        val n = NotificationItem("n1", "message", "Ava was absent today", "/x", null, "2026-12-01T00:00:00Z")
        assertFalse("Ava" in n.toString())
    }

    @Test
    fun aChildAndAnAnnouncementNeverPrintNamesOrText() {
        assertFalse("Ava" in com.starucation.core.data.Child("c1", "Ava Hughes", "4A").toString())
        val a = com.starucation.core.data.Announcement("a1", "Trip", "Ava's class goes out", null, false, null, "Ms Teacher")
        assertFalse("Ava" in a.toString())
        assertFalse("Teacher" in a.toString())
    }

    /** D-170: every other model that holds a person's name or free text (the child-safety gate's rule 6 finds them). */
    @Test
    fun theOtherModelsNeverPrintANameOrTheirText() {
        val day = CalendarDate(2026, 12, 7)
        val printed = listOf(
            CalendarItem.Absence("k", "a1", listOf(day), listOf("c1"), day, day, "Ava had a fever", "OPEN"),
            CalendarItem.Pickup("k", "p1", listOf(day), listOf("c1"), day, "Grandma Ava", "Grandparent", "OPEN"),
            EventChild("c1", "Ava Hughes", EventResponse.entries.first(), null),
            AttendanceMark(day, MarkStatus.LATE, "Ava came in at ten", "4A"),
            ChildDecision("d1", Horizon.WEEKLY, true, "Ava did well", "2026-12-07T09:00:00Z", "Ms Ava Teacher", "4A"),
            PortfolioEntry("e1", "My story", "Ava wrote this", "4A", null),
            GradedWork("g1", "Essay", WorkType.entries.first(), "4A", 9, 10, 90, "Ava, lovely work", null, true),
            SlipChild("c1", "Ava Hughes", null),
            HomeworkTask("h1", "Sheet", "Maths", "Ava Hughes", day, submitted = false, canSubmit = true),
            ApprovalRequest("r1", ApprovalKind.LEAVE, "Leave", "Ava Staff", null, null),
            SignRequest("s1", "Trip consent", "Ava Hughes", day, signed = false),
            TimetableEntry("t1", "p1", 1, "k1", "4A", "Room 1", "Mr Ava"),
            TimetableChild("c1", "Ava Hughes", setOf("k1")),
            Lesson("09:00", "09:45", "Maths", "Room 1", "Mr Ava"),
            Enrollment("4A", "Maths", listOf("Mr Ava"), 50, 90),
        ).map { it.toString() }
        printed.forEach { assertFalse("Ava" in it, "printed a name or text: $it") }
        assertTrue(printed.all { it.isNotBlank() })
    }
}
