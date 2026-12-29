package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.Period
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableDays
import com.starucation.core.data.TimetableEntry
import com.starucation.core.format.isoDayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * The children's published timetable (step 1.2, feature `timetable`; wiring step 3c-1): one day at a time, for one
 * child at a time when there are several. The choices live only while the screen is open; the timetable itself is
 * held in [FamilyModel], in memory, never in saved screen state.
 */
@Composable
fun TimetableScreen(padding: PaddingValues, model: ShellModel) {
    LaunchedEffect(Unit) { model.family.refreshTimetable() }
    val state by model.family.state.collectAsState()
    val shell = model.state.collectAsState().value
    val selectedChild = shell.selectedChild
    val weekStart = weekStartOf(shell.schoolLocale)
    val today = model.today.isoDayOfWeek()
    val day = remember { mutableStateOf<Int?>(null) }
    val child = remember { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Text(stringResource(R.string.module_timetable), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        keptNote(state.timetable) { model.family.refreshTimetable() }
        when (val t = state.timetable) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(t.error, familyProblem(t.error)) { model.family.refreshTimetable() } }
            is Load.Ready -> timetable(t.value, TimetablePick(day, child, today, selectedChild), weekStart)
        }
    }
}

/** The first day of the school's week (ISO) from its locale; the phone's locale until the school's is known. */
internal fun weekStartOf(schoolLocale: String?): Int {
    val locale = schoolLocale?.let { Locale.forLanguageTag(it) }?.takeIf { it.language.isNotEmpty() } ?: Locale.getDefault()
    return WeekFields.of(locale).firstDayOfWeek.value
}

/** The day and child chosen on screen, with what they start as: today (else the first school day) and home's child. */
internal class TimetablePick(
    val day: MutableState<Int?>,
    val child: MutableState<String?>,
    private val today: Int,
    private val homeChild: String?,
) {
    fun dayIn(t: Timetable): Int? = day.value?.takeIf { it in t.days } ?: today.takeIf { it in t.days } ?: t.days.firstOrNull()

    fun childIn(t: Timetable): String? =
        child.value?.takeIf { id -> t.children.any { it.id == id } } ?: homeChild?.takeIf { id -> t.children.any { it.id == id } }
            ?: t.children.firstOrNull()?.id
}

internal fun LazyListScope.timetable(t: Timetable, pick: TimetablePick, weekStart: Int) {
    if (!t.published) {
        item { CenteredMessage(stringResource(R.string.timetable_none)) }
        return
    }
    t.termName?.let { item { FamilyMuted(standalone(it), ownDirection = true) } }
    val childId = pick.childIn(t)
    if (t.children.size > 1) item { ChildChips(t, childId) { pick.child.value = it } }
    val day = pick.dayIn(t) ?: run {
        item { CenteredMessage(stringResource(R.string.timetable_no_lessons)) }
        return
    }
    item { DayChips(TimetableDays.inWeekOrder(t.days, weekStart), day) { pick.day.value = it } }
    // A guardian sees one child's classes; a pupil's answer has no children and every entry is theirs.
    val classIds = t.children.firstOrNull { it.id == childId }?.classIds
    val entries = t.entriesOn(day, classIds).groupBy { it.periodId }
    val shown = t.periods.filter { it.isBreak || entries[it.id] != null }
    if (entries.isEmpty()) {
        item { CenteredMessage(stringResource(R.string.timetable_no_lessons)) }
        return
    }
    items(shown, key = { it.id }) { p -> if (p.isBreak) BreakLine(p) else PeriodCard(p, entries.getValue(p.id)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildChips(t: Timetable, selected: String?, onPick: (String) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        t.children.forEach { c ->
            StarChip(isolate(c.name), selected = c.id == selected, onClick = { onPick(c.id) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayChips(days: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    val names = stringArrayResource(R.array.weekdays_long)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        days.forEach { d ->
            val name = TimetableDays.iso(d)?.let { names[it - 1] } ?: d.toString()
            StarChip(name, selected = d == selected, onClick = { onPick(d) })
        }
    }
}

@Composable
private fun periodTimes(p: Period) = leftToRight(stringResource(R.string.timetable_times, TimetableDays.clock(p.startMin), TimetableDays.clock(p.endMin)))

@Composable
private fun PeriodCard(p: Period, entries: List<TimetableEntry>) = FamilyCard {
    FamilyMuted(listOf(isolate(p.label), periodTimes(p)).joinToString(" · "))
    entries.forEach { e ->
        Text(standalone(e.className), style = MaterialTheme.typography.titleMedium.ownDirection())
        val line = listOfNotNull(
            // The platform's room name already says what it is ("Room 103", "Lab 2"), so it is shown as given.
            e.roomName?.let { isolate(it) },
            e.teacherName?.let { isolate(it) },
        ).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BreakLine(p: Period) =
    Text(listOf(isolate(p.label), periodTimes(p)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
        modifier = Modifier.padding(horizontal = StarSpace.lg))
