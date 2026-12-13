package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Announcement
import com.starucation.core.data.AttendanceCounts
import com.starucation.core.data.AttendanceMark
import com.starucation.core.data.ChildAttendance
import com.starucation.core.data.ChildFee
import com.starucation.core.data.ChildPage
import com.starucation.core.data.Enrollment
import com.starucation.core.data.FamilyData
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.GradedWork
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.Period
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableChild
import com.starucation.core.data.TimetableEntry
import com.starucation.core.data.UnitProgress
import com.starucation.core.data.WorkType
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role

/** The demo's children's pages and announcements, from the made-up dataset. No network call. */
internal class DemoFamily(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
) : FamilyData {
    private val persona = data.personas.first { it.id == personaId }

    /** A linked child's page: one class line per subject on the child's timetable, and the child's invoices. */
    override suspend fun childPage(id: String): ApiResult<ChildPage> {
        if (persona.role != Role.GUARDIAN || id !in persona.children) return ApiResult.Failed(ApiError.NotFound)
        val child = data.children.first { it.id == id }
        val enrollments = data.lessons.filter { it.forId == id }.groupBy { it.subject }.map { (subject, lessons) ->
            Enrollment(child.className, subject, lessons.mapNotNull { it.teacher }.distinct(), progressPct = null, attendancePct = null)
        }
        val date = today()
        val fees = data.invoices.filter { it.forId == id }.map {
            val paid = it.paid || progress.isDone(it.id)
            val status = when {
                paid -> FeeStatus.PAID
                it.dueInDays < 0 -> FeeStatus.OVERDUE
                else -> FeeStatus.PENDING
            }
            val due = date.plusDays(it.dueInDays)
            // Noon UTC is the same calendar day in every school's zone.
            val dueAt = "${due.year}-${pad(due.month)}-${pad(due.day)}T12:00:00.000Z"
            ChildFee(it.id, it.title, if (paid) Money(0, it.amount.currency) else it.amount, status, dueAt)
        }
        return ApiResult.Ok(
            ChildPage(
                child.id, child.name, enrollments, credentials = emptyList(), fees = fees,
                progress = enrollments.mapIndexedNotNull { i, e -> e.subject?.let { unitFor(id, i, it) } },
                gradedWork = gradedFor(id, child.className),
                attendance = attendanceFor(child.className, date),
            )
        )
    }

    /** One made-up unit per subject, with a steady figure so screenshots stay the same; the last one not started yet. */
    private fun unitFor(childId: String, index: Int, subject: String): UnitProgress {
        val started = index < DEMO_STARTED_UNITS
        val pct = if (started) DEMO_BASE_PCT + (childId.length * 7 + index * 13) % DEMO_PCT_SPREAD else 0
        return UnitProgress("$childId-unit-$index", subject, subject, pct, started)
    }

    /** The child's homework, as if handed in and marked a week earlier. */
    private fun gradedFor(childId: String, className: String): List<GradedWork> =
        data.homework.filter { it.forId == childId }.mapIndexed { i, h ->
            val grade = DEMO_POINTS - 1 - i % 3
            GradedWork(
                id = "${h.id}-graded", title = h.title, type = WorkType.ASSIGNMENT, className = className,
                grade = grade, points = DEMO_POINTS, pct = grade * 100 / DEMO_POINTS, feedback = null,
                gradedAt = nowIso((i + 1) * DEMO_HOURS_PER_WEEK), returned = false,
            )
        }

    /** A steady 30 days: one absence and one late arrival among 20 marks. */
    private fun attendanceFor(className: String, today: CalendarDate) = ChildAttendance(
        AttendanceCounts(present = 18, absent = 1, late = 1, excused = 0, total = 20, pct = 95),
        listOf(
            AttendanceMark(today.plusDays(-3), MarkStatus.LATE, note = null, className = className),
            AttendanceMark(today.plusDays(-9), MarkStatus.ABSENT, note = null, className = className),
        ),
    )

    /** The school's announcements, pinned first, then newest; everyone at the school sees them. */
    override suspend fun announcements(): ApiResult<List<Announcement>> = ApiResult.Ok(
        data.announcements.filter { it.schoolId == persona.schoolId }
            .sortedWith(compareByDescending<DemoAnnouncement> { it.pinned }.thenBy { it.hoursAgo })
            .map { Announcement(it.id, it.title, it.body, className = null, pinned = it.pinned, publishedAt = nowIso(it.hoursAgo), author = null) }
    )

    /**
     * The demo's timetable, from its lessons: a guardian's children (each lesson its own class, one per subject), or
     * the persona's own lessons for anyone else. Periods are the distinct lesson times of those lessons.
     */
    override suspend fun timetable(): ApiResult<Timetable> {
        val owners = if (persona.role == Role.GUARDIAN) persona.children else listOf(persona.pupilId ?: persona.id)
        val lessons = data.lessons.filter { it.forId in owners }
        if (lessons.isEmpty()) return ApiResult.Ok(Timetable.NONE)
        val times = lessons.map { minutes(it.start) to minutes(it.end) }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        val periodOf = times.mapIndexed { i, (start, end) -> (start to end) to Period("demo-p${i + 1}", "${i + 1}", start, end, isBreak = false) }.toMap()
        val periods = periodOf.values.toList()
        val entries = lessons.mapIndexed { i, l ->
            TimetableEntry(
                id = "demo-tt-$i", periodId = periodOf.getValue(minutes(l.start) to minutes(l.end)).id, day = l.weekday,
                classId = demoClassId(l.forId, l.subject), className = l.subject, roomName = l.room, teacherName = l.teacher,
            )
        }
        val children = if (persona.role != Role.GUARDIAN) emptyList() else persona.children.map { id ->
            val child = data.children.first { it.id == id }
            TimetableChild(id, child.name, lessons.filter { it.forId == id }.map { demoClassId(id, it.subject) }.toSet())
        }
        val days = entries.map { it.day }.distinct().sorted()
        return ApiResult.Ok(Timetable(true, DEMO_TIMETABLE_NAME, demoTermName(), days, periods, entries, children))
    }

    /** The term's name in the school's data language, as the rest of its records are. */
    private fun demoTermName() = when (data.school(persona.schoolId).dataLanguage) {
        "ar" -> "الفصل الدراسي الأول"
        "fr" -> "Premier trimestre"
        else -> "Autumn term"
    }

    private fun demoClassId(owner: String, subject: String) = "demo-class-$owner-${subject.lowercase().filter { it.isLetterOrDigit() }}"

    /** Minutes since midnight from the demo's "HH:mm". */
    private fun minutes(clock: String): Int = clock.substringBefore(':').toInt() * MINUTES_PER_HOUR + clock.substringAfter(':').toInt()

    private fun pad(n: Int) = n.toString().padStart(2, '0')

    private companion object {
        const val DEMO_STARTED_UNITS = 4
        const val DEMO_BASE_PCT = 40
        const val DEMO_PCT_SPREAD = 55
        const val DEMO_POINTS = 10
        const val DEMO_HOURS_PER_WEEK = 168
        const val MINUTES_PER_HOUR = 60
        const val DEMO_TIMETABLE_NAME = "Timetable"
    }
}
