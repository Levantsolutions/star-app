package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.LeaveModel
import com.starucation.core.state.LeaveSent
import com.starucation.core.state.LeaveState
import com.starucation.core.state.LeaveTab
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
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
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveEntry
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewLeave
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/** What the person has typed into a new request. Plain state, never saved. */
@Stable
class LeaveFormState(type: LeaveType = LeaveType.ANNUAL, start: CalendarDate? = null, end: CalendarDate? = null, reason: String = "") {
    var type by mutableStateOf(type)
    var start by mutableStateOf(start)
    var end by mutableStateOf(end)
    var reason by mutableStateOf(reason)
    var tried by mutableStateOf(false)

    fun leave(today: CalendarDate): NewLeave = NewLeave(type, start ?: today, end ?: start ?: today, reason)

    override fun toString(): String = "LeaveFormState(tried=$tried)"
}

/** What this person may do on the leave screen: their role (for the team tab) and whether leave is writable. */
data class LeaveAccess(val role: Role?, val canWrite: Boolean)

/**
 * Leave (journey 14.5, wiring step 7b): the person's own requests, a manager's team, the month's calendar, a new
 * request, and a request's page with approve, reject or cancel behind a fresh step-up. The window blocks screenshots,
 * because names and reasons are on it. Real mode only: the demo keeps its own leave tile.
 */
@Composable
fun LeaveScreen(padding: PaddingValues, model: ShellModel) {
    val shell by model.state.collectAsState()
    val access = LeaveAccess(shell.me?.role, shell.engine.canWriteFeature(PlatformFeatures.LEAVE))
    LeaveContent(padding, model.leave, access, model.today)
}

/** The screen itself, apart from the shell, so a test can give it its own [LeaveModel]. [form] is for screenshot tests. */
@Composable
fun LeaveContent(padding: PaddingValues, leave: LeaveModel, access: LeaveAccess, today: CalendarDate, form: LeaveFormState? = null) {
    SecureWindow()
    val state by leave.state.collectAsState()
    LaunchedEffect(Unit) { leave.enter(access.role) }
    val months = monthNames()
    when (val act = state.act) {
        is StepUpFlow.State.StepUp -> StaffStepUp(padding, act, leave::confirmStepUp, leave::cancelStepUp)
        else -> if (state.openId != null) LeavePage(padding, leave, state, access, months) else LeaveList(padding, leave, state, access, today, form)
    }
}

@Composable
private fun LeaveList(padding: PaddingValues, leave: LeaveModel, state: LeaveState, access: LeaveAccess, today: CalendarDate, form: LeaveFormState?) {
    var draft by remember { mutableStateOf(form) }
    val months = monthNames()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_leave), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { LeaveTabs(state.tab, teamShown = state.team != null, leave::show) }
        when (state.tab) {
            LeaveTab.MINE -> mineItems(leave, state, access, today, months, draft) { draft = it }
            LeaveTab.TEAM -> requestItems(state.team ?: Load.Loading, months, R.string.leave_team_none, names = true, leave::open, leave::refreshTeam)
            LeaveTab.CALENDAR -> calendarItems(state, months, leave::moveMonth, leave::refreshCalendar)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeaveTabs(tab: LeaveTab, teamShown: Boolean, show: (LeaveTab) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        StarChip(stringResource(R.string.leave_tab_mine), selected = tab == LeaveTab.MINE, onClick = { show(LeaveTab.MINE) })
        if (teamShown) StarChip(stringResource(R.string.leave_tab_team), selected = tab == LeaveTab.TEAM, onClick = { show(LeaveTab.TEAM) })
        StarChip(stringResource(R.string.leave_tab_calendar), selected = tab == LeaveTab.CALENDAR, onClick = { show(LeaveTab.CALENDAR) })
    }
}

@Suppress("LongParameterList") // The list's parts and the open form, kept out of the composable above.
private fun LazyListScope.mineItems(
    leave: LeaveModel,
    state: LeaveState,
    access: LeaveAccess,
    today: CalendarDate,
    months: MonthNames,
    draft: LeaveFormState?,
    onDraft: (LeaveFormState?) -> Unit,
) {
    state.sent?.takeIf { draft == null }?.let { out -> item { SentLine(out) } }
    if (access.canWrite) {
        item {
            if (draft == null) {
                PrimaryButton(stringResource(R.string.leave_new), { onDraft(LeaveFormState()) })
            } else {
                val confirm = rememberConfirmHaptic()
                NewLeaveCard(draft, today, months, state.sending, onCancel = { onDraft(null) }) { request ->
                    leave.request(request) { closes -> if (closes) { confirm(); onDraft(null) } }
                }
                // A refusal stays under the form, so the person can change the days and send again.
                state.sent?.takeIf { it != LeaveSent.Sent && it != LeaveSent.Uncertain }?.let { SentLine(it) }
            }
        }
    }
    requestItems(state.mine, months, R.string.leave_none, names = false, leave::open, leave::refreshMine)
}

private fun LazyListScope.requestItems(
    list: Load<List<LeaveRequest>>, months: MonthNames, none: Int, names: Boolean, open: (String) -> Unit, retry: suspend () -> Unit,
) {
    keptNote(list, retry)
    when (list) {
        Load.Loading -> item { Skeleton(3) }
        is Load.Failed -> item { LoadProblem(list.error, onRetry = retry) }
        is Load.Ready -> {
            if (list.value.isEmpty()) item { EmptyState(stringResource(none)) }
            items(list.value, key = { it.id }) { r -> LeaveCard(r, months, names) { open(r.id) } }
        }
    }
}

/** One request: whose (on the team tab), the type, the days and where it stands. */
@Composable
private fun LeaveCard(request: LeaveRequest, months: MonthNames, name: Boolean, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(leaveTypeText(request.type), style = MaterialTheme.typography.titleMedium)
        if (name) Text(standalone(request.employee), style = MaterialTheme.typography.bodyMedium.ownDirection())
        Text(spanText(request.start, request.end, months), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(daysText(request.daysTenths), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            StatusBadge(leaveStatusText(request.status), leaveStatusTone(request.status))
        }
    }
}

private fun LazyListScope.calendarItems(state: LeaveState, months: MonthNames, move: (Int) -> Unit, retry: suspend () -> Unit) {
    item { LeaveMonthBar(state.year, state.month, months, move) }
    keptNote(state.calendar, retry)
    when (val c = state.calendar) {
        Load.Loading -> item { Skeleton(3) }
        is Load.Failed -> item { LoadProblem(c.error, onRetry = retry) }
        is Load.Ready -> calendarEntries(c.value, months)
    }
}

private fun LazyListScope.calendarEntries(calendar: LeaveCalendar, months: MonthNames) {
    if (calendar.wholeSchool) {
        item { Text(stringResource(R.string.leave_calendar_school), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted) }
    }
    if (calendar.entries.isEmpty()) item { EmptyState(stringResource(R.string.leave_calendar_none)) }
    items(calendar.entries, key = { it.id }) { CalendarEntryCard(it, months) }
}

@Composable
private fun CalendarEntryCard(entry: LeaveEntry, months: MonthNames) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(standalone(entry.name), style = MaterialTheme.typography.titleSmall.ownDirection())
        val kind = listOfNotNull(entry.type?.let { leaveTypeText(it) }, entry.department?.let(::isolate))
        if (kind.isNotEmpty()) Text(kind.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        Text(spanText(entry.start, entry.end, months), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(daysText(entry.daysTenths), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            entry.status?.let { StatusBadge(leaveStatusText(it), leaveStatusTone(it)) }
        }
    }
}

@Composable
private fun LeaveMonthBar(year: Int, month: Int, months: MonthNames, move: (Int) -> Unit) {
    if (month !in 1..MONTHS_IN_YEAR) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { move(-1) }) { Icon(StarIcons.previous, contentDescription = stringResource(R.string.calendar_previous)) }
        Text(
            stringResource(R.string.calendar_month, months.short[month - 1], year.toString()),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(onClick = { move(1) }) { Icon(StarIcons.forward, contentDescription = stringResource(R.string.calendar_next)) }
    }
}

