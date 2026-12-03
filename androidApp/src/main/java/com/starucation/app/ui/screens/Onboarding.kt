@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.starucation.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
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
import com.starucation.app.ui.Screen
import com.starucation.app.ui.components.BrandLockup
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.VerticalGap
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.api.Refusal
import com.starucation.core.discovery.DiscoverySource
import com.starucation.core.discovery.SchoolAddress

@Composable
fun WelcomeScreen(vm: AppViewModel) {
    FormScreen(title = stringResource(R.string.welcome_title), onBack = null) {
        BrandLockup(onBlue = false)
        Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.bodyLarge)
        Notice(stringResource(R.string.welcome_invitation_hint), NoticeTone.INFO)
        SecondaryButton(stringResource(R.string.welcome_sign_in_id), vm::chooseSignInId)
        SecondaryButton(stringResource(R.string.welcome_school_code), vm::chooseShortCode)
        SecondaryButton(stringResource(R.string.welcome_school_address), vm::chooseAddress)
        if (vm.demoEnabled) {
            VerticalGap()
            PrimaryButton(stringResource(R.string.welcome_explore_demo), vm::openDemo)
        }
        PrivacyLink(null)
    }
}

@Composable
fun EnterAddressScreen(vm: AppViewModel, s: Screen.EnterAddress) {
    var text by rememberSaveable { mutableStateOf("") }
    FormScreen(stringResource(R.string.welcome_school_address), onBack = vm::backToWelcome) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(300) }, singleLine = true,
            label = { Text(stringResource(R.string.discovery_address_label)) },
            supportingText = { Text(stringResource(R.string.discovery_address_hint)) },
            isError = s.invalid || s.notASchool,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        if (s.invalid) Notice(stringResource(R.string.discovery_address_invalid), NoticeTone.ERROR)
        if (s.notASchool) Notice(stringResource(R.string.discovery_not_a_school), NoticeTone.ERROR)
        PrimaryButton(stringResource(R.string.two_step_verify), { vm.submitAddress(text) }, enabled = text.isNotBlank())
    }
}

@Composable
fun EnterSignInIdScreen(vm: AppViewModel, s: Screen.EnterSignInId) {
    var text by rememberSaveable { mutableStateOf("") }
    FormScreen(stringResource(R.string.welcome_sign_in_id), onBack = vm::backToWelcome) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(254) }, singleLine = true,
            label = { Text(stringResource(R.string.discovery_sign_in_id_label)) },
            isError = s.noSchool,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username + ContentType.EmailAddress },
        )
        if (s.noSchool) {
            Notice(stringResource(R.string.discovery_sign_in_id_no_school), NoticeTone.WARNING)
            SecondaryButton(stringResource(R.string.welcome_school_address), vm::chooseAddress)
        }
        PrimaryButton(stringResource(R.string.two_step_verify), { vm.submitSignInId(text) }, enabled = text.isNotBlank())
    }
}

@Composable
fun ShortCodeUnavailableScreen(vm: AppViewModel) {
    FormScreen(stringResource(R.string.welcome_school_code), onBack = vm::backToWelcome) {
        Notice(stringResource(R.string.discovery_short_code_unavailable), NoticeTone.INFO)
        PrimaryButton(stringResource(R.string.welcome_school_address), vm::chooseAddress)
    }
}

@Composable
fun CheckingScreen() {
    FormScreen(stringResource(R.string.discovery_checking), onBack = null) { Skeleton(2) }
}

/**
 * Reassures with how the person got here (the invitation, or the address they typed),
 * never with a school name before sign-in (owner decision 183).
 */
@Composable
fun ConfirmSchoolScreen(vm: AppViewModel, s: Screen.ConfirmSchool) {
    FormScreen(stringResource(R.string.discovery_confirm_title), onBack = vm::backToWelcome) {
        // The address is always shown, also for invitation links, so a forged link cannot hide where the password goes.
        if (s.source == DiscoverySource.INVITATION_LINK) Text(stringResource(R.string.discovery_confirm_invitation), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.discovery_confirm_address, s.school.host), style = MaterialTheme.typography.titleMedium)
        Notice(stringResource(R.string.discovery_confirm_check), NoticeTone.WARNING)
        PrimaryButton(stringResource(R.string.two_step_verify), { vm.schoolConfirmed(s) })
    }
}

