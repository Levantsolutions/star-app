package com.starucation.app.ui.screens

import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.components.Confirmation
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney

/**
 * Fees (journey 14.2): open invoices first; "Pay" goes to the school's checkout and the receipt shows
 * on return. In the demo the checkout is simulated and says so before anything happens. In real mode the list comes
 * from the platform (wiring step 4a); paying from the app is not wired yet, so no invoice offers "Pay" and a note says so.
 */
@Composable
fun FeesScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.refreshFees() }
    val months = monthNames()
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_fees), style = MaterialTheme.typography.headlineSmall) }
        state.lastReceipt?.let { r ->
            item { Confirmation(stringResource(R.string.fees_receipt_line, leftToRight(formatMoney(r.amount)), isolate(r.reference.orEmpty()))) }
        }
        when (val f = state.fees) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(problemText(f.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                val list = f.value.sortedByDescending { it.id == focusId && it.open }
                if (list.none { it.open }) item { CenteredMessage(stringResource(R.string.fees_none_due)) }
                if (list.any { it.open && !it.canPay }) item { Notice(stringResource(R.string.fees_pay_not_available), NoticeTone.INFO) }
                items(list, key = { it.id }) { invoice ->
                    InvoiceCard(invoice, months, onPay = { if (model.isDemo) confirm = invoice.id else model.pay(invoice.id) { openInBrowser(context, it) } })
                }
            }
        }
    }
    confirm?.let { id ->
        StarAlertDialog(
            onDismissRequest = { confirm = null },
            title = stringResource(R.string.fees_continue_to_payment),
            text = stringResource(R.string.fees_demo_no_payment),
            confirmButton = { QuietButton(stringResource(R.string.fees_pay), { confirm = null; model.pay(id) { } }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { confirm = null }) },
        )
    }
}

@Composable
private fun InvoiceCard(invoice: Invoice, months: MonthNames, onPay: () -> Unit) {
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
                if (invoice.open && invoice.canPay) PrimaryButton(stringResource(R.string.fees_pay), onPay)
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
