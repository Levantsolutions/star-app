package com.starucation.core.state

import com.starucation.core.data.CalendarItem
import com.starucation.core.data.Child
import com.starucation.core.data.MonthId
import com.starucation.core.data.WorkState
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.format.stripBidiControls
import com.starucation.core.model.CalendarDate
import com.starucation.core.platform.SchoolClock

/**
 * The month bar (Android's MonthBar, Calendar.kt:134-150): the month's name and year for `calendar_month`, and whether
 * the arrows move, at most twelve months either side of the school's current month, as the platform serves.
 */
class CalendarMonthBar(val monthNameWords: Words, val canGoBack: Boolean, val canGoOn: Boolean)

/** A chip of the child filter (Android's ChildFilter): a child's name isolated, or every child when [childId] is null. */
class CalendarChildChip(val childId: String?, val nameText: String?, val isPicked: Boolean)

/** One child's state on a homework card: the child's name, isolated, when every child shows; null for the only one. */
class CalendarChildState(val nameText: String?, val stateWords: Words)

/** Who collects on a pickup card (Android's PickupBody): the collector's name and relation, isolated. */
class CalendarCollector(val nameText: String, val relationText: String?)

/**
 * What a card shows below its line: the reason a family gave for an absence (in its own direction), whose the item is
 * when every child shows (Android's "whose" line), and who collects on a pickup.
 */
class CalendarCardTail(val noteText: String?, val whoseText: String?, val collector: CalendarCollector?)

/** A part of a card's line: words, and whether they read left to right as a whole (Android's leftToRight). */
class CalendarPart(val partWords: Words, val leftToRight: Boolean)

/**
 * One card of the agenda (Android's ItemCard, Calendar.kt:174-290): its kind's words, its title (the school's or the
 * family's text, bidi controls out, in its own direction) or its title's words, whether the title is quiet (a
 * cancelled event), the line's parts joined by " · ", the homework states, and its tail.
 */
class CalendarCard(
    val cardKey: String,
    val kindWords: Words,
    val titleText: String?,
    val titleWords: Words?,
    val quiet: Boolean,
    val lineParts: List<CalendarPart>,
    val states: List<CalendarChildState>,
    val tail: CalendarCardTail,
)

/** One day of the agenda: its weekday (Monday 0), its date as every date reads, whether it is today, and its cards. */
class CalendarDayLine(val dayKey: String, val weekdayIndex: Int, val dateText: String, val isToday: Boolean, val cards: List<CalendarCard>)

/**
 * The calendar as the platform draws it (Android's CalendarScreen, Calendar.kt:69-132), for a guardian: the month bar,
 * the kept note, the loading block or why the month did not load (familyProblem's words), the child chips when there are
 * several, `calendar_truncated`, and the days with their cards, or `calendar_empty`.
 */
class CalendarFrame(
    val listPhase: TodayPhase,
    private val trouble: LoadTrouble?,
    val keptReading: KeptReading?,
    val monthBar: CalendarMonthBar,
    val childChips: List<CalendarChildChip>,
    val truncated: Boolean,
    val days: List<CalendarDayLine>,
    val isEmpty: Boolean,
) {
    val problem: Words? get() = trouble?.words
    val problemIsRefusal: Boolean get() = trouble?.isRefusal ?: false
    val problemRetries: Boolean get() = trouble?.retries ?: false
}

/**
 * What the calendar reads besides the family state (Android's CalendarView): the family's children, the child chosen on
 * screen (null: every child), the school's zone and today in it, the clock that reads each instant (D-370, D-371), the
 * shown language's month names, and its list separator (`family_list_separator`).
 */
class CalendarView(
    val children: List<Child>,
    val chosenChild: String?,
    val zone: String?,
    val today: CalendarDate,
    val clock: SchoolClock,
    val months: MonthNames,
    val separator: String,
) {
    /** The chosen child, while they are still one of the family's. Null shows every child. */
    val chosen: String? get() = chosenChild?.takeIf { id -> children.any { it.id == id } }

    /** The children's names for [ids], isolated and joined by the separator; null when none is the family's. */
    fun names(ids: List<String>): String? =
        ids.mapNotNull { id -> children.firstOrNull { it.id == id }?.name }.map(::isolate).ifEmpty { null }?.joinToString(separator)
}

/** The month the calendar shows: the one moved to, else the month loaded, else the school's current month. */
fun calendarShownMonth(family: FamilyState, today: CalendarDate): MonthId =
    family.calendarMonth ?: (family.calendar as? Load.Ready)?.value?.month ?: MonthId.of(today)

/**
 * The month one [step] from the one shown (below 0 back, above 0 on), as Android's arrows move it; null for no step or
 * past the 12 months either side of the school's current month that the platform serves.
 */
fun calendarMonthStep(family: FamilyState, today: CalendarDate, step: Int): MonthId? {
    val shown = calendarShownMonth(family, today)
    val from = MonthId.of(today).monthsUntil(shown)
    return when {
        step < 0 && from > -MonthId.MONTHS -> shown.plus(-1)
        step > 0 && from < MonthId.MONTHS -> shown.plus(1)
        else -> null
    }
}

/** Builds the calendar from [family] for [view]. */
fun calendarFrame(family: FamilyState, view: CalendarView): CalendarFrame {
    val load = family.calendar
    val month = (load as? Load.Ready)?.value
    val shown = calendarShownMonth(family, view.today)
    val current = MonthId.of(view.today)
    val agenda = month?.agenda(view.chosen).orEmpty()
    return CalendarFrame(
        listPhase = when (load) {
            is Load.Ready -> TodayPhase.READY
            is Load.Failed -> TodayPhase.FAILED
            else -> TodayPhase.LOADING
        },
        trouble = (load as? Load.Failed)?.error?.let { LoadTrouble(familyProblemWords(it), isRefusal(it), isRetryable(it)) },
        keptReading = keptReadingOf(load, view.months, view.zone),
        monthBar = CalendarMonthBar(
            monthNameWords = Words("calendar_month", listOf(view.months.short[shown.month - 1], shown.year.toString())),
            canGoBack = current.monthsUntil(shown) > -MonthId.MONTHS,
            canGoOn = current.monthsUntil(shown) < MonthId.MONTHS,
        ),
        childChips = if (month != null && view.children.size > 1) {
            listOf(CalendarChildChip(null, null, view.chosen == null)) +
                view.children.map { CalendarChildChip(it.id, isolate(it.name), it.id == view.chosen) }
        } else {
            emptyList()
        },
        truncated = month?.truncated ?: false,
        days = agenda.map { (day, items) ->
            CalendarDayLine(
                dayKey = day.iso(),
                weekdayIndex = day.isoDayOfWeek() - 1,
                dateText = formatCalendarDate(day, view.months),
                isToday = day == view.today,
                cards = items.map { calendarCard(it, day, view) },
            )
        },
        isEmpty = month != null && agenda.isEmpty(),
    )
}

