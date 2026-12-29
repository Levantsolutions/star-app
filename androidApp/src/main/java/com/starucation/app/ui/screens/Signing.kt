package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import com.starucation.core.state.SignNote
import com.starucation.core.state.SigningModel
import com.starucation.core.state.SigningScreenState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.platform.SignPages
import com.starucation.app.platform.SignView
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.SignerRole
import com.starucation.core.data.SignerStatus
import com.starucation.core.data.SigningItem
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import com.starucation.core.data.WaitingSigner
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/** Opens a document's bytes for drawing. The app's opener is [SignView.open]; the screenshots pass a blank one. */
typealias PageOpener = suspend (ByteArray) -> SignPages?

/** What the signing screens may do: read while the answer lists `signing` and the person is not a pupil. */
data class SigningView(val reads: Boolean, val zone: String?)

/** Documents to sign in real mode (wiring step 8c-2, D-097). Built from the shell's capability answer. */
@Composable
fun SigningScreen(padding: PaddingValues, model: ShellModel, focus: String?) {
    val shell by model.state.collectAsState()
    val context = LocalContext.current.applicationContext
    val role = shell.me?.role
    val view = SigningView(
        // Pupils never sign in the app; the area opens only where the school's answer lists it.
        reads = role != null && role != Role.STUDENT && shell.engine.hasFeature(PlatformFeatures.SIGNING, Module.SIGNATURES),
        zone = shell.schoolTimeZone,
    )
    SigningContent(padding, model.signing, view, focus) { SignView.open(context, it) }
}

/**
 * The list, one envelope's page with its document, the pad for a drawn signature, and the step-up before Sign. The
 * window blocks screenshots on every one, and everything read or typed goes when the screens close.
 */
@Composable
fun SigningContent(padding: PaddingValues, signing: SigningModel, view: SigningView, focus: String?, opener: PageOpener) {
    SecureWindow()
    val state by signing.state.collectAsState()
    DisposableEffect(signing) { onDispose { signing.leave() } }
    LaunchedEffect(signing, view.reads) {
        if (!view.reads) return@LaunchedEffect
        // A Today line opens its envelope at once; the list is read either way.
        if (focus != null && signing.state.value.openId == null) signing.open(focus)
        signing.refreshList()
    }
    // Kept while the pad or the step-up is in front, so the page comes back where it was and the document stays drawn.
    val listState = remember(state.openId) { LazyListState() }
    val pages = rememberSignPages(state.doc, opener, signing)
    val act = state.act
    when {
        !view.reads || state.hidden -> SigningUnavailable(padding)
        state.openId == null -> SigningListPage(padding, signing, state, view)
        act is StepUpFlow.State.StepUp -> StaffStepUp(padding, act, signing::confirmStepUp, signing::cancelStepUp)
        state.drawing != null -> SigningPad(padding, signing, state)
        else -> EnvelopePage(padding, signing, state, view, pages, listState)
    }
}

@Composable
private fun SigningUnavailable(padding: PaddingValues) {
    Column(Modifier.padding(padding).fillMaxSize().padding(StarSpace.lg), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        SigningHeading(stringResource(R.string.module_signatures))
        EmptyState(stringResource(R.string.signing_unavailable))
    }
}

@Composable
internal fun SigningHeading(text: String, ownDirection: Boolean = false) {
    Text(text, style = MaterialTheme.typography.headlineSmall.let { if (ownDirection) it.ownDirection() else it }, modifier = Modifier.semantics { heading() })
}

@Composable
private fun SigningListPage(padding: PaddingValues, signing: SigningModel, state: SigningScreenState, view: SigningView) {
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        state = rememberLazyListState(),
    ) {
        item { SigningHeading(stringResource(R.string.module_signatures)) }
        item { Text(stringResource(R.string.signatures_sub), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted) }
        keptNote(state.list) { signing.refreshList() }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(l.error) { signing.refreshList() } }
            is Load.Ready -> {
                if (l.value.items.isEmpty()) item { EmptyState(stringResource(R.string.signing_none)) }
                items(l.value.items, key = { "sign-${it.id}" }) { item -> SigningRow(item, view.zone) { signing.open(item.id) } }
                if (l.value.truncated) item { Notice(stringResource(R.string.signing_truncated), NoticeTone.INFO) }
            }
        }
    }
}

