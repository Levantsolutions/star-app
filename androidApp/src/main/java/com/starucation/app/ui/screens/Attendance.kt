package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.SaveProblem
import com.starucation.core.state.TeachingState
import com.starucation.core.state.TeachingModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Segment
import com.starucation.app.ui.components.SegmentTone
import com.starucation.app.ui.components.SegmentedChoice
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.data.ClassRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterRow
import com.starucation.core.data.TeachingClass
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatScore

/**
 * A class register (journey 14.4, wiring step 6a): pick the class, then "Mark the rest present" and one tap per
 * exception, then "Save register". Today and earlier days only. Only the marks changed in this visit are sent, and
 * what the platform saved becomes the screen. Screenshots are blocked: names and marks are pupils' records. A family
 * notice shows only as a neutral tag, never its reason or who collects. Unsaved marks live in memory only. Without
 * [canMark] (the register listed for reading only) the marks show as text and the register is taken on the web.
 */
@Composable
fun AttendanceScreen(padding: PaddingValues, model: ShellModel, canMark: Boolean = true) {
    SecureWindow()
    val teaching = model.teaching
    LaunchedEffect(Unit) { teaching.refresh() }
    val state by teaching.state.collectAsState()
    val register = (state.register as? Load.Ready)?.value
    // A class or day change waits here while the teacher decides whether to leave unsaved marks behind.
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    var nothingChanged by remember { mutableStateOf(false) }
    val leave: (() -> Unit) -> Unit = { go -> if (state.edits.isEmpty()) go() else leaving = go }
    Column(Modifier.padding(padding).fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            item {
                Text(stringResource(R.string.attendance_take), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            keptNote(state.classes) { teaching.refresh() }
            when (val c = state.classes) {
                Load.Loading -> item { Skeleton(2) }
                is Load.Failed -> item { LoadProblem(c.error, teachingProblem(c.error)) { teaching.refresh() } }
                is Load.Ready -> if (c.value.isEmpty()) {
                    item { EmptyState(stringResource(R.string.classes_none)) }
                } else {
                    item { ClassChips(c.value, state.classId) { id -> if (id != state.classId) leave { teaching.chooseClass(id) } } }
                }
            }
            keptNote(state.register) { teaching.refresh() }
            when (val r = state.register) {
                null -> Unit
                Load.Loading -> item { Skeleton(4) }
                is Load.Failed -> item { LoadProblem(r.error, teachingProblem(r.error)) { teaching.refresh() } }
                is Load.Ready -> {
                    item(key = "header") {
                        val restPresent = { nothingChanged = false; teaching.markRestPresent() }
                        RegisterHeader(
                            r.value, state, nothingChanged, onStep = { forward -> leave { teaching.stepDay(forward) } },
                            onRestPresent = restPresent.takeIf { canMark },
                        )
                    }
                    if (r.value.rows.isEmpty()) item { EmptyState(stringResource(R.string.attendance_no_pupils)) }
                    items(r.value.rows, key = { it.enrollmentId }) { row ->
                        val onMark: (Mark) -> Unit = { nothingChanged = false; teaching.mark(row.enrollmentId, it) }
                        PupilRow(row, state.edits[row.enrollmentId] ?: row.mark, onMark.takeIf { canMark })
                    }
                }
            }
        }
        if (canMark && register != null && register.rows.isNotEmpty()) {
            RegisterSaveBar(register, state, teaching) { nothingChanged = it }
        }
        leaving?.let { go -> DiscardDialog(onLeave = { leaving = null; go() }, onStay = { leaving = null }) }
    }
}

/** "Save register", asking first when some pupils have no mark; [onNothingChanged] says whether there was nothing to send. */
@Composable
private fun RegisterSaveBar(register: ClassRegister, state: TeachingState, teaching: TeachingModel, onNothingChanged: (Boolean) -> Unit) {
    var partial by remember { mutableStateOf(false) }
    val confirm = rememberConfirmHaptic()
    val save = { confirm(); onNothingChanged(!teaching.save()) }
    SaveBar(
        label = stringResource(if (state.problem == SaveProblem.TRY_AGAIN) R.string.attendance_try_again else R.string.attendance_save),
        enabled = !state.saving,
    ) {
        val unmarked = register.rows.count { (state.edits[it.enrollmentId] ?: it.mark) == null }
        when {
            register.changes(state.edits).isEmpty() -> onNothingChanged(true)
            unmarked > 0 -> partial = true
            else -> save()
        }
    }
    if (partial) {
        StarAlertDialog(
            onDismissRequest = { partial = false },
            title = stringResource(R.string.attendance_partial_title),
            confirmButton = { QuietButton(stringResource(R.string.attendance_partial_confirm), { partial = false; save() }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { partial = false }) },
        )
    }
}

/** Asks before unsaved marks are left behind for another class or day. */
@Composable
internal fun DiscardDialog(onLeave: () -> Unit, onStay: () -> Unit) {
    StarAlertDialog(
        onDismissRequest = onStay,
        title = stringResource(R.string.attendance_discard_title),
        confirmButton = { QuietButton(stringResource(R.string.attendance_discard_confirm), onLeave) },
        dismissButton = { QuietButton(stringResource(R.string.cancel), onStay) },
    )
}

/** What a failed read means here: 404 is "not your class", 403 is "take it on the web", the rest as everywhere. */
@Composable
internal fun teachingProblem(error: ApiError): String = when (error) {
    ApiError.NotFound -> stringResource(R.string.attendance_not_your_class)
    is ApiError.Forbidden -> stringResource(R.string.attendance_on_web)
    else -> loadProblemText(error)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassChips(classes: List<TeachingClass>, selected: String?, onPick: (String) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        classes.forEach { c ->
            StarChip(isolate(c.name), selected = c.id == selected, onClick = { onPick(c.id) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegisterHeader(
    register: ClassRegister, state: TeachingState, nothingChanged: Boolean, onStep: (Boolean) -> Unit, onRestPresent: (() -> Unit)?,
) {
    val months = monthNames()
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        val date = formatCalendarDate(register.date, months)
        val isToday = register.date == state.today
        Text(standalone(register.className), style = MaterialTheme.typography.titleMedium.ownDirection())
        Text(
            if (isToday) stringResource(R.string.calendar_day_today, date) else date,
            style = MaterialTheme.typography.bodyMedium, color = StarColors.textMuted,
        )
        // Earlier days only: "Next day" is offered while the register shown is before the school's today.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            QuietButton(stringResource(R.string.attendance_previous_day), { onStep(false) })
            val today = state.today
            if (today != null && register.date < today) QuietButton(stringResource(R.string.attendance_next_day), { onStep(true) })
        }
        if (state.justSaved) Notice(stringResource(R.string.attendance_saved), NoticeTone.SUCCESS)
        if (nothingChanged) Notice(stringResource(R.string.attendance_nothing_changed), NoticeTone.WARNING)
        state.problem?.let { Notice(saveProblemText(it), if (it == SaveProblem.NOT_YOUR_CLASS) NoticeTone.INFO else NoticeTone.WARNING) }
        val shown = register.rows.mapNotNull { state.edits[it.enrollmentId] ?: it.mark }
        val counts = Mark.entries.associateWith { m -> shown.count { it == m } }
        Text(
            stringResource(
                R.string.attendance_counts,
                counts.getValue(Mark.PRESENT), counts.getValue(Mark.ABSENT), counts.getValue(Mark.LATE), counts.getValue(Mark.EXCUSED),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onRestPresent == null) {
            Notice(stringResource(R.string.attendance_on_web), NoticeTone.INFO)
        } else if (register.rows.isNotEmpty()) {
            SecondaryButton(stringResource(R.string.attendance_rest_present), onRestPresent)
        }
    }
}

@Composable
private fun saveProblemText(problem: SaveProblem): String = stringResource(
    when (problem) {
        SaveProblem.CHECK_MARKS -> R.string.attendance_check_marks
        SaveProblem.ON_THE_WEB -> R.string.attendance_on_web
        SaveProblem.NOT_YOUR_CLASS -> R.string.attendance_not_your_class
        SaveProblem.TRY_AGAIN -> R.string.attendance_not_saved
    }
)

/**
 * "Save register", fixed above the bottom bar. A surface, so its whole area is one TalkBack knows covers the list: a
 * pupil row scrolled under its padding is left off TalkBack's path, not read first (D-187).
 */
@Composable
private fun SaveBar(label: String, enabled: Boolean, onSave: () -> Unit) {
    // The hairline is drawn over the surface from outside it: a surface clips what it holds, which would cut the line.
    Box(Modifier.fillMaxWidth().drawWithContent { drawContent(); drawLine(StarColors.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }) {
        Surface(Modifier.fillMaxWidth(), color = StarColors.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = StarSpace.lg, vertical = StarSpace.md)) {
                PrimaryButton(label, onSave, enabled = enabled)
            }
        }
    }
}

/**
 * One pupil: the name, a neutral "Family notice today" tag when the family sent one, their attendance rate, and a
 * large segmented Present / Absent / Late / Excused; the mark shown (changed in this visit, or on file) is filled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PupilRow(row: RegisterRow, mark: Mark?, onMark: ((Mark) -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().starCard().padding(horizontal = StarSpace.md, vertical = StarSpace.md),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(row.name, style = MaterialTheme.typography.titleSmall)
        if (row.familyNotice || row.attendancePct != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
                if (row.familyNotice) StatusBadge(stringResource(R.string.attendance_family_notice), NoticeTone.INFO)
                row.attendancePct?.let { attendanceRate(it) }
            }
        }
        if (onMark == null) {
            // Read only: the mark on file as words, nothing to tap.
            mark?.let { Text(markName(it), style = MaterialTheme.typography.bodyMedium) }
        } else {
            val segments = Mark.entries.map { m ->
                val label = markName(m)
                Segment(label, tone = markTone(m), description = stringResource(R.string.attendance_pupil_mark, isolate(row.name), label))
            }
            SegmentedChoice(segments, mark?.ordinal, onSelect = { onMark(Mark.entries[it]) })
        }
    }
}

/** "Attendance 92%", the number kept left to right. */
@Composable
internal fun attendanceRate(pct: Double) = Text(
    stringResource(R.string.attendance_rate, leftToRight(formatScore(pct))),
    style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
)

private fun markTone(m: Mark) = when (m) {
    Mark.PRESENT -> SegmentTone.GOOD
    Mark.ABSENT -> SegmentTone.BAD
    Mark.LATE -> SegmentTone.CAUTION
    Mark.EXCUSED -> SegmentTone.ACCENT
}

@Composable
private fun markName(m: Mark): String = stringResource(
    when (m) {
        Mark.PRESENT -> R.string.attendance_present
        Mark.ABSENT -> R.string.attendance_absent
        Mark.LATE -> R.string.attendance_late
        Mark.EXCUSED -> R.string.attendance_excused
    }
)
