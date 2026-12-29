package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.api.ProblemKind
import com.starucation.core.api.problemKind
import com.starucation.core.data.QueueSubmission
import com.starucation.core.data.TeacherAssignment
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * A teacher's assessments (wiring step 6b), read only: each with its class, due date and marking counts. Authoring and
 * marking stay on the web, which "Open the web to mark" opens in a browser tab on the platform's own address.
 * Screenshots are blocked because the counts are a class's.
 */
@Composable
fun AssignmentsScreen(padding: PaddingValues, model: ShellModel) {
    SecureWindow()
    val work = model.teacherWork
    LaunchedEffect(Unit) { work.refreshAssignments() }
    val state by work.assignments.collectAsState()
    val zone = model.state.collectAsState().value.schoolTimeZone
    val months = monthNames()
    WorkList(padding, R.string.module_homework, model.webOrigin) {
        when (val a = state) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { WorkProblem(a.error) { work.refreshAssignments() } }
            is Load.Ready -> {
                if (a.value.isEmpty()) item { EmptyState(stringResource(R.string.assignments_none)) }
                items(a.value, key = { it.id }) { AssignmentCard(it, zone, months) }
            }
        }
    }
}

/**
 * The submissions waiting to be marked (wiring step 6b), read only: whose work, for which assessment and class, when it
 * came in and whether it was late. The work itself is never shown; marking happens on the web. Screenshots are blocked
 * because the queue names pupils.
 */
@Composable
fun GradingQueueScreen(padding: PaddingValues, model: ShellModel) {
    SecureWindow()
    val work = model.teacherWork
    LaunchedEffect(Unit) { work.refreshQueue() }
    val state by work.queue.collectAsState()
    val zone = model.state.collectAsState().value.schoolTimeZone
    val months = monthNames()
    WorkList(padding, R.string.module_grades, model.webOrigin) {
        when (val q = state) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { WorkProblem(q.error) { work.refreshQueue() } }
            is Load.Ready -> {
                if (q.value.isEmpty()) item { EmptyState(stringResource(R.string.queue_none)) }
                items(q.value, key = { it.id }) { QueueCard(it, zone, months) }
            }
        }
    }
}

/** The heading, the note that marking is on the web with the way there (real mode only), then the list. */
@Composable
private fun WorkList(padding: PaddingValues, title: Int, webOrigin: String?, content: LazyListScope.() -> Unit) {
    val context = LocalContext.current
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { FamilyMuted(stringResource(R.string.teacher_work_on_web)) }
        if (webOrigin != null) item { SecondaryButton(stringResource(R.string.teacher_work_open_web), { openInBrowser(context, webOrigin) }) }
        content()
    }
}

/** One assessment: its title, "class · due date", and how many were handed in, are marked and wait to be marked. */
@Composable
private fun AssignmentCard(a: TeacherAssignment, zone: String?, months: MonthNames) = FamilyCard {
    Text(a.title, style = MaterialTheme.typography.titleMedium)
    val due = a.dueAt?.let { schoolDate(it, zone) }?.let { stringResource(R.string.family_fee_due, formatCalendarDate(it, months)) }
        ?: stringResource(R.string.assignments_no_due)
    FamilyMuted(listOf(isolate(a.className), due).joinToString(" · "))
    Text(stringResource(R.string.assignments_counts, a.submissions, a.graded, a.pending), style = MaterialTheme.typography.bodyMedium)
}

/** One waiting submission: the pupil (and their group), the assessment, "class · handed in", and Late when it was. */
@Composable
private fun QueueCard(s: QueueSubmission, zone: String?, months: MonthNames) = FamilyCard {
    Text(s.pupilName, style = MaterialTheme.typography.titleSmall)
    s.groupName?.let { FamilyMuted(stringResource(R.string.queue_group, isolate(it))) }
    Text(s.assignmentTitle, style = MaterialTheme.typography.bodyMedium)
    val came = s.submittedAt?.let { schoolDate(it, zone) }?.let { stringResource(R.string.queue_handed_in, formatCalendarDate(it, months)) }
    FamilyMuted(listOfNotNull(isolate(s.className), came).joinToString(" · "))
    if (s.late) StatusBadge(stringResource(R.string.queue_late), NoticeTone.WARNING)
}

/**
 * Why the list is missing, with Try again only where asking again can help (offline, busy, a server error). A refusal
 * (403, 404, a feature not listed) is never offered again, so it cannot become a loop.
 */
@Composable
private fun WorkProblem(error: ApiError, onRetry: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
    val kind = error.problemKind()
    // A refusal (403, 404, a feature not listed) reads as "not open", never as the sign-in wording of problem_not_available.
    val refused = error is ApiError.Forbidden || kind == ProblemKind.NOT_AVAILABLE
    Notice(if (refused) stringResource(R.string.teacher_work_closed) else problemText(error), if (refused) NoticeTone.INFO else NoticeTone.ERROR)
    if (kind in RETRYABLE) SecondaryButton(stringResource(R.string.attendance_try_again), onRetry)
}

private val RETRYABLE = setOf(ProblemKind.OFFLINE, ProblemKind.BUSY, ProblemKind.SERVER, ProblemKind.SERVICE_UNREACHABLE)
