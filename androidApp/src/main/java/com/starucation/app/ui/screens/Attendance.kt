package com.starucation.app.ui.screens

import com.starucation.app.ui.components.rememberConfirmHaptic
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Segment
import com.starucation.app.ui.components.SegmentTone
import com.starucation.app.ui.components.SegmentedChoice
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.AttendanceRegister
import com.starucation.core.data.Mark
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * Attendance for the current lesson (journey 14.4): "All present", then one tap per exception, then
 * "Save register". A class of 30 takes well under 20 seconds. Wording from the platform's teacher.attendance.
 * Top tasks and taps from home: take the register 1 (Attendance tile) + 1 (All present) + 1 (Save);
 * mark one pupil absent 1 tap on their row. "Save register" stays fixed above the bottom bar.
 */
@Composable
fun AttendanceScreen(padding: PaddingValues, model: ShellModel) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshRegister() }
    val register = (state.register as? Load.Ready)?.value
    Column(Modifier.padding(padding).fillMaxSize()) {
        // Marks being edited; starts from what was saved. Never stored outside this screen.
        val marks = remember(register?.lessonKey, register?.saved) {
            mutableStateMapOf<String, Mark>().apply { register?.pupils?.forEach { p -> p.mark?.let { put(p.id, it) } } }
        }
        var partial by remember { mutableStateOf(false) }
        var empty by remember { mutableStateOf(false) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            item { Text(stringResource(R.string.attendance_take), style = MaterialTheme.typography.headlineSmall) }
            when (val r = state.register) {
                Load.Loading -> item { Skeleton(4) }
                is Load.Failed -> item { Notice(problemText(r.error), NoticeTone.ERROR) }
                is Load.Ready -> if (register == null) {
                    item { EmptyState(stringResource(R.string.attendance_none)) }
                } else {
                    item(key = register.lessonKey) { RegisterHeader(register, state.registerJustSaved, empty, marks) }
                    items(register.pupils, key = { it.id }) { pupil -> PupilRow(pupil.name, marks[pupil.id]) { marks[pupil.id] = it } }
                }
            }
        }
        if (register != null) {
            val confirm = rememberConfirmHaptic()
            val save = { confirm(); model.saveRegister(register.lessonKey, marks.toMap()) }
            Column(
                Modifier.fillMaxWidth().background(StarColors.surface)
                    .drawBehind { drawLine(StarColors.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
                    .padding(horizontal = StarSpace.lg, vertical = StarSpace.md),
            ) {
                PrimaryButton(stringResource(R.string.attendance_save), {
                    empty = marks.isEmpty()
                    when {
                        marks.isEmpty() -> Unit
                        marks.size < register.pupils.size -> partial = true
                        else -> save()
                    }
                })
            }
            if (partial) {
                AlertDialog(
                    onDismissRequest = { partial = false },
                    title = { Text(stringResource(R.string.attendance_partial_title)) },
                    confirmButton = { QuietButton(stringResource(R.string.attendance_partial_confirm), { partial = false; save() }) },
                    dismissButton = { QuietButton(stringResource(R.string.cancel), { partial = false }) },
                )
            }
        }
    }
}

@Composable
private fun RegisterHeader(register: AttendanceRegister, justSaved: Boolean, empty: Boolean, marks: MutableMap<String, Mark>) {
    val months = MonthNames(stringArrayResource(R.array.months_short).toList())
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.two_parts, register.subject, register.className), style = MaterialTheme.typography.titleMedium)
        val time = stringResource(R.string.today_lesson_time, register.start, register.end)
        Text(
            stringResource(R.string.two_parts, formatCalendarDate(register.date, months), time),
            style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
        )
        if (justSaved) Notice(stringResource(R.string.attendance_saved), NoticeTone.SUCCESS)
        if (empty) Notice(stringResource(R.string.attendance_mark_one_first), NoticeTone.WARNING)
        val counts = Mark.entries.associateWith { m -> marks.values.count { it == m } }
        Text(
            stringResource(R.string.attendance_counts, counts.getValue(Mark.PRESENT), counts.getValue(Mark.ABSENT), counts.getValue(Mark.LATE)),
            style = MaterialTheme.typography.bodyMedium,
        )
        SecondaryButton(stringResource(R.string.attendance_all_present), { register.pupils.forEach { marks[it.id] = Mark.PRESENT } })
    }
}

/** One pupil: their name and a large segmented Present / Absent / Late; the chosen mark is filled. */
@Composable
private fun PupilRow(name: String, mark: Mark?, onMark: (Mark) -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().padding(horizontal = StarSpace.md, vertical = StarSpace.md),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        val segments = Mark.entries.map { m ->
            val label = markName(m)
            Segment(label, tone = markTone(m), description = stringResource(R.string.attendance_pupil_mark, name, label))
        }
        SegmentedChoice(segments, mark?.ordinal, onSelect = { onMark(Mark.entries[it]) })
    }
}

private fun markTone(m: Mark) = when (m) {
    Mark.PRESENT -> SegmentTone.GOOD
    Mark.ABSENT -> SegmentTone.BAD
    Mark.LATE -> SegmentTone.CAUTION
}

@Composable
private fun markName(m: Mark): String = stringResource(
    when (m) {
        Mark.PRESENT -> R.string.attendance_present
        Mark.ABSENT -> R.string.attendance_absent
        Mark.LATE -> R.string.attendance_late
    }
)
