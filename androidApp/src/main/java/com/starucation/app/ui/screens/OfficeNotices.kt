package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.StaffNoticesModel
import com.starucation.core.state.StaffNoticesState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/** Whether this person reads the office's family notices, and whether `approvals` is writable for them. */
data class OfficeAccess(val role: Role?, val listed: Boolean, val canWrite: Boolean) {
    val reads: Boolean get() = StaffGates.mayReadNotices(role, listed)
}

/**
 * The office's family notices (wiring step 7b): today and the next 13 days. A row shows the pupil, the kind, the status
 * and the days only; the reason, note, collector and the people's names show on the notice's own page. The title is
 * always the generic one, never a pupil's name. The window blocks screenshots.
 */
@Composable
fun OfficeNoticesContent(padding: PaddingValues, notices: StaffNoticesModel, access: OfficeAccess, today: CalendarDate) {
    SecureWindow()
    val state by notices.state.collectAsState()
    LaunchedEffect(Unit) { notices.refresh(today) }
    val months = monthNames()
    when (val act = state.act) {
        is StepUpFlow.State.StepUp -> StaffStepUp(padding, act, { notices.confirmStepUp(it, today) }, notices::cancelStepUp)
        else -> if (state.openId != null) {
            OfficeNoticePage(padding, notices, state, access, today, months)
        } else {
            OfficeNoticeList(padding, notices, state, months, today)
        }
    }
}

@Composable
private fun OfficeNoticeList(padding: PaddingValues, notices: StaffNoticesModel, state: StaffNoticesState, months: MonthNames, today: CalendarDate) {
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_approvals)) }
        officeNoticeItems(notices, state, months) { notices.refresh(today) }
    }
}

/** The family notices section of the approvals list: its heading, then the rows (also used beside the fee reviews, 7c). */
internal fun LazyListScope.officeNoticeItems(
    notices: StaffNoticesModel, state: StaffNoticesState, months: MonthNames, retry: suspend () -> Unit,
) {
    item { Text(stringResource(R.string.office_notices_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) }
    keptNote(state.list, retry)
    when (val l = state.list) {
        Load.Loading -> item { Skeleton(3) }
        is Load.Failed -> item { LoadProblem(l.error, onRetry = retry) }
        is Load.Ready -> {
            if (l.value.notices.isEmpty()) item { EmptyState(stringResource(R.string.office_notices_none)) }
            items(l.value.notices, key = { it.id }) { n -> OfficeNoticeRow(n, months) { notices.open(n.id) } }
        }
    }
}

/** One row: the pupil, the kind, the days and the status. Nothing else of the notice is in the list. */
@Composable
private fun OfficeNoticeRow(notice: StaffNotice, months: MonthNames, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(standalone(notice.studentName), style = MaterialTheme.typography.titleMedium.ownDirection())
        Text(officeKindText(notice.kind), style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(
                spanText(notice.firstDay, notice.lastDay, months),
                style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted, modifier = Modifier.weight(1f),
            )
            StatusBadge(officeStatusText(notice.status), officeStatusTone(notice.status))
        }
    }
}

@Composable
@Suppress("LongParameterList") // The page's state and the day the list is read for.
internal fun OfficeNoticePage(
    padding: PaddingValues,
    notices: StaffNoticesModel,
    state: StaffNoticesState,
    access: OfficeAccess,
    today: CalendarDate,
    months: MonthNames,
) {
    BackHandler { notices.close() }
    val notice = notices.opened(state)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { notices.close() }) }
        when (val act = state.act) {
            is StepUpFlow.State.Done -> item { Confirmation(stringResource(officeDoneText(state.acted))) }
            is StepUpFlow.State.Refused -> item { Notice(staffProblemText(act.problem), NoticeTone.ERROR) }
            else -> Unit
        }
        if (notice == null) {
            // Acted on and no longer in the range, or taken away: the confirmation above says what happened.
            if (state.act !is StepUpFlow.State.Done) item { Notice(stringResource(R.string.staff_gone), NoticeTone.WARNING) }
            return@LazyColumn
        }
        item { OfficeNoticeSummary(notice, months) }
        val actions = StaffGates.noticeActions(notice, access.canWrite)
        // Once acted on, the page shows the answer only: no second action from it while the list catches up.
        if (actions.isNotEmpty() && state.act !is StepUpFlow.State.Done) {
            item { OfficeNoticeActions(actions, notice.authorGrants, state.sending) { notices.act(it, today) } }
        }
    }
}

/** The notice's page: exactly the contract's fields, each as plain text. The heading is generic, never the pupil's name. */
@Composable
private fun OfficeNoticeSummary(notice: StaffNotice, months: MonthNames) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        Text(stringResource(R.string.office_notice_heading), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(standalone(notice.studentName), style = MaterialTheme.typography.titleMedium.ownDirection())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(officeKindText(notice.kind), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            StatusBadge(officeStatusText(notice.status), officeStatusTone(notice.status))
        }
        Text(spanText(notice.firstDay, notice.lastDay, months), style = MaterialTheme.typography.bodyMedium)
        notice.reason?.let { OfficeField(stringResource(R.string.office_notice_reason), reasonText(it)) }
        notice.collectorName?.let { name ->
            val relation = notice.collectorRelation?.let { relationLabel(it) }
            OfficeField(stringResource(R.string.office_notice_collector), listOfNotNull(isolate(name), relation).joinToString(" · "))
        }
        notice.note?.let { OfficeField(stringResource(R.string.office_notice_note), it) }
        val reporterRelation = notice.reportedByRelation?.let { relationLabel(it) }
        val reporter = listOfNotNull(isolate(notice.reportedBy), reporterRelation).joinToString(" · ")
        OfficeField(stringResource(R.string.office_notice_reported_by), reporter)
        notice.acknowledgedBy?.let { who ->
            val on = notice.acknowledged?.let { formatCalendarDate(it, months) }
            OfficeField(stringResource(R.string.office_notice_acknowledged_by), listOfNotNull(isolate(who), on).joinToString(" · "))
        }
        notice.cancelled?.let { OfficeField(stringResource(R.string.office_notice_cancelled_on), formatCalendarDate(it, months)) }
        if (!notice.authorGrants) Notice(stringResource(R.string.office_notice_no_grant), NoticeTone.WARNING)
    }
}

@Composable
private fun OfficeField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Acknowledge (it has been seen; attendance is not marked) and Cancel, which asks first. Each tap is sent once. */
@Composable
private fun OfficeNoticeActions(actions: List<StaffNoticeAction>, grants: Boolean, sending: Boolean, act: (StaffNoticeAction) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        if (StaffNoticeAction.ACKNOWLEDGE in actions && grants) {
            Text(stringResource(R.string.office_notice_ack_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
            PrimaryButton(stringResource(R.string.office_notice_acknowledge), { if (!sending) act(StaffNoticeAction.ACKNOWLEDGE) }, enabled = !sending)
        }
        if (StaffNoticeAction.CANCEL in actions) SecondaryButton(stringResource(R.string.office_notice_cancel), { if (!sending) asking = true })
    }
    if (!asking) return
    StarAlertDialog(
        onDismissRequest = { asking = false },
        title = stringResource(R.string.office_notice_cancel_ask),
        confirmButton = { QuietButton(stringResource(R.string.office_notice_cancel), { asking = false; act(StaffNoticeAction.CANCEL) }) },
        dismissButton = { QuietButton(stringResource(R.string.notices_keep), { asking = false }) },
    )
}

private fun officeDoneText(action: StaffNoticeAction?): Int =
    if (action == StaffNoticeAction.ACKNOWLEDGE) R.string.office_notice_done_ack else R.string.office_notice_done_cancel

@Composable
private fun officeKindText(kind: NoticeKind): String = stringResource(
    when (kind) {
        NoticeKind.ABSENCE -> R.string.office_notice_kind_absence
        NoticeKind.PICKUP -> R.string.office_notice_kind_pickup
    },
)

@Composable
private fun officeStatusText(status: NoticeStatus): String = stringResource(
    when (status) {
        NoticeStatus.OPEN -> R.string.office_notice_status_open
        NoticeStatus.ACKNOWLEDGED -> R.string.office_notice_status_acknowledged
        NoticeStatus.CANCELLED -> R.string.office_notice_status_cancelled
    },
)

private fun officeStatusTone(status: NoticeStatus): NoticeTone = when (status) {
    NoticeStatus.OPEN -> NoticeTone.INFO
    NoticeStatus.ACKNOWLEDGED -> NoticeTone.SUCCESS
    NoticeStatus.CANCELLED -> NoticeTone.WARNING
}

/** A wire code the app knows reads in the person's language; an unknown code (all capitals) is left out, never shown raw. */
private val RELATION_CODE = Regex("[A-Z_]+")

@Composable
private fun relationLabel(raw: String): String? = CollectorRelation.of(raw)?.let { relationText(it) } ?: raw.takeUnless { RELATION_CODE.matches(it) }
