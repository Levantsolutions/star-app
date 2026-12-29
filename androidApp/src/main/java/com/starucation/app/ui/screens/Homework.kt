package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.Module
import com.starucation.core.data.HomeworkTask
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * Homework (journey 14.3): a student hands in homework with a photo. Screenshots are blocked on this
 * screen because a photo of the student's work may be on it.
 * Taps from home: hand in today's homework 4 (Homework tile, "Hand in with a photo", "Take a photo", "Hand in"),
 * plus the camera's own shutter. The list has no amber button; the open card's photo steps have the one amber action.
 */
@Composable
fun HomeworkScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    SecureWindow()
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshHomework() }
    val months = monthNames()
    // Plain remember: which task is open is not saved, so nothing about a photo outlives the screen.
    var open by remember { mutableStateOf(focusId) }
    val confirm = rememberConfirmHaptic()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_homework)) }
        if (state.justHandedIn != null) item { Confirmation(stringResource(R.string.homework_handed_in)) }
        state.actionProblem?.let { e -> item { Notice(stringResource(R.string.action_failed, problemText(e)), NoticeTone.ERROR) } }
        keptNote(state.homework) { model.refreshHomework() }
        when (val h = state.homework) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(h.error) { model.refreshHomework() } }
            is Load.Ready -> {
                val list = h.value.sortedByDescending { it.id == focusId && !it.submitted }
                if (list.isEmpty()) item { EmptyState(stringResource(R.string.homework_none)) }
                items(list, key = { it.id }) { task ->
                    HomeworkCard(task, months, isOpen = open == task.id, onOpen = { open = task.id }) {
                        PhotoPicker(
                            sendLabel = stringResource(R.string.homework_hand_in),
                            onSend = { bytes, done ->
                                model.submitHomework(task.id, bytes) { ok -> done(ok); if (ok) { confirm(); open = null } }
                            },
                            onCancel = { open = null },
                        )
                    }
                }
            }
        }
    }
}

/** One task: subject, title, who and when; handed in, or a quiet way to start handing it in. */
@Composable
private fun HomeworkCard(task: HomeworkTask, months: MonthNames, isOpen: Boolean, onOpen: () -> Unit, picker: @Composable () -> Unit) {
    val accent = TileAccents.of(Module.HOMEWORK)
    Column(
        Modifier.fillMaxWidth().starCard().padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Box(Modifier.size(40.dp).background(accent.soft, RoundedCornerShape(StarRadius.lg)), contentAlignment = Alignment.Center) {
                Icon(StarIcons.module(Module.HOMEWORK), contentDescription = null, tint = accent.strong, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                if (task.subject.isNotBlank()) Text(task.subject, style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted)
                Text(task.title, style = MaterialTheme.typography.titleMedium)
            }
        }
        // A pupil's work can come without a due day (wiring step 5); the line then leaves the day out.
        val due = task.due?.let { stringResource(R.string.today_due, formatCalendarDate(it, months)) }
        val details = listOfNotNull(task.childName?.let(::isolate), due)
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        when {
            task.marked -> StatusBadge(stringResource(R.string.homework_marked), NoticeTone.INFO)
            task.submitted -> StatusBadge(stringResource(R.string.homework_submitted), NoticeTone.SUCCESS)
            !task.canSubmit -> Unit
            isOpen -> picker()
            else -> QuietButton(stringResource(R.string.homework_hand_in_photo), onOpen)
        }
    }
}
