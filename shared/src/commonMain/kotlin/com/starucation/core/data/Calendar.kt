package com.starucation.core.data

import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money

/**
 * One month of the family calendar (contract v1 step 1.2, feature `calendar`; wiring step 3c-2). Read fresh each
 * time and held in memory only, like the rest of the family pages (docs/SECURITY.md).
 *
 * [today], [from] and [to] are the school's days. [truncated] is true when the platform cut the month short.
 */
data class CalendarMonth(
    val month: MonthId,
    val today: CalendarDate,
    val from: CalendarDate,
    val to: CalendarDate,
    val items: List<CalendarItem>,
    val truncated: Boolean,
) {
    /**
     * The days that have items for [childId] (every child when null), in order, each with its items in the
     * platform's order. An item with no children (a pupil's own) shows for everyone.
     */
    fun agenda(childId: String?): List<Pair<CalendarDate, List<CalendarItem>>> {
        val shown = items.filter { childId == null || it.childIds.isEmpty() || childId in it.childIds }
        return shown.flatMap { item -> item.days.map { it to item } }
            .groupBy({ it.first }, { it.second })
            .toList()
            .sortedBy { it.first }
    }
}

/** A calendar month, `YYYY-MM`. */
data class MonthId(val year: Int, val month: Int) : Comparable<MonthId> {
    init {
        require(month in 1..MONTHS) { "month out of range" }
        require(year in 1..MAX_YEAR) { "year out of range" }
    }

    override fun compareTo(other: MonthId): Int = compareValuesBy(this, other, { it.year }, { it.month })

    fun iso(): String = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}"

    /** The month [n] months later (earlier when negative). */
    fun plus(n: Int): MonthId {
        val index = year * MONTHS + (month - 1) + n
        return MonthId(index.floorDiv(MONTHS), index.mod(MONTHS) + 1)
    }

    /** Whole months from this month to [other]: positive when [other] is later. */
    fun monthsUntil(other: MonthId): Int = (other.year * MONTHS + other.month) - (year * MONTHS + month)

    companion object {
        const val MONTHS = 12
        private const val MAX_YEAR = 9999

        /** The month of a calendar date. */
        fun of(date: CalendarDate) = MonthId(date.year, date.month)

        /** Parses `YYYY-MM` only. */
        fun parse(value: String): MonthId {
            val m = Regex("""^(\d{4})-(\d{2})$""").matchEntire(value) ?: throw IllegalArgumentException("not a month")
            return MonthId(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
    }
}

/**
 * One calendar item. Every kind has a [key] unique within the month, the record's [id], the school [days] of the
 * month it falls on (in order) and the [childIds] it concerns (in the family's order; empty for a pupil). Times are
 * ISO instants, shown in the school's zone; names and titles are user text.
 */
sealed interface CalendarItem {
    val key: String
    val id: String
    val days: List<CalendarDate>
    val childIds: List<String>

    data class Event(
        override val key: String,
        override val id: String,
        override val days: List<CalendarDate>,
        override val childIds: List<String>,
        val title: String,
        val place: String,
        val startsAt: String,
        val endsAt: String,
        val cancelled: Boolean,
        val className: String?,
    ) : CalendarItem

    data class Homework(
        override val key: String,
        override val id: String,
        override val days: List<CalendarDate>,
        override val childIds: List<String>,
        val title: String,
        val dueAt: String,
        val className: String,
        val subjectName: String?,
        /** Each child's state. [HomeworkState.childId] is null for a pupil's own. */
        val states: List<HomeworkState>,
    ) : CalendarItem {
        /** The state for [childId], or the only state when there is one and no child is chosen. */
        fun stateFor(childId: String?): WorkState? =
            if (childId != null) states.firstOrNull { it.childId == childId }?.state else states.singleOrNull()?.state
    }

    /** An invoice falling due. Paying is not wired yet (fees is wiring step 4), so [canPay] is kept but not acted on. */
    data class Payment(
        override val key: String,
        override val id: String,
        override val days: List<CalendarDate>,
        override val childIds: List<String>,
        val invoiceNumber: String,
        val description: String,
        val dueDate: String,
        val open: Money,
        val canPay: Boolean,
    ) : CalendarItem

    /** A reported absence. [status] is the platform's word for where it stands; the contract does not list its values. */
    data class Absence(
        override val key: String,
        override val id: String,
        override val days: List<CalendarDate>,
        override val childIds: List<String>,
        val firstDay: CalendarDate,
        val lastDay: CalendarDate,
        val reason: String?,
        val status: String,
    ) : CalendarItem {
        /** Kept out of logs and crash text (SEC-8, D-170): the reason a family gave. */
        override fun toString() = "Absence(id=$id, days=${days.size}, children=${childIds.size}, status=$status)"
    }

    /** A pickup notice. [status] is the platform's word for where it stands; the contract does not list its values. */
    data class Pickup(
        override val key: String,
        override val id: String,
        override val days: List<CalendarDate>,
        override val childIds: List<String>,
        val day: CalendarDate,
        val collectorName: String?,
        val collectorRelation: String?,
        val status: String,
    ) : CalendarItem {
        /** Kept out of logs and crash text (SEC-8, D-170): the collector's name. */
        override fun toString() = "Pickup(id=$id, day=${day.iso()}, children=${childIds.size}, status=$status)"
    }
}

data class HomeworkState(val childId: String?, val state: WorkState)

/** A child's state on a piece of homework, as the contract lists them. */
enum class WorkState(val wire: String) {
    TODO("todo"), STARTED("started"), HANDED_IN("handedIn"), GRADED("graded"), MISSING("missing");

    companion object {
        fun of(wire: String): WorkState? = entries.firstOrNull { it.wire == wire }
    }
}
