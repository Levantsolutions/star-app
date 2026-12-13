package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Announcement
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.AttendanceCounts
import com.starucation.core.data.AttendanceMark
import com.starucation.core.data.ChildAttendance
import com.starucation.core.data.ChildFee
import com.starucation.core.data.ChildPage
import com.starucation.core.data.Enrollment
import com.starucation.core.data.FamilyData
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.GradedWork
import com.starucation.core.data.HomeworkState
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.MonthId
import com.starucation.core.data.Period
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableChild
import com.starucation.core.data.TimetableEntry
import com.starucation.core.data.UnitProgress
import com.starucation.core.data.WorkState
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
    /** The platform instant of a school-day wall-clock time ("HH:mm") in the school's zone. */
    private val atSchoolTime: (CalendarDate, String) -> String = { d, _ -> noonUtc(d) },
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

    /**
     * A month of the demo calendar for a guardian: the children's homework (one item per piece set to several of
     * them, with each child's state) and their open invoices. The demo has no events, absences or pickups. Like the
     * platform, it refuses other roles (403) and months more than 12 from the current one (400).
     */
    override suspend fun calendar(month: MonthId?): ApiResult<CalendarMonth> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val date = today()
        val current = MonthId.of(date)
        val shown = month ?: current
        if (kotlin.math.abs(current.monthsUntil(shown)) > MonthId.MONTHS) return ApiResult.Failed(ApiError.Invalid("invalid_month"))
        val from = CalendarDate(shown.year, shown.month, 1)
        val to = CalendarDate(shown.year, shown.month, CalendarDate.daysInMonth(shown.year, shown.month))
        val homework = data.homework.filter { it.forId in persona.children }
            .groupBy { Triple(it.subject, it.title, it.dueInDays) }
            .map { (k, set) ->
                val due = date.plusDays(k.third)
                val first = set.first()
                CalendarItem.Homework(
                    key = "homework:${first.id}", id = first.id, days = listOf(due), childIds = childOrder(set.map { it.forId }),
                    title = k.second, dueAt = atSchoolTime(due, HOMEWORK_DUE), className = data.children.first { it.id == first.forId }.className,
                    subjectName = k.first,
                    states = childOrder(set.map { it.forId }).map { c ->
                        val h = set.first { it.forId == c }
                        HomeworkState(c, if (progress.isDone(h.id)) WorkState.HANDED_IN else WorkState.TODO)
                    },
                )
            }
        val payments = data.invoices.filter { it.forId in persona.children && !it.paid && !progress.isDone(it.id) }.map {
            val due = date.plusDays(it.dueInDays)
            CalendarItem.Payment(
                key = "payment:${it.id}", id = it.id, days = listOf(due), childIds = listOf(it.forId),
                invoiceNumber = it.id.uppercase(), description = it.title, dueDate = noonUtc(due), open = it.amount, canPay = false,
            )
        }
        val events = demoEvents(data, persona, date, atSchoolTime).map { d ->
            val e = d.event
            CalendarItem.Event(
                key = "event:${e.id}", id = e.id, days = listOf(d.day), childIds = childOrder(e.children.map { it.studentId }),
                title = e.title, place = e.place, startsAt = e.startsAt, endsAt = e.endsAt, cancelled = e.cancelled, className = e.className,
            )
        }
        val items = (events + homework + payments).filter { item -> item.days.all { it in from..to } }
        return ApiResult.Ok(CalendarMonth(shown, date, from, to, items, truncated = false))
    }

    /** [ids] in the family's order. */
    private fun childOrder(ids: List<String>) = persona.children.filter { it in ids }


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

/** Noon UTC is the same calendar day in every school's zone. */
internal fun noonUtc(d: CalendarDate) = "${d.year}-${d.month.toString().padStart(2, '0')}-${d.day.toString().padStart(2, '0')}T12:00:00.000Z"

/** Demo homework has a due day only; the calendar shows it due at the end of the school day. */
private const val HOMEWORK_DUE = "15:00"
