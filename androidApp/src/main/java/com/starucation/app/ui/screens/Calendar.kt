package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.Child
import com.starucation.core.data.MonthId
import com.starucation.core.data.TimetableDays
import com.starucation.core.data.WorkState
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.model.CalendarDate
import com.starucation.core.platform.SchoolZone
import com.starucation.core.platform.javaZoneOf
import com.starucation.core.platform.readSchoolZone
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * The family calendar (step 1.2, feature `calendar`; wiring step 3c-2): one month at a time as a list of days, for
 * every child or one. The month lives in [FamilyModel], in memory only; the child chosen lives only while the screen
 * is open. The platform serves 12 months either side of the school's current month, so the arrows stop there.
 */
@Composable
fun CalendarScreen(padding: PaddingValues, model: ShellModel, onOpenEvent: ((String) -> Unit)? = null) {
    LaunchedEffect(Unit) { model.family.refreshCalendar() }
    val state by model.family.state.collectAsState()
    val shell = model.state.collectAsState().value
    val current = MonthId.of(model.today)
    val shown = state.calendarMonth ?: (state.calendar as? Load.Ready)?.value?.month ?: current
    val child = remember { mutableStateOf<String?>(null) }
    val view = CalendarView(shell.children, child, shell.schoolTimeZone, model.today, stringResource(R.string.family_list_separator), onOpenEvent)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Text(stringResource(R.string.module_calendar), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        item {
            MonthBar(
                shown,
                onPrevious = { model.family.showMonth(shown.plus(-1)) }.takeIf { current.monthsUntil(shown) > -MonthId.MONTHS },
                onNext = { model.family.showMonth(shown.plus(1)) }.takeIf { current.monthsUntil(shown) < MonthId.MONTHS },
            )
        }
        keptNote(state.calendar) { model.family.refreshCalendar() }
        when (val c = state.calendar) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(c.error, familyProblem(c.error)) { model.family.refreshCalendar() } }
            is Load.Ready -> calendar(c.value, view)
        }
    }
}

/** What the agenda needs besides the month: the family's children, the chosen one, the school's zone and today. */
internal class CalendarView(
    val children: List<Child>,
    val child: MutableState<String?>,
    val zone: String?,
    val today: CalendarDate,
    /** ", " or the Arabic comma, from the strings. */
    private val separator: String,
    /** Opens an event's page in Events; null when the person cannot open Events. */
    val onOpenEvent: ((String) -> Unit)? = null,
) {
    /** The chosen child, while they are still one of the family's. Null shows every child. */
    val chosen: String? get() = child.value?.takeIf { id -> children.any { it.id == id } }

    fun names(ids: List<String>): String? =
        ids.mapNotNull { id -> children.firstOrNull { it.id == id }?.name }.map { isolate(it) }.ifEmpty { null }?.joinToString(separator)
}

internal fun LazyListScope.calendar(m: CalendarMonth, view: CalendarView) {
    if (view.children.size > 1) item { ChildFilter(view) }
    if (m.truncated) item { Notice(stringResource(R.string.calendar_truncated), NoticeTone.INFO) }
    val agenda = m.agenda(view.chosen)
    if (agenda.isEmpty()) {
        item { CenteredMessage(stringResource(R.string.calendar_empty)) }
        return
    }
    agenda.forEach { (day, items) ->
        item(key = "day:${day.iso()}") { DayHeading(day, day == view.today) }
        items(items, key = { "${day.iso()}/${it.key}" }) { ItemCard(it, view) }
    }
}

@Composable
private fun MonthBar(month: MonthId, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    val months = monthNames()
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) {
            Icon(StarIcons.previous, contentDescription = stringResource(R.string.calendar_previous))
        }
        Text(
            stringResource(R.string.calendar_month, months.short[month.month - 1], month.year.toString()),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
            Icon(StarIcons.forward, contentDescription = stringResource(R.string.calendar_next))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildFilter(view: CalendarView) {
    val chosen = view.chosen
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        StarChip(stringResource(R.string.calendar_all_children), selected = chosen == null, onClick = { view.child.value = null })
        view.children.forEach { c ->
            StarChip(isolate(c.name), selected = c.id == chosen, onClick = { view.child.value = c.id })
        }
    }
}

