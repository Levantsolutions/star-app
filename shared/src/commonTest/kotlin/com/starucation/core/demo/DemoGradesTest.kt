package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.PupilGrade
import com.starucation.core.data.PupilProgress
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The demo's graded work (wiring step 5): the student's own, newest first, with the average of the percentages. */
class DemoGradesTest {
    private val data = DemoDataset(
        schema = 1,
        schools = listOf(DemoSchool("school", "Demo School", "en", "en", rtl = false, "UTC", "CAD", THEME, emptySet())),
        personas = listOf(
            DemoPersona("student", "school", Role.STUDENT, "Child One", emptyList(), pupilId = "pupil-1"),
            DemoPersona("guardian", "school", Role.GUARDIAN, "Guardian One", listOf("pupil-1")),
        ),
        children = emptyList(), classes = emptyList(), pupils = emptyList(), lessons = emptyList(), homework = emptyList(),
        notifications = emptyList(), messages = emptyList(), invoices = emptyList(), signRequests = emptyList(), forms = emptyList(),
        expenseClaims = emptyList(), leave = emptyList(), approvals = emptyList(),
        grades = listOf(
            DemoGrade("g-old", "pupil-1", "Old quiz", "Class A", 15, 20, null, daysAgo = 9),
            DemoGrade("g-new", "pupil-1", "New quiz", "Class A", 9, 10, "Good work", daysAgo = 2),
            DemoGrade("g-other", "pupil-2", "Not mine", "Class B", 1, 10, null, daysAgo = 1),
        ),
    )

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private fun grades(persona: String) =
        DemoSource(data, DemoProgress(Memory), persona, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })

    @Test
    fun theStudentSeesOnlyTheirOwnNewestFirstWithTheAverage() = runSuspend {
        val p = (grades("student").progress() as ApiResult.Ok).value
        assertEquals(listOf("g-new", "g-old"), p.graded.map { it.id })
        assertEquals(CalendarDate(2026, 12, 5), p.graded.first().gradedOn)
        // (90 + 75) / 2
        assertEquals(82.5, p.overallAvg)
    }

    @Test
    fun anotherRoleIsAnsweredAsNotFound() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.NotFound), grades("guardian").progress())
    }

    @Test
    fun printingNeverShowsAMarkFeedbackOrTask() {
        val g = PupilGrade("g1", "Spelling test", "Class A", 17.0, 20.0, "Lovely handwriting", "2026-12-01T10:00:00Z")
        val text = PupilProgress(85.0, listOf(g)).toString() + g.toString()
        listOf("Spelling", "Class A", "17", "20", "Lovely", "85").forEach { assertFalse(it in text, "printed $it") }
    }
}

private const val THEME = "classic"
