package com.starucation.app.ui.screens

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.starucation.app.R
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.isolate
import com.starucation.core.data.AttendanceMark
import com.starucation.core.data.ChildAttendance
import com.starucation.core.data.ChildDecision
import com.starucation.core.data.ChildPage
import com.starucation.core.data.GradedWork
import com.starucation.core.data.Horizon
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.PortfolioEntry
import com.starucation.core.data.UnitProgress
import com.starucation.core.data.WorkType
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

private const val DOT = " · "

/**
 * The rest of one child's page (wiring step 3b): progress by unit, graded work, the last 30 days' attendance,
 * the school's decisions and the shared portfolio. A section with nothing in it is left out, except progress and
 * attendance, which say so. All text is the school's own, shown as plain text.
 */
internal fun LazyListScope.childPageParts(page: ChildPage, zone: String?, months: MonthNames) {
    item { SectionTitle(stringResource(R.string.family_progress_title)) }
    if (page.progress.isEmpty()) item { FamilyMuted(stringResource(R.string.family_nothing_yet)) }
    items(page.progress, key = { "unit-" + it.unitId }) { ProgressCard(it) }
    if (page.gradedWork.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.family_graded_title)) }
        items(page.gradedWork, key = { "work-" + it.id }) { GradedCard(it, zone, months) }
    }
    item { SectionTitle(stringResource(R.string.family_attendance_title)) }
    item { AttendanceCard(page.attendance, months) }
    if (page.decisions.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.family_decisions_title)) }
        items(page.decisions, key = { "decision-" + it.id }) { DecisionCard(it, zone, months) }
    }
    if (page.portfolio.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.family_portfolio_title)) }
        items(page.portfolio, key = { "portfolio-" + it.id }) { PortfolioCard(it, zone, months) }
    }
}

@Composable
private fun ProgressCard(u: UnitProgress) = FamilyCard {
    Text(u.title, style = MaterialTheme.typography.titleSmall)
    val state = if (u.started) stringResource(R.string.family_progress, u.pct) else stringResource(R.string.family_not_started)
    // The subject only when it says more than the unit's title.
    FamilyMuted(listOfNotNull(u.subject?.takeIf { it != u.title }?.let { isolate(it) }, state).joinToString(DOT))
}

@Composable
private fun GradedCard(w: GradedWork, zone: String?, months: MonthNames) = FamilyCard {
    Text(w.title, style = MaterialTheme.typography.titleSmall)
    FamilyMuted(listOfNotNull(workType(w.type), isolate(w.className)).joinToString(DOT))
    val score = listOfNotNull(
        w.grade?.let { stringResource(R.string.family_grade, it, w.points) },
        w.pct?.let { stringResource(R.string.family_score_pct, it) },
    )
    if (score.isNotEmpty()) Text(score.joinToString(DOT), style = MaterialTheme.typography.bodyMedium)
    w.feedback?.takeIf { it.isNotBlank() }?.let { Text(stringResource(R.string.family_feedback, it), style = MaterialTheme.typography.bodyMedium) }
    val graded = w.gradedAt?.let { schoolDate(it, zone) }?.let { stringResource(R.string.family_graded_on, formatCalendarDate(it, months)) }
    val returned = if (w.returned) stringResource(R.string.family_returned) else null
    listOfNotNull(graded, returned).takeIf { it.isNotEmpty() }?.let { FamilyMuted(it.joinToString(DOT)) }
}

@Composable
private fun workType(t: WorkType): String? = when (t) {
    WorkType.QUIZ -> stringResource(R.string.family_work_quiz)
    WorkType.ASSIGNMENT -> stringResource(R.string.family_work_assignment)
    WorkType.EXAM -> stringResource(R.string.family_work_exam)
    WorkType.PROJECT -> stringResource(R.string.family_work_project)
    WorkType.OTHER -> null
}

/** The totals, then each mark that was not "present", newest first. Labelled counts avoid plural forms. */
@Composable
private fun AttendanceCard(a: ChildAttendance, months: MonthNames) = FamilyCard {
    val c = a.counts
    if (c == null || c.total == 0) {
        FamilyMuted(stringResource(R.string.family_nothing_yet))
        return@FamilyCard
    }
    c.pct?.let { Text(stringResource(R.string.family_attendance, it), style = MaterialTheme.typography.bodyMedium) }
    FamilyMuted(
        listOf(
            stringResource(R.string.family_count_present, c.present),
            stringResource(R.string.family_count_absent, c.absent),
            stringResource(R.string.family_count_late, c.late),
            stringResource(R.string.family_count_excused, c.excused),
        ).joinToString(DOT),
    )
    a.marks.filter { it.status != MarkStatus.PRESENT }.sortedByDescending { it.date }.forEach { MarkLine(it, months) }
}

@Composable
private fun MarkLine(m: AttendanceMark, months: MonthNames) {
    val status = when (m.status) {
        MarkStatus.ABSENT -> stringResource(R.string.family_mark_absent)
        MarkStatus.LATE -> stringResource(R.string.family_mark_late)
        MarkStatus.EXCUSED -> stringResource(R.string.family_mark_excused)
        MarkStatus.PRESENT, MarkStatus.OTHER -> null
    }
    val line = listOfNotNull(formatCalendarDate(m.date, months), status, isolate(m.className)).joinToString(DOT)
    Text(line, style = MaterialTheme.typography.bodyMedium)
    m.note?.takeIf { it.isNotBlank() }?.let { FamilyMuted(it) }
}

@Composable
private fun DecisionCard(d: ChildDecision, zone: String?, months: MonthNames) = FamilyCard {
    val outcome = stringResource(if (d.passed) R.string.family_passed else R.string.family_not_passed)
    Text(listOfNotNull(horizon(d.horizon), outcome).joinToString(DOT), style = MaterialTheme.typography.titleSmall)
    d.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    val decided = schoolDate(d.decidedAt, zone)?.let { stringResource(R.string.family_decided_on, formatCalendarDate(it, months)) }
    val by = d.decidedBy?.let { stringResource(R.string.family_decided_by, isolate(it)) }
    listOfNotNull(d.className?.let { isolate(it) }, by, decided).takeIf { it.isNotEmpty() }?.let { FamilyMuted(it.joinToString(DOT)) }
}

@Composable
private fun horizon(h: Horizon): String? = when (h) {
    Horizon.DAILY -> stringResource(R.string.family_horizon_daily)
    Horizon.WEEKLY -> stringResource(R.string.family_horizon_weekly)
    Horizon.MONTHLY -> stringResource(R.string.family_horizon_monthly)
    Horizon.YEARLY -> stringResource(R.string.family_horizon_yearly)
    Horizon.OTHER -> null
}

@Composable
private fun PortfolioCard(p: PortfolioEntry, zone: String?, months: MonthNames) = FamilyCard {
    Text(p.title, style = MaterialTheme.typography.titleSmall)
    if (p.body.isNotBlank()) Text(p.body, style = MaterialTheme.typography.bodyMedium)
    val shared = p.sharedAt?.let { schoolDate(it, zone) }?.let { stringResource(R.string.family_shared_on, formatCalendarDate(it, months)) }
    listOfNotNull(p.className?.let { isolate(it) }, shared).takeIf { it.isNotEmpty() }?.let { FamilyMuted(it.joinToString(DOT)) }
}
