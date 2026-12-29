package com.starucation.app.ui.screens

import com.starucation.core.state.FeeReviewsModel
import com.starucation.core.state.FeeReviewsState
import com.starucation.core.state.Load
import com.starucation.core.state.StaffNoticesModel
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviewEvent
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role

/** Whether this person reviews event fees (a principal or vice principal with `events.fees`), and whether it is writable. */
data class FeeAccess(val role: Role?, val listed: Boolean, val canWrite: Boolean) {
    val reads: Boolean get() = StaffGates.mayReadFees(role, listed)
}

/** The approvals screen in real mode: the sections this person may see, each hidden without a word after a 403. */
data class RealApprovalsView(val notices: OfficeAccess, val fees: FeeAccess, val today: CalendarDate, val zone: String?)

/**
 * The approvals screen in real mode (wiring steps 7b and 7c): the office's family notices, then the event fees waiting
 * for review. A step-up prompt or an open page takes the whole screen. The window blocks screenshots.
 */
@Composable
fun RealApprovalsContent(padding: PaddingValues, notices: StaffNoticesModel, fees: FeeReviewsModel, view: RealApprovalsView) {
    SecureWindow()
    val noticeState by notices.state.collectAsState()
    val feeState by fees.state.collectAsState()
    val showNotices = view.notices.reads && !noticeState.hidden
    val showFees = view.fees.reads && !feeState.hidden
    LaunchedEffect(view.notices.reads) { if (view.notices.reads) notices.refresh(view.today) }
    LaunchedEffect(view.fees.reads) { if (view.fees.reads) fees.refresh() }
    val months = monthNames()
    val feeAct = feeState.act
    val noticeAct = noticeState.act
    when {
        showFees && feeAct is StepUpFlow.State.StepUp -> StaffStepUp(padding, feeAct, fees::confirmStepUp, fees::cancelStepUp)
        showFees && feeState.openId != null -> FeeReviewPage(padding, fees, feeState, view)
        showNotices && noticeAct is StepUpFlow.State.StepUp ->
            StaffStepUp(padding, noticeAct, { notices.confirmStepUp(it, view.today) }, notices::cancelStepUp)
        showNotices && noticeState.openId != null -> OfficeNoticePage(padding, notices, noticeState, view.notices, view.today, months)
        else -> LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            item { ScreenTitle(stringResource(R.string.module_approvals)) }
            if (showNotices) officeNoticeItems(notices, noticeState, months) { notices.refresh(view.today) }
            if (showFees) feeReviewItems(fees, feeState, view.zone)
            // Both sections went (a 403 on each): the same quiet empty state as a person with neither.
            if (!showNotices && !showFees) item { EmptyState(stringResource(R.string.approvals_empty)) }
        }
    }
}

/** The fee reviews section: its heading, the rows, and a line when the platform cut the list. */
internal fun LazyListScope.feeReviewItems(fees: FeeReviewsModel, state: FeeReviewsState, zone: String?) {
    item { Text(stringResource(R.string.fee_reviews_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) }
    keptNote(state.list) { fees.refresh() }
    when (val l = state.list) {
        Load.Loading -> item { Skeleton(2) }
        is Load.Failed -> item { LoadProblem(l.error) { fees.refresh() } }
        is Load.Ready -> {
            if (l.value.events.isEmpty()) item { EmptyState(stringResource(R.string.fee_reviews_none)) }
            items(l.value.events, key = { "fee-${it.id}" }) { e -> FeeReviewRow(e, zone) { fees.open(e.id) } }
            if (l.value.truncated) item { Notice(stringResource(R.string.fee_reviews_truncated), NoticeTone.INFO) }
        }
    }
}

/** One row: the event's title and day, the fee now and the one proposed, and whether families do not see it yet. */
@Composable
private fun FeeReviewRow(event: FeeReviewEvent, zone: String?, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(standalone(event.title), style = MaterialTheme.typography.titleMedium.ownDirection())
        eventTimes(event.startsAt, event.endsAt, zone, withDay = true)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
        // A new event has no fee in force yet: the row shows only what is proposed.
        val now = event.fee.inForce?.let { stringResource(R.string.fee_review_now, amountText(it)) }
        Text(
            listOfNotNull(now, stringResource(R.string.fee_review_proposed, amountText(event.fee.proposed))).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (event.fee.held) StatusBadge(stringResource(R.string.fee_review_held), NoticeTone.WARNING)
    }
}

/** The page: exactly the contract's fields, then Approve and Reject where `events.fees` is writable. */
@Composable
private fun FeeReviewPage(padding: PaddingValues, fees: FeeReviewsModel, state: FeeReviewsState, view: RealApprovalsView) {
    BackHandler { fees.close() }
    val event = fees.opened(state)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { fees.close() }) }
        when (val act = state.act) {
            is StepUpFlow.State.Done -> item { Confirmation(stringResource(feeDoneText(state.decided))) }
            is StepUpFlow.State.Refused -> item { Notice(staffProblemText(act.problem), NoticeTone.ERROR) }
            else -> Unit
        }
        if (event == null) {
            // Reviewed and no longer waiting, or taken away: the confirmation above says what happened.
            if (state.act !is StepUpFlow.State.Done) item { Notice(stringResource(R.string.staff_gone), NoticeTone.WARNING) }
            return@LazyColumn
        }
        item { FeeReviewSummary(event, view.zone) }
        if (view.fees.canWrite && state.act !is StepUpFlow.State.Done) item { FeeReviewActions(fees, state) }
    }
}

