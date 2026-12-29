package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.ExpensesState
import com.starucation.core.state.ExpensesModel
import com.starucation.core.state.Load
import com.starucation.app.ui.components.PrivateTextInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.DecideFlow
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.minorUnits
import com.starucation.core.format.parseAmount
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import java.time.LocalDate
import java.time.ZoneOffset

/** What the person has typed into a new claim. Plain state, never saved: nothing of a claim outlives the screen. */
@Stable
class ExpenseFormState(
    title: String = "", amount: String = "", categoryId: String? = null, day: CalendarDate? = null, note: String = "",
) {
    var title by mutableStateOf(title)
    var amount by mutableStateOf(amount)
    var categoryId by mutableStateOf(categoryId)
    var day by mutableStateOf(day)
    var note by mutableStateOf(note)

    /** Set after the first "Submit for approval", so problems show only once the person has tried. */
    var tried by mutableStateOf(false)

    fun claim(currency: String, today: CalendarDate): NewExpenseClaim = NewExpenseClaim(
        title.trim(), Money(parseAmount(amount, currency) ?: 0L, currency), categoryId, day ?: today, note.trim().ifEmpty { null },
    )

    override fun toString(): String = "ExpenseFormState(tried=$tried)"
}

/** What this person may do on the expenses screen: their role (for the queue), whether they may write, and the camera. */
data class ExpenseAccess(val role: Role?, val canWrite: Boolean, val camera: Boolean)

/**
 * Journey 14.5 and wiring step 7a: the person's own expense claims, a new claim with its receipts, one claim's page, and
 * for approvers the claims waiting for them. The window blocks screenshots on every part of it, because amounts, names
 * and receipts are on it. Receipts come from the system's document picker only (and, in the demo, the camera); they are
 * held in memory and dropped once sent or when the screen is left.
 * [form], [receipts] and [list] are for screenshot tests: a filled-in claim, made-up receipts, and a scroll position.
 */
@Composable
fun ExpensesScreen(
    padding: PaddingValues,
    model: ShellModel,
    focusId: String?,
    form: ExpenseFormState? = null,
    receipts: List<ReceiptFile> = emptyList(),
    list: LazyListState = rememberLazyListState(),
) {
    val shell by model.state.collectAsState()
    // The demo writes nothing to a school; in real mode writing follows the capability answer.
    val access = ExpenseAccess(shell.me?.role, model.isDemo || shell.engine.canWriteFeature(PlatformFeatures.EXPENSES), camera = model.isDemo)
    ExpensesContent(padding, model.expenses, access, model.today, focusId, form, receipts, list)
}

/** The screen itself, apart from the shell, so a test can give it its own [ExpensesModel]. */
@Composable
fun ExpensesContent(
    padding: PaddingValues,
    expenses: ExpensesModel,
    access: ExpenseAccess,
    today: CalendarDate,
    focusId: String?,
    form: ExpenseFormState? = null,
    receipts: List<ReceiptFile> = emptyList(),
    list: LazyListState = rememberLazyListState(),
) {
    SecureWindow()
    val state by expenses.state.collectAsState()
    LaunchedEffect(Unit) { expenses.refreshMine() }
    LaunchedEffect(focusId) { if (focusId != null && focusId != NEW_CLAIM) expenses.open(focusId) }
    val months = monthNames()
    val mine = (state.mine as? Load.Ready)?.value
    when {
        state.decide is DecideFlow.State.StepUp -> ClaimStepUp(padding, expenses, state.decide as DecideFlow.State.StepUp)
        state.openId != null -> ClaimPage(padding, expenses, state, access, mine, months)
        else -> ClaimList(padding, expenses, state, access, today, months, focusId, form, receipts, list)
    }
}

