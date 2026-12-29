package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.PayModel
import com.starucation.core.state.Load
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
import com.starucation.core.fees.CheckoutFlow
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney

/**
 * Fees (journey 14.2): open invoices first. In the demo "Pay" is simulated and says so before anything happens. In real
 * mode (wiring step 4b) "Pay" opens the card provider's checkout page outside the app; no card detail is ever typed here.
 * Coming back to the app, or "Check payment", asks the platform whether the payment arrived; only its "paid" answer
 * shows a payment as received.
 */
@Composable
fun FeesScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    val state by model.state.collectAsState()
    val pay by model.pay.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.refreshFees() }
    PayOnReturn(model.pay)
    val outcome = pay.outcome
    if (outcome is CheckoutFlow.State.StepUp) {
        FeeStepUp(padding, model.pay, outcome) { url -> openInBrowser(context, url) }
        return
    }
    val months = monthNames()
    // The invoice being confirmed stays in memory only, never in saved screen state (D-139, MASVS-GAP-18).
    var confirm by remember { mutableStateOf<String?>(null) }
    val notice = payNotice(outcome)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_fees)) }
        pay.lastReceipt?.let { r ->
            item { Confirmation(stringResource(R.string.fees_receipt_line, leftToRight(formatMoney(r.amount)), isolate(r.reference.orEmpty()))) }
        }
        notice?.let { (text, tone) -> item { Notice(text, tone) } }
        keptNote(state.fees) { model.refreshFees() }
        when (val f = state.fees) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(f.error) { model.refreshFees() } }
            is Load.Ready -> {
                val list = f.value.sortedByDescending { it.id == focusId && it.open }
                val offers = { i: Invoice -> PayModel.offersPay(i, state.me, model.isDemo) }
                if (list.none { it.open }) item { CenteredMessage(stringResource(R.string.fees_none_due)) }
                if (list.any { it.open && !offers(it) }) item { Notice(stringResource(R.string.fees_pay_not_available), NoticeTone.INFO) }
                items(list, key = { it.id }) { invoice ->
                    InvoiceCard(
                        invoice, months,
                        PayButtons(
                            offer = offers(invoice), enabled = !pay.inFlight, checking = invoice.id in pay.open,
                            onPay = { if (model.isDemo) confirm = invoice.id else model.pay.pay(invoice.id) { openInBrowser(context, it) } },
                            onCheck = { model.pay.check(invoice.id) },
                        ),
                    )
                }
            }
        }
    }
    confirm?.let { id ->
        StarAlertDialog(
            onDismissRequest = { confirm = null },
            title = stringResource(R.string.fees_continue_to_payment),
            text = stringResource(R.string.fees_demo_no_payment),
            confirmButton = { QuietButton(stringResource(R.string.fees_pay), { confirm = null; model.pay.pay(id) { } }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { confirm = null }) },
        )
    }
}

/** Coming back from the checkout page reads the result of every open checkout; leaving the screen clears the notice. */
@Composable
private fun PayOnReturn(pay: PayModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) pay.checkOpen() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); pay.leave() }
    }
}

/** The line about the latest payment step, or null when there is nothing to say. */
@Composable
private fun payNotice(outcome: CheckoutFlow.State): Pair<String, NoticeTone>? = when (outcome) {
    is CheckoutFlow.State.Pending -> stringResource(R.string.fees_pay_pending) to NoticeTone.INFO
    is CheckoutFlow.State.Paid -> stringResource(R.string.fees_pay_received) to NoticeTone.SUCCESS
    is CheckoutFlow.State.Expired -> stringResource(R.string.fees_pay_expired) to NoticeTone.WARNING
    is CheckoutFlow.State.Refused -> payProblem(outcome.problem) to NoticeTone.ERROR
    else -> null
}

@Composable
private fun payProblem(p: CheckoutFlow.Problem): String = when (p) {
    CheckoutFlow.Problem.WrongCode -> stringResource(R.string.account_code_wrong)
    CheckoutFlow.Problem.NoAuthenticator -> stringResource(R.string.account_two_step_off)
    CheckoutFlow.Problem.StepUpNotAccepted -> stringResource(R.string.step_up_not_accepted)
    CheckoutFlow.Problem.StillPreparing -> stringResource(R.string.fees_pay_still_preparing)
    CheckoutFlow.Problem.TryShortly -> stringResource(R.string.fees_pay_try_shortly)
    CheckoutFlow.Problem.NotPayable -> stringResource(R.string.fees_pay_not_payable)
    CheckoutFlow.Problem.CannotOpen -> stringResource(R.string.fees_pay_cannot_open)
    is CheckoutFlow.Problem.Error -> problemText(p.error)
}

