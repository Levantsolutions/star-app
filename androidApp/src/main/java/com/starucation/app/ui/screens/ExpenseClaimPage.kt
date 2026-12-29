package com.starucation.app.ui.screens

import com.starucation.core.state.ExpensesState
import com.starucation.core.state.ExpensesModel
import com.starucation.core.state.Load
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.api.MobileApi
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ClaimStep
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.expenses.ClaimFlow
import com.starucation.core.expenses.DecideFlow
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney

/**
 * One claim's page: what it is, where it stands and its approval steps. The person's own draft or sent-back claim can
 * have its receipts replaced and be submitted; an approver whose turn it is decides it here, with a fresh step-up.
 */
@Composable
internal fun ClaimPage(
    padding: PaddingValues,
    expenses: ExpensesModel,
    state: ExpensesState,
    access: ExpenseAccess,
    mine: ExpenseClaims?,
    months: MonthNames,
) {
    BackHandler { expenses.close() }
    // Plain state, keyed to the claim: replacement receipts and a comment never carry over to another claim.
    var held by remember(state.openId) { mutableStateOf(emptyList<ReceiptFile>()) }
    var comment by remember(state.openId) { mutableStateOf("") }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { expenses.close() }) }
        keptNote(state.detail) { state.openId?.let { expenses.refreshDetail(it) } }
        when (val d = state.detail) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(d.error, claimLoadProblem(d.error)) { state.openId?.let { expenses.refreshDetail(it) } } }
            is Load.Ready -> {
                val claim = d.value
                item { ClaimSummary(claim, months) }
                if (claim.steps.isNotEmpty()) item { StepsCard(claim.steps, months) }
                state.outcome?.let { out -> item { OutcomeLine(out) } }
                when (val s = state.decide) {
                    is DecideFlow.State.Decided -> item { Confirmation(stringResource(R.string.expenses_decided)) }
                    is DecideFlow.State.Refused -> item { Notice(decideProblem(s.problem), NoticeTone.ERROR) }
                    else -> Unit
                }
                if (claim.editable && access.canWrite) {
                    item {
                        EditCard(held, { held = it }, expenses, access, state.sending)
                    }
                }
                if (DecideFlow.mayDecide(access.role, mine, access.canWrite, claim)) {
                    item { DecideCard(comment, { comment = it }, state.sending) { decision -> expenses.decide(decision, comment.trim().ifEmpty { null }) } }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClaimSummary(claim: ExpenseClaim, months: MonthNames) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        claim.number?.let {
            Text(stringResource(R.string.expenses_claim_number, it), style = MaterialTheme.typography.labelLarge, color = StarColors.textMuted)
        }
        Text(claim.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        claim.claimant?.takeIf { !claim.mine }?.let { Text(stringResource(R.string.expenses_by, isolate(it)), style = MaterialTheme.typography.bodyMedium) }
        // The amount keeps its width; at large text the status moves under it instead of squeezing it.
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(leftToRight(formatMoney(claim.amount)), modifier = Modifier.padding(end = StarSpace.md), style = MaterialTheme.typography.titleMedium)
            StatusBadge(statusText(claim.status), statusTone(claim.status))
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
        claim.submitted?.let {
            Text(
                stringResource(R.string.expenses_submitted_on, formatCalendarDate(it, months)),
                style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
            )
        }
        claim.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(stringResource(R.string.expenses_receipts_count, claim.receipts.size), style = MaterialTheme.typography.bodyMedium)
        claim.receiptsAmount?.let {
            Text(stringResource(R.string.expenses_receipts_total, leftToRight(formatMoney(it))), style = MaterialTheme.typography.bodyMedium)
        }
        claim.adjustmentNote?.let { note ->
            Text(stringResource(R.string.expenses_adjustment_note), style = MaterialTheme.typography.titleSmall)
            Notice(note, NoticeTone.WARNING)
        }
    }
}

/** The approval steps in order: each one's label, who decided and when, their comment, and where it stands. */
@Composable
private fun StepsCard(steps: List<ClaimStep>, months: MonthNames) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.expenses_steps), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        steps.forEach { step ->
            // The status sits under the step, so large text never squeezes the step's words (A11Y, D-127).
            Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
                Text(step.label, style = MaterialTheme.typography.titleSmall)
                val who = listOfNotNull(step.approver?.let(::isolate), step.decided?.let { formatCalendarDate(it, months) })
                if (who.isNotEmpty()) Text(who.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                step.comment?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                stepBadge(step.status)?.let { (text, tone) -> StatusBadge(text, tone) }
            }
        }
    }
}

/** The platform's step words this app knows; any other shows no badge rather than a guess. */
@Composable
private fun stepBadge(status: String): Pair<String, NoticeTone>? = when (status.uppercase()) {
    "PENDING" -> stringResource(R.string.expense_step_waiting) to NoticeTone.INFO
    "APPROVED" -> stringResource(R.string.expense_status_approved) to NoticeTone.SUCCESS
    "REJECTED" -> stringResource(R.string.expense_status_rejected) to NoticeTone.ERROR
    "ADJUSTMENT_REQUESTED" -> stringResource(R.string.expense_status_adjustment_requested) to NoticeTone.WARNING
    else -> null
}

