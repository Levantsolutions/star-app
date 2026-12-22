package com.starucation.app.ui.screens

import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.starucation.app.R
import com.starucation.app.ui.components.BackButton
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.AccountFlow.Problem
import com.starucation.core.auth.AccountFlow.Task

/*
 * Settings > Account (contract step 1.7): changing the password and new recovery codes, each behind the platform's
 * step-up prompt. Every screen here takes a password or a code, or shows codes, so all are secure windows (no
 * screenshot, no recording, blank in recent apps). Typed secrets stay out of saved state.
 */

data class AccountActions(
    val onBack: () -> Unit,
    val onChangePassword: (current: String, new: String) -> Unit,
    val onNewCodes: (code: String) -> Unit,
    val onStepUp: (code: String) -> Unit,
    val onCodesKept: () -> Unit,
)

@Composable
fun AccountContent(padding: PaddingValues, state: AccountFlow.State, a: AccountActions) {
    SecureWindow()
    // The codes are shown once: leaving them needs the button, so they are not lost to a stray back gesture.
    BackHandler { if (state !is AccountFlow.State.Codes) a.onBack() }
    when (state) {
        is AccountFlow.State.Form -> when (state.task) {
            Task.PASSWORD -> ChangePassword(padding, state, a)
            Task.RECOVERY_CODES -> NewCodes(padding, state, a)
        }
        is AccountFlow.State.StepUp -> StepUp(padding, state, a)
        is AccountFlow.State.Codes -> Codes(padding, state, a)
        // Both are handled by the view model at once (new session stored, or sign in again); nothing to draw.
        is AccountFlow.State.PasswordChanged, is AccountFlow.State.SignInAgain -> Unit
    }
}

@Composable
private fun AccountPage(padding: PaddingValues, title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(padding).fillMaxSize().background(StarColors.canvas).verticalScroll(rememberScrollState())
            .padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.lg),
    ) {
        if (onBack != null) BackButton(onBack)
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun ChangePassword(padding: PaddingValues, s: AccountFlow.State.Form, a: AccountActions) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(false) }
    AccountPage(padding, stringResource(R.string.account_change_password), a.onBack) {
        Text(stringResource(R.string.account_password_body), style = MaterialTheme.typography.bodyLarge)
        PasswordField(current, { current = it }, stringResource(R.string.account_current_password), show, { show = !show }, ContentType.Password)
        PasswordField(new, { new = it }, stringResource(R.string.new_password_label), show, { show = !show }, ContentType.NewPassword)
        Text(stringResource(R.string.password_rules), style = MaterialTheme.typography.bodyMedium)
        s.problem?.let { Notice(accountProblemText(it), NoticeTone.ERROR) }
        PrimaryButton(
            stringResource(R.string.account_change_password), { a.onChangePassword(current, new) },
            enabled = !s.busy && current.isNotEmpty() && new.isNotEmpty(),
        )
    }
}

@Composable
private fun NewCodes(padding: PaddingValues, s: AccountFlow.State.Form, a: AccountActions) {
    var code by remember { mutableStateOf("") }
    AccountPage(padding, stringResource(R.string.account_new_codes), a.onBack) {
        Text(stringResource(R.string.account_codes_body), style = MaterialTheme.typography.bodyLarge)
        CodeField(code, { code = it.filter(Char::isDigit).take(8) }, stringResource(R.string.two_step_code_label), KeyboardType.NumberPassword, masked = false)
        s.problem?.let { Notice(accountProblemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.account_codes_get), { a.onNewCodes(code) }, enabled = !s.busy && code.length >= 6)
    }
}

@Composable
private fun StepUp(padding: PaddingValues, s: AccountFlow.State.StepUp, a: AccountActions) {
    var code by remember { mutableStateOf("") }
    AccountPage(padding, stringResource(R.string.step_up_title), a.onBack) {
        Text(stringResource(R.string.step_up_body), style = MaterialTheme.typography.bodyLarge)
        // An authenticator code or a recovery code, so letters, digits and dashes are accepted.
        val keep = { c: Char -> c.isLetterOrDigit() || c == '-' }
        CodeField(code, { code = it.filter(keep).take(32) }, stringResource(R.string.step_up_code_label), KeyboardType.Password)
        s.problem?.let { Notice(accountProblemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.step_up_confirm), { a.onStepUp(code) }, enabled = !s.busy && code.length >= 6)
    }
}

@Composable
private fun Codes(padding: PaddingValues, s: AccountFlow.State.Codes, a: AccountActions) {
    AccountPage(padding, stringResource(R.string.recovery_codes_title), onBack = null) {
        Text(stringResource(R.string.recovery_codes_body), style = MaterialTheme.typography.bodyLarge)
        Column { s.codes.forEach { Text(leftToRight(it), style = MaterialTheme.typography.titleMedium) } }
        Notice(stringResource(R.string.recovery_codes_once), NoticeTone.WARNING)
        PrimaryButton(stringResource(R.string.recovery_codes_kept), a.onCodesKept)
    }
}

/**
 * A code that confirms a change to the account (a step-up). Shown as dots, like a password; paste and autofill still
 * work (MASVS-GAP-16). A two-step code typed while looking at the authenticator ([masked] false) stays visible, as at
 * sign-in (D-140).
 */
@Composable
private fun CodeField(value: String, onChange: (String) -> Unit, label: String, keyboard: KeyboardType, masked: Boolean = true) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        label = { Text(label) },
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
    )
}

@Composable
fun accountProblemText(p: Problem): String = when (p) {
    is Problem.Rejected -> stringResource(passwordRuleText(p.rule))
    Problem.CurrentPasswordWrong -> stringResource(R.string.account_password_wrong)
    Problem.PasswordChangedElsewhere -> stringResource(R.string.account_password_conflict)
    Problem.WrongCode -> stringResource(R.string.account_code_wrong)
    Problem.TwoStepOff -> stringResource(R.string.account_two_step_off)
    Problem.StepUpNotAccepted -> stringResource(R.string.step_up_not_accepted)
    is Problem.Error -> problemText(p.error)
}