@Composable
private fun DayHeading(day: CalendarDate, isToday: Boolean) {
    val weekday = stringArrayResource(R.array.weekdays_long)[day.isoDayOfWeek() - 1]
    val text = stringResource(R.string.calendar_day, weekday, formatCalendarDate(day, monthNames()))
    Text(
        if (isToday) stringResource(R.string.calendar_day_today, text) else text,
        style = MaterialTheme.typography.titleSmall, color = if (isToday) StarColors.ink else StarColors.textMuted,
        modifier = Modifier.padding(top = StarSpace.sm).semantics { heading() },
    )
}

@Composable
private fun ItemCard(item: CalendarItem, view: CalendarView) = FamilyCard {
    // Whose it is, when the list shows every child; homework already names each child beside their state.
    val named = item is CalendarItem.Homework && item.states.any { it.childId != null }
    val whose = if (view.chosen == null && view.children.size > 1 && !named) view.names(item.childIds) else null
    when (item) {
        is CalendarItem.Event -> {
            EventBody(item, view.zone)
            view.onOpenEvent?.let { open -> QuietButton(stringResource(R.string.events_open), { open(item.id) }) }
        }
        is CalendarItem.Homework -> HomeworkBody(item, view)
        is CalendarItem.Payment -> PaymentBody(item)
        is CalendarItem.Absence -> AbsenceBody(item)
        is CalendarItem.Pickup -> PickupBody(item)
    }
    whose?.let { FamilyMuted(it) }
}