/** The new request: type, first and last day, and an optional reason. The platform counts the working days. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewLeaveCard(
    form: LeaveFormState,
    today: CalendarDate,
    months: MonthNames,
    sending: Boolean,
    onCancel: () -> Unit,
    send: (NewLeave) -> Unit,
) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.leave_form_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.leave_type), style = MaterialTheme.typography.titleSmall)
        FlowRow(
            Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
        ) {
            LeaveType.entries.forEach { t -> StarChip(leaveTypeText(t), selected = form.type == t, onClick = { form.type = t }) }
        }
        val request = form.leave(today)
        Text(stringResource(R.string.leave_first_day), style = MaterialTheme.typography.titleSmall)
        LeaveDayChoice(request.start, today, months) { form.start = it; if ((form.end ?: it) < it) form.end = it }
        Text(stringResource(R.string.leave_last_day), style = MaterialTheme.typography.titleSmall)
        LeaveDayChoice(request.end, today, months) { form.end = it }
        LabelledField(
            label = stringResource(R.string.leave_reason_label), value = form.reason,
            onValueChange = { form.reason = it.take(NewLeave.MAX_REASON) }, hint = "",
            isError = form.tried && request.problem() == NewLeave.Problem.REASON,
            // A reason can be an illness: no autocorrect, so the keyboard is not asked to learn it (MASVS-GAP-3).
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false), singleLine = false,
        )
        if (form.tried) request.problem()?.let { Notice(newLeaveProblem(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.leave_send), {
            form.tried = true
            if (request.problem() == null) send(request)
        }, enabled = !sending)
        QuietButton(stringResource(R.string.cancel), onCancel)
    }
}

@Composable
private fun newLeaveProblem(problem: NewLeave.Problem): String = when (problem) {
    NewLeave.Problem.DATES -> stringResource(R.string.leave_need_dates)
    NewLeave.Problem.REASON -> stringResource(R.string.leave_reason_too_long)
}

/** What became of a new request, under the form or at the top of the list. */
@Composable
private fun SentLine(out: LeaveSent) {
    when (out) {
        LeaveSent.Sent -> Confirmation(stringResource(R.string.leave_sent))
        LeaveSent.NoWorkingDays -> Notice(stringResource(R.string.leave_no_working_days), NoticeTone.ERROR)
        LeaveSent.Overlap -> Notice(stringResource(R.string.leave_overlap), NoticeTone.ERROR)
        LeaveSent.Uncertain -> Notice(stringResource(R.string.leave_uncertain), NoticeTone.WARNING)
        is LeaveSent.TooMany -> Notice(waitText(out.seconds), NoticeTone.ERROR)
        is LeaveSent.Error -> Notice(problemText(out.error), NoticeTone.ERROR)
    }
}

@Composable
internal fun spanText(start: CalendarDate, end: CalendarDate, months: MonthNames): String =
    if (start == end) formatCalendarDate(start, months)
    else stringResource(R.string.calendar_event_span, formatCalendarDate(start, months), formatCalendarDate(end, months))

/** Working days: a whole number takes the language's plural; a half day shows as a decimal with Western digits. */
@Composable
internal fun daysText(tenths: Int): String =
    if (tenths % TENTHS == 0) pluralStringResource(R.plurals.leave_days, tenths / TENTHS, tenths / TENTHS)
    else stringResource(R.string.leave_days_part, "${tenths / TENTHS}.${tenths % TENTHS}")

/** The wait the platform gave after too many writes. */
@Composable
internal fun waitText(seconds: Long): String {
    val n = seconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
    return pluralStringResource(R.plurals.staff_wait_seconds, n, n)
}

@Composable
internal fun leaveTypeText(type: LeaveType): String = stringResource(
    when (type) {
        LeaveType.ANNUAL -> R.string.leave_type_annual
        LeaveType.SICK -> R.string.leave_type_sick
        LeaveType.UNPAID -> R.string.leave_type_unpaid
        LeaveType.STUDY -> R.string.leave_type_study
        LeaveType.RELIGIOUS -> R.string.leave_type_religious
        LeaveType.OTHER -> R.string.leave_type_other
    },
)

@Composable
internal fun leaveStatusText(status: LeaveStatus): String = stringResource(
    when (status) {
        LeaveStatus.PENDING -> R.string.leave_status_pending
        LeaveStatus.APPROVED -> R.string.leave_status_approved
        LeaveStatus.REJECTED -> R.string.leave_status_rejected
        LeaveStatus.CANCELLED -> R.string.leave_status_cancelled
    },
)

internal fun leaveStatusTone(status: LeaveStatus): NoticeTone = when (status) {
    LeaveStatus.PENDING -> NoticeTone.INFO
    LeaveStatus.APPROVED -> NoticeTone.SUCCESS
    LeaveStatus.REJECTED -> NoticeTone.ERROR
    LeaveStatus.CANCELLED -> NoticeTone.WARNING
}

private const val TENTHS = 10
private const val MONTHS_IN_YEAR = 12
