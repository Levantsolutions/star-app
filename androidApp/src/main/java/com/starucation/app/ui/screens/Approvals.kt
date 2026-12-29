package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CardShape
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.Decision
import com.starucation.core.format.formatMoney

/**
 * The approvals inbox (journey 14.6): expense claims, leave requests and documents to countersign, undecided first.
 * The list has no amber button: each card has a quiet "Review", which opens the request in a sheet with the one
 * amber action (Approve, or Sign) and Reject. Rejecting asks once; approving does not.
 * Taps from home: review and approve one request 3 ("Review now" or the tile, Review, Approve).
 */
@Composable
fun ApprovalsScreen(padding: PaddingValues, model: ShellModel) {
    if (!model.isDemo) {
        // Real mode: the office's family notices (step 7b) and the event fees waiting for review (step 7c), each
        // where the role and its own capability key allow it. Either key opens the approvals area.
        val shell by model.state.collectAsState()
        val engine = shell.engine
        val view = RealApprovalsView(
            notices = OfficeAccess(
                shell.me?.role, engine.hasFeature(PlatformFeatures.APPROVALS, Module.APPROVALS), engine.canWriteFeature(PlatformFeatures.APPROVALS),
            ),
            fees = FeeAccess(
                shell.me?.role, engine.hasFeature(PlatformFeatures.EVENTS_FEES, Module.APPROVALS), engine.canWriteFeature(PlatformFeatures.EVENTS_FEES),
            ),
            today = model.today,
            zone = shell.schoolTimeZone,
        )
        val notices by model.staffNotices.state.collectAsState()
        val fees by model.feeReviews.state.collectAsState()
        if ((view.notices.reads && !notices.hidden) || (view.fees.reads && !fees.hidden)) {
            RealApprovalsContent(padding, model.staffNotices, model.feeReviews, view)
        } else {
            // Nothing for this person (role, permission or a 403 on each section): a quiet empty screen, never an error. The
            // platform inbox is not open to the app, so it is never asked for here.
            Column(Modifier.padding(padding).fillMaxSize().padding(StarSpace.lg), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                Text(
                    stringResource(R.string.module_approvals), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                EmptyState(stringResource(R.string.approvals_empty))
            }
        }
        return
    }
    ApprovalsInbox(padding, model)
}

@Composable
private fun ApprovalsInbox(padding: PaddingValues, model: ShellModel) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshApprovals() }
    // The request being reviewed or rejected stays in memory only, never in saved screen state (D-139, MASVS-GAP-18).
    var reviewing by remember { mutableStateOf<String?>(null) }
    var rejecting by remember { mutableStateOf<String?>(null) }
    val requests = (state.approvals as? Load.Ready)?.value.orEmpty()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_approvals)) }
        state.actionProblem?.let { e -> item { Notice(stringResource(R.string.action_failed, problemText(e)), NoticeTone.ERROR) } }
        keptNote(state.approvals) { model.refreshApprovals() }
        when (val a = state.approvals) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(a.error) { model.refreshApprovals() } }
            is Load.Ready -> {
                if (a.value.none { it.decision == null }) item { EmptyState(stringResource(R.string.approvals_empty)) }
                items(a.value, key = { it.id }) { request -> ApprovalCard(request, onReview = { reviewing = request.id }) }
            }
        }
    }
    requests.firstOrNull { it.id == reviewing && it.decision == null }?.let { request ->
        ReviewSheet(
            request,
            onApprove = { reviewing = null; model.decide(request.id, Decision.APPROVED) },
            onReject = { reviewing = null; rejecting = request.id },
            onDismiss = { reviewing = null },
        )
    }
    rejecting?.let { id ->
        StarAlertDialog(
            onDismissRequest = { rejecting = null },
            title = stringResource(R.string.approvals_reject_title),
            text = stringResource(R.string.approvals_reject_body),
            confirmButton = { QuietButton(stringResource(R.string.approvals_reject), { rejecting = null; model.decide(id, Decision.REJECTED) }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { rejecting = null }) },
        )
    }
}

/** A request in the list: what it is, who asked, the amount; its decision, or a quiet "Review". */
@Composable
private fun ApprovalCard(request: ApprovalRequest, onReview: () -> Unit) {
    val open = request.decision == null
    Column(
        Modifier.fillMaxWidth().starCard().clip(CardShape)
            .then(
                if (open) Modifier.clickable(onClickLabel = stringResource(R.string.approvals_review), role = Role.Button, onClick = onReview) else Modifier,
            )
            .padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        RequestSummary(request)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            when (request.decision) {
                Decision.APPROVED -> StatusBadge(
                    stringResource(if (request.kind == ApprovalKind.SIGNATURE) R.string.sign_signed else R.string.approvals_approved),
                    NoticeTone.SUCCESS,
                )
                Decision.REJECTED -> StatusBadge(stringResource(R.string.approvals_rejected), NoticeTone.ERROR)
                // The card itself is the button for screen readers, so this one is not heard a second time (A11Y-3).
                null -> QuietButton(stringResource(R.string.approvals_review), onReview, Modifier.padding(start = 0.dp).semantics { hideFromAccessibility() })
            }
        }
    }
}

@Composable
private fun RequestSummary(request: ApprovalRequest) {
    Text(kindName(request.kind), style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted)
    Text(request.title, style = MaterialTheme.typography.titleMedium)
    val details = listOfNotNull(stringResource(R.string.approvals_from, isolate(request.requestedBy)), request.amount?.let { leftToRight(formatMoney(it)) })
    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
}

@Composable
private fun ReviewSheet(request: ApprovalRequest, onApprove: () -> Unit, onReject: () -> Unit, onDismiss: () -> Unit) {
    StarBottomSheet(onDismiss) { ApprovalReviewContent(request, onApprove, onReject, Modifier.navigationBarsPadding()) }
}

/** The review sheet's content: the request, then its one amber action and Reject. */
@Composable
fun ApprovalReviewContent(request: ApprovalRequest, onApprove: () -> Unit, onReject: () -> Unit, modifier: Modifier = Modifier) {
    val signature = request.kind == ApprovalKind.SIGNATURE
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = StarSpace.xl),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(
            stringResource(R.string.approvals_review), style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
            RequestSummary(request)
        }
        val confirm = rememberConfirmHaptic()
        PrimaryButton(
            stringResource(if (signature) R.string.sign_button else R.string.approvals_approve), { confirm(); onApprove() },
            Modifier.padding(top = StarSpace.sm),
        )
        SecondaryButton(stringResource(R.string.approvals_reject), onReject)
    }
}

@Composable
private fun kindName(kind: ApprovalKind): String = stringResource(
    when (kind) {
        ApprovalKind.EXPENSE -> R.string.approvals_kind_expense
        ApprovalKind.LEAVE -> R.string.approvals_kind_leave
        ApprovalKind.SIGNATURE -> R.string.approvals_kind_signature
        ApprovalKind.OTHER -> R.string.module_approvals
    },
)