/** The person's own draft or sent-back claim: new receipts to replace the old, and Submit. */
@Composable
private fun EditCard(held: List<ReceiptFile>, onHeld: (List<ReceiptFile>) -> Unit, expenses: ExpensesModel, access: ExpenseAccess, sending: Boolean) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.expenses_receipts), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.expenses_replace_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        Text(stringResource(R.string.expenses_receipt_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        ReceiptsField(held, onHeld, expenses.limits, access.camera, enabled = !sending)
        if (held.isNotEmpty()) {
            SecondaryButton(stringResource(R.string.expenses_save_receipts), {
                if (!sending) expenses.replaceOpen(held) { saved -> if (saved) onHeld(emptyList()) }
            })
        }
        // Submit sends the claim as it is saved, so it waits until new receipts are saved or removed.
        PrimaryButton(stringResource(R.string.expenses_submit), { expenses.submitOpen() }, enabled = !sending && held.isEmpty())
    }
}

/** Approve, ask for changes or reject, with a comment (needed for the last two). Each tap is sent once. */
@Composable
private fun DecideCard(comment: String, onComment: (String) -> Unit, sending: Boolean, decide: (ClaimDecision) -> Unit) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.expenses_decide_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        LabelledField(
            label = stringResource(R.string.expenses_comment_label), value = comment,
            onValueChange = { onComment(it.take(ClaimDecision.MAX_COMMENT)) },
            hint = stringResource(R.string.expenses_comment_hint), isError = false,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false,
        )
        PrimaryButton(stringResource(R.string.approvals_approve), { if (!sending) decide(ClaimDecision.APPROVED) }, enabled = !sending)
        SecondaryButton(stringResource(R.string.expenses_ask_changes), { if (!sending) decide(ClaimDecision.ADJUSTMENT_REQUESTED) })
        SecondaryButton(stringResource(R.string.approvals_reject), { if (!sending) decide(ClaimDecision.REJECTED) })
    }
}

/** The step-up prompt for a decision: a fresh code, then the same decision is sent once more. */
@Composable
internal fun ClaimStepUp(padding: PaddingValues, expenses: ExpensesModel, s: DecideFlow.State.StepUp) {
    val cancel = { expenses.cancelStepUp() }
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
                value = code, onValueChange = { code = it.filter(keep).take(CODE_MAX) }, singleLine = true,
                label = { Text(stringResource(R.string.step_up_code_label)) },
                // Shown as dots, as on the account's own step-up page; paste still works (MASVS-GAP-16).
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        s.problem?.let { p -> item { Notice(decideProblem(p), NoticeTone.ERROR) } }
        item {
            PrimaryButton(stringResource(R.string.step_up_confirm), { expenses.confirmStepUp(code) }, enabled = !s.busy && code.length >= CODE_MIN)
        }
    }
}

/** The outcome of the last write, on the list or the claim's page. */
@Composable
internal fun OutcomeLine(out: ClaimFlow.Outcome) {
    when (out) {
        is ClaimFlow.Outcome.Submitted -> Confirmation(stringResource(R.string.expenses_submitted))
        is ClaimFlow.Outcome.Saved -> Confirmation(stringResource(R.string.expenses_receipts_saved))
        is ClaimFlow.Outcome.Draft -> Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            Notice(stringResource(R.string.expenses_draft_saved), NoticeTone.WARNING)
            Notice(claimProblem(out.problem), NoticeTone.ERROR)
        }
        is ClaimFlow.Outcome.Refused -> Notice(claimProblem(out.problem), NoticeTone.ERROR)
        ClaimFlow.Outcome.Uncertain -> Notice(stringResource(R.string.expenses_uncertain), NoticeTone.WARNING)
    }
}

@Composable
private fun claimProblem(problem: ClaimFlow.Problem): String = when (problem) {
    is ClaimFlow.Problem.File -> when ((problem.error as? ApiError.Invalid)?.code) {
        MobileApi.TOO_LARGE -> stringResource(R.string.expenses_file_too_large, problem.place)
        ClaimFlow.COUNT -> stringResource(R.string.expenses_file_count)
        else -> stringResource(R.string.expenses_file_refused, problem.place)
    }
    ClaimFlow.Problem.NeedsReceipt -> stringResource(R.string.expenses_need_receipt)
    ClaimFlow.Problem.Changed -> stringResource(R.string.expenses_changed)
    ClaimFlow.Problem.Gone -> stringResource(R.string.expenses_gone)
    ClaimFlow.Problem.ReceiptsRefused -> stringResource(R.string.expenses_receipts_again)
    is ClaimFlow.Problem.Error -> problemText(problem.error)
}

@Composable
private fun decideProblem(problem: DecideFlow.Problem): String = when (problem) {
    DecideFlow.Problem.WrongCode -> stringResource(R.string.account_code_wrong)
    DecideFlow.Problem.NoAuthenticator -> stringResource(R.string.account_two_step_off)
    DecideFlow.Problem.StepUpNotAccepted -> stringResource(R.string.step_up_not_accepted)
    DecideFlow.Problem.NotYours -> stringResource(R.string.expenses_not_yours)
    DecideFlow.Problem.Gone -> stringResource(R.string.expenses_gone)
    DecideFlow.Problem.Changed -> stringResource(R.string.expenses_changed)
    DecideFlow.Problem.NeedsComment -> stringResource(R.string.expenses_need_comment)
    is DecideFlow.Problem.Error -> problemText(problem.error)
}

/** Another school's claim, or one taken away, reads as missing (the contract's 404). */
@Composable
private fun claimLoadProblem(error: ApiError): String =
    if (error == ApiError.NotFound || error is ApiError.Forbidden) stringResource(R.string.expenses_gone) else loadProblemText(error)

private const val CODE_MAX = 32
private const val CODE_MIN = 6
