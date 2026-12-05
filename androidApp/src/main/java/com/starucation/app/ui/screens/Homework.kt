package com.starucation.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.HomeworkTask
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * Homework (journey 14.3): a student hands in homework with a photo. Screenshots are blocked on this
 * screen because a photo of the student's work may be on it.
 */
@Composable
fun HomeworkScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    SecureWindow()
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshHomework() }
    val months = MonthNames(stringArrayResource(R.array.months_short).toList())
    // Plain remember: which task is open is not saved, so nothing about a photo outlives the screen.
    var open by remember { mutableStateOf(focusId) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_homework), style = MaterialTheme.typography.headlineSmall) }
        if (state.justHandedIn != null) item { Notice(stringResource(R.string.homework_handed_in), NoticeTone.SUCCESS) }
        when (val h = state.homework) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(problemText(h.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                val list = h.value.sortedByDescending { it.id == focusId && !it.submitted }
                if (list.isEmpty()) item { CenteredMessage(stringResource(R.string.homework_none)) }
                items(list, key = { it.id }) { task ->
                    HomeworkCard(task, months, isOpen = open == task.id, onOpen = { open = task.id }) {
                        PhotoPicker(
                            sendLabel = stringResource(R.string.homework_hand_in),
                            onSend = { bytes, done -> model.submitHomework(task.id, bytes) { ok -> done(ok); if (ok) open = null } },
                            onCancel = { open = null },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeworkCard(task: HomeworkTask, months: MonthNames, isOpen: Boolean, onOpen: () -> Unit, picker: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(task.subject, style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted)
        Text(task.title, style = MaterialTheme.typography.titleMedium)
        val details = listOfNotNull(task.childName, stringResource(R.string.today_due, formatCalendarDate(task.due, months)))
        Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        when {
            task.submitted -> Text(stringResource(R.string.homework_submitted), style = MaterialTheme.typography.labelLarge, color = StarColors.emerald)
            !task.canSubmit -> Unit
            isOpen -> picker()
            else -> PrimaryButton(stringResource(R.string.homework_hand_in_photo), onOpen)
        }
    }
}
