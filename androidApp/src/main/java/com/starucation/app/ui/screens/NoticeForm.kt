package com.starucation.app.ui.screens

import com.starucation.core.state.NoticesState
import com.starucation.core.state.NoticeDraft
import com.starucation.core.state.DraftProblem
import com.starucation.core.state.NoticesModel
import com.starucation.app.ui.components.PrivateTextInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeProblem
import com.starucation.core.data.NoticeRules
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate

/**
 * A new absence notice or pickup change for one child (wiring step 3d-3b), at the end of the child page's notices.
 * Everything typed lives in [NoticesModel] in memory only, never in saved screen state. Sent once on "Send to the
 * school", never retried; a refusal keeps the draft so nothing has to be written again. The words say the school reads
 * the notice and never when.
 */
internal fun LazyListScope.noticeWriting(state: NoticesState, childId: String, months: MonthNames, model: NoticesModel) {
    val today = model.today() ?: return
    if (state.sentFor == childId) item(key = "notice:sent") { Confirmation(stringResource(R.string.notices_sent)) }
    val draft = state.draft?.takeIf { it.childId == childId }
    if (draft != null) {
        item(key = "notice:form") { NoticeForm(draft, state, today, months, model) }
    } else {
        item(key = "notice:write") {
            Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                SecondaryButton(stringResource(R.string.notices_write_absence), { model.write(childId, NoticeKind.ABSENCE) })
                SecondaryButton(stringResource(R.string.notices_write_pickup), { model.write(childId, NoticeKind.PICKUP) })
            }
        }
    }
}

