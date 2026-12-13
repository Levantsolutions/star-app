package com.starucation.app.ui.screens

import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.Module
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.minorUnits
import com.starucation.core.format.parseAmount
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import java.time.LocalDate
import java.time.ZoneOffset

/** What the person has typed into a new claim. Plain state, never saved: nothing of a claim outlives the screen. */
@Stable
class ExpenseFormState(title: String = "", amount: String = "", categoryId: String? = null, day: CalendarDate? = null) {
    var title by mutableStateOf(title)
    var amount by mutableStateOf(amount)
    var categoryId by mutableStateOf(categoryId)
    var day by mutableStateOf(day)

    /** Set after the first "Submit for approval", so problems show only once the person has tried. */
    var tried by mutableStateOf(false)

    fun claim(currency: String, today: CalendarDate): NewExpenseClaim =
        NewExpenseClaim(title.trim(), Money(parseAmount(amount, currency) ?: 0L, currency), categoryId, day ?: today)
}

/**
 * Journey 14.5: the person's own expense claims, and a new claim with a receipt photo. The window blocks
 * screenshots while this screen is open, because a receipt may be on it. The receipt follows the homework photo's
 * rules: metadata stripped, never the gallery, the camera's file deleted at once, held only in memory.
 * Taps from home: the Expenses tile, "New claim", the title and amount, a category, "Take a photo" and the camera's
 * shutter, then "Submit for approval". The list's one amber action is "New claim"; in the form it is the photo step.
 * [form], [receipt] and [list] are for screenshot tests: a filled-in claim, a made-up receipt, and a scroll position.
 */
@Composable
fun ExpensesScreen(
    padding: PaddingValues,
    model: ShellModel,
    focusId: String?,
    form: ExpenseFormState? = null,
    receipt: ByteArray? = null,
    list: LazyListState = rememberLazyListState(),
) {
    SecureWindow()
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshExpenses() }
    val months = monthNames()
    var draft by remember { mutableStateOf(form ?: if (focusId == NEW_CLAIM) ExpenseFormState() else null) }
    val confirm = rememberConfirmHaptic()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_expenses), style = MaterialTheme.typography.headlineSmall) }
        // Shown after a claim is submitted; the open form of the next claim takes its place.
        if (state.justClaimed && draft == null) item { Confirmation(stringResource(R.string.expenses_submitted)) }
        when (val e = state.expenses) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(problemText(e.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                val open = draft
                if (open == null) {
                    item { PrimaryButton(stringResource(R.string.expenses_new), { draft = ExpenseFormState() }) }
                } else {
                    item {
                        NewClaimCard(open, e.value, model.today, months) {
                            PhotoPicker(
                                sendLabel = stringResource(R.string.expenses_submit),
                                onSend = { bytes, done ->
                                    open.tried = true
                                    val claim = open.claim(e.value.currency, model.today)
                                    if (claim.problem(model.today, e.value.categories) != null) done(false) else model.submitExpense(claim, bytes) { ok ->
                                        done(ok); if (ok) { confirm(); draft = null }
                                    }
                                },
                                onCancel = { draft = null },
                                initialPhoto = receipt,
                            )
                        }
                    }
                }
                item { Text(stringResource(R.string.expenses_yours), style = MaterialTheme.typography.titleMedium) }
                if (e.value.claims.isEmpty()) item { EmptyState(stringResource(R.string.expenses_none)) }
                items(e.value.claims, key = { it.id }) { ClaimCard(it, months) }
                item {
                    Text(stringResource(R.string.expenses_settle_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                }
            }
        }
    }
}

/** The focus id that opens the new-claim form straight away (a "New claim" shortcut, and screenshot tests). */
const val NEW_CLAIM = "new"

