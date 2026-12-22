package com.starucation.app.screenshots

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import com.starucation.app.ui.Screen
import com.starucation.app.ui.screens.AccountActions
import com.starucation.app.ui.screens.AccountContent
import com.starucation.app.ui.screens.ChallengeEndedContent
import com.starucation.app.ui.screens.NewPasswordContent
import com.starucation.app.ui.screens.RecoveryCodesContent
import com.starucation.app.ui.screens.RefusalContent
import com.starucation.app.ui.screens.SetUpTwoStepContent
import com.starucation.app.ui.screens.SignInContent
import com.starucation.app.ui.screens.TwoStepContent
import com.starucation.app.ui.screens.UpdateRequiredScreen
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.SignInFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Signing in and the account (split from ScreenScreenshots): sign-in and its errors, two-step, its set-up and the
 * recovery codes, a new password, the six refusals, the update-required screen, and Settings > Account (password,
 * new codes, step-up). English and Arabic draw all of them, French and German the set in [LATIN_SET]; light, dark
 * and at 200% text. The images keep the names they had in ScreenScreenshots.
 */
abstract class AccountScreenshots(lang: String) : ShotBase(lang) {
    private fun signIn(name: String, screen: Screen.SignIn, dark: Boolean = false, fontScale: Float = 1f) =
        shot(name, dark = dark, fontScale = fontScale) { SignInContent(screen, origin, {}, { _, _ -> }) }
    private fun twoStep(name: String, screen: Screen.TwoStep, dark: Boolean = false, fontScale: Float = 1f) =
        shot(name, dark = dark, fontScale = fontScale) { TwoStepContent(screen, {}, {}) }
    private fun refusal(r: Refusal, dark: Boolean = false, fontScale: Float = 1f) {
        val suffix = (if (fontScale > 1f) "_text200" else "") + (if (dark) "_dark" else "")
        shot("refusal_${r.name.lowercase()}$suffix", dark = dark, fontScale = fontScale) { RefusalContent(Screen.Refused(r), origin, {}, {}) }
    }
    private fun updateRequired(name: String, dark: Boolean = false, fontScale: Float = 1f) =
        shot(name, dark = dark, fontScale = fontScale) { UpdateRequiredScreen() }

    // ---- sign-in and two-step ----

    private val wrong = Screen.SignIn(wrong = true)
    private val checkDetails = Screen.SignIn(checkDetails = true)
    private val twoStepFirst = Screen.TwoStep(attemptsLeft = 5, wrong = false)
    private val twoStepWrong = Screen.TwoStep(attemptsLeft = 3, wrong = true)
    @Test fun signIn() = signIn("sign_in", Screen.SignIn())
    @Test fun signInDark() = signIn("sign_in_dark", Screen.SignIn(), dark = true)
    @Test fun signInLargeText() = signIn("sign_in_text200", Screen.SignIn(), fontScale = 2f)
    @Test fun signInAgain() = signIn("sign_in_again", Screen.SignIn(again = true))
    @Test fun signInWrong() = signIn("sign_in_wrong", wrong)
    @Test fun signInWrongDark() = signIn("sign_in_wrong_dark", wrong, dark = true)
    @Test fun signInWrongLargeText() = signIn("sign_in_wrong_text200", wrong, fontScale = 2f)
    @Test fun signInCheckDetails() = signIn("sign_in_check_details", checkDetails)
    @Test fun signInCheckDetailsDark() = signIn("sign_in_check_details_dark", checkDetails, dark = true)
    @Test fun signInCheckDetailsLargeText() = signIn("sign_in_check_details_text200", checkDetails, fontScale = 2f)
    @Test fun twoStep() = twoStep("two_step", twoStepFirst)
    @Test fun twoStepDark() = twoStep("two_step_dark", twoStepFirst, dark = true)
    @Test fun twoStepLargeText() = twoStep("two_step_text200", twoStepFirst, fontScale = 2f)
    @Test fun twoStepWrong() = twoStep("two_step_wrong", twoStepWrong)
    @Test fun twoStepWrongDark() = twoStep("two_step_wrong_dark", twoStepWrong, dark = true)
    @Test fun twoStepWrongLargeText() = twoStep("two_step_wrong_text200", twoStepWrong, fontScale = 2f)
    @Test fun challengeEnded() = shot("challenge_ended") { ChallengeEndedContent({}, {}) }

    // ---- two-step set-up and recovery codes (step 1.7). The key and the codes are made-up examples, not secrets. ----

    private val setupKey = SignInFlow.SetupKey("EXAMPLEKEYEXAMPLEKEY2345", "otpauth://totp/Example?secret=EXAMPLEKEYEXAMPLEKEY2345")
    private val exampleCodes = listOf("ab12-cd34", "ef56-gh78", "jk90-lm12", "np34-qr56", "st78-uv90")
    @Test fun setUpTwoStep() = shot("setup_two_step") { SetUpTwoStepContent(Screen.SetUpTwoStep(null, false, 5), {}, {}, {}) }
    @Test fun setUpTwoStepKey() = shot("setup_two_step_key") { SetUpTwoStepContent(Screen.SetUpTwoStep(setupKey, false, 5), {}, {}, {}) }
    @Test fun setUpTwoStepKeyDark() = shot("setup_two_step_key_dark", dark = true) {
        SetUpTwoStepContent(Screen.SetUpTwoStep(setupKey, true, 4), {}, {}, {})
    }
    @Test fun setUpTwoStepKeyLargeText() = shot("setup_two_step_key_text200", fontScale = 2f) {
        SetUpTwoStepContent(Screen.SetUpTwoStep(setupKey, false, 5), {}, {}, {})
    }
    @Test fun recoveryCodes() = shot("recovery_codes") { RecoveryCodesContent(Screen.RecoveryCodes(exampleCodes, SignInFlow.AfterCodes.SIGNED_IN), {}) }
    @Test fun recoveryCodesDark() = shot("recovery_codes_dark", dark = true) {
        RecoveryCodesContent(Screen.RecoveryCodes(exampleCodes, SignInFlow.AfterCodes.SIGN_IN_AGAIN), {})
    }
    @Test fun recoveryCodesLargeText() = shot("recovery_codes_text200", fontScale = 2f) {
        RecoveryCodesContent(Screen.RecoveryCodes(exampleCodes, SignInFlow.AfterCodes.SIGNED_IN), {})
    }
    @Test fun newPassword() = shot("new_password") { NewPasswordContent(Screen.NewPassword(null), {}, {}) }
    @Test fun newPasswordRejected() = shot("new_password_rejected") { NewPasswordContent(Screen.NewPassword(PasswordRule.PERSONAL), {}, {}) }
    @Test fun newPasswordDark() = shot("new_password_dark", dark = true) { NewPasswordContent(Screen.NewPassword(PasswordRule.WEAK), {}, {}) }

    // ---- the six refusals, and an update the app needs ----

    @Test fun refusalPlatformAccount() = refusal(Refusal.PLATFORM_ACCOUNT)
    @Test fun refusalPlatformAccountDark() = refusal(Refusal.PLATFORM_ACCOUNT, dark = true)
    @Test fun refusalPlatformAccountLargeText() = refusal(Refusal.PLATFORM_ACCOUNT, fontScale = 2f)
    @Test fun refusalStudentWebOnly() = refusal(Refusal.STUDENT_WEB_ONLY)
    @Test fun refusalStudentWebOnlyDark() = refusal(Refusal.STUDENT_WEB_ONLY, dark = true)
    @Test fun refusalStudentWebOnlyLargeText() = refusal(Refusal.STUDENT_WEB_ONLY, fontScale = 2f)
    @Test fun refusalSchoolClosed() = refusal(Refusal.SCHOOL_CLOSED)
    @Test fun refusalSchoolClosedDark() = refusal(Refusal.SCHOOL_CLOSED, dark = true)
    @Test fun refusalSchoolClosedLargeText() = refusal(Refusal.SCHOOL_CLOSED, fontScale = 2f)
    @Test fun refusalTwoStepSetup() = refusal(Refusal.TWO_STEP_SETUP_REQUIRED)
    @Test fun refusalTwoStepSetupDark() = refusal(Refusal.TWO_STEP_SETUP_REQUIRED, dark = true)
    @Test fun refusalTwoStepSetupLargeText() = refusal(Refusal.TWO_STEP_SETUP_REQUIRED, fontScale = 2f)
    @Test fun refusalPasswordChange() = refusal(Refusal.PASSWORD_CHANGE_REQUIRED)
    @Test fun refusalPasswordChangeDark() = refusal(Refusal.PASSWORD_CHANGE_REQUIRED, dark = true)
    @Test fun refusalPasswordChangeLargeText() = refusal(Refusal.PASSWORD_CHANGE_REQUIRED, fontScale = 2f)
    @Test fun refusalUnknown() = refusal(Refusal.UNKNOWN)
    @Test fun refusalUnknownDark() = refusal(Refusal.UNKNOWN, dark = true)
    @Test fun refusalUnknownLargeText() = refusal(Refusal.UNKNOWN, fontScale = 2f)
    @Test fun updateRequired() = updateRequired("update_required")
    @Test fun updateRequiredDark() = updateRequired("update_required_dark", dark = true)
    @Test fun updateRequiredLargeText() = updateRequired("update_required_text200", fontScale = 2f)

    // ---- signed in (Settings > Account, step 1.7) ----

    private val noAccount = AccountActions({}, { _, _ -> }, {}, {}, {})
    private fun account(name: String, state: AccountFlow.State, fontScale: Float = 1f, dark: Boolean = false) =
        shot(name, familyFace = false, fontScale = fontScale, dark = dark) { AccountContent(PaddingValues(), state, noAccount) }
    private val passwordForm = AccountFlow.State.Form(AccountFlow.Task.PASSWORD)
    private val stepUp = AccountFlow.State.StepUp(AccountFlow.Task.PASSWORD)
    @Test fun accountPassword() = account("account_password", passwordForm)
    @Test fun accountPasswordDark() = account("account_password_dark", passwordForm, dark = true)
    @Test fun accountPasswordLargeText() = account("account_password_text200", passwordForm, fontScale = 2f)
    @Test fun accountPasswordWrong() =
        account("account_password_wrong", passwordForm.copy(problem = AccountFlow.Problem.CurrentPasswordWrong))
    @Test fun accountPasswordRejected() =
        account("account_password_rejected", passwordForm.copy(problem = AccountFlow.Problem.Rejected(PasswordRule.WEAK)))
    @Test fun accountNewCodes() = account("account_new_codes", AccountFlow.State.Form(AccountFlow.Task.RECOVERY_CODES))
    @Test fun accountNewCodesOff() = account(
        "account_new_codes_off", AccountFlow.State.Form(AccountFlow.Task.RECOVERY_CODES, problem = AccountFlow.Problem.TwoStepOff),
    )
    @Test fun stepUpPrompt() = account("step_up", stepUp)
    @Test fun stepUpDark() = account("step_up_dark", stepUp, dark = true)
    @Test fun stepUpLargeText() = account("step_up_text200", stepUp, fontScale = 2f)
    @Test fun stepUpWrong() = account("step_up_wrong", stepUp.copy(problem = AccountFlow.Problem.WrongCode))
    @Test fun accountCodes() = account("account_codes", AccountFlow.State.Codes(exampleCodes))
    @Test fun accountCodesDark() = account("account_codes_dark", AccountFlow.State.Codes(exampleCodes), dark = true)
    @Test fun accountCodesLargeText() = account("account_codes_text200", AccountFlow.State.Codes(exampleCodes), fontScale = 2f)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishAccountScreenshots : AccountScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicAccountScreenshots : AccountScreenshots("ar")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "fr-w412dp-h915dp-xhdpi")
class FrenchAccountScreenshots : AccountScreenshots("fr")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "de-w412dp-h915dp-xhdpi")
class GermanAccountScreenshots : AccountScreenshots("de")
