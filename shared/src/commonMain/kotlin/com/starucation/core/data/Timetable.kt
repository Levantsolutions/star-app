package com.starucation.core.data

/**
 * The published timetable of the current term (contract v1 step 1.2, feature `timetable`; wiring step 3c-1). Read
 * fresh each time and held in memory only, like the rest of the family pages (docs/SECURITY.md).
 *
 * [published] is false when the school has no published timetable; the lists are then empty.
 */
data class Timetable(
    val published: Boolean,
    val name: String? = null,
    val termName: String? = null,
    /** The school days the timetable covers, as the platform numbers them ([TimetableDays]), in the server's order. */
    val days: List<Int> = emptyList(),
    /** Periods in the order of the day: by start, then end. */
    val periods: List<Period> = emptyList(),
    val entries: List<TimetableEntry> = emptyList(),
    /** For a guardian, each linked child and the classes they are in; empty for a pupil. */
    val children: List<TimetableChild> = emptyList(),
) {
    /** The entries of one day, for the classes in [classIds] (all of them when null). */
    fun entriesOn(day: Int, classIds: Set<String>?): List<TimetableEntry> =
        entries.filter { it.day == day && (classIds == null || it.classId in classIds) }

    companion object {
        val NONE = Timetable(published = false)
    }
}

/** One period of the day. Minutes are counted from midnight in the school's zone. */
data class Period(val id: String, val label: String, val startMin: Int, val endMin: Int, val isBreak: Boolean)

/** One lesson slot: a class in a period on a day, with its room and teacher where the school gives them. */
data class TimetableEntry(
    val id: String,
    val periodId: String,
    val day: Int,
    val classId: String,
    val className: String,
    val roomName: String?,
    val teacherName: String?,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): the teacher's name. */
    override fun toString() = "TimetableEntry(id=$id, periodId=$periodId, day=$day, classId=$classId)"
}

data class TimetableChild(val id: String, val name: String, val classIds: Set<String>) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's name. */
    override fun toString() = "TimetableChild(id=$id, classes=${classIds.size})"
}

/**
 * The day numbering of the timetable: ISO, Monday 1 to Sunday 7 (confirmed by the platform for contract 21e0ab03;
 * `days[]` holds only the school's days, so a Sunday-to-Thursday school sends 1, 2, 3, 4, 7).
 */
object TimetableDays {
    val RANGE = 1..7

    /** The ISO day of the week for a platform day number, or null when it is outside the range. */
    fun iso(day: Int): Int? = day.takeIf { it in RANGE }

    /** The school's days in the order of its week, which starts on [weekStart] (ISO): 7, 1, 2, 3, 4 from a Sunday. */
    fun inWeekOrder(days: List<Int>, weekStart: Int): List<Int> = days.sortedBy { (it - weekStart + DAYS_PER_WEEK) % DAYS_PER_WEEK }

    /** "08:45" from minutes since midnight, Western digits as the glossary asks. */
    fun clock(minutes: Int): String {
        val m = minutes.coerceIn(0, MINUTES_PER_DAY - 1)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    const val MINUTES_PER_DAY = 24 * 60
    const val DAYS_PER_WEEK = 7
}