@Composable
private fun NoticeForm(d: NoticeDraft, state: NoticesState, today: CalendarDate, months: MonthNames, model: NoticesModel) {
    Column(
        Modifier.fillMaxWidth().starCard().padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        val absence = d.kind == NoticeKind.ABSENCE
        Text(
            stringResource(if (absence) R.string.notices_write_absence else R.string.notices_write_pickup),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() },
        )
        val problem = if (state.tried) d.problem(today) else null
        if (absence) AbsenceFields(d, today, months, model) else PickupFields(d, today, months, problem, model)
        NoteField(d.note) { v -> model.edit { it.copy(note = v.take(NoticeRules.MAX_NOTE)) } }
        problem?.let { Notice(draftProblemText(it), NoticeTone.ERROR) }
        state.sendProblem?.let { Notice(sendProblemText(it, d.kind), NoticeTone.ERROR) }
        Text(stringResource(R.string.notices_reads), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        if (state.sending) {
            FamilyMuted(stringResource(R.string.notices_sending))
        } else {
            PrimaryButton(stringResource(R.string.notices_send), model::send)
            QuietButton(stringResource(R.string.notices_discard), model::discard)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AbsenceFields(d: NoticeDraft, today: CalendarDate, months: MonthNames, model: NoticesModel) {
    val quick = listOf(stringResource(R.string.notices_today) to today, stringResource(R.string.notices_tomorrow) to today.plusDays(1))
    NoticeDayChoice(
        stringResource(R.string.notices_first_day), d.firstDay, quick,
        today.plusDays(-NoticeRules.DAYS_BACK)..today.plusDays(NoticeRules.DAYS_AHEAD), months,
    ) { day -> model.edit { it.copy(firstDay = day, lastDay = it.lastDay?.takeIf { last -> last > day }) } }
    d.firstDay?.let { first ->
        NoticeDayChoice(
            stringResource(R.string.notices_last_day), d.lastDay ?: first, listOf(stringResource(R.string.notices_same_day) to first),
            first..first.plusDays(NoticeRules.MAX_ABSENCE_DAYS - 1), months,
        ) { day -> model.edit { it.copy(lastDay = day.takeIf { last -> last != it.firstDay }) } }
    }
    Text(stringResource(R.string.notices_reason), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        AbsenceReason.entries.forEach { r ->
            StarChip(reasonText(r), selected = d.reason == r, onClick = { model.edit { it.copy(reason = r) } })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickupFields(d: NoticeDraft, today: CalendarDate, months: MonthNames, problem: DraftProblem?, model: NoticesModel) {
    val quick = listOf(stringResource(R.string.notices_today) to today, stringResource(R.string.notices_tomorrow) to today.plusDays(1))
    NoticeDayChoice(stringResource(R.string.notices_pickup_day), d.firstDay, quick, today..today.plusDays(PICKUP_PICK_DAYS), months) { day ->
        model.edit { it.copy(firstDay = day) }
    }
    LabelledField(
        label = stringResource(R.string.notices_collector), value = d.collectorName,
        onValueChange = { v -> model.edit { it.copy(collectorName = v.take(NoticeRules.MAX_NAME)) } },
        hint = stringResource(R.string.notices_collector_hint),
        isError = problem == DraftProblem.Rule(NoticeProblem.NO_NAME) || problem == DraftProblem.Rule(NoticeProblem.NAME_TOO_LONG),
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Next),
    )
    Text(stringResource(R.string.notices_relation), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        CollectorRelation.entries.forEach { r ->
            StarChip(relationText(r), selected = d.relation == r, onClick = { model.edit { it.copy(relation = r) } })
        }
    }
}

/** The optional note, with a count near the contract's limit so nothing is cut without warning. */
@Composable
private fun NoteField(note: String, onChange: (String) -> Unit) {
    val label = stringResource(R.string.notices_note_label)
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        // The field carries the label for screen readers, so the visible label is not read twice.
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics { })
        // It may say why a child is away or who collects them: no copy, no keyboard learning, no autocorrect (MASVS-GAP-3).
        PrivateTextInput(note, onChange) { guarded, privateField ->
            OutlinedTextField(
                value = note, onValueChange = guarded, minLines = 3,
                placeholder = { Text(stringResource(R.string.notices_note_hint), color = StarColors.textMuted) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                supportingText = if (note.length < NoticeRules.MAX_NOTE - NOTE_COUNT_FROM) null else {
                    { Text(stringResource(R.string.notices_note_count, note.length.toString(), NoticeRules.MAX_NOTE.toString())) }
                },
                modifier = privateField then Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
        }
    }
}

/**
 * A day: a few quick choices, or any day in [range] from a calendar. The calendar rings an ordinary day, since the
 * phone's own today can differ from the school's.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun NoticeDayChoice(
    label: String,
    day: CalendarDate?,
    quick: List<Pair<String, CalendarDate>>,
    range: ClosedRange<CalendarDate>,
    months: MonthNames,
    onDay: (CalendarDate) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        quick.forEach { (text, value) -> StarChip(text, selected = day == value, onClick = { onDay(value) }) }
        val other = day != null && quick.none { it.second == day }
        StarChip(
            if (other && day != null) formatCalendarDate(day, months) else stringResource(R.string.notices_other_day),
            selected = other, onClick = { picking = true },
        )
    }
    if (!picking) return
    val earliest = range.start.utcMillis()
    val latest = range.endInclusive.utcMillis()
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = (day ?: range.start).utcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in earliest..latest
            override fun isSelectableYear(year: Int) = year in range.start.year..range.endInclusive.year
        },
    )
    StarDatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            QuietButton(stringResource(R.string.notices_pick_day), {
                picker.selectedDateMillis?.let { onDay(calendarDateOf(it)) }
                picking = false
            })
        },
        dismissButton = { QuietButton(stringResource(R.string.cancel), { picking = false }) },
    ) {
        StarDatePicker(picker)
    }
}

@Composable
private fun draftProblemText(p: DraftProblem): String = stringResource(
    when (p) {
        DraftProblem.NoReason -> R.string.notices_need_reason
        DraftProblem.NoRelation -> R.string.notices_need_relation
        is DraftProblem.Rule -> when (p.problem) {
            NoticeProblem.NO_DAY -> R.string.notices_need_day
            NoticeProblem.ENDS_BEFORE_START -> R.string.notices_ends_before_start
            NoticeProblem.TOO_LONG -> R.string.notices_too_long
            NoticeProblem.TOO_FAR_BACK -> R.string.notices_too_far_back
            NoticeProblem.TOO_FAR_AHEAD -> R.string.notices_too_far_ahead
            NoticeProblem.PICKUP_PAST -> R.string.notices_pickup_past
            NoticeProblem.NO_NAME -> R.string.notices_need_name
            NoticeProblem.NAME_TOO_LONG -> R.string.notices_name_too_long
            NoticeProblem.NOTE_TOO_LONG -> R.string.notices_note_too_long
        }
    },
)

/** The school's refusal: its rules (422) or a notice already on file (409); anything else as everywhere else. */
@Composable
private fun sendProblemText(e: ApiError, kind: NoticeKind): String = when (e) {
    is ApiError.Invalid -> stringResource(R.string.notices_outside_rules)
    is ApiError.Conflict -> stringResource(if (kind == NoticeKind.ABSENCE) R.string.notices_overlap else R.string.notices_pickup_exists)
    else -> problemText(e)
}

/** The calendar offers a pickup day up to a year ahead; the contract sets no limit, and the school decides. */
private const val PICKUP_PICK_DAYS = 365

/** The note's count shows from this many characters before the limit. */
private const val NOTE_COUNT_FROM = 60
