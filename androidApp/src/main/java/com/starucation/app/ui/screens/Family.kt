package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.data.Announcement
import com.starucation.core.data.Child
import com.starucation.core.data.ChildFee
import com.starucation.core.data.ChildPage
import com.starucation.core.data.Credential
import com.starucation.core.data.Enrollment
import com.starucation.core.data.FeeStatus
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.model.CalendarDate
import com.starucation.core.platform.SchoolZone
import com.starucation.core.platform.javaZoneOf
import com.starucation.core.platform.readSchoolZone
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * The calendar day of a platform instant in the school's time zone ("2026-12-01T05:00:00.000Z" is 30 Nov in
 * Vancouver), so a due date or a publishing date reads as the school means it. The phone's zone until the school's
 * is known; null when the text is not an ISO instant, or the school's zone is not a region name (D-371).
 */
internal fun schoolDate(iso: String, schoolZone: String?, fallback: ZoneId = ZoneId.systemDefault()): CalendarDate? {
    val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return null
    // The common rule (D-371): the phone's zone while none is known; none for a text that is not a region name.
    val zone = when (val read = readSchoolZone(schoolZone)) {
        SchoolZone.Phone -> fallback
        else -> javaZoneOf(read) ?: return null
    }
    val d = instant.atZone(zone).toLocalDate()
    return CalendarDate(d.year, d.monthValue, d.dayOfMonth)
}

/** A page the platform does not serve to the app says so plainly; anything else reads as every other problem. */
@Composable
internal fun familyProblem(error: ApiError): String = when (error) {
    ApiError.NotOpenToApp -> stringResource(R.string.module_screen_pending)
    ApiError.NotFound -> stringResource(R.string.family_page_missing)
    else -> loadProblemText(error)
}

@Composable
internal fun FamilyCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(StarSpace.lg)
            // One TalkBack stop per card, not per line; buttons inside keep their own.
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) { content() }
}

@Composable
internal fun FamilyMuted(text: String, ownDirection: Boolean = false) =
    Text(text, style = MaterialTheme.typography.bodySmall.let { if (ownDirection) it.ownDirection() else it }, color = StarColors.textMuted)

/** Home's card for the chosen child: classes, the last 30 days' attendance and progress, and the way to their page. */
@Composable
fun ChildCard(child: Child, onOpen: () -> Unit) {
    val summary = child.summary
    FamilyCard {
        Text(child.name, style = MaterialTheme.typography.titleMedium)
        summary?.classNames?.takeIf { it.isNotEmpty() }?.let { FamilyMuted(it.joinToString(" · ") { c -> isolate(c) }) }
        summary?.attendancePct?.let { Text(stringResource(R.string.family_attendance_30, it), style = MaterialTheme.typography.bodyMedium) }
        summary?.progressPct?.let { Text(stringResource(R.string.family_progress, it), style = MaterialTheme.typography.bodyMedium) }
        QuietButton(stringResource(R.string.family_open_page), onOpen)
    }
}

/**
 * One linked child's page (step 1.2): classes, progress, graded work, attendance, decisions, credentials, fees and
 * portfolio. Back returns to home and drops the page.
 */
@Composable
fun ChildPageScreen(padding: PaddingValues, model: ShellModel, childId: String, onBack: () -> Unit) {
    val close = { model.family.closeChild(); onBack() }
    BackHandler(onBack = close)
    LaunchedEffect(childId) { model.family.openChild(childId); model.notices.refresh() }
    val state by model.family.state.collectAsState()
    val notices by model.notices.state.collectAsState()
    val shell by model.state.collectAsState()
    val canWrite = canWriteNotices(model.isDemo, shell.engine)
    val zone = shell.schoolTimeZone
    val months = monthNames()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), close) }
        keptNote(state.page.takeIf { state.pageFor == childId } ?: Load.Loading) { model.family.refreshChild(childId) }
        when (val p = state.page.takeIf { state.pageFor == childId } ?: Load.Loading) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(p.error, familyProblem(p.error)) { model.family.refreshChild(childId) } }
            is Load.Ready -> childPage(p.value, zone, months) {
                familyNotices(notices, childId, canWrite, showEmpty = true, months, model.notices)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.childPage(
    page: ChildPage,
    zone: String?,
    months: MonthNames,
    notices: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    item { Text(page.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
    notices()
    item { SectionTitle(stringResource(R.string.family_classes)) }
    if (page.enrollments.isEmpty()) item { FamilyMuted(stringResource(R.string.family_nothing_yet)) }
    // No id from the platform: position plus content, so a key is never repeated (PERF-10).
    itemsIndexed(page.enrollments, key = { i, e -> "class:$i:${e.className}" }) { _, e -> EnrollmentCard(e) }
    childPageParts(page, zone, months)
    if (page.credentials.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.family_credentials)) }
        items(page.credentials, key = { it.id }) { CredentialCard(it, zone, months) }
    }
    if (page.fees.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.module_fees)) }
        items(page.fees, key = { it.id }) { FeeCard(it, zone, months) }
    }
}