/** One envelope in the list: its title, who sent it, the document, when, and where the account stands. */
@Composable
private fun SigningRow(item: SigningItem, zone: String?, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(standalone(item.title), style = MaterialTheme.typography.titleMedium.ownDirection())
        SigningMuted(stringResource(R.string.signing_from, isolate(item.senderName)))
        if (item.documentTitle.isNotBlank()) SigningMuted(standalone(item.documentTitle), ownDirection = true)
        signingDay(item.sentAt, zone)?.let { SigningMuted(stringResource(R.string.signing_sent, it)) }
        if (item.state == SigningState.READY && item.turn) {
            signingDay(item.expiresAt, zone)?.let { SigningMuted(stringResource(R.string.signing_expires, it)) }
        }
        StatusBadge(stateText(item.state, item.turn), stateTone(item.state, item.turn))
    }
}

@Composable
internal fun SigningMuted(text: String, ownDirection: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodySmall.let { if (ownDirection) it.ownDirection() else it }, color = StarColors.textMuted)
}

/** The day of an instant in the school's zone, or of a plain date; null when it is neither. */
@Composable
internal fun signingDay(iso: String?, zone: String?): String? {
    if (iso.isNullOrBlank()) return null
    val months = monthNames()
    val day = runCatching { CalendarDate.parse(iso) }.getOrNull() ?: schoolDate(iso, zone) ?: return null
    return formatCalendarDate(day, months)
}

@Composable
internal fun stateText(state: SigningState, turn: Boolean): String = stringResource(
    when (state) {
        SigningState.READY -> if (turn) R.string.signing_state_turn else R.string.signing_state_not_yet
        SigningState.WAITING -> R.string.signing_state_waiting
        SigningState.SIGNED -> R.string.signing_state_signed
        SigningState.COMPLETED -> R.string.signing_state_completed
        SigningState.DECLINED -> R.string.signing_state_declined
        SigningState.VOIDED -> R.string.signing_state_voided
        SigningState.EXPIRED -> R.string.signing_state_expired
        SigningState.CLOSED -> R.string.signing_state_closed
    },
)

internal fun stateTone(state: SigningState, turn: Boolean): NoticeTone = when (state) {
    SigningState.READY -> if (turn) NoticeTone.WARNING else NoticeTone.INFO
    SigningState.WAITING -> NoticeTone.INFO
    SigningState.SIGNED, SigningState.COMPLETED -> NoticeTone.SUCCESS
    SigningState.DECLINED, SigningState.VOIDED, SigningState.EXPIRED, SigningState.CLOSED -> NoticeTone.ERROR
}

/**
 * One envelope: what it is, where it stands, the document page by page, and (on the account's turn) the person's own
 * fields, the consent tick and Sign. Back returns to the list and drops everything typed.
 */
@Composable
private fun EnvelopePage(
    padding: PaddingValues, signing: SigningModel, state: SigningScreenState, view: SigningView, pages: SignPages?, listState: LazyListState,
) {
    BackHandler { if (!state.sending) signing.close() }
    val session = (state.session as? Load.Ready)?.value
    // The pages drawn so far: a page counts as shown only once it was drawn and on screen.
    val drawn = remember(pages) { mutableStateMapOf<Int, Boolean>() }
    PageShownEffect(listState, drawn, signing)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        state = listState,
    ) {
        item(key = "back") { QuietButton(stringResource(R.string.cd_back), { if (!state.sending) signing.close() }) }
        when {
            state.gone -> item(key = "gone") { Notice(stringResource(R.string.signing_gone), NoticeTone.INFO) }
            session == null -> sessionLoading(state, signing)
            else -> {
                envelopeHead(session, view.zone)
                signNotes(state, signing)
                documentPages(state, session, pages, drawn, signing)
                if (SigningRules.open(session)) fillSection(state, session, signing)
            }
        }
    }
}

private fun LazyListScope.sessionLoading(state: SigningScreenState, signing: SigningModel) {
    when (val s = state.session) {
        is Load.Failed -> {
            item(key = "failed") { Notice(problemText(s.error), NoticeTone.ERROR) }
            item(key = "again") { SecondaryButton(stringResource(R.string.signing_check_again), signing::checkAgain) }
        }
        else -> item(key = "loading") { Skeleton(3) }
    }
}

private fun LazyListScope.envelopeHead(session: SigningSession, zone: String?) {
    val e = session.envelope
    item(key = "head") {
        Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
            SigningHeading(standalone(e.title), ownDirection = true)
            SigningMuted(stringResource(R.string.signing_from, isolate(e.senderName)))
            if (e.documentTitle.isNotBlank()) SigningMuted(stringResource(R.string.signing_document, isolate(e.documentTitle)))
            signingDay(e.sentAt, zone)?.let { SigningMuted(stringResource(R.string.signing_sent, it)) }
            if (session.state == SigningState.READY) signingDay(e.expiresAt, zone)?.let { SigningMuted(stringResource(R.string.signing_expires, it)) }
            signingDay(e.completedAt, zone)?.let { SigningMuted(stringResource(R.string.signing_completed_on, it)) }
            StatusBadge(stateText(session.state, session.turn), stateTone(session.state, session.turn))
        }
    }
    if (session.state == SigningState.VOIDED && !e.voidReason.isNullOrBlank()) {
        item(key = "void") { Notice(stringResource(R.string.signing_void_reason, isolate(e.voidReason.orEmpty())), NoticeTone.INFO) }
    }
    e.message?.takeIf { it.isNotBlank() }?.let { message ->
        item(key = "message") {
            Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
                Text(stringResource(R.string.signing_message), style = MaterialTheme.typography.titleSmall)
                Text(standalone(message), style = MaterialTheme.typography.bodyMedium.ownDirection())
            }
        }
    }
    if (session.waitingFor.isNotEmpty()) item(key = "waiting") { WaitingFor(session.waitingFor) }
}

/** The others the envelope still waits for: their names, roles and where each stands. */
@Composable
private fun WaitingFor(people: List<WaitingSigner>) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(stringResource(R.string.signing_waiting_for), style = MaterialTheme.typography.titleSmall)
        people.forEach { p ->
            val role = when (p.role) {
                SignerRole.SIGNER -> stringResource(R.string.signing_role_signer)
                SignerRole.APPROVER -> stringResource(R.string.signing_role_approver)
                SignerRole.OTHER -> null
            }
            val status = when (p.status) {
                SignerStatus.PENDING -> stringResource(R.string.signing_status_pending)
                SignerStatus.VIEWED -> stringResource(R.string.signing_status_viewed)
                SignerStatus.SIGNED -> stringResource(R.string.signing_state_signed)
                SignerStatus.DECLINED -> stringResource(R.string.signing_state_declined)
                SignerStatus.OTHER -> null
            }
            Text(listOfNotNull(isolate(p.name), role, status).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What happened after Sign, and the read to check when the answer was uncertain. */
private fun LazyListScope.signNotes(state: SigningScreenState, signing: SigningModel) {
    when (state.note) {
        SignNote.SIGNED -> item(key = "note") { Confirmation(stringResource(R.string.signing_note_signed)) }
        SignNote.NOT_SIGNED -> item(key = "note") { Notice(stringResource(R.string.signing_note_not_signed), NoticeTone.WARNING) }
        SignNote.CHANGED -> item(key = "note") { Notice(stringResource(R.string.signing_note_changed), NoticeTone.INFO) }
        SignNote.UNCONFIRMED -> {
            item(key = "note") { Notice(stringResource(R.string.signing_note_unconfirmed), NoticeTone.WARNING) }
            item(key = "check") { SecondaryButton(stringResource(R.string.signing_check_again), signing::checkAgain) }
        }
        null -> Unit
    }
    (state.act as? StepUpFlow.State.Refused)?.let { refused ->
        item(key = "refused") { Notice(staffProblemText(refused.problem), NoticeTone.ERROR) }
    }
}