@Composable
@Suppress("LongParameterList") // The list's own state and the screenshot tests' starting points.
private fun ClaimList(
    padding: PaddingValues,
    expenses: ExpensesModel,
    state: ExpensesState,
    access: ExpenseAccess,
    today: CalendarDate,
    months: MonthNames,
    focusId: String?,
    form: ExpenseFormState?,
    receipts: List<ReceiptFile>,
    list: LazyListState,
) {
    var draft by remember { mutableStateOf(form ?: if (focusId == NEW_CLAIM && access.canWrite) ExpenseFormState() else null) }
    var held by remember { mutableStateOf(receipts) }
    val confirm = rememberConfirmHaptic()
    val mine = (state.mine as? Load.Ready)?.value
    val queueOpen = DecideFlow.mayOpenQueue(access.role, mine)
    val showingQueue = queueOpen && state.showingQueue
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_expenses)) }
        if (queueOpen) item { ListTabs(showingQueue, expenses::showQueue) }
        // The last write's outcome; the open form of the next claim takes its place.
        if (draft == null && !showingQueue) state.outcome?.let { out -> item { OutcomeLine(out) } }
        if (showingQueue) {
            queueItems(state.queue, months, expenses::open, expenses::refreshQueue)
            return@LazyColumn
        }
        keptNote(state.mine) { expenses.refreshMine() }
        when (val e = state.mine) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(e.error) { expenses.refreshMine() } }
            is Load.Ready -> {
                val open = draft
                if (open == null) {
                    if (access.canWrite) item { PrimaryButton(stringResource(R.string.expenses_new), { draft = ExpenseFormState() }) }
                } else {
                    item {
                        NewClaimCard(open, e.value, today, months) {
                            ReceiptsField(held, { held = it }, expenses.limits, access.camera, enabled = !state.sending)
                            var needsReceipt by remember { mutableStateOf(false) }
                            if (needsReceipt && held.isEmpty()) Notice(stringResource(R.string.expenses_need_receipt), NoticeTone.ERROR)
                            PrimaryButton(stringResource(R.string.expenses_submit), {
                                open.tried = true
                                needsReceipt = held.isEmpty()
                                val claim = open.claim(e.value.currency, today)
                                if (claim.problem(today, e.value.categories) == null && held.isNotEmpty()) {
                                    expenses.send(claim, held) { closes ->
                                        if (closes) { confirm(); held = emptyList(); draft = null }
                                    }
                                }
                            }, enabled = !state.sending)
                            QuietButton(stringResource(R.string.cancel), { held = emptyList(); draft = null })
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.expenses_yours), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                }
                if (e.value.claims.isEmpty()) item { EmptyState(stringResource(R.string.expenses_none)) }
                items(e.value.claims, key = { it.id }) { ClaimCard(it, months) { expenses.open(it.id) } }
                item {
                    Text(stringResource(R.string.expenses_settle_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                }
            }
        }
    }
}

/** "Your claims" and "To decide", for approvers only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListTabs(showingQueue: Boolean, show: (Boolean) -> Unit) {
    FlowRow(
        Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        StarChip(stringResource(R.string.expenses_yours), selected = !showingQueue, onClick = { show(false) })
        StarChip(stringResource(R.string.expenses_tab_queue), selected = showingQueue, onClick = { show(true) })
    }
}

private fun LazyListScope.queueItems(queue: Load<ExpenseClaims>, months: MonthNames, open: (String) -> Unit, retry: suspend () -> Unit) {
    keptNote(queue, retry)
    when (queue) {
        Load.Loading -> item { Skeleton(3) }
        is Load.Failed -> item { LoadProblem(queue.error, onRetry = retry) }
        is Load.Ready -> {
            if (queue.value.claims.isEmpty()) item { EmptyState(stringResource(R.string.expenses_queue_none)) }
            items(queue.value.claims, key = { it.id }) { ClaimCard(it, months) { open(it.id) } }
        }
    }
}

/** The focus id that opens the new-claim form straight away (a "New claim" shortcut, and screenshot tests). */
const val NEW_CLAIM = "new"

