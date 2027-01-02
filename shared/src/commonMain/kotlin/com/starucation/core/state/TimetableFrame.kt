package com.starucation.core.state

import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableDays
import com.starucation.core.format.MonthNames
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.format.stripBidiControls
import com.starucation.core.platform.SchoolClock

/** A child's chip (Android's ChildChips): the child's name isolated, and whether it is the one shown. */
class TimetableChildChip(val childId: String, val nameText: String, val isPicked: Boolean)

/** A day's chip (Android's DayChips): its ISO day, the index of its name in `weekdays_long` (Monday 0), and whether shown. */
class TimetableDayChip(val isoDay: Int, val nameIndex: Int, val isPicked: Boolean)

/** One lesson in a period (Android's PeriodCard): its class, in its own direction, and its room and teacher, isolated. */
class TimetableLessonLine(val classText: String, val byLine: String)

/**
 * One period of the day shown (Android's PeriodCard or BreakLine): its label isolated, its start and end ("08:45") for
 * `timetable_times`, whether it is a break, and its lessons (none for a break).
 */
class TimetableSlot(
    val periodId: String,
    val labelText: String,
    val startText: String,
    val endText: String,
    val isBreak: Boolean,
    val lessons: List<TimetableLessonLine>,
)

/**
 * The timetable screen as the platform draws it (Android's TimetableScreen, Timetable.kt:55-167), from the family
 * state: the loading block, why it did not load (familyProblem's words), the kept note (I10a's, its time in the school's
 * zone), `timetable_none` when nothing is published, the term's name, the child chips when there are several, the day
 * chips in the school's week order, and the chosen day's periods, or `timetable_no_lessons`.
 */
class TimetableFrame(
    val listPhase: TodayPhase,
    private val trouble: LoadTrouble?,
    /** The kept note, grouped (detekt's few inputs, as OnboardingParts): null while the timetable is fresh. */
    val keptReading: KeptReading?,
    val published: Boolean,
    val termText: String?,
    val childChips: List<TimetableChildChip>,
    val dayChips: List<TimetableDayChip>,
    val periodSlots: List<TimetableSlot>,
    val noLessons: Boolean,
) {
    val problem: Words? get() = trouble?.words
    val problemIsRefusal: Boolean get() = trouble?.isRefusal ?: false
    val problemRetries: Boolean get() = trouble?.retries ?: false
}

/**
 * What the person chose on screen and what it starts as (Android's TimetablePick): [chosenDay] and [chosenChild] as
 * tapped (null until then), [today] the school's ISO weekday, [homeChild] Today's child, [weekStart] the school's first
 * weekday (schoolWeekStart, D-373).
 */
class TimetablePick(
    val chosenDay: Int?,
    val chosenChild: String?,
    val today: Int,
    val homeChild: String?,
    val weekStart: Int,
) {
    /** The day shown: the one chosen, else today, else the first school day, each only if the timetable has it. */
    fun dayIn(t: Timetable): Int? = chosenDay?.takeIf { it in t.days } ?: today.takeIf { it in t.days } ?: t.days.firstOrNull()

    /** The child shown: the one chosen, else Today's, else the first, each only if the timetable lists them. */
    fun childIn(t: Timetable): String? =
        chosenChild?.takeIf { id -> t.children.any { it.id == id } } ?: homeChild?.takeIf { id -> t.children.any { it.id == id } }
            ?: t.children.firstOrNull()?.id
}

/** Builds the screen from [family] for [pick], with [months] and [zone] for the kept note's time (as I10a's). */
fun timetableFrame(family: FamilyState, pick: TimetablePick, months: MonthNames, zone: String?): TimetableFrame {
    val load = family.timetable
    val t = (load as? Load.Ready)?.value
    val body = t?.let { timetableBody(it, pick) }
    return TimetableFrame(
        listPhase = when (load) {
            is Load.Ready -> TodayPhase.READY
            is Load.Failed -> TodayPhase.FAILED
            else -> TodayPhase.LOADING
        },
        trouble = (load as? Load.Failed)?.error?.let { LoadTrouble(familyProblemWords(it), isRefusal(it), isRetryable(it)) },
        keptReading = keptReadingOf(load, months, zone),
        published = t?.published ?: false,
        termText = t?.takeIf { it.published }?.termName?.let(::stripBidiControls),
        childChips = body?.children.orEmpty(),
        dayChips = body?.days.orEmpty(),
        periodSlots = body?.periodSlots.orEmpty(),
        noLessons = body?.noLessons ?: false,
    )
}

/**
 * I10a's kept note (Android's keptNote, LoadProblem.kt:63-75): why the last refresh failed while the data stays on
 * screen ([problemWords]), when the data on screen was loaded in the school's zone ([loadedTime]; null for a zone D-371
 * refuses, R3's L3 on #293), whether trying again can help, and whether it reads as a refusal.
 */
class KeptReading(val problemWords: Words, val loadedTime: String?, val mayRetry: Boolean, val asRefusal: Boolean)

/** [load]'s kept note: only for data on screen after a refresh failed; null while it is fresh or not loaded. */
fun keptReadingOf(load: Load<*>, months: MonthNames, zone: String?): KeptReading? {
    val ready = load as? Load.Ready<*> ?: return null
    val error = ready.problem ?: return null
    return KeptReading(problemWords(error), keptTimeOf(ready.refreshedAtMillis, months, zone), isRetryable(error), isRefusal(error))
}

private class TimetableBody(
    val children: List<TimetableChildChip>,
    val days: List<TimetableDayChip>,
    val periodSlots: List<TimetableSlot>,
    val noLessons: Boolean,
)

/** Android's LazyListScope.timetable (Timetable.kt:101-124), rule for rule. */
private fun timetableBody(t: Timetable, pick: TimetablePick): TimetableBody? {
    if (!t.published) return null
    val childId = pick.childIn(t)
    val children = if (t.children.size > 1) t.children.map { TimetableChildChip(it.id, isolate(it.name), it.id == childId) } else emptyList()
    val day = pick.dayIn(t) ?: return TimetableBody(children, emptyList(), emptyList(), noLessons = true)
    val days = TimetableDays.inWeekOrder(t.days, pick.weekStart).mapNotNull { d ->
        TimetableDays.iso(d)?.let { TimetableDayChip(d, it - 1, d == day) }
    }
    // A guardian sees one child's classes; a pupil's answer has no children and every entry is theirs.
    val classIds = t.children.firstOrNull { it.id == childId }?.classIds
    val entries = t.entriesOn(day, classIds).groupBy { it.periodId }
    if (entries.isEmpty()) return TimetableBody(children, days, emptyList(), noLessons = true)
    val slots = t.periods.filter { it.isBreak || entries[it.id] != null }.map { p ->
        TimetableSlot(
            periodId = p.id,
            labelText = isolate(p.label),
            startText = TimetableDays.clock(p.startMin),
            endText = TimetableDays.clock(p.endMin),
            isBreak = p.isBreak,
            lessons = if (p.isBreak) emptyList() else entries.getValue(p.id).map { e ->
                TimetableLessonLine(
                    classText = stripBidiControls(e.className),
                    // The platform's room name already says what it is ("Room 103"), so it is shown as given.
                    byLine = listOfNotNull(e.roomName?.let(::isolate), e.teacherName?.let(::isolate)).joinToString(" · "),
                )
            },
        )
    }
    return TimetableBody(children, days, slots, noLessons = false)
}

/**
 * A period's heading (Android's PeriodCard and BreakLine): its label, then its times (`timetable_times`, filled) left
 * to right, joined by " · ".
 */
fun periodHeading(labelText: String, times: String): String = labelText + " · " + leftToRight(times)

/**
 * The school's ISO weekday today, for the day the timetable opens on: the shell's school day (ShellModel.today, the
 * same call: [clock]'s today in [zone], the state's `schoolTimeZone`, by D-371's one rule), as Android's Timetable reads
 * `model.today.isoDayOfWeek()`. A missing zone reads the phone's day, as Android's does.
 */
fun timetableToday(clock: SchoolClock, zone: String?): Int = clock.today(zone).isoDayOfWeek()
