package com.starucation.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.Decision
import com.starucation.core.format.formatMoney

/**
 * The approvals inbox (journey 14.6): expense claims, leave requests and documents to countersign,
 * undecided first. Each request is decided on its own; rejecting asks once, approving does not.
 */
@Composable
fun ApprovalsScreen(padding: PaddingValues, model: ShellModel) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshApprovals() }
    var rejecting by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_approvals), style = MaterialTheme.typography.headlineSmall) }
        when (val a = state.approvals) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(problemText(a.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                if (a.value.none { it.decision == null }) item { CenteredMessage(stringResource(R.string.approvals_empty)) }
                items(a.value, key = { it.id }) { request ->
                    ApprovalCard(request, onApprove = { model.decide(request.id, Decision.APPROVED) }, onReject = { rejecting = request.id })
                }
            }
        }
    }
    rejecting?.let { id ->
        AlertDialog(
            onDismissRequest = { rejecting = null },
            title = { Text(stringResource(R.string.approvals_reject_title)) },
            text = { Text(stringResource(R.string.approvals_reject_body)) },
            confirmButton = { QuietButton(stringResource(R.string.approvals_reject), { rejecting = null; model.decide(id, Decision.REJECTED) }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { rejecting = null }) },
        )
    }
}

@Composable
private fun ApprovalCard(request: ApprovalRequest, onApprove: () -> Unit, onReject: () -> Unit) {
    val signature = request.kind == ApprovalKind.SIGNATURE
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(kindName(request.kind), style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted)
        Text(request.title, style = MaterialTheme.typography.titleMedium)
        val details = listOfNotNull(stringResource(R.string.approvals_from, request.requestedBy), request.amount?.let { formatMoney(it) })
        Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        when (request.decision) {
            Decision.APPROVED -> Text(
                stringResource(if (signature) R.string.sign_signed else R.string.approvals_approved),
                style = MaterialTheme.typography.labelLarge, color = StarColors.emerald,
            )
            Decision.REJECTED -> Text(stringResource(R.string.approvals_rejected), style = MaterialTheme.typography.labelLarge, color = StarColors.error)
            null -> Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                PrimaryButton(stringResource(if (signature) R.string.sign_button else R.string.approvals_approve), onApprove, Modifier.weight(1f))
                SecondaryButton(stringResource(R.string.approvals_reject), onReject, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun kindName(kind: ApprovalKind): String = stringResource(
    when (kind) {
        ApprovalKind.EXPENSE -> R.string.approvals_kind_expense
        ApprovalKind.LEAVE -> R.string.approvals_kind_leave
        ApprovalKind.SIGNATURE -> R.string.approvals_kind_signature
        ApprovalKind.OTHER -> R.string.module_approvals
    }
)