@Composable
private fun FeeReviewSummary(event: FeeReviewEvent, zone: String?) {
    val months = monthNames()
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        Text(stringResource(R.string.fee_review_heading), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(standalone(event.title), style = MaterialTheme.typography.titleMedium.ownDirection())
        eventTimes(event.startsAt, event.endsAt, zone, withDay = true)?.let { FeeField(stringResource(R.string.fee_review_when), it) }
        event.place.takeIf { it.isNotBlank() }?.let { FeeField(stringResource(R.string.fee_review_place), standalone(it), ownDirection = true) }
        audienceText(event)?.let { FeeField(stringResource(R.string.fee_review_for), it) }
        event.capacity?.let { Text(stringResource(R.string.events_capacity, it.toString()), style = MaterialTheme.typography.bodyMedium) }
        FeeField(stringResource(R.string.fee_review_now_label), amountText(event.fee.inForce))
        FeeField(stringResource(R.string.fee_review_proposed_label), amountText(event.fee.proposed))
        event.fee.dueOn?.let { feeDueDay(it) }?.let {
            Text(stringResource(R.string.family_fee_due, formatCalendarDate(it, months)), style = MaterialTheme.typography.bodyMedium)
        }
        if (event.fee.held) Notice(stringResource(R.string.fee_review_held_note), NoticeTone.WARNING)
    }
}

@Composable
private fun FeeField(label: String, value: String, ownDirection: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(value, style = MaterialTheme.typography.bodyMedium.let { if (ownDirection) it.ownDirection() else it })
    }
}

/** A note (optional to approve, needed to reject), Approve, and Reject, which asks first. Each tap is sent once. */
@Composable
private fun FeeReviewActions(fees: FeeReviewsModel, state: FeeReviewsState) {
    val sending = state.sending
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        LabelledField(
            label = stringResource(R.string.fee_review_note_label), value = state.note, onValueChange = fees::editNote,
            hint = "", isError = state.noteError, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false,
        )
        if (state.noteError) Text(stringResource(R.string.fee_review_note_needed), style = MaterialTheme.typography.bodySmall, color = StarColors.error)
        PrimaryButton(stringResource(R.string.approvals_approve), { if (!sending) fees.review(FeeDecision.APPROVE) }, enabled = !sending)
        SecondaryButton(stringResource(R.string.approvals_reject), { if (!sending) fees.askReject() })
    }
    if (!state.asking) return
    StarAlertDialog(
        onDismissRequest = fees::dismissReject,
        title = stringResource(R.string.fee_review_reject_ask),
        confirmButton = { QuietButton(stringResource(R.string.approvals_reject), { fees.review(FeeDecision.REJECT) }) },
        dismissButton = { QuietButton(stringResource(R.string.cancel), fees::dismissReject) },
    )
}

/** Money from integer minor units and its currency, left to right; "Not set" without both. */
@Composable
private fun amountText(money: Money?): String = money?.let { leftToRight(formatMoney(it)) } ?: stringResource(R.string.fee_review_not_set)

/** Who the event is for: the whole school, or its class and group. A code the app does not know is never shown raw. */
@Composable
private fun audienceText(event: FeeReviewEvent): String? {
    val names = listOfNotNull(event.className, event.groupName).map { isolate(it) }
    return when {
        names.isNotEmpty() -> names.joinToString(" · ")
        event.audience == "SCHOOL" -> stringResource(R.string.fee_review_whole_school)
        else -> null
    }
}

private fun feeDoneText(decision: FeeDecision?): Int =
    if (decision == FeeDecision.REJECT) R.string.fee_review_done_reject else R.string.fee_review_done_approve

/** The fee's due day, a plain `YYYY-MM-DD`; null when it is not one. */
private fun feeDueDay(value: String): CalendarDate? = runCatching { CalendarDate.parse(value) }.getOrNull()