/** [item] as its card, under [day]'s heading (Android's ItemCard). */
private fun calendarCard(item: CalendarItem, day: CalendarDate, view: CalendarView): CalendarCard {
    // Whose it is, when the list shows every child; homework already names each child beside their state.
    val named = item is CalendarItem.Homework && item.states.any { it.childId != null }
    val whose = if (view.chosen == null && view.children.size > 1 && !named) view.names(item.childIds) else null
    val key = "${day.iso()}/${item.key}"
    return when (item) {
        is CalendarItem.Event -> CalendarCard(
            key, Words(if (item.cancelled) "calendar_event_cancelled" else "calendar_event"), stripBidiControls(item.title), null,
            item.cancelled,
            listOfNotNull(
                eventTimes(item.startsAt, item.endsAt, view),
                item.place.takeIf { it.isNotBlank() }?.let { CalendarPart(plain(isolate(it)), false) },
                item.className?.let { CalendarPart(plain(isolate(it)), false) },
            ),
            emptyList(), CalendarCardTail(null, whose, null),
        )
        is CalendarItem.Homework -> CalendarCard(
            key, Words("calendar_homework"), stripBidiControls(item.title), null, false,
            listOfNotNull(
                item.subjectName?.let { CalendarPart(plain(isolate(it)), false) },
                CalendarPart(plain(isolate(item.className)), false),
                view.clock.momentOf(item.dueAt, view.zone)?.let { CalendarPart(Words("today_due", listOf(leftToRight(it.clock))), false) },
            ),
            homeworkStates(item, view), CalendarCardTail(null, whose, null),
        )
        is CalendarItem.Payment -> CalendarCard(
            key, Words("calendar_payment"), stripBidiControls(item.description), null, false,
            listOf(CalendarPart(plain(formatMoney(item.open)), true), CalendarPart(plain(item.invoiceNumber), true)),
            emptyList(), CalendarCardTail(null, whose, null),
        )
        is CalendarItem.Absence -> CalendarCard(
            key, Words("calendar_absence"), null,
            if (item.firstDay == item.lastDay) {
                plain(formatCalendarDate(item.firstDay, view.months))
            } else {
                Words("calendar_event_span", listOf(formatCalendarDate(item.firstDay, view.months), formatCalendarDate(item.lastDay, view.months)))
            },
            false, emptyList(), emptyList(),
            CalendarCardTail(item.reason?.takeIf { it.isNotBlank() }?.let(::stripBidiControls), whose, null),
        )
        is CalendarItem.Pickup -> CalendarCard(
            key, Words("calendar_pickup"), null, null, false, emptyList(), emptyList(),
            CalendarCardTail(null, whose, item.collectorName?.let { CalendarCollector(isolate(it), item.collectorRelation?.let(::isolate)) }),
        )
    }
}

/**
 * Android's eventTimes (Calendar.kt:204-223): "16:00–18:00" on one school day, left to right; with the dates when it
 * runs over several (`calendar_event_span`); none when a time cannot be read in the school's zone.
 */
private fun eventTimes(startsAt: String, endsAt: String, view: CalendarView): CalendarPart? {
    val start = view.clock.momentOf(startsAt, view.zone) ?: return null
    val end = view.clock.momentOf(endsAt, view.zone) ?: return null
    if (start.day == end.day) return CalendarPart(Words("timetable_times", listOf(start.clock, end.clock)), true)
    return CalendarPart(
        Words(
            "calendar_event_span",
            listOf(
                formatCalendarDate(start.day, view.months) + " " + leftToRight(start.clock),
                formatCalendarDate(end.day, view.months) + " " + leftToRight(end.clock),
            ),
        ),
        false,
    )
}

/** Android's HomeworkBody states: the chosen or only child's alone, else each named child's. */
private fun homeworkStates(h: CalendarItem.Homework, view: CalendarView): List<CalendarChildState> {
    val chosen = view.chosen
    if (chosen != null || view.children.size <= 1) {
        return listOfNotNull(h.stateFor(chosen ?: view.children.singleOrNull()?.id)?.let { CalendarChildState(null, workStateWords(it)) })
    }
    return h.states.mapNotNull { s ->
        val name = s.childId?.let { view.names(listOf(it)) } ?: return@mapNotNull null
        CalendarChildState(name, workStateWords(s.state))
    }
}

/** Android's workState (Calendar.kt:250-259). */
fun workStateWords(state: WorkState): Words = Words(
    when (state) {
        WorkState.TODO -> "calendar_state_todo"
        WorkState.STARTED -> "calendar_state_started"
        WorkState.HANDED_IN -> "homework_handed_in"
        WorkState.GRADED -> "calendar_state_graded"
        WorkState.MISSING -> "calendar_state_missing"
    },
)

/** A text shown as it is. */
private fun plain(text: String): Words = Words("", listOf(text))

