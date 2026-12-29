package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.starucation.app.R
import com.starucation.app.ui.components.CutGuard
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.Refusal
import com.starucation.core.data.ConcernText
import kotlinx.coroutines.launch

/** What the concern screen shows: the form, or the demo's result after "Send". */
enum class ConcernView { FORM, DEMO_RESULT }

/**
 * Journey 14.7: raise a safeguarding concern, from any role. Calm and factual: what to do if a child is in immediate
 * danger, who reads a concern, and no promise of a response time.
 *
 * The words survive a short interruption and nothing longer: they live only in [ConcernDraft], in memory, cleared
 * when the phone locks, on sign-out, after more than 5 minutes away, and at once on send or "Clear what I wrote".
 * Nothing on this screen takes part in saved state (the saveable-state registry is switched off for it), so neither
 * Android's saved-instance-state bundle nor any view-state restore can hold or bring back the words. Back goes to
 * Today. The keyboard is asked not to learn the words and nothing can copy or cut them ([PrivateTextInput]).
 * It never reaches a log, a notification or a file. Screenshots and the recent-apps picture are blocked, and after
 * the app is recreated it opens on Today, never here.
 *
 * The demo never says a concern was sent: it sends nothing, and says so before and after, with what to do instead.
 * Real mode shows "not available" before anyone writes. [startWith] is for screenshot tests (never any text).
 */
@Composable
fun RaiseConcernScreen(
    padding: PaddingValues,
    model: ShellModel,
    onLeave: () -> Unit = {},
    startWith: ConcernView = ConcernView.FORM,
    triedForTest: Boolean = false,
) {
    SecureWindow()
    // Nothing below takes part in saved state: no bundle, no restore (D-065).
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        ConcernContent(padding, model, onLeave, startWith, triedForTest)
    }
}

@Composable
private fun ConcernContent(padding: PaddingValues, model: ShellModel, onLeave: () -> Unit, startWith: ConcernView, triedForTest: Boolean) {
    // The limits are checked before the words are first drawn, so not even one frame shows expired words.
    @Suppress("UNUSED_VARIABLE") val checked = remember { ConcernDraft.returned() }
    val text = ConcernDraft.text
    var view by remember { mutableStateOf(startWith) }
    var tried by remember { mutableStateOf(triedForTest) }
    var failed by remember { mutableStateOf<ConcernOutcome?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Leaving the screen (Back, another tab) or the app (Home, another app) starts the 5-minute limit; coming back
    // within it keeps the words. Back also goes to Today.
    val leave by rememberUpdatedState(onLeave)
    BackHandler { ConcernDraft.left(); leave() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        ConcernDraft.returned()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> ConcernDraft.left()
                Lifecycle.Event.ON_START -> ConcernDraft.returned()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); ConcernDraft.left() }
    }
    val tooShort = stringResource(R.string.concern_too_short)
    Column(
        Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        ScreenTitle(stringResource(R.string.module_safeguarding_raise))
        Notice(stringResource(R.string.concern_danger), NoticeTone.WARNING)
        when {
            !model.isDemo -> Notice(stringResource(R.string.concern_not_available), NoticeTone.INFO)
            view == ConcernView.DEMO_RESULT -> {
                Notice(stringResource(R.string.concern_demo_result), NoticeTone.INFO)
                QuietButton(stringResource(R.string.concern_another), { view = ConcernView.FORM; tried = false })
            }
            else -> {
                Notice(stringResource(R.string.concern_demo), NoticeTone.INFO)
                Column(
                    Modifier.fillMaxWidth().starCard().padding(cardPadding()),
                    verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
                ) {
                    val label = stringResource(R.string.concern_label)
                    val bad = tried && !ConcernText.fits(text)
                    // The field carries the label for screen readers, so the visible label is not read twice.
                    Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics { })
                    val cutGuard = remember { CutGuard() }
                    PrivateTextInput(cutGuard) { privateField ->
                        key(ConcernDraft.generation) {
                        OutlinedTextField(
                            value = text, onValueChange = { cutGuard.pass(text, it) { new -> ConcernDraft.update(ConcernText.limit(new)) } },
                            placeholder = { Text(stringResource(R.string.concern_hint), color = StarColors.textMuted) },
                            isError = bad, minLines = 5, readOnly = sending,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                            // Near the limit, how many characters are used, so nothing is ever cut without warning.
                            supportingText = if (text.length < ConcernText.MAX_CHARS - COUNT_FROM) null else {
                                { Text(stringResource(R.string.concern_count, text.length.toString(), ConcernText.MAX_CHARS.toString())) }
                            },
                            modifier = privateField then Modifier.fillMaxWidth().heightIn(min = 140.dp).semantics {
                                contentDescription = label
                                if (bad) error(tooShort)
                            },
                        )
                        }
                    }
                    if (bad) Notice(tooShort, NoticeTone.ERROR)
                    // It may have reached the school: never a plain "send again" (STATE-8, D-126). Kept with the words,
                    // so leaving and coming back does not lose it.
                    val unsure = ConcernDraft.unsure
                    if (unsure) Notice(stringResource(R.string.concern_unsure), NoticeTone.ERROR)
                    // Why the latest send failed, also under the warning after "I have checked".
                    when (failed) {
                        ConcernOutcome.NOT_SENT -> Notice(stringResource(R.string.concern_failed), NoticeTone.ERROR)
                        ConcernOutcome.BUSY -> Notice(stringResource(R.string.problem_screen_busy), NoticeTone.ERROR)
                        ConcernOutcome.UNSURE, ConcernOutcome.SESSION, null -> Unit
                    }
                    Text(stringResource(R.string.concern_not_kept), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                    PrimaryButton(stringResource(if (unsure) R.string.concern_send_checked else R.string.concern_send), {
                        if (sending) return@PrimaryButton
                        tried = true
                        if (!ConcernText.fits(text)) return@PrimaryButton
                        sending = true
                        failed = null
                        scope.launch {
                            val r = sendConcern { model.concerns.raiseConcern(text.trim()) }
                            val ok = r is ApiResult.Ok
                            sending = false
                            failed = (r as? ApiResult.Failed)?.error?.let { e ->
                                // A 401, 426 or a pupil's refusal ends the session through the shell: never a loop here.
                                concernOutcome(e).also {
                                    if (it == ConcernOutcome.UNSURE) ConcernDraft.markUnsure()
                                    if (it == ConcernOutcome.SESSION) model.report(e)
                                }
                            }
                            // Sent: the words go at once. Not sent: they stay on screen so nothing has to be retyped.
                            if (ok) { ConcernDraft.clear(); tried = false; view = ConcernView.DEMO_RESULT }
                        }
                    }, enabled = !sending)
                    QuietButton(stringResource(R.string.concern_clear), {
                        if (!sending) { ConcernDraft.clear(); tried = false; failed = null }
                    })
                }
            }
        }
    }
}

/** What a failed send means for the person (STATE-8, D-121). */
internal enum class ConcernOutcome {
    /** Refused before anything was taken: the words stay, and sending again is safe. */
    NOT_SENT,

    /** No clear answer (no network, a server error, the service unreachable): it may have reached the school. */
    UNSURE,

    /** Too many requests: not taken, and sending again at once would be refused again. */
    BUSY,

    /** The session is over (401, 426, a pupil's refusal): the shell takes over. */
    SESSION,
}

/**
 * Every [ApiError] is decided here, with no catch-all, so a new kind of error cannot fall into "not sent" unseen.
 * A conflict may mean the school already has it, so it counts as unsure. A step-up refusal is not sent: there is no
 * concern route yet, and one that asks for a step-up must add it in the data layer, as checkout does (D-126).
 */
internal fun concernOutcome(error: ApiError): ConcernOutcome = when (error) {
    ApiError.SignInAgain, ApiError.UpdateRequired -> ConcernOutcome.SESSION
    is ApiError.Forbidden -> if (error.code == Refusal.STUDENT_WEB_ONLY.code) ConcernOutcome.SESSION else ConcernOutcome.NOT_SENT
    ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Unexpected, is ApiError.Server, is ApiError.Conflict -> ConcernOutcome.UNSURE
    is ApiError.TooManyRequests -> ConcernOutcome.BUSY
    ApiError.StepUpRequired, ApiError.NotFound, is ApiError.Invalid, ApiError.NotOpenToApp -> ConcernOutcome.NOT_SENT
}

/**
 * Runs the send. If it is stopped part way (the person left the screen while it was sending), the request may
 * already have reached the school, so the words are marked unsure before the stop goes on.
 */
internal suspend fun <T> sendConcern(send: suspend () -> T): T {
    var done = false
    try {
        return send().also { done = true }
    } finally {
        if (!done) ConcernDraft.markUnsure()
    }
}

/** The character count shows from this many characters before the limit. */
private const val COUNT_FROM = 200
