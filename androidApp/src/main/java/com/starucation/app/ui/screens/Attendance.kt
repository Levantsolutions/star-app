package com.starucation.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.AttendanceRegister
import com.starucation.core.data.Mark
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * Attendance for the current lesson (journey 14.4): "All present", then one tap per exception, then
 * "Save register". A class of 30 takes well under 20 seconds. Wording from the platform's teacher.attendance.
 */
@Composable
fun AttendanceScreen(padding: PaddingValues, model: ShellModel) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshRegister() }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.attendance_take), style = MaterialTheme.typography.headlineSmall) }
        when (val r = state.register) {
            Load.Loading -> item { Skeleton(4) }
            is Load.Failed -> item { Notice(problemText(r.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                val register = r.value
                if (register == null) {
                    item { CenteredMessage(stringResource(R.string.attendance_none)) }
                } else {
                    item(key = register.lessonKey) { Register(register, state.registerJustSaved, model) }
                }
            }
        }
    }
}

@Composable
private fun Register(register: AttendanceRegister, justSaved: Boolean, model: ShellModel) {
    val months = MonthNames(stringArrayResource(R.array.months_short).toList())
    // Marks being edited; starts from what was saved. Never stored outside this screen.
    val marks = remember(register.lessonKey, register.saved) {
        mutableStateMapOf<String, Mark>().apply { register.pupils.forEach { p -> p.mark?.let { put(p.id, it) } } }
    }
    var partial by remember { mutableStateOf(false) }
    var empty by remember { mutableStateOf(false) }
    val save = { model.saveRegister(register.lessonKey, marks.toMap()) }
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
        register.pupils.forEach { pupil ->
            PupilRow(pupil.name, marks[pupil.id]) { marks[pupil.id] = it }
        }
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

@Composable
private fun PupilRow(name: String, mark: Mark?, onMark: (Mark) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(horizontal = StarSpace.lg, vertical = StarSpace.sm),
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            Mark.entries.forEach { m ->
                val label = markName(m)
                val description = stringResource(R.string.attendance_pupil_mark, name, label)
                FilterChip(
                    selected = mark == m,
                    onClick = { onMark(m) },
                    label = { Text(label) },
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
    }
}

@Composable
private fun markName(m: Mark): String = stringResource(
    when (m) {
        Mark.PRESENT -> R.string.attendance_present
        Mark.ABSENT -> R.string.attendance_absent
        Mark.LATE -> R.string.attendance_late
    }
)