@Composable
fun SignInScreen(vm: AppViewModel, s: Screen.SignIn) {
    var id by rememberSaveable { mutableStateOf(s.prefill.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(false) }
    FormScreen(stringResource(if (s.again) R.string.sign_in_again_title else R.string.sign_in_title), onBack = vm::backToWelcome) {
        if (s.again) Notice(stringResource(R.string.sign_in_again_body), NoticeTone.INFO)
        OutlinedTextField(
            value = id, onValueChange = { id = it.take(254) }, singleLine = true,
            label = { Text(stringResource(R.string.sign_in_email_label)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username + ContentType.EmailAddress },
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it.take(256) }, singleLine = true,
            label = { Text(stringResource(R.string.sign_in_password_label)) },
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            trailingIcon = {
                QuietButton(stringResource(if (show) R.string.sign_in_hide_password else R.string.sign_in_show_password), { show = !show })
            },
            // Password managers are never blocked (WCAG 3.3.8).
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
        )
        if (s.wrong) Notice(stringResource(R.string.sign_in_wrong), NoticeTone.ERROR)
        s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.sign_in_button), { vm.signIn(s.school, id, password) },
            enabled = !s.busy && id.isNotBlank() && password.isNotEmpty())
        PrivacyLink(s.school)
    }
}

@Composable
fun TwoStepScreen(vm: AppViewModel, s: Screen.TwoStep) {
    var code by rememberSaveable { mutableStateOf("") }
    var recovery by rememberSaveable { mutableStateOf(false) }
    FormScreen(stringResource(R.string.two_step_title), onBack = { vm.startAgain(s.school) }) {
        if (!recovery) Text(stringResource(R.string.two_step_body), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = code, onValueChange = { code = it.take(64) }, singleLine = true,
            label = { Text(stringResource(if (recovery) R.string.two_step_recovery_label else R.string.two_step_code_label)) },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (recovery) KeyboardType.Ascii else KeyboardType.NumberPassword,
                imeAction = ImeAction.Done, autoCorrectEnabled = false,
            ),
            // Paste and OS one-time-code autofill both work (WCAG 3.3.8).
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
        )
        if (s.wrong) Notice(pluralStringResource(R.plurals.two_step_wrong, s.attemptsLeft, s.attemptsLeft), NoticeTone.ERROR)
        s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.two_step_verify), { vm.submitCode(s.school, code) }, enabled = !s.busy && code.isNotBlank())
        QuietButton(stringResource(if (recovery) R.string.two_step_use_authenticator else R.string.two_step_use_recovery), {
            recovery = !recovery; code = ""
        })
    }
}

@Composable
fun ChallengeEndedScreen(vm: AppViewModel, s: Screen.ChallengeEnded) {
    FormScreen(stringResource(R.string.two_step_title), onBack = vm::backToWelcome) {
        Notice(stringResource(R.string.two_step_ended), NoticeTone.WARNING)
        PrimaryButton(stringResource(R.string.start_again), { vm.startAgain(s.school) })
    }
}

/** One clear, kind screen per refusal code (section 5.2). */
@Composable
fun RefusalScreen(vm: AppViewModel, s: Screen.Refused) {
    val (title, body) = when (s.refusal) {
        Refusal.PLATFORM_ACCOUNT -> R.string.refusal_platform_title to R.string.refusal_platform_body
        Refusal.STUDENT_WEB_ONLY -> R.string.refusal_student_title to R.string.refusal_student_body
        Refusal.SCHOOL_CLOSED -> R.string.refusal_closed_title to R.string.refusal_closed_body
        Refusal.TWO_STEP_SETUP_REQUIRED -> R.string.refusal_two_step_title to R.string.refusal_two_step_body
        Refusal.PASSWORD_CHANGE_REQUIRED -> R.string.refusal_password_title to R.string.refusal_password_body
        Refusal.UNKNOWN -> R.string.refusal_unknown_title to R.string.refusal_unknown_body
    }
    val context = LocalContext.current
    FormScreen(stringResource(title), onBack = vm::backToWelcome) {
        Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
        val opensWeb = s.refusal in setOf(Refusal.STUDENT_WEB_ONLY, Refusal.TWO_STEP_SETUP_REQUIRED, Refusal.PASSWORD_CHANGE_REQUIRED, Refusal.PLATFORM_ACCOUNT)
        if (opensWeb) PrimaryButton(stringResource(R.string.open_school_website), { openInBrowser(context, s.school.origin) })
        if (s.refusal == Refusal.TWO_STEP_SETUP_REQUIRED || s.refusal == Refusal.PASSWORD_CHANGE_REQUIRED) {
            SecondaryButton(stringResource(R.string.start_again), { vm.startAgain(s.school) })
        }
    }
}

@Composable
fun PrivacyLink(school: SchoolAddress?) {
    val context = LocalContext.current
    if (school != null) {
        Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
            // Links to the school's own privacy notice (section 11). Path confirmed with the platform before release.
            QuietButton(stringResource(R.string.privacy_notice), { openInBrowser(context, school.origin + "/privacy") })
        }
    }
}

@Composable
fun problemText(error: ApiError): String = stringResource(
    when (error) {
        ApiError.Offline -> R.string.problem_offline
        is ApiError.TooManyRequests -> R.string.problem_busy
        is ApiError.Server -> R.string.problem_server
        else -> R.string.problem_generic
    }
)

/** System browser tab for web-only steps (two-step set-up, password change). Never a WebView with the session. */
fun openInBrowser(context: Context, url: String) {
    if (!url.startsWith("https://")) return
    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
}