/** The new claim: title, amount in the school's currency, category from the platform's list, the day, a note, then receipts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewClaimCard(
    form: ExpenseFormState,
    data: ExpenseClaims,
    today: CalendarDate,
    months: MonthNames,
    receiptStep: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().starCard().padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Text(stringResource(R.string.expenses_form_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        val claim = form.claim(data.currency, today)
        // An amount that cannot be read counts as zero, so it shows as the amount problem.
        val problem = if (form.tried) claim.problem(today, data.categories) else null
        LabelledField(
            label = stringResource(R.string.expenses_title_label), value = form.title,
            onValueChange = { form.title = it.take(NewExpenseClaim.MAX_TITLE) },
            hint = stringResource(R.string.expenses_title_hint), isError = problem == NewExpenseClaim.Problem.TITLE,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
        LabelledField(
            label = stringResource(R.string.expenses_amount_label, isolate(data.currency)), value = form.amount,
            onValueChange = { form.amount = it.take(AMOUNT_CHARS) },
            // An empty amount in the currency's own decimals ("0.00", "0.000", "0"), so the expected shape shows.
            hint = formatMoney(Money(0, data.currency)).removePrefix(data.currency).trim(),
            isError = problem == NewExpenseClaim.Problem.AMOUNT,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        )
        if (data.categories.isNotEmpty()) {
            Text(stringResource(R.string.expenses_category), style = MaterialTheme.typography.titleSmall)
            FlowRow(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
                verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
            ) {
                data.categories.forEach { c: ExpenseCategory ->
                    StarChip(c.name, selected = form.categoryId == c.id, onClick = { form.categoryId = c.id })
                }
            }
        }
        Text(stringResource(R.string.expenses_incurred_on), style = MaterialTheme.typography.titleSmall)
        DayChoice(form, today, months)
        LabelledField(
            label = stringResource(R.string.expenses_note_label), value = form.note,
            onValueChange = { form.note = it.take(NewExpenseClaim.MAX_DESCRIPTION) },
            hint = "", isError = problem == NewExpenseClaim.Problem.DESCRIPTION,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = false,
        )
        problem?.let { Notice(problemLine(it, data.currency), NoticeTone.ERROR) }
        Text(stringResource(R.string.expenses_receipts), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.expenses_receipt_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        receiptStep()
    }
}

/**
 * A text field with its label always visible above it, at every display size, rather than inside the field where it
 * shrinks away while typing. The field takes the label as its accessible name; [hint] shows only while it is empty.
 * Every use is a person's own words in a form (a claim, a reason for leave, a collector's name, a comment), so nothing
 * typed goes to the clipboard or the keyboard's memory ([PrivateTextInput], MASVS-GAP-3). Paste still works.
 */
@Composable
internal fun LabelledField(
    label: String, value: String, onValueChange: (String) -> Unit, hint: String, isError: Boolean, keyboard: KeyboardOptions,
    singleLine: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        // The field carries the label for screen readers, so the visible label is not read twice.
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics { })
        PrivateTextInput(value, onValueChange) { guarded, privateField ->
            OutlinedTextField(
                value = value, onValueChange = guarded, singleLine = singleLine, minLines = if (singleLine) 1 else 2,
                placeholder = { Text(hint, color = StarColors.textMuted) },
                isError = isError, keyboardOptions = keyboard,
                modifier = privateField then Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
        }
    }
}