@Composable
private fun EnrollmentCard(e: Enrollment) = FamilyCard {
    Text(listOfNotNull(e.subject, e.className).distinct().joinToString(" · ") { isolate(it) }, style = MaterialTheme.typography.titleSmall)
    if (e.teachers.isNotEmpty()) {
        val names = e.teachers.joinToString(stringResource(R.string.family_list_separator)) { isolate(it) }
        FamilyMuted(stringResource(R.string.family_teachers, names))
    }
    val figures = listOfNotNull(
        e.attendancePct?.let { stringResource(R.string.family_attendance, it) },
        e.progressPct?.let { stringResource(R.string.family_progress, it) },
    )
    if (figures.isNotEmpty()) FamilyMuted(figures.joinToString(" · "))
}

@Composable
private fun CredentialCard(c: Credential, zone: String?, months: MonthNames) = FamilyCard {
    Text(c.title, style = MaterialTheme.typography.titleSmall)
    val issued = schoolDate(c.issuedAt, zone)?.let { stringResource(R.string.family_issued, formatCalendarDate(it, months)) }
    FamilyMuted(listOfNotNull(issued, if (c.revoked) stringResource(R.string.family_revoked) else null).joinToString(" · "))
}

@Composable
private fun FeeCard(f: ChildFee, zone: String?, months: MonthNames) = FamilyCard {
    Text(f.description, style = MaterialTheme.typography.titleSmall)
    val due = schoolDate(f.dueAt, zone)?.let { stringResource(R.string.family_fee_due, formatCalendarDate(it, months)) }
    FamilyMuted(listOfNotNull(feeStatus(f.status), due).joinToString(" · "))
    if (f.open.minor > 0) Text(stringResource(R.string.fees_owed_amount, leftToRight(formatMoney(f.open))), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun feeStatus(s: FeeStatus): String? = when (s) {
    FeeStatus.PENDING -> stringResource(R.string.family_fee_pending)
    FeeStatus.PAID -> stringResource(R.string.family_fee_paid)
    FeeStatus.OVERDUE -> stringResource(R.string.family_fee_overdue)
    FeeStatus.CANCELLED -> stringResource(R.string.family_fee_cancelled)
    FeeStatus.REFUNDED -> stringResource(R.string.family_fee_refunded)
    FeeStatus.OTHER -> null
}

/** The school's announcements (step 1.2), pinned first. Plain text only; the author by name. */
@Composable
fun AnnouncementsScreen(padding: PaddingValues, model: ShellModel) {
    LaunchedEffect(Unit) { model.family.refreshAnnouncements() }
    val state by model.family.state.collectAsState()
    val zone = model.state.collectAsState().value.schoolTimeZone
    val months = monthNames()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Text(stringResource(R.string.module_announcements), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        keptNote(state.announcements) { model.family.refreshAnnouncements() }
        when (val a = state.announcements) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(a.error, familyProblem(a.error)) { model.family.refreshAnnouncements() } }
            is Load.Ready -> {
                if (a.value.isEmpty()) item { CenteredMessage(stringResource(R.string.announcements_none)) }
                items(a.value, key = { it.id }) { AnnouncementCard(it, zone, months) }
            }
        }
    }
}

@Composable
private fun AnnouncementCard(a: Announcement, zone: String?, months: MonthNames) = FamilyCard {
    if (a.pinned) Text(stringResource(R.string.announcements_pinned), style = MaterialTheme.typography.labelLarge, color = StarColors.textMuted)
    Text(a.title, style = MaterialTheme.typography.titleMedium)
    val date = a.publishedAt?.let { schoolDate(it, zone) }?.let { formatCalendarDate(it, months) }
    val line = listOfNotNull(date, a.className?.let { isolate(it) }, a.author?.let { isolate(it) }).joinToString(" · ")
    if (line.isNotEmpty()) FamilyMuted(line)
    Text(a.body, style = MaterialTheme.typography.bodyMedium)
}
