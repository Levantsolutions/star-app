package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.BackButton
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.isolate
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.data.TeachingClass

/**
 * A teacher's classes (wiring step 6a): each class with its subject, room, schedule and number of students; a tap
 * opens the roster (names and attendance rate only, no progress or risk label). "Take the register" opens that class
 * in Attendance when the account has it. Screenshots are blocked because the roster names pupils.
 */
@Composable
fun ClassesScreen(padding: PaddingValues, model: ShellModel, onTakeRegister: (() -> Unit)?) {
    SecureWindow()
    val teaching = model.teaching
    LaunchedEffect(Unit) { teaching.refresh(withRegister = false) }
    val state by teaching.state.collectAsState()
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    val take: ((String) -> Unit)? = onTakeRegister?.let { open ->
        { id ->
            val go = {
                if (id != state.classId) teaching.chooseClass(id)
                open()
            }
            // Unsaved marks of another class are not dropped without asking.
            if (state.edits.isEmpty() || id == state.classId) go() else leaving = go
        }
    }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        val rosterOf = state.rosterOf
        val classes = (state.classes as? Load.Ready)?.value.orEmpty()
        if (rosterOf != null) {
            item { BackButton { teaching.showRoster(null) } }
            val shown = classes.firstOrNull { it.id == rosterOf }
            item {
                Text(
                    shown?.name ?: stringResource(R.string.module_classes),
                    style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() },
                )
            }
            if (shown != null && take != null) item { SecondaryButton(stringResource(R.string.classes_take_register), { take(shown.id) }) }
            keptNote(state.roster) { teaching.refresh(withRegister = false) }
            when (val r = state.roster) {
                null, Load.Loading -> item { Skeleton(4) }
                is Load.Failed -> item { LoadProblem(r.error, teachingProblem(r.error)) { teaching.refresh(withRegister = false) } }
                is Load.Ready -> {
                    if (r.value.isEmpty()) item { EmptyState(stringResource(R.string.attendance_no_pupils)) }
                    items(r.value, key = { it.enrollmentId }) { pupil ->
                        FamilyCard {
                            Text(pupil.name, style = MaterialTheme.typography.titleSmall)
                            pupil.attendancePct?.let { attendanceRate(it) }
                        }
                    }
                }
            }
        } else {
            item {
                Text(stringResource(R.string.module_classes), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            keptNote(state.classes) { teaching.refresh(withRegister = false) }
            when (val c = state.classes) {
                Load.Loading -> item { Skeleton(3) }
                is Load.Failed -> item { LoadProblem(c.error, teachingProblem(c.error)) { teaching.refresh(withRegister = false) } }
                is Load.Ready -> {
                    if (c.value.isEmpty()) item { EmptyState(stringResource(R.string.classes_none)) }
                    items(c.value, key = { it.id }) { ClassCard(it) { teaching.showRoster(it.id) } }
                }
            }
        }
    }
    leaving?.let { go -> DiscardDialog(onLeave = { leaving = null; go() }, onStay = { leaving = null }) }
}

/** One class: its name, "subject · room", the schedule as the school wrote it, and how many students; tap for the roster. */
@Composable
private fun ClassCard(c: TeachingClass, onOpen: () -> Unit) {
    val where = listOfNotNull(c.subjectName, c.room).joinToString(" · ") { isolate(it) }
    val detail = listOfNotNull(where.ifEmpty { null }, c.schedule?.let { isolate(it) }).joinToString("\n")
    ActionRow(
        title = c.name,
        detail = listOfNotNull(detail.ifEmpty { null }, pluralStringResource(R.plurals.classes_students, c.students, c.students)).joinToString("\n"),
        label = null,
        onClick = onOpen,
    )
}
