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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.PupilGrade
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatScore

/**
 * A pupil's marked work (wiring step 5), read only: the overall average the platform gives, then each piece of graded
 * work with its mark and the teacher's feedback. Screenshots are blocked here because marks and feedback are the
 * pupil's own. The average has no unit in the contract, so it shows as a bare number. Nothing ranks, compares with
 * classmates or celebrates: no badge, streak or praise colour. Feedback is plain text; no link is made clickable.
 */
@Composable
fun GradesScreen(padding: PaddingValues, model: ShellModel) {
    SecureWindow()
    LaunchedEffect(Unit) { model.grades.refresh() }
    val state by model.grades.state.collectAsState()
    val months = monthNames()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Text(stringResource(R.string.module_grades), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        keptNote(state) { model.grades.refresh() }
        when (val g = state) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(g.error) { model.grades.refresh() } }
            is Load.Ready -> {
                g.value.overallAvg?.let { avg ->
                    item {
                        FamilyCard {
                            FamilyMuted(stringResource(R.string.grades_average))
                            Text(leftToRight(formatScore(avg)), style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                }
                if (g.value.graded.isEmpty()) item { EmptyState(stringResource(R.string.grades_none)) }
                items(g.value.graded, key = { it.id }) { GradeCard(it, months) }
            }
        }
    }
}

/** One piece of graded work: what it was, the class, the mark out of the total, when it was marked, and the feedback. */
@Composable
private fun GradeCard(grade: PupilGrade, months: MonthNames) = FamilyCard {
    Text(grade.task, style = MaterialTheme.typography.titleMedium)
    // A missing mark or total reads "Not marked", never zero (liaison condition for step 5). The mark is kept
    // left to right so "18 / 20" never reads as "20 / 18" in Arabic.
    val mark = grade.grade
    val total = grade.total
    val score = if (mark != null && total != null) {
        leftToRight(stringResource(R.string.grades_score, formatScore(mark), formatScore(total)))
    } else {
        stringResource(R.string.grades_not_marked)
    }
    val marked = grade.gradedOn?.let { stringResource(R.string.grades_marked_on, formatCalendarDate(it, months)) }
    val line = listOfNotNull(grade.className?.let { isolate(it) }, marked).joinToString(" · ")
    if (line.isNotEmpty()) FamilyMuted(line)
    Text(score, style = MaterialTheme.typography.titleLarge)
    grade.feedback?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