/** The step-up prompt before a checkout starts. The code is kept on this page only and never saved. */
@Composable
private fun FeeStepUp(padding: PaddingValues, pay: PayModel, s: CheckoutFlow.State.StepUp, opener: (String) -> Unit) {
    val cancel = { pay.cancelStepUp() }
    BackHandler(onBack = cancel)
    var code by remember { mutableStateOf("") }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), cancel) }
        item { Text(stringResource(R.string.step_up_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { Text(stringResource(R.string.step_up_body), style = MaterialTheme.typography.bodyLarge) }
        item {
            // An authenticator code or a recovery code, so letters, digits and dashes are accepted.
            val keep = { c: Char -> c.isLetterOrDigit() || c == '-' }
            OutlinedTextField(
                value = code, onValueChange = { code = it.filter(keep).take(FEE_STEP_UP_CODE_MAX) }, singleLine = true,
                label = { Text(stringResource(R.string.step_up_code_label)) },
                // Shown as dots, as on the account's own step-up page; paste still works (MASVS-GAP-16).
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        s.problem?.let { p -> item { Notice(payProblem(p), NoticeTone.ERROR) } }
        item {
            val ready = !s.busy && code.length >= FEE_STEP_UP_CODE_MIN
            PrimaryButton(stringResource(R.string.step_up_confirm), { pay.confirmStepUp(code, opener) }, enabled = ready)
        }
    }
}

private const val FEE_STEP_UP_CODE_MAX = 32
private const val FEE_STEP_UP_CODE_MIN = 6

/** What an invoice card offers for paying: "Pay" when [offer], and "Check payment" while its checkout is open. */
private class PayButtons(val offer: Boolean, val enabled: Boolean, val checking: Boolean, val onPay: () -> Unit, val onCheck: () -> Unit)

@Composable
private fun InvoiceCard(invoice: Invoice, months: MonthNames, buttons: PayButtons) {
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(invoice.title, style = MaterialTheme.typography.titleMedium)
        val details = listOfNotNull(
            invoice.childName,
            invoice.number?.let { stringResource(R.string.fees_invoice_number, isolate(it)) },
            invoice.due?.let { stringResource(R.string.today_due, formatCalendarDate(it, months)) },
        )
        Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        when (invoice.status) {
            FeeStatus.PAID -> invoice.receipt?.let { PaidLines(it) }
            FeeStatus.CANCELLED -> StatusLine(stringResource(R.string.fees_status_cancelled))
            FeeStatus.REFUNDED -> StatusLine(stringResource(R.string.fees_status_refunded))
            FeeStatus.PENDING, FeeStatus.OVERDUE, FeeStatus.OTHER -> {
                if (invoice.status == FeeStatus.OVERDUE && invoice.open) {
                    Text(stringResource(R.string.fees_status_overdue), style = MaterialTheme.typography.labelLarge, color = StarColors.error)
                }
                if (invoice.amount.minor > 0) {
                    Text(stringResource(R.string.fees_owed_amount, leftToRight(formatMoney(invoice.amount))), style = MaterialTheme.typography.titleSmall)
                }
                if (buttons.offer) PrimaryButton(stringResource(R.string.fees_pay), buttons.onPay, enabled = buttons.enabled)
                if (buttons.offer && buttons.checking) {
                    QuietButton(stringResource(R.string.fees_check_payment), { if (buttons.enabled) buttons.onCheck() })
                }
            }
        }
    }
}

@Composable
private fun PaidLines(receipt: Receipt) {
    Text(
        stringResource(R.string.fees_paid_amount, leftToRight(formatMoney(receipt.amount))),
        style = MaterialTheme.typography.labelLarge, color = StarColors.emerald,
    )
    receipt.reference?.let {
        Text(stringResource(R.string.fees_receipt_number, isolate(it)), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
    }
}

@Composable
private fun StatusLine(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = StarColors.textMuted)
}