@Composable
private fun EventBody(e: CalendarItem.Event, zone: String?) {
    FamilyMuted(if (e.cancelled) stringResource(R.string.calendar_event_cancelled) else stringResource(R.string.calendar_event))
    Text(standalone(e.title), style = MaterialTheme.typography.titleMedium.ownDirection(), color = if (e.cancelled) StarColors.textMuted else StarColors.ink)
    val line = listOfNotNull(eventTimes(e.startsAt, e.endsAt, zone), e.place.takeIf { it.isNotBlank() }?.let { isolate(it) }, e.className?.let { isolate(it) })
    if (line.isNotEmpty()) Text(line.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
}

/**
 * "16:00–18:00" on one school day ([withDay] puts the day first, for lists that are not under a day heading); with
 * the dates when it runs over several. Null when a time is not an instant.
 */
@Composable
internal fun eventTimes(startsAt: String, endsAt: String, zone: String?, withDay: Boolean = false): String? {
    val start = schoolMoment(startsAt, zone)
    val end = schoolMoment(endsAt, zone)
    if (start == null || end == null) return null
    val months = monthNames()
    if (start.first == end.first && withDay) {
        val weekday = stringArrayResource(R.array.weekdays_long)[start.first.isoDayOfWeek() - 1]
        val day = stringResource(R.string.calendar_day, weekday, formatCalendarDate(start.first, months))
        // Isolated and separated, so the day's year never runs into the times in either direction.
        return "${isolate(day)} · ${leftToRight(stringResource(R.string.timetable_times, start.second, end.second))}"
    }
    if (start.first == end.first) return leftToRight(stringResource(R.string.timetable_times, start.second, end.second))
    return stringResource(
        R.string.calendar_event_span,
        "${formatCalendarDate(start.first, months)} ${leftToRight(start.second)}",
        "${formatCalendarDate(end.first, months)} ${leftToRight(end.second)}",
    )
}

/** The school day and clock time of a platform instant. */
private fun schoolMoment(iso: String, zone: String?): Pair<CalendarDate, String>? {
    val day = schoolDate(iso, zone) ?: return null
    val clock = schoolClock(iso, zone) ?: return null
    return day to clock
}

@Composable
private fun HomeworkBody(h: CalendarItem.Homework, view: CalendarView) {
    FamilyMuted(stringResource(R.string.calendar_homework))
    Text(standalone(h.title), style = MaterialTheme.typography.titleMedium.ownDirection())
    val due = schoolClock(h.dueAt, view.zone)?.let { stringResource(R.string.today_due, leftToRight(it)) }
    val line = listOfNotNull(h.subjectName?.let { isolate(it) }, isolate(h.className), due)
    Text(line.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    val chosen = view.chosen
    val states = if (chosen != null || view.children.size <= 1) {
        listOfNotNull(h.stateFor(chosen ?: view.children.singleOrNull()?.id)?.let { workState(it) })
    } else {
        h.states.mapNotNull { s ->
            val name = s.childId?.let { view.names(listOf(it)) } ?: return@mapNotNull null
            stringResource(R.string.calendar_child_state, name, workState(s.state))
        }
    }
    if (states.isNotEmpty()) FamilyMuted(states.joinToString(" · "))
}

@Composable
private fun workState(s: WorkState): String = stringResource(
    when (s) {
        WorkState.TODO -> R.string.calendar_state_todo
        WorkState.STARTED -> R.string.calendar_state_started
        WorkState.HANDED_IN -> R.string.homework_handed_in
        WorkState.GRADED -> R.string.calendar_state_graded
        WorkState.MISSING -> R.string.calendar_state_missing
    }
)

/** Paying from the calendar waits for the fees step (wiring step 4); the item says what is due. */
@Composable
private fun PaymentBody(p: CalendarItem.Payment) {
    FamilyMuted(stringResource(R.string.calendar_payment))
    Text(standalone(p.description), style = MaterialTheme.typography.titleMedium.ownDirection())
    Text(listOf(leftToRight(formatMoney(p.open)), leftToRight(p.invoiceNumber)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
}

/** The platform's status words for absences and pickups are not listed in the contract, so they are not shown. */
@Composable
private fun AbsenceBody(a: CalendarItem.Absence) {
    FamilyMuted(stringResource(R.string.calendar_absence))
    val months = monthNames()
    val span = if (a.firstDay == a.lastDay) formatCalendarDate(a.firstDay, months)
    else stringResource(R.string.calendar_event_span, formatCalendarDate(a.firstDay, months), formatCalendarDate(a.lastDay, months))
    Text(span, style = MaterialTheme.typography.titleMedium)
    a.reason?.takeIf { it.isNotBlank() }?.let { Text(standalone(it), style = MaterialTheme.typography.bodyMedium.ownDirection()) }
}

@Composable
private fun PickupBody(p: CalendarItem.Pickup) {
    FamilyMuted(stringResource(R.string.calendar_pickup))
    val who = p.collectorName?.let { name ->
        p.collectorRelation?.let { stringResource(R.string.calendar_collector_relation, isolate(name), isolate(it)) } ?: isolate(name)
    }
    val title = who?.let { stringResource(R.string.calendar_collected_by, it) } ?: stringResource(R.string.calendar_pickup)
    Text(title, style = MaterialTheme.typography.titleMedium)
}

/**
 * The clock time of a platform instant in the school's zone, "16:00" in Western digits; null when it is not an instant,
 * or the school's zone is not a region name (D-371).
 */
internal fun schoolClock(iso: String, schoolZone: String?, fallback: ZoneId = ZoneId.systemDefault()): String? {
    val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null
    // The common rule (D-371): the phone's zone while none is known; none for a text that is not a region name.
    val zone = when (val read = readSchoolZone(schoolZone)) {
        SchoolZone.Phone -> fallback
        else -> javaZoneOf(read) ?: return null
    }
    val t = instant.atZone(zone).toLocalTime()
    return TimetableDays.clock(t.hour * MINUTES_PER_HOUR + t.minute)
}

private const val MINUTES_PER_HOUR = 60
