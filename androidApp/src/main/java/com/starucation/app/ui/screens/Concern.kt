package com.starucation.app.ui.screens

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ConcernText
import kotlinx.coroutines.launch

/**
 * Journey 14.7: raise a safeguarding concern, from any role. Calm and factual: who reads it, what to do if a child is
 * in immediate danger, and no promise of a response time. Nothing of the concern is kept on the phone: the text lives
 * in plain state (never saved state), is cleared once sent, and is dropped when the screen closes; it never goes to a
 * log, a notification or a file. Screenshots and the recent-apps picture are blocked while this screen is open.
 * Real mode shows "not available" up front, before anyone writes, until the platform opens a route for it.
 * [sentForTest] shows the sent state for screenshot tests, without any concern text.
 */
@Composable
fun RaiseConcernScreen(padding: PaddingValues, model: ShellModel, sentForTest: Boolean = false) {
    SecureWindow()
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(sentForTest) }
    var tried by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val confirm = rememberConfirmHaptic()
    // Leaving the screen drops whatever was typed.
    DisposableEffect(Unit) { onDispose { text = "" } }
    Column(
        Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Text(stringResource(R.string.module_safeguarding_raise), style = MaterialTheme.typography.headlineSmall)
        Notice(stringResource(R.string.concern_danger), NoticeTone.WARNING)
        Text(stringResource(R.string.concern_who_reads), style = MaterialTheme.typography.bodyMedium)
        when {
            !model.isDemo -> Notice(stringResource(R.string.concern_not_available), NoticeTone.INFO)
            sent -> {
                Confirmation(stringResource(R.string.concern_sent))
                Text(stringResource(R.string.concern_sent_body), style = MaterialTheme.typography.bodyMedium)
                QuietButton(stringResource(R.string.concern_another), { sent = false; tried = false })
            }
            else -> Column(
                Modifier.fillMaxWidth().starCard().padding(cardPadding()),
                verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
            ) {
                val label = stringResource(R.string.concern_label)
                Text(label, style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(ConcernText.MAX_CHARS) },
                    placeholder = { Text(stringResource(R.string.concern_hint), color = StarColors.textMuted) },
                    isError = tried && !ConcernText.fits(text), minLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).semantics { contentDescription = label },
                )
                if (tried && !ConcernText.fits(text)) Notice(stringResource(R.string.concern_too_short), NoticeTone.ERROR)
                if (failed) Notice(stringResource(R.string.concern_failed), NoticeTone.ERROR)
                Text(stringResource(R.string.concern_not_kept), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                if (model.isDemo) Text(stringResource(R.string.concern_demo), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                PrimaryButton(stringResource(R.string.concern_send), {
                    tried = true
                    if (ConcernText.fits(text)) {
                        sending = true
                        scope.launch {
                            val ok = model.concerns.raiseConcern(text.trim()) is ApiResult.Ok
                            sending = false
                            failed = !ok
                            // Sent: the words go at once. Not sent: they stay on screen so nothing has to be retyped.
                            if (ok) { text = ""; sent = true; confirm() }
                        }
                    }
                }, enabled = !sending)
                QuietButton(stringResource(R.string.concern_clear), { text = ""; tried = false; failed = false })
            }
        }
    }
}
