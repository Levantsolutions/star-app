package com.starucation.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.starucation.app.R
import com.starucation.app.ui.AppViewModel
import com.starucation.core.state.Screen
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.leftToRight
import com.starucation.core.api.PasswordRule
import com.starucation.core.auth.SignInFlow

/*
 * Step 1.7 in the sign-in journey: turning on two-step sign-in, keeping the recovery codes and replacing a
 * temporary password. The key and the codes are secrets, so their screens are secure windows (no screenshot,
 * no recording, blank in recent apps). The key is shown as text only: no QR code, no copy button and no hand-off
 * to another app (D-073), so it never reaches the clipboard or another app.
 */

@Composable
fun SetUpTwoStepScreen(vm: AppViewModel, s: Screen.SetUpTwoStep) =
    SetUpTwoStepContent(s, vm::startAgain, { vm.setUpTwoStep(null) }, { vm.setUpTwoStep(it) })

@Composable
fun SetUpTwoStepContent(s: Screen.SetUpTwoStep, onBack: () -> Unit, onShowKey: () -> Unit, onConfirm: (String) -> Unit) {
    if (s.key != null) SecureWindow()
    // Codes and passwords stay out of saved state: they never reach the saved-instance bundle.
    var code by remember { mutableStateOf("") }
    FormScreen(stringResource(R.string.setup_two_step_title), onBack = onBack) {
        Text(stringResource(R.string.setup_two_step_body), style = MaterialTheme.typography.bodyLarge)
        val key = s.key
        if (key == null) {
            s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
            PrimaryButton(stringResource(R.string.setup_two_step_show_key), onShowKey, enabled = !s.busy)
        } else {
            Text(stringResource(R.string.setup_two_step_key_label), style = MaterialTheme.typography.titleMedium)
            Text(leftToRight(groupKey(key.manualKey)), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.setup_two_step_key_hint), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, singleLine = true,
                label = { Text(stringResource(R.string.two_step_code_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
            )
            if (s.wrong) Notice(pluralStringResource(R.plurals.two_step_wrong, s.attemptsLeft, s.attemptsLeft), NoticeTone.ERROR)
            s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
            PrimaryButton(stringResource(R.string.setup_two_step_turn_on), { onConfirm(code) }, enabled = !s.busy && code.length >= 6)
            // A new key replaces the one already in the authenticator, so a tap while a request runs is ignored.
            QuietButton(stringResource(R.string.setup_two_step_new_key), { if (!s.busy) onShowKey() })
        }
    }
}

/** Groups of four, so the key is easier to type into an authenticator app. */
internal fun groupKey(key: String): String = key.filterNot(Char::isWhitespace).chunked(4).joinToString(" ")

@Composable
fun RecoveryCodesScreen(vm: AppViewModel, s: Screen.RecoveryCodes) = RecoveryCodesContent(s, vm::codesKept)

@Composable
fun RecoveryCodesContent(s: Screen.RecoveryCodes, onKept: () -> Unit) {
    SecureWindow()
    FormScreen(stringResource(R.string.recovery_codes_title), onBack = null) {
        Text(stringResource(R.string.recovery_codes_body), style = MaterialTheme.typography.bodyLarge)
        Column {
            s.codes.forEach { Text(leftToRight(it), style = MaterialTheme.typography.titleMedium) }
        }
        Notice(stringResource(R.string.recovery_codes_once), NoticeTone.WARNING)
        if (s.then == SignInFlow.AfterCodes.SIGN_IN_AGAIN) Notice(stringResource(R.string.recovery_codes_sign_in_again), NoticeTone.INFO)
        PrimaryButton(stringResource(R.string.recovery_codes_kept), onKept)
    }
}

@Composable
fun NewPasswordScreen(vm: AppViewModel, s: Screen.NewPassword) = NewPasswordContent(s, vm::startAgain, vm::submitNewPassword)

@Composable
fun NewPasswordContent(s: Screen.NewPassword, onBack: () -> Unit, onSubmit: (String) -> Unit) {
    SecureWindow()
    var password by remember { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(false) }
    FormScreen(stringResource(R.string.new_password_title), onBack = onBack) {
        Text(stringResource(R.string.new_password_body), style = MaterialTheme.typography.bodyLarge)
        PasswordField(password, { password = it }, stringResource(R.string.new_password_label), show, { show = !show }, ContentType.NewPassword)
        Text(stringResource(R.string.password_rules), style = MaterialTheme.typography.bodyMedium)
        s.rejected?.let { Notice(stringResource(passwordRuleText(it)), NoticeTone.ERROR) }
        s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.new_password_save), { onSubmit(password) }, enabled = !s.busy && password.isNotEmpty())
    }
}

fun passwordRuleText(rule: PasswordRule): Int = when (rule) {
    PasswordRule.WEAK -> R.string.password_rejected_weak
    PasswordRule.PERSONAL -> R.string.password_rejected_personal
}

/** A password field that password managers can fill (WCAG 3.3.8), with show and hide. */
@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String, show: Boolean, onToggle: () -> Unit, type: ContentType) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(256)) }, singleLine = true,
        label = { Text(label) },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        trailingIcon = { QuietButton(stringResource(if (show) R.string.sign_in_hide_password else R.string.sign_in_show_password), onToggle) },
        modifier = Modifier.fillMaxWidth().semantics { contentType = type },
    )
}