/** The new claim: title, amount in the school's currency, category from the platform's list, the day, then the receipt. */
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
        Text(stringResource(R.string.expenses_form_title), style = MaterialTheme.typography.titleMedium)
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                data.categories.forEach { c: ExpenseCategory ->
                    StarChip(c.name, selected = form.categoryId == c.id, onClick = { form.categoryId = c.id })
                }
            }
        }
        Text(stringResource(R.string.expenses_incurred_on), style = MaterialTheme.typography.titleSmall)
        DayChoice(form, today, months)
        problem?.let { Notice(problemLine(it, data.currency), NoticeTone.ERROR) }
        Text(stringResource(R.string.expenses_receipt), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.expenses_receipt_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        receiptStep()
    }
}

/**
 * A text field with its label always visible above it, at every display size, rather than inside the field where it
 * shrinks away while typing. The field takes the label as its accessible name; [hint] shows only while it is empty.
 */
@Composable
internal fun LabelledField(
    label: String, value: String, onValueChange: (String) -> Unit, hint: String, isError: Boolean, keyboard: KeyboardOptions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        // The field carries the label for screen readers, so the visible label is not read twice.
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics { })
        OutlinedTextField(
            value = value, onValueChange = onValueChange, singleLine = true,
            placeholder = { Text(hint, color = StarColors.textMuted) },
            isError = isError, keyboardOptions = keyboard,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

/** Today, yesterday, or another day from the calendar (within the last year, never ahead). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DayChoice(form: ExpenseFormState, today: CalendarDate, months: MonthNames) {
    val yesterday = today.plusDays(-1)
    val day = form.day ?: today
    var picking by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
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
            // Material rings the phone's own today, which can differ from the school's day the claim rules use, so the
            // ring and its colour are drawn as an ordinary day; the school's today is the day already selected.
            val base = DatePickerDefaults.colors()
            val colors = DatePickerDefaults.colors(todayDateBorderColor = base.containerColor, todayContentColor = base.dayContentColor)
            DatePicker(picker, colors = colors)
        }
    }
}

@Composable
private fun problemLine(problem: NewExpenseClaim.Problem, currency: String): String = when (problem) {
    NewExpenseClaim.Problem.TITLE -> stringResource(R.string.expenses_need_title)
    NewExpenseClaim.Problem.AMOUNT -> stringResource(R.string.expenses_need_amount, minorUnits(currency).toString())
    NewExpenseClaim.Problem.CATEGORY -> stringResource(R.string.expenses_need_category)
    NewExpenseClaim.Problem.DATE -> stringResource(R.string.expenses_need_date)
}

/** One claim: what, category and day, the amount, and where it stands. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClaimCard(claim: ExpenseClaim, months: MonthNames) {
    val accent = TileAccents.of(Module.EXPENSES)
    Column(
        Modifier.fillMaxWidth().starCard().padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Box(Modifier.size(40.dp).background(accent.soft, RoundedCornerShape(StarRadius.lg)), contentAlignment = Alignment.Center) {
                Icon(StarIcons.module(Module.EXPENSES), contentDescription = null, tint = accent.strong, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(claim.title, style = MaterialTheme.typography.titleMedium)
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            Text(formatMoney(claim.amount), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusBadge(statusText(claim.status), statusTone(claim.status))
        }
    }
}

@Composable
private fun statusText(status: ExpenseStatus): String = stringResource(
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

private fun statusTone(status: ExpenseStatus): NoticeTone = when (status) {
    ExpenseStatus.APPROVED, ExpenseStatus.SETTLED_EXTERNALLY -> NoticeTone.SUCCESS
    ExpenseStatus.ADJUSTMENT_REQUESTED -> NoticeTone.WARNING
    ExpenseStatus.REJECTED -> NoticeTone.ERROR
    ExpenseStatus.DRAFT, ExpenseStatus.SUBMITTED, ExpenseStatus.IN_REVIEW -> NoticeTone.INFO
}

private const val AMOUNT_CHARS = 20

internal fun CalendarDate.utcMillis(): Long = LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun calendarDateOf(utcMillis: Long): CalendarDate =
    java.time.Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }
