@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.starucation.app.ui.screens

import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.BuildConfig
import com.starucation.app.ui.components.WelcomePicture
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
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
import com.starucation.core.state.Screen
import com.starucation.app.ui.components.BrandLockup
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.VerticalGap
import com.starucation.core.api.ApiError
import com.starucation.core.api.ProblemKind
import com.starucation.core.api.Refusal
import com.starucation.core.api.problemKind

/**
 * The first screen. No school name, list or address is shown or asked for before sign-in
 * (owner decision of 2026-12-03): the school is known only after sign-in.
 */
@Composable
fun WelcomeScreen(vm: AppViewModel) = WelcomeContent(vm.demoEnabled, vm.webOrigin, vm::chooseSignIn, vm::openDemo)

/** The welcome screen's content, without the view model (also drawn by the screenshot tests). */
@Composable
fun WelcomeContent(demoEnabled: Boolean, webOrigin: String, onSignIn: () -> Unit, onDemo: () -> Unit) {
    FormScreen(title = stringResource(R.string.welcome_title), onBack = null) {
        BrandLockup(onBlue = false)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { WelcomePicture(180.dp) }
        Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.bodyLarge)
        // The brand orange, on this one button only (owner, Step C).
        PrimaryButton(stringResource(R.string.sign_in_title), onSignIn, brand = true)
        if (demoEnabled) {
            VerticalGap()
            SecondaryButton(stringResource(R.string.welcome_explore_demo), onDemo)
        }
        PrivacyLink(webOrigin)
        // The build number, so a tester can tell which build is installed without leaving the app.
        Text(
            stringResource(R.string.app_version, leftToRight(BuildConfig.VERSION_NAME)),
            style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
        )
    }
}

@Composable
fun SignInScreen(vm: AppViewModel, s: Screen.SignIn) = SignInContent(s, vm.webOrigin, vm::backToWelcome, vm::signIn)

@Composable
fun SignInContent(s: Screen.SignIn, webOrigin: String, onBack: () -> Unit, onSignIn: (String, String) -> Unit) {
    // The email, the password and the code stay in memory only: never in saved screen state, which can be written to
    // disk (D-139). The activity handles rotation itself, so only a language change or the system stopping the app
    // loses the email, and the person types it again.
    var id by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(false) }
    FormScreen(stringResource(if (s.again) R.string.sign_in_again_title else R.string.sign_in_title), onBack = onBack) {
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
        if (s.checkDetails) Notice(stringResource(R.string.sign_in_check_details), NoticeTone.ERROR)
        s.problem?.let { Notice(problemText(it), NoticeTone.ERROR) }
        PrimaryButton(stringResource(R.string.sign_in_button), { onSignIn(id, password) },
            enabled = !s.busy && id.isNotBlank() && password.isNotEmpty())
        PrivacyLink(webOrigin)
    }
}

@Composable
fun TwoStepScreen(vm: AppViewModel, s: Screen.TwoStep) = TwoStepContent(s, vm::startAgain, vm::submitCode)

@Composable
fun TwoStepContent(s: Screen.TwoStep, onBack: () -> Unit, onSubmit: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var recovery by rememberSaveable { mutableStateOf(false) }
    FormScreen(stringResource(R.string.two_step_title), onBack = onBack) {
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
        PrimaryButton(stringResource(R.string.two_step_verify), { onSubmit(code) }, enabled = !s.busy && code.isNotBlank())
        QuietButton(stringResource(if (recovery) R.string.two_step_use_authenticator else R.string.two_step_use_recovery), {
            recovery = !recovery; code = ""
        })
    }
}

@Composable
fun ChallengeEndedScreen(vm: AppViewModel) = ChallengeEndedContent(vm::backToWelcome, vm::startAgain)

@Composable
fun ChallengeEndedContent(onBack: () -> Unit, onStartAgain: () -> Unit) {
    FormScreen(stringResource(R.string.two_step_title), onBack = onBack) {
        Notice(stringResource(R.string.two_step_ended), NoticeTone.WARNING)
        PrimaryButton(stringResource(R.string.start_again), onStartAgain)
    }
}

/** One clear, kind screen per refusal code of contract v1. Web-only steps open the platform's own address. */
@Composable
fun RefusalScreen(vm: AppViewModel, s: Screen.Refused) = RefusalContent(s, vm.webOrigin, vm::backToWelcome, vm::startAgain)

@Composable
fun RefusalContent(s: Screen.Refused, webOrigin: String, onBack: () -> Unit, onStartAgain: () -> Unit) {
    val (title, body) = when (s.refusal) {
        Refusal.PLATFORM_ACCOUNT -> R.string.refusal_platform_title to R.string.refusal_platform_body
        Refusal.STUDENT_WEB_ONLY -> R.string.refusal_student_title to R.string.refusal_student_body
        Refusal.SCHOOL_CLOSED -> R.string.refusal_closed_title to R.string.refusal_closed_body
        Refusal.TWO_STEP_SETUP_REQUIRED -> R.string.refusal_two_step_title to R.string.refusal_two_step_body
        Refusal.PASSWORD_CHANGE_REQUIRED -> R.string.refusal_password_title to R.string.refusal_password_body
        Refusal.UNKNOWN -> R.string.refusal_unknown_title to R.string.refusal_unknown_body
    }
    val context = LocalContext.current
    FormScreen(stringResource(title), onBack = onBack) {
        Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
        if (s.refusal != Refusal.UNKNOWN) PrimaryButton(stringResource(R.string.open_school_website), { openInBrowser(context, webOrigin) })
        if (s.refusal == Refusal.TWO_STEP_SETUP_REQUIRED || s.refusal == Refusal.PASSWORD_CHANGE_REQUIRED) {
            SecondaryButton(stringResource(R.string.start_again), onStartAgain)
        }
    }
}

@Composable
fun UpdateRequiredScreen() {
    val context = LocalContext.current
    FormScreen(stringResource(R.string.update_required_title), onBack = null) {
        Text(stringResource(R.string.update_required_body), style = MaterialTheme.typography.bodyLarge)
        PrimaryButton(stringResource(R.string.update_open_store), {
            openInBrowser(context, "https://play.google.com/store/apps/details?id=com.starucation.app")
        })
    }
}

@Composable
fun PrivacyLink(origin: String) {
    val context = LocalContext.current
    // The platform's privacy notice (section 11). Path to be confirmed with the platform before release.
    QuietButton(stringResource(R.string.privacy_notice), { openInBrowser(context, "$origin/privacy") })
}

@Composable
fun problemText(error: ApiError): String = stringResource(
    when (error.problemKind()) {
        ProblemKind.OFFLINE -> R.string.problem_offline
        ProblemKind.BUSY -> R.string.problem_busy
        ProblemKind.SERVER -> R.string.problem_server
        ProblemKind.SERVICE_UNREACHABLE -> R.string.problem_service_unreachable
        ProblemKind.NOT_AVAILABLE -> R.string.problem_not_available
        ProblemKind.GENERIC -> R.string.problem_generic
    }
)

/**
 * System browser tab for web-only steps. Never a WebView carrying the session. With no browser on the phone, Android
 * has nothing to open the page with: the person is told so instead of the app closing (MASVS-GAP-20, D-141).
 */
fun openInBrowser(context: Context, url: String) {
    if (!url.startsWith("https://")) return
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
    } catch (ignored: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_browser, Toast.LENGTH_LONG).show()
    }
}