/** Today, yesterday, or another day from the calendar (within the last year, never ahead). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DayChoice(form: ExpenseFormState, today: CalendarDate, months: MonthNames) {
    val yesterday = today.plusDays(-1)
    val day = form.day ?: today
    var picking by remember { mutableStateOf(false) }
    FlowRow(
        Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        StarChip(stringResource(R.string.expenses_today), selected = day == today, onClick = { form.day = today })
        StarChip(stringResource(R.string.expenses_yesterday), selected = day == yesterday, onClick = { form.day = yesterday })
        val other = day != today && day != yesterday
        StarChip(
            if (other) formatCalendarDate(day, months) else stringResource(R.string.expenses_other_day),
            selected = other, onClick = { picking = true },
        )
    }
    if (picking) {
        val earliest = today.plusDays(-NewExpenseClaim.MAX_DAYS_BACK).utcMillis()
        val latest = today.utcMillis()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = day.utcMillis(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in earliest..latest
                override fun isSelectableYear(year: Int) = year in today.year - 1..today.year
            },
        )
        StarDatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                QuietButton(stringResource(R.string.expenses_pick_day), {
                    picker.selectedDateMillis?.let { form.day = calendarDateOf(it) }
                    picking = false
                })
            },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { picking = false }) },
        ) {
            StarDatePicker(picker)
        }
    }
}

@Composable
private fun problemLine(problem: NewExpenseClaim.Problem, currency: String): String = when (problem) {
    NewExpenseClaim.Problem.TITLE -> stringResource(R.string.expenses_need_title)
    NewExpenseClaim.Problem.AMOUNT -> stringResource(R.string.expenses_need_amount, minorUnits(currency).toString())
    NewExpenseClaim.Problem.CATEGORY -> stringResource(R.string.expenses_need_category)
    NewExpenseClaim.Problem.DATE -> stringResource(R.string.expenses_need_date)
    NewExpenseClaim.Problem.DESCRIPTION -> stringResource(R.string.expenses_need_note)
}

/** One claim: what, category and day, the amount, and where it stands. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClaimCard(claim: ExpenseClaim, months: MonthNames, onOpen: () -> Unit) {
    val accent = TileAccents.of(Module.EXPENSES)
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Box(Modifier.size(40.dp).background(accent.soft, RoundedCornerShape(StarRadius.lg)), contentAlignment = Alignment.Center) {
                Icon(StarIcons.module(Module.EXPENSES), contentDescription = null, tint = accent.strong, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(claim.title, style = MaterialTheme.typography.titleMedium)
                claim.claimant?.takeIf { !claim.mine }?.let {
                    Text(stringResource(R.string.expenses_by, isolate(it)), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                }
                val details = listOfNotNull(
                    claim.category ?: stringResource(R.string.expenses_uncategorised),
                    claim.incurred?.let { formatCalendarDate(it, months) },
                )
                // Each part is its own text, so a category in the school's language never splits a date in the app's.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
                    details.forEachIndexed { i, part ->
                        if (i > 0) Text("·", style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                        Text(part, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                    }
                }
            }
        }
        // The amount keeps its width; at large text the status moves under it instead of squeezing it.
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(leftToRight(formatMoney(claim.amount)), modifier = Modifier.padding(end = StarSpace.md), style = MaterialTheme.typography.titleSmall)
            StatusBadge(statusText(claim.status), statusTone(claim.status))
        }
    }
}

@Composable
internal fun statusText(status: ExpenseStatus): String = stringResource(
    when (status) {
        ExpenseStatus.DRAFT -> R.string.expense_status_draft
        ExpenseStatus.SUBMITTED -> R.string.expense_status_submitted
        ExpenseStatus.IN_REVIEW -> R.string.expense_status_in_review
        ExpenseStatus.ADJUSTMENT_REQUESTED -> R.string.expense_status_adjustment_requested
        ExpenseStatus.APPROVED -> R.string.expense_status_approved
        ExpenseStatus.REJECTED -> R.string.expense_status_rejected
        ExpenseStatus.SETTLED_EXTERNALLY -> R.string.expense_status_settled_externally
    }
)

internal fun statusTone(status: ExpenseStatus): NoticeTone = when (status) {
    ExpenseStatus.APPROVED, ExpenseStatus.SETTLED_EXTERNALLY -> NoticeTone.SUCCESS
    ExpenseStatus.ADJUSTMENT_REQUESTED -> NoticeTone.WARNING
    ExpenseStatus.REJECTED -> NoticeTone.ERROR
    ExpenseStatus.DRAFT, ExpenseStatus.SUBMITTED, ExpenseStatus.IN_REVIEW -> NoticeTone.INFO
}

private const val AMOUNT_CHARS = 20

internal fun CalendarDate.utcMillis(): Long = LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun calendarDateOf(utcMillis: Long): CalendarDate =
    java.time.Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }
