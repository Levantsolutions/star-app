package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money

/**
 * A guardian's children and the school's announcements (contract v1 step 1.2, wiring step 3a). Every answer is read
 * fresh: nothing here is kept in the offline copy (docs/SECURITY.md).
 */
interface FamilyData {
    /** One linked child's page. A child the guardian is not linked to, or of another school, is [com.starucation.core.api.ApiError.NotFound]. */
    suspend fun childPage(id: String): ApiResult<ChildPage>

    /** The live announcements the person's audience sees, pinned first, then newest. */
    suspend fun announcements(): ApiResult<List<Announcement>>

    /** The published timetable of the current term for the person's children (or, in the demo, a pupil's own). */
    suspend fun timetable(): ApiResult<Timetable>

    /** One month of the family calendar ([month] null: the school's current month). */
    suspend fun calendar(month: MonthId?): ApiResult<CalendarMonth>
}

/**
 * The overview's summary of one child for home: the 30-day attendance and the progress, both as the school counts
 * them. Null parts are not shown. The risk level and decisions stay on the child's page on the web.
 */
data class ChildSummary(val attendancePct: Int?, val progressPct: Int?, val classNames: List<String>)

/** One class of a child: the class, its subject and teachers (lead first), with the child's progress and attendance there. */
data class Enrollment(
    val className: String,
    val subject: String?,
    val teachers: List<String>,
    val progressPct: Int?,
    val attendancePct: Int?,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): the teachers' names. */
    override fun toString() = "Enrollment(teachers=${teachers.size}, progressPct=$progressPct, attendancePct=$attendancePct)"
}

/** A credential the school issued to the child, by title; [revoked] ones stay listed and say so. */
data class Credential(val id: String, val title: String, val issuedAt: String, val revoked: Boolean)

/** One invoice of the child: what is still open, and when it is due ([dueAt], an ISO instant the screen dates in the school's zone). */
data class ChildFee(val id: String, val description: String, val open: Money, val status: FeeStatus, val dueAt: String)

enum class FeeStatus {
    PENDING, PAID, OVERDUE, CANCELLED, REFUNDED, OTHER;

    companion object {
        fun fromWire(value: String): FeeStatus = entries.firstOrNull { it.name == value && it != OTHER } ?: OTHER
    }
}

/** One linked child's page: only the parts the contract states field by field (MOBILE-CONTRACT-2 for the last five). */
data class ChildPage(
    val id: String,
    val name: String,
    val enrollments: List<Enrollment>,
    val credentials: List<Credential>,
    val fees: List<ChildFee>,
    val progress: List<UnitProgress> = emptyList(),
    val gradedWork: List<GradedWork> = emptyList(),
    val attendance: ChildAttendance = ChildAttendance(null, emptyList()),
    val decisions: List<ChildDecision> = emptyList(),
    val portfolio: List<PortfolioEntry> = emptyList(),
) {
    /** A child's name, notes, decisions and portfolio stay out of logs and crash text (SEC-8): ids and counts only. */
    override fun toString(): String =
        "ChildPage(id=$id, enrollments=${enrollments.size}, credentials=${credentials.size}, fees=${fees.size}, " +
            "progress=${progress.size}, gradedWork=${gradedWork.size}, decisions=${decisions.size}, portfolio=${portfolio.size})"
}

/** The child's progress in one published unit of a subject; [pct] is 0 to 100 and 0 until [started]. */
data class UnitProgress(val unitId: String, val title: String, val subject: String?, val pct: Int, val started: Boolean)

/** A graded or returned piece of work. [pct] is rounded; null without a grade. Dates are ISO instants. */
data class GradedWork(
    val id: String,
    val title: String,
    val type: WorkType,
    val className: String,
    val grade: Int?,
    val points: Int,
    val pct: Int?,
    val feedback: String?,
    val gradedAt: String?,
    val returned: Boolean,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): the teacher's feedback on the child's work. */
    override fun toString() = "GradedWork(id=$id, type=$type, grade=$grade, pct=$pct, returned=$returned)"
}

enum class WorkType {
    QUIZ, ASSIGNMENT, EXAM, PROJECT, OTHER;

    companion object {
        fun fromWire(value: String): WorkType = entries.firstOrNull { it.name == value && it != OTHER } ?: OTHER
    }
}

/** The last 30 days' register: the totals (null when nothing was marked) and the marks themselves. */
data class ChildAttendance(val counts: AttendanceCounts?, val marks: List<AttendanceMark>)

/** [pct] counts present and late over the marks that are not excused, rounded; null when there are none. */
data class AttendanceCounts(val present: Int, val absent: Int, val late: Int, val excused: Int, val total: Int, val pct: Int?)

/** One register mark of one class on one school day. */
data class AttendanceMark(val date: CalendarDate, val status: MarkStatus, val note: String?, val className: String) {
    /** Kept out of logs and crash text (SEC-8, D-170): the teacher's note. */
    override fun toString() = "AttendanceMark(date=${date.iso()}, status=$status)"
}

enum class MarkStatus {
    PRESENT, ABSENT, LATE, EXCUSED, OTHER;

    companion object {
        fun fromWire(value: String): MarkStatus = entries.firstOrNull { it.name == value && it != OTHER } ?: OTHER
    }
}

/** An official pass or fail decision about the child. [decidedBy] is a staff member's name; [decidedAt] an ISO instant. */
data class ChildDecision(
    val id: String,
    val horizon: Horizon,
    val passed: Boolean,
    val note: String?,
    val decidedAt: String,
    val decidedBy: String?,
    val className: String?,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): the note and who decided. */
    override fun toString() = "ChildDecision(id=$id, horizon=$horizon, passed=$passed, decidedAt=$decidedAt)"
}

enum class Horizon {
    DAILY, WEEKLY, MONTHLY, YEARLY, OTHER;

    companion object {
        fun fromWire(value: String): Horizon = entries.firstOrNull { it.name == value && it != OTHER } ?: OTHER
    }
}

/** A portfolio entry the child chose to share with guardians. Plain text. */
data class PortfolioEntry(val id: String, val title: String, val body: String, val className: String?, val sharedAt: String?) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's own work. */
    override fun toString() = "PortfolioEntry(id=$id, sharedAt=$sharedAt)"
}

/** A live announcement. Title and body are plain text written by the school; [publishedAt] is an ISO instant. */
data class Announcement(
    val id: String,
    val title: String,
    val body: String,
    val className: String?,
    val pinned: Boolean,
    val publishedAt: String?,
    val author: String?,
) {
    /** The school's text and the author's name stay out of logs and crash text (SEC-8). */
    override fun toString(): String = "Announcement(id=$id, pinned=$pinned, publishedAt=$publishedAt)"
}
