package com.starucation.app.ui.screens

import com.starucation.app.ui.components.CutGuard
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ConcernText
import kotlinx.coroutines.launch

/** What the concern screen shows: the form, or the demo's result after "Send". */
enum class ConcernView { FORM, DEMO_RESULT }

/**
 * Journey 14.7: raise a safeguarding concern, from any role. Calm and factual: what to do if a child is in immediate
 * danger, who reads a concern, and no promise of a response time.
 *
 * Nothing of the concern outlives the screen. The text is plain screen state: never saved state, never the model's
 * state, never the demo's progress; it is set to empty once sent or cleared, and dropped with the screen when the
 * person leaves the screen or the app (Back, Home, another app, the screen turning off), after which the app shows
 * Today. The keyboard is asked not to learn it and nothing can copy or cut it to the clipboard ([PrivateTextInput]).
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
    var text by remember { mutableStateOf("") }
    // A new field after "Clear what I wrote", so a keyboard's undo cannot bring the words back.
    var fieldGeneration by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf(startWith) }
    var tried by remember { mutableStateOf(triedForTest) }
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Back, Home, another app or the screen turning off: the words go, and the app shows Today when it comes back,
    // so the next person to pick up the phone sees neither the text nor that a concern was being written.
    val leave by rememberUpdatedState(onLeave)
    BackHandler { text = ""; leave() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { text = ""; tried = false; fieldGeneration++; leave() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val tooShort = stringResource(R.string.concern_too_short)
    Column(
        Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Text(stringResource(R.string.module_safeguarding_raise), style = MaterialTheme.typography.headlineSmall)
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
                    PrivateTextInput(cutGuard) {
                        key(fieldGeneration) {
                        OutlinedTextField(
                            value = text, onValueChange = { if (cutGuard.allows(text, it)) text = ConcernText.limit(it) },
                            placeholder = { Text(stringResource(R.string.concern_hint), color = StarColors.textMuted) },
                            isError = bad, minLines = 5, readOnly = sending,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                            // Near the limit, how many characters are used, so nothing is ever cut without warning.
                            supportingText = if (text.length < ConcernText.MAX_CHARS - COUNT_FROM) null else {
                                { Text(stringResource(R.string.concern_count, text.length.toString(), ConcernText.MAX_CHARS.toString())) }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).semantics {
                                contentDescription = label
                                if (bad) error(tooShort)
                            },
                        )
                        }
                    }
                    if (bad) Notice(tooShort, NoticeTone.ERROR)
                    if (failed) Notice(stringResource(R.string.concern_failed), NoticeTone.ERROR)
                    Text(stringResource(R.string.concern_not_kept), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                    PrimaryButton(stringResource(R.string.concern_send), {
                        if (sending) return@PrimaryButton
                        tried = true
                        if (!ConcernText.fits(text)) return@PrimaryButton
                        sending = true
                        failed = false
                        scope.launch {
                            val ok = model.concerns.raiseConcern(text.trim()) is ApiResult.Ok
                            sending = false
                            failed = !ok
                            // Sent: the words go at once. Not sent: they stay on screen so nothing has to be retyped.
                            if (ok) { text = ""; tried = false; view = ConcernView.DEMO_RESULT }
                        }
                    }, enabled = !sending)
                    QuietButton(stringResource(R.string.concern_clear), {
                        if (!sending) { text = ""; tried = false; failed = false; fieldGeneration++ }
                    })
                }
            }
        }
    }
}

/** The character count shows from this many characters before the limit. */
private const val COUNT_FROM = 200
