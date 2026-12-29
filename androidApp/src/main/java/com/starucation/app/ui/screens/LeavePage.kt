package com.starucation.app.ui.screens

import com.starucation.core.state.LeaveModel
import com.starucation.core.state.LeaveState
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveRequest
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate

/**
 * One leave request's page: what it is and where it stands, and approve, reject or cancel where the platform allows
 * this person, each behind a fresh step-up. Reason and comment are shown as plain text.
 */
@Composable
internal fun LeavePage(padding: PaddingValues, leave: LeaveModel, state: LeaveState, access: LeaveAccess, months: MonthNames) {
    BackHandler { leave.close() }
    var comment by remember(state.openId) { mutableStateOf("") }
    val request = leave.opened(state)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { leave.close() }) }
        when (val act = state.act) {
            is StepUpFlow.State.Done -> item { Confirmation(leaveDoneText(state.acted)) }
            is StepUpFlow.State.Refused -> item { Notice(staffProblemText(act.problem), NoticeTone.ERROR) }
            else -> Unit
        }
        if (request == null) {
            item { Notice(stringResource(R.string.staff_gone), NoticeTone.WARNING) }
            return@LazyColumn
        }
        item { LeaveSummary(request, months) }
        val decide = StaffGates.mayDecide(request, access.canWrite)
        val cancel = StaffGates.mayCancel(request, access.canWrite)
        if (decide || cancel) {
            item {
                LeaveActions(comment, { comment = it }, decide, cancel, state.sending) { action -> leave.act(action, comment) }
            }
        }
    }
}

@Composable
private fun LeaveSummary(request: LeaveRequest, months: MonthNames) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        Text(leaveTypeText(request.type), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(standalone(request.employee), style = MaterialTheme.typography.bodyMedium.ownDirection())
        request.department?.let { Text(standalone(it), style = MaterialTheme.typography.bodySmall.ownDirection(), color = StarColors.textMuted) }
        Text(spanText(request.start, request.end, months), style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(daysText(request.daysTenths), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            StatusBadge(leaveStatusText(request.status), leaveStatusTone(request.status))
        }
        request.reason?.let { reason ->
            Text(stringResource(R.string.leave_reason_label), style = MaterialTheme.typography.titleSmall)
            Text(reason, style = MaterialTheme.typography.bodyMedium)
        }
        val decided = listOfNotNull(request.decidedBy?.let(::isolate), request.decided?.let { formatCalendarDate(it, months) })
        if (decided.isNotEmpty()) {
            Text(decided.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
        request.comment?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** An optional comment, then the actions the platform allows. Reject and Cancel ask first; each tap is sent once. */
@Composable
private fun LeaveActions(
    comment: String,
    onComment: (String) -> Unit,
    decide: Boolean,
    cancel: Boolean,
    sending: Boolean,
    act: (LeaveAction) -> Unit,
) {
    var asking by remember { mutableStateOf<LeaveAction?>(null) }
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        LabelledField(
            label = stringResource(R.string.leave_comment_label), value = comment,
            onValueChange = { onComment(it.take(LeaveAction.MAX_COMMENT)) }, hint = "", isError = false,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false,
        )
        if (decide) {
            PrimaryButton(stringResource(R.string.approvals_approve), { if (!sending) act(LeaveAction.APPROVE) }, enabled = !sending)
            SecondaryButton(stringResource(R.string.approvals_reject), { if (!sending) asking = LeaveAction.REJECT })
        }
        if (cancel) SecondaryButton(stringResource(R.string.leave_cancel_request), { if (!sending) asking = LeaveAction.CANCEL })
    }
    val held = asking ?: return
    StarAlertDialog(
        onDismissRequest = { asking = null },
        title = stringResource(if (held == LeaveAction.REJECT) R.string.leave_reject_ask else R.string.leave_cancel_ask),
        confirmButton = {
            QuietButton(stringResource(if (held == LeaveAction.REJECT) R.string.approvals_reject else R.string.leave_cancel_request), {
                asking = null
                act(held)
            })
        },
        dismissButton = { QuietButton(stringResource(if (held == LeaveAction.REJECT) R.string.cancel else R.string.notices_keep), { asking = null }) },
    )
}

@Composable
private fun leaveDoneText(action: LeaveAction?): String = stringResource(
    when (action) {
        LeaveAction.APPROVE -> R.string.leave_done_approve
        LeaveAction.REJECT -> R.string.leave_done_reject
        else -> R.string.leave_done_cancel
    },
)

/** The step-up prompt for a leave or family-notice action: a fresh code, then the same action is sent once more. */
@Composable
internal fun StaffStepUp(padding: PaddingValues, s: StepUpFlow.State.StepUp, confirm: (String) -> Unit, cancel: () -> Unit) {
    BackHandler(onBack = cancel)
    var code by remember { mutableStateOf("") }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { if (!s.busy) cancel() }) }
        item { Text(stringResource(R.string.step_up_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { Text(stringResource(R.string.step_up_body), style = MaterialTheme.typography.bodyLarge) }
        item {
            // An authenticator code or a recovery code, so letters, digits and dashes are accepted.
            val keep = { c: Char -> c.isLetterOrDigit() || c == '-' }
            OutlinedTextField(
                value = code, onValueChange = { code = it.filter(keep).take(STAFF_CODE_MAX) }, singleLine = true,
                label = { Text(stringResource(R.string.step_up_code_label)) },
                // Shown as dots, as on the account's own step-up page; paste still works (MASVS-GAP-16).
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        s.problem?.let { p -> item { Notice(staffProblemText(p), NoticeTone.ERROR) } }
        item {
            PrimaryButton(stringResource(R.string.step_up_confirm), { confirm(code) }, enabled = !s.busy && code.length >= STAFF_CODE_MIN)
        }
    }
}

@Composable
internal fun staffProblemText(problem: StepUpFlow.Problem): String = when (problem) {
    StepUpFlow.Problem.WrongCode -> stringResource(R.string.account_code_wrong)
    StepUpFlow.Problem.NoAuthenticator -> stringResource(R.string.account_two_step_off)
    StepUpFlow.Problem.StepUpNotAccepted -> stringResource(R.string.step_up_not_accepted)
    StepUpFlow.Problem.NotYours -> stringResource(R.string.staff_not_yours)
    StepUpFlow.Problem.Gone -> stringResource(R.string.staff_gone)
    StepUpFlow.Problem.Changed -> stringResource(R.string.staff_changed)
    StepUpFlow.Problem.Invalid -> stringResource(R.string.staff_invalid)
    is StepUpFlow.Problem.TooMany -> waitText(problem.seconds)
    is StepUpFlow.Problem.Error -> problemText(problem.error)
}

/** A day for a leave request: a chip with the day, which opens the date picker within a year either side of today. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LeaveDayChoice(day: CalendarDate, today: CalendarDate, months: MonthNames, onPick: (CalendarDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    StarChip(formatCalendarDate(day, months), selected = true, onClick = { picking = true })
    if (!picking) return
    val first = today.plusDays(-DAYS_EITHER_SIDE)
    val last = today.plusDays(DAYS_EITHER_SIDE)
    val earliest = first.utcMillis()
    val latest = last.utcMillis()
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = day.utcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in earliest..latest
            override fun isSelectableYear(year: Int) = year in first.year..last.year
        },
    )
    StarDatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            QuietButton(stringResource(R.string.leave_pick_day), {
                picker.selectedDateMillis?.let { onPick(calendarDateOf(it)) }
                picking = false
            })
        },
        dismissButton = { QuietButton(stringResource(R.string.cancel), { picking = false }) },
    ) {
        StarDatePicker(picker)
    }
}

private const val STAFF_CODE_MAX = 32
private const val STAFF_CODE_MIN = 6
private const val DAYS_EITHER_SIDE = 365
