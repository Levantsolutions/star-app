package com.starucation.app.screenshots

import com.starucation.app.ui.schoolInstant
import androidx.activity.compose.LocalActivityResultRegistryOwner
import kotlinx.coroutines.runBlocking
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import com.starucation.core.data.MailSent
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailGroup
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.Invoice
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.Receipt
import com.starucation.core.offline.OfflineStore
import com.starucation.core.offline.OfflineSource
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.core.model.Money
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.ApprovalRequest
import com.starucation.app.ui.screens.ApprovalReviewContent
import androidx.compose.foundation.background
import com.starucation.app.ui.screens.RaiseConcernScreen
import com.starucation.app.ui.screens.ConcernView
import java.time.ZoneOffset
import java.time.Instant
import java.time.Clock
import androidx.compose.ui.graphics.toArgb
import com.starucation.app.ui.screens.NEW_CLAIM
import com.starucation.app.ui.screens.ExpensesScreen
import com.starucation.app.ui.screens.ExpenseFormState
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import java.io.ByteArrayOutputStream
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Bitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.starucation.app.ui.screens.AppearanceChoice
import com.starucation.app.ui.screens.AppearanceContent
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.starucation.app.R
import com.starucation.app.ui.Screen
import com.starucation.app.ui.screens.ChallengeEndedContent
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.DemoPickerContent
import com.starucation.app.ui.screens.RefusalContent
import com.starucation.app.ui.screens.SettingsActions
import com.starucation.app.ui.screens.SettingsScreen
import com.starucation.app.ui.screens.RecoveryHintDialog
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ChildPageScreen
import com.starucation.app.ui.screens.NoticesModel
import com.starucation.app.ui.screens.TimetableScreen
import com.starucation.app.ui.screens.childPageParts
import com.starucation.app.ui.screens.noticeWriting
import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.SignInContent
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.TwoStepContent
import com.starucation.app.ui.screens.SetUpTwoStepContent
import com.starucation.app.ui.screens.RecoveryCodesContent
import com.starucation.app.ui.screens.NewPasswordContent
import com.starucation.core.api.PasswordRule
import com.starucation.core.auth.SignInFlow
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.RecoveryHint
import com.starucation.app.ui.screens.AccountActions
import com.starucation.app.ui.screens.AccountContent
import com.starucation.app.ui.screens.UpdateRequiredScreen
import com.starucation.app.ui.screens.WelcomeContent
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.api.Refusal
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.NoticeKind
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdaterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Rule
import com.starucation.app.ui.screens.LanguageChoice
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Screenshots of every screen at 412 x 915 dp, light theme, in English (River School, left to right)
 * and Arabic (the Arabic school, right to left), and a set of the main screens, light and dark, in French and
 * German (River School; the school's own data stays as the school wrote it). German's long words are checked here
 * for clipped labels. The images in src/test/screenshots are the
 * references: CI fails when a screen draws differently (docs/RUNBOOK.md, "Screenshots").
 * The demo runs on a fixed day and time (Monday 2026-12-07, 09:40), so every run draws the same.
 */
abstract class ScreenScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"
    private val school = if (arabic) "arabic" else "river"
    /** English and Arabic draw every screen; French and German the set in [LATIN_SET], to keep CI time down. */
    private val everyScreen = lang == "en" || lang == "ar"
    private val origin = "https://app.starucation.com"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    private fun shot(
        name: String, familyFace: Boolean = true, fontScale: Float = 1f, size: DisplaySize = DisplaySize.DEFAULT,
        dark: Boolean = false, window: Boolean = false, act: () -> Unit = {}, content: @Composable () -> Unit,
    ) {
        assumeTrue("$name is drawn in English and Arabic only", everyScreen || name in LATIN_SET)
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = familyFace, arabic = arabic, displaySize = size, dark = dark) { content() }
            }
        }
        compose.waitForIdle()
        act()
        compose.waitForIdle()
        // A dialog is its own window: [window] captures the whole screen, as the display-size sheet does.
        if (window) captureScreenRoboImage("src/test/screenshots/${name}_$lang.png")
        else compose.onRoot().captureRoboImage("src/test/screenshots/${name}_$lang.png")
    }

    /** Arabic shows Western digits, as in the app (MainActivity.attachBaseContext); [fontScale] is the phone's text size. */
    @Composable
    private fun AsTheAppDoes(fontScale: Float, content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val density = LocalDensity.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])); this.fontScale = fontScale } }
        val context = remember { base.createConfigurationContext(config) }
        // The photo picker's camera and gallery launchers need the activity's result registry, which the
        // configuration context does not carry; hand the activity's own registry on.
        val registry = checkNotNull(LocalActivityResultRegistryOwner.current)
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides registry,
            LocalContext provides context, LocalConfiguration provides config,
            LocalDensity provides Density(density.density, fontScale),
        ) { content() }
    }

    private fun demo(
        role: Role, tab: Tab, name: String, fontScale: Float = 1f, size: DisplaySize = DisplaySize.DEFAULT, dark: Boolean = false,
        offline: Boolean = false, focus: String? = null, schoolId: String = school,
        wrap: (SchoolDataSource) -> SchoolDataSource = { it }, prepare: (ShellModel) -> Unit = {}, webOrigin: String? = null, act: () -> Unit = {},
    ) {
        val persona = data.personasOf(schoolId).first { it.role == role }
        val zone = data.school(persona.schoolId).timeZone
        val demoSource = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
            atSchoolTime = { day, clock -> schoolInstant(zone, day, clock) },
        )
        val source = wrap(if (offline) offlineCopyOf(demoSource) else demoSource)
        // Family and student screens use the friendly face, staff screens the dense one, as in the app.
        shot("demo_${role.name.lowercase()}_$name", familyFace = role.usesFamilyFace, fontScale = fontScale, size = size, dark = dark, act = act) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
                    .also { it.webOrigin = webOrigin }.also(prepare)
            }
            Shell(
                model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                initialTab = tab, initialFocus = focus, language = LanguageChoice(null) {},
            )
        }
    }

    /**
     * Display size as the person sees it (owner report, 2026-12-10): Home, or the real Appearance sheet opened from the
     * top bar over it, at [size], on a common phone density (the test's @Config adds 420 dpi).
     */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun displaySize(role: Role, size: DisplaySize, dark: Boolean, sheet: Boolean) {
        assumeTrue("display size is drawn in English and Arabic only", everyScreen)
        val persona = data.personasOf(school).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            AsTheAppDoes(1f) {
                StarTheme(StarThemeName.CLASSIC, familyFace = role.usesFamilyFace, arabic = arabic, displaySize = size, dark = dark) {
                    val model = remember {
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
                    }
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                        displaySize = size, language = LanguageChoice(null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
        if (sheet) {
            compose.onNodeWithContentDescription(context().getString(R.string.appearance)).performClick()
            compose.waitForIdle()
        }
        val name = "display_${role.name.lowercase()}_${if (sheet) "sheet" else "home"}_${size.name.lowercase()}${if (dark) "_dark" else ""}"
        captureScreenRoboImage("src/test/screenshots/${name}_$lang.png")
    }

    private fun context() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun refusal(r: Refusal) = shot("refusal_${r.name.lowercase()}") { RefusalContent(Screen.Refused(r), origin, {}, {}) }

    // ---- before sign-in ----

    @Test fun welcome() = shot("welcome") { WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {}) }
    @Test fun signIn() = shot("sign_in") { SignInContent(Screen.SignIn(), origin, {}, { _, _ -> }) }
    @Test fun signInAgain() = shot("sign_in_again") { SignInContent(Screen.SignIn(again = true), origin, {}, { _, _ -> }) }
    @Test fun signInWrong() = shot("sign_in_wrong") { SignInContent(Screen.SignIn(wrong = true), origin, {}, { _, _ -> }) }
    @Test fun signInCheckDetails() = shot("sign_in_check_details") { SignInContent(Screen.SignIn(checkDetails = true), origin, {}, { _, _ -> }) }
    @Test fun twoStep() = shot("two_step") { TwoStepContent(Screen.TwoStep(attemptsLeft = 5, wrong = false), {}, {}) }
    @Test fun twoStepWrong() = shot("two_step_wrong") { TwoStepContent(Screen.TwoStep(attemptsLeft = 3, wrong = true), {}, {}) }
    @Test fun challengeEnded() = shot("challenge_ended") { ChallengeEndedContent({}, {}) }

    // Step 1.7. The key and the codes below are made-up examples, not secrets.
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
    @Test fun refusalPlatformAccount() = refusal(Refusal.PLATFORM_ACCOUNT)
    @Test fun refusalStudentWebOnly() = refusal(Refusal.STUDENT_WEB_ONLY)
    @Test fun refusalSchoolClosed() = refusal(Refusal.SCHOOL_CLOSED)
    @Test fun refusalTwoStepSetup() = refusal(Refusal.TWO_STEP_SETUP_REQUIRED)
    @Test fun refusalPasswordChange() = refusal(Refusal.PASSWORD_CHANGE_REQUIRED)
    @Test fun refusalUnknown() = refusal(Refusal.UNKNOWN)
    @Test fun updateRequired() = shot("update_required") { UpdateRequiredScreen() }
    @Test fun demoChooseSchool() = shot("demo_choose_school") { DemoPickerContent(data, null, {}, {}) }
    @Test fun demoChooseRole() = shot("demo_choose_role") { DemoPickerContent(data, school, {}, {}, onReset = {}) }

    // ---- signed in (settings) ----

    @Test fun settings() = settingsShot("settings", account = false)
    // Step 1.7: the account section appears only where the capability answer gives write access.
    @Test fun settingsAccount() = settingsShot("settings_account", account = true)
    @Test fun settingsAccountDark() = settingsShot("settings_account_dark", account = true, dark = true)
    // D-114: an expired config stays in use, marked stale, while the update keeps retrying.
    /** Taller screen: the stale notice sits at the foot of Settings, below the fold in Arabic. */
    @Test @Config(qualifiers = TALL_SCREEN) fun settingsConfigStale() = settingsShot("settings_config_stale", account = false, stale = true)
    @Test @Config(qualifiers = TALL_SCREEN) fun settingsConfigStaleDark() = settingsShot("settings_config_stale_dark", account = false, dark = true, stale = true)

    // D-115: after a step-up by recovery code, a notice above "Get new recovery codes" and a one-time prompt.
    @Test fun settingsRecoveryHint() = settingsShot("settings_recovery_hint", account = true, hint = RecoveryHint.Reason.USED_ONE)
    @Test fun settingsRecoveryHintDark() =
        settingsShot("settings_recovery_hint_dark", account = true, dark = true, hint = RecoveryHint.Reason.USED_ONE)
    @Test fun recoveryHintPrompt() =
        shot("recovery_hint_prompt", familyFace = false, window = true) { RecoveryHintDialog(RecoveryHint.Reason.USED_ONE, inApp = true) {} }
    @Test fun recoveryHintPromptDark() = shot("recovery_hint_prompt_dark", familyFace = false, dark = true, window = true) {
        RecoveryHintDialog(RecoveryHint.Reason.FEW_LEFT, inApp = false) {}
    }

    private fun settingsShot(
        name: String, account: Boolean, dark: Boolean = false, stale: Boolean = false, hint: RecoveryHint.Reason? = null,
    ) = shot(name, familyFace = false, dark = dark) {
        val principal = data.personasOf(school).first { it.role == Role.PRINCIPAL }.id
        val source = DemoSource(data, DemoProgress(Memory()), principal, { CalendarDate(2026, 12, 7) }, { "2026-12-07T09:40:00Z" })
        val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }) }
        Shell(model, StarThemeName.CLASSIC, {}, demoBar = null, initialTab = Tab.Settings, settings = { padding ->
            SettingsScreen(
                padding,
                SettingsActions(
                    StarThemeName.CLASSIC, {}, appLock = true, onAppLock = {}, schoolOrigin = origin, onSignOut = {},
                    canChangePassword = account, canRenewCodes = account, passwordChanged = account && hint == null,
                    recoveryHint = hint, configStale = stale,
                ),
                updater = null, bundles = NoConfig, metered = { false },
            )
        })
    }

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

    // ---- demo: Today and the journeys, per role ----

    @Test fun guardianToday() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today")
    @Test fun guardianNotifications() = demo(Role.GUARDIAN, Tab.Feature(Module.NOTIFICATIONS), "notifications")

    // Notification routes (contract step 1.1): a row with no screen the app has offers the school's website instead.
    private val notes = Tab.Feature(Module.NOTIFICATIONS)
    @Test fun guardianNotificationsWeb() = demo(Role.GUARDIAN, notes, "notifications_web", wrap = ::someOnTheWeb, webOrigin = origin)
    @Test fun guardianNotificationsWebDark() =
        demo(Role.GUARDIAN, notes, "notifications_web_dark", dark = true, wrap = ::someOnTheWeb, webOrigin = origin)
    @Test fun guardianNotificationsWebLargeText() =
        demo(Role.GUARDIAN, notes, "notifications_web_text200", fontScale = 2f, wrap = ::someOnTheWeb, webOrigin = origin)
    @Test fun guardianMore() = demo(Role.GUARDIAN, Tab.More, "more")
    @Test fun guardianMoreDark() = demo(Role.GUARDIAN, Tab.More, "more_dark", dark = true)

    // ---- More > Language, and a name in the other script inside the greeting ----

    @Test fun guardianLanguage() = demo(Role.GUARDIAN, Tab.Language, "language")
    @Test fun guardianLanguageDark() = demo(Role.GUARDIAN, Tab.Language, "language_dark", dark = true)
    @Test fun guardianLanguageXl() = demo(Role.GUARDIAN, Tab.Language, "language_xl", size = DisplaySize.EXTRA_LARGE)
    // "Good morning, أ. هالة" in English, French and German; "صباح الخير، Ms Helen" in Arabic.
    private val otherScript = if (arabic) "river" else "arabic"
    @Test fun principalTodayOtherScript() = demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today_other_script", schoolId = otherScript)
    @Test fun principalTodayOtherScriptDark() =
        demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today_other_script_dark", dark = true, schoolId = otherScript)
    @Test fun guardianSignatures() = demo(Role.GUARDIAN, Tab.Feature(Module.SIGNATURES), "signatures")
    @Test fun guardianFees() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees")
    @Test fun studentToday() = demo(Role.STUDENT, Tab.Feature(Module.TODAY), "today")
    @Test fun teacherToday() = demo(Role.TEACHER, Tab.Feature(Module.TODAY), "today")
    @Test fun teacherAttendance() = demo(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), "attendance")
    @Test fun principalToday() = demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today")
    @Test fun principalApprovals() = demo(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), "approvals")
    @Test fun staffToday() = demo(Role.STAFF, Tab.Feature(Module.TODAY), "today")

    // ---- the design system on its own ----

    @Test fun kitFamilyHome() = shot("kit_family_home") { KitFamilyHome(arabic) }
    @Test fun kitFamilyTiles() = shot("kit_family_tiles") { KitFamilyTiles() }
    @Test fun kitStaffHome() = shot("kit_staff_home", familyFace = false) { KitStaffHome(arabic) }
    @Test fun kitControls() = shot("kit_controls") { KitControls() }
    @Test fun kitPictures() = shot("kit_pictures") { KitPictures() }
    @Test fun kitLauncherIcon() = shot("kit_launcher_icon") { KitLauncherIcon() }
    @Test fun kitFamilyHomeLargeText() = shot("kit_family_home_text200", fontScale = 2f) { KitFamilyHome(arabic) }

    // ---- the phone's largest text size (200%) ----

    @Test fun welcomeLargeText() = shot("welcome_text200", fontScale = 2f) {
        WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {})
    }
    @Test fun signInLargeText() = shot("sign_in_text200", fontScale = 2f) { SignInContent(Screen.SignIn(), origin, {}, { _, _ -> }) }
    @Test fun guardianTodayLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_text200", fontScale = 2f)

    // ---- family (wiring step 3a): the child page and announcements, light, dark and at 200% text ----

    /**
     * A guardian's first child's page, as it opens from the card on home. With [askCancel], the open absence notice
     * waits for the second tap of its cancel (wiring step 3d-3a); with [write], a new notice is being written (3d-3b).
     */
    private fun childPage(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        askCancel: Boolean = false,
        write: ((NoticesModel, String) -> Unit)? = null,
    ) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
        )
        shot("demo_guardian_$name", fontScale = fontScale, dark = dark) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
            }
            // The app's Scaffold paints the page; without it the shot's root is see-through and dark mode showed a light page.
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                ChildPageScreen(PaddingValues(0.dp), model, persona.children.first(), onBack = {})
            }
            if (askCancel) {
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    model.notices.refresh()
                    model.notices.ask(DEMO_ABSENCE)
                }
            }
            if (write != null) {
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    model.notices.refresh()
                    write(model.notices, persona.children.first())
                }
            }
        }
    }

    /** The end of the notice form (wiring step 3d-3b), scrolled to the bottom so the problem and the Send button show. */
    private fun noticeFormEnd(name: String, fontScale: Float = 1f, write: (NoticesModel, String) -> Unit) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
        )
        shot("demo_guardian_$name", fontScale = fontScale) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                model.notices.refresh()
                write(model.notices, persona.children.first())
            }
            val state by model.notices.state.collectAsState()
            val months = com.starucation.app.ui.monthNames()
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                androidx.compose.foundation.lazy.LazyColumn(
                    // An offset past the end; the list settles on its last screenful.
                    state = rememberLazyListState(0, FORM_END_OFFSET),
                    contentPadding = PaddingValues(StarSpace.lg),
                ) { noticeWriting(state, persona.children.first(), months, model.notices) }
            }
        }
    }

    /** The lower part of the same page (wiring step 3b): progress, graded work and the last 30 days' attendance. */
    private fun childPartsShot(name: String, dark: Boolean = false, fontScale: Float = 1f, fromAttendance: Boolean = false) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
        )
        val page = runBlocking { (source.childPage(persona.children.first()) as ApiResult.Ok).value }
        shot("demo_guardian_$name", fontScale = fontScale, dark = dark) {
            val months = com.starucation.app.ui.monthNames()
            // Attendance starts after the progress title and units and the graded-work title and items.
            val first = if (fromAttendance) 1 + page.progress.size + page.gradedWork.size.let { if (it > 0) it + 1 else 0 } else 0
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                androidx.compose.foundation.lazy.LazyColumn(
                    state = rememberLazyListState(first),
                    contentPadding = PaddingValues(StarSpace.lg),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(StarSpace.md),
                ) { childPageParts(page, null, months) }
            }
        }
    }

    @Test fun guardianChildPage() = childPage("child_page")
    @Test fun guardianChildPageParts() = childPartsShot("child_page_parts")
    @Test fun guardianChildPagePartsDark() = childPartsShot("child_page_parts_dark", dark = true)
    @Test fun guardianChildPageAttendance() = childPartsShot("child_page_attendance", fromAttendance = true)
    @Test fun guardianChildPagePartsLargeText() = childPartsShot("child_page_parts_text200", fontScale = 2f)

    // ---- timetable (wiring step 3c-1): Monday of the demo week, light, dark and at 200% text ----

    private fun timetableShot(name: String, dark: Boolean = false, fontScale: Float = 1f) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
        )
        shot("demo_guardian_$name", fontScale = fontScale, dark = dark) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
            }
            // In the app the shell draws the canvas behind the screen; here the shot draws it, so dark mode reads right.
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) { TimetableScreen(PaddingValues(0.dp), model) }
        }
    }

    @Test fun guardianTimetable() = timetableShot("timetable")
    @Test fun guardianTimetableDark() = timetableShot("timetable_dark", dark = true)
    @Test fun guardianTimetableLargeText() = timetableShot("timetable_text200", fontScale = 2f)
    // ---- calendar (wiring step 3c-2): December of the demo, both children, light, dark and at 200% text ----
    @Test fun guardianCalendar() = demo(Role.GUARDIAN, Tab.Feature(Module.CALENDAR), "calendar")
    @Test fun guardianCalendarDark() = demo(Role.GUARDIAN, Tab.Feature(Module.CALENDAR), "calendar_dark", dark = true)
    @Test fun guardianCalendarLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.CALENDAR), "calendar_text200", fontScale = 2f)
    // ---- events (wiring step 3d-1): the upcoming list and the priced trip's page, light, dark and at 200% text ----
    // ---- the school inbox, read only (wiring step 3d-4a) ---------------------------------------

    private fun inboxShot(
        name: String,
        folder: MailFolder = MailFolder.INBOX,
        fontScale: Float = 1f,
        dark: Boolean = false,
        reply: String? = null,
        send: Boolean = false,
    ) = demo(
        Role.GUARDIAN, Tab.Feature(Module.MESSAGES), name, fontScale = fontScale, dark = dark,
        wrap = { inner -> inboxSource(inner, arabic) },
        prepare = { shell ->
            shell.inbox.open(folder)
            reply?.let { text ->
                shell.inbox.startReply(inboxMail(arabic).first())
                shell.inbox.editReply(text)
                if (send) shell.inbox.sendReply()
            }
        },
    )

    @Test fun guardianInbox() = inboxShot("inbox")
    @Test fun guardianInboxDark() = inboxShot("inbox_dark", dark = true)
    @Test fun guardianInboxLargeText() = inboxShot("inbox_text200", fontScale = 2f)
    @Test fun guardianInboxSent() = inboxShot("inbox_sent", folder = MailFolder.SENT)
    @Test fun guardianInboxEmpty() = inboxShot("inbox_archived_empty", folder = MailFolder.ARCHIVED)
    // ---- a reply (wiring step 3d-4b): the form, and the school's safeguarding notice after a flagged reply ----
    private val shotReply get() = if (arabic) "شكرًا، سنرسل الموافقة اليوم." else "Thank you, we will send the consent today."
    @Test fun guardianInboxReply() = inboxShot("inbox_reply", reply = shotReply)
    @Test fun guardianInboxReplyDark() = inboxShot("inbox_reply_dark", dark = true, reply = shotReply)
    @Test fun guardianInboxReplyLargeText() = inboxShot("inbox_reply_text200", fontScale = 2f, reply = shotReply)
    @Test fun guardianInboxReplyFlagged() = inboxShot("inbox_reply_flagged", reply = shotReply, send = true)
    @Test fun guardianInboxReplyFlaggedDark() = inboxShot("inbox_reply_flagged_dark", dark = true, reply = shotReply, send = true)
    @Test fun guardianInboxReplyFlaggedLargeText() = inboxShot("inbox_reply_flagged_text200", fontScale = 2f, reply = shotReply, send = true)
    // ---- a new message (wiring step 10b): the page with one teacher and a class's families chosen, and the checks after an empty send ----
    private fun newShot(name: String, fontScale: Float = 1f, dark: Boolean = false, tried: Boolean = false) = demo(
        Role.GUARDIAN, Tab.Feature(Module.MESSAGES), name, fontScale = fontScale, dark = dark,
        wrap = { inner -> inboxSource(inner, arabic) }, prepare = { shell -> startNew(shell, arabic, tried) },
    )

    @Test fun guardianInboxNew() = newShot("inbox_new")
    @Test fun guardianInboxNewDark() = newShot("inbox_new_dark", dark = true)
    @Test fun guardianInboxNewLargeText() = newShot("inbox_new_text200", fontScale = 2f)
    @Test fun guardianInboxNewTried() = newShot("inbox_new_tried", tried = true)

    @Test fun guardianEvents() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "events")
    @Test fun guardianEventsDark() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "events_dark", dark = true)
    @Test fun guardianEventsLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "events_text200", fontScale = 2f)
    @Test fun guardianEvent() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "event", focus = TRIP)
    @Test fun guardianEventDark() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "event_dark", dark = true, focus = TRIP)
    @Test fun guardianEventLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.EVENTS), "event_text200", fontScale = 2f, focus = TRIP)
    // ---- forms (wiring step 3d-2): the list and the permission slip's page, light, dark and at 200% text ----
    @Test fun guardianForms() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "forms")
    @Test fun guardianFormsDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "forms_dark", dark = true)
    @Test fun guardianFormsLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "forms_text200", fontScale = 2f)
    @Test fun guardianSlip() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip", focus = SLIP)
    @Test fun guardianSlipDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip_dark", dark = true, focus = SLIP)
    @Test fun guardianSlipLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip_text200", fontScale = 2f, focus = SLIP)
    // The slip's questions answered in the app (D-120), scrolled to them: the required answer, the optional one, the name.
    @Test fun guardianSlipAnswers() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip_answers", focus = SLIP, prepare = { fillSlip(it, arabic) }, act = { scrollToSlipQuestions(compose) })
    @Test fun guardianSlipAnswersDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip_answers_dark", dark = true, focus = SLIP, prepare = { fillSlip(it, arabic) }, act = { scrollToSlipQuestions(compose) })
    @Test fun guardianSlipAnswersLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.FORMS), "slip_answers_text200", fontScale = 2f, focus = SLIP, prepare = { fillSlip(it, arabic) }, act = { scrollToSlipQuestions(compose) })
    @Test fun guardianChildPageDark() = childPage("child_page_dark", dark = true)
    @Test fun guardianChildPageLargeText() = childPage("child_page_text200", fontScale = 2f)
    @Test fun guardianNoticeCancel() = childPage("notice_cancel", askCancel = true)
    @Test fun guardianNoticeCancelDark() = childPage("notice_cancel_dark", dark = true, askCancel = true)
    @Test fun guardianNoticeCancelLargeText() = childPage("notice_cancel_text200", fontScale = 2f, askCancel = true)
    @Test fun guardianNoticeAbsence() = childPage("notice_absence", write = ::absenceDraft)
    @Test fun guardianNoticeAbsenceDark() = childPage("notice_absence_dark", dark = true, write = ::absenceDraft)
    @Test fun guardianNoticeAbsenceLargeText() = noticeFormEnd("notice_absence_text200", fontScale = 2f, write = ::absenceDraft)
    @Test fun guardianNoticePickupMissing() = noticeFormEnd("notice_pickup_missing", write = ::pickupTried)
    @Test fun guardianAnnouncements() = demo(Role.GUARDIAN, Tab.Feature(Module.ANNOUNCEMENTS), "announcements")
    @Test fun guardianAnnouncementsDark() = demo(Role.GUARDIAN, Tab.Feature(Module.ANNOUNCEMENTS), "announcements_dark", dark = true)
    @Test fun guardianAnnouncementsLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.ANNOUNCEMENTS), "announcements_text200", fontScale = 2f)

    @Test fun guardianTodayOffline() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_offline", offline = true)
    @Test fun guardianNotificationsOffline() = demo(Role.GUARDIAN, Tab.Feature(Module.NOTIFICATIONS), "notifications_offline", offline = true)
    @Test fun guardianTodayOfflineDark() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_offline_dark", dark = true, offline = true)
    @Test fun guardianTodayOfflineXl() =
        demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_offline_xl", size = DisplaySize.EXTRA_LARGE, offline = true)
    // The rest of the set the owner reviews: light and dark at Default and Extra large, for both offline screens.
    @Test fun guardianTodayOfflineDarkXl() =
        demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_offline_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true, offline = true)
    @Test fun guardianNotificationsOfflineDark() =
        demo(Role.GUARDIAN, Tab.Feature(Module.NOTIFICATIONS), "notifications_offline_dark", dark = true, offline = true)
    @Test fun guardianNotificationsOfflineXl() =
        demo(Role.GUARDIAN, Tab.Feature(Module.NOTIFICATIONS), "notifications_offline_xl", size = DisplaySize.EXTRA_LARGE, offline = true)
    @Test fun guardianNotificationsOfflineDarkXl() = demo(
        Role.GUARDIAN, Tab.Feature(Module.NOTIFICATIONS), "notifications_offline_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true,
        offline = true,
    )

    // ---- homework with a photo (journey 14.3) ----

    private fun firstOpenTask(): String? {
        val persona = data.personasOf(school).first { it.role == Role.STUDENT }
        val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }, nowTime = { "" })
        return runBlocking { (source.homework() as? ApiResult.Ok)?.value?.firstOrNull { it.canSubmit && !it.submitted }?.id }
    }
    private val hw = Tab.Feature(Module.HOMEWORK)
    @Test fun studentHomework() = demo(Role.STUDENT, hw, "homework")
    @Test fun studentHomeworkXl() = demo(Role.STUDENT, hw, "homework_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun studentHomeworkDark() = demo(Role.STUDENT, hw, "homework_dark", dark = true)
    @Test fun studentHomeworkDarkXl() = demo(Role.STUDENT, hw, "homework_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true)
    @Test fun studentHomeworkOpen() = demo(Role.STUDENT, hw, "homework_open", focus = firstOpenTask())
    @Test fun studentHomeworkOpenXl() = demo(Role.STUDENT, hw, "homework_open_xl", size = DisplaySize.EXTRA_LARGE, focus = firstOpenTask())
    @Test fun studentHomeworkOpenDark() = demo(Role.STUDENT, hw, "homework_open_dark", dark = true, focus = firstOpenTask())
    @Test fun studentHomeworkOpenDarkXl() =
        demo(Role.STUDENT, hw, "homework_open_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true, focus = firstOpenTask())

    // ---- a pupil's marked work (wiring step 5) ----

    private val grades = Tab.Feature(Module.GRADES)
    @Test fun studentGrades() = demo(Role.STUDENT, grades, "grades")
    @Test fun studentGradesDark() = demo(Role.STUDENT, grades, "grades_dark", dark = true)
    @Test fun studentGradesXl() = demo(Role.STUDENT, grades, "grades_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun studentGradesText200() = demo(Role.STUDENT, grades, "grades_text200", fontScale = 2f)

    // ---- expense claim with a receipt photo (journey 14.5) ----

    // One school (River, CAD, Vancouver) in both languages: only the app's words and number formatting change, never
    // the school, its currency or its claims. Claim titles and categories are the school's own data, as it wrote them.
    private val exp = Tab.Feature(Module.EXPENSES)
    private val expSchool = "river"
    @Test fun teacherExpenses() = demo(Role.TEACHER, exp, "expenses", schoolId = expSchool)
    @Test fun teacherExpensesXl() = demo(Role.TEACHER, exp, "expenses_xl", size = DisplaySize.EXTRA_LARGE, schoolId = expSchool)
    @Test fun teacherExpensesDark() = demo(Role.TEACHER, exp, "expenses_dark", dark = true, schoolId = expSchool)
    @Test fun teacherExpensesDarkXl() =
        demo(Role.TEACHER, exp, "expenses_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true, schoolId = expSchool)
    @Test fun teacherNewClaim() = demo(Role.TEACHER, exp, "expenses_new", focus = NEW_CLAIM, schoolId = expSchool)
    @Test fun teacherNewClaimXl() =
        demo(Role.TEACHER, exp, "expenses_new_xl", size = DisplaySize.EXTRA_LARGE, focus = NEW_CLAIM, schoolId = expSchool)
    @Test fun teacherNewClaimDark() = demo(Role.TEACHER, exp, "expenses_new_dark", dark = true, focus = NEW_CLAIM, schoolId = expSchool)
    @Test fun teacherNewClaimDarkXl() =
        demo(Role.TEACHER, exp, "expenses_new_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true, focus = NEW_CLAIM, schoolId = expSchool)
    @Test fun teacherReceipt() = receiptShot("expenses_receipt")
    @Test fun teacherReceiptXl() = receiptShot("expenses_receipt_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun teacherReceiptDark() = receiptShot("expenses_receipt_dark", dark = true)
    @Test fun teacherReceiptDarkXl() = receiptShot("expenses_receipt_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true)
    // The PDF notice (D-112) at the phone's largest text.
    @Test fun teacherReceiptLargeText() = receiptShot("expenses_receipt_text200", fontScale = 2f)

    /**
     * The filled-in claim with two receipts held, scrolled to the receipts. The receipt is a made-up picture drawn
     * here: a shop, two lines, a total and "Paid in cash", with no card number of any kind.
     */
    private fun receiptShot(name: String, size: DisplaySize = DisplaySize.DEFAULT, dark: Boolean = false, fontScale: Float = 1f) {
        val persona = data.personasOf(expSchool).first { it.role == Role.TEACHER }
        val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }, nowTime = { "09:40" })
        val currency = data.school(expSchool).currency
        // The same claim in both languages, typed as the person would (the title is their own words, in English here).
        val form = ExpenseFormState(title = "Glue sticks for the art club", amount = "12.99", categoryId = "$expSchool-MAT", day = CalendarDate(2026, 12, 7))
        // Two receipts held: the made-up photo and a made-up PDF, as the picker hands them on.
        val receipts = listOf(
            ReceiptFile(madeUpReceipt(currency), ReceiptType.JPEG),
            ReceiptFile("%PDF-1.4 made up".encodeToByteArray(), ReceiptType.PDF),
        )
        shot("demo_teacher_$name", familyFace = false, fontScale = fontScale, size = size, dark = dark) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
            }
            // The screen's own background, as the shell gives it, so dark text sits on the dark canvas.
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                ExpensesScreen(PaddingValues(0.dp), model, null, form = form, receipts = receipts, list = rememberLazyListState(1, RECEIPT_SCROLL))
            }
        }
    }

    // ---- raise a safeguarding concern (journey 14.7): never any concern text in a screenshot ----

    private val concern = Tab.Feature(Module.SAFEGUARDING_RAISE)
    @Test fun guardianConcern() = demo(Role.GUARDIAN, concern, "concern")
    @Test fun guardianConcernXl() = demo(Role.GUARDIAN, concern, "concern_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun guardianConcernDark() = demo(Role.GUARDIAN, concern, "concern_dark", dark = true)
    @Test fun guardianConcernDarkXl() = demo(Role.GUARDIAN, concern, "concern_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true)
    @Test fun guardianConcernDemoResult() = concernShot("concern_demo_result", ConcernView.DEMO_RESULT)
    @Test fun guardianConcernDemoResultXl() = concernShot("concern_demo_result_xl", ConcernView.DEMO_RESULT, size = DisplaySize.EXTRA_LARGE)
    @Test fun guardianConcernDemoResultDark() = concernShot("concern_demo_result_dark", ConcernView.DEMO_RESULT, dark = true)
    @Test fun guardianConcernDemoResultDarkXl() =
        concernShot("concern_demo_result_xl_dark", ConcernView.DEMO_RESULT, size = DisplaySize.EXTRA_LARGE, dark = true)
    // "Send" tapped with nothing written: the error, and still no concern text.
    @Test fun guardianConcernTooShort() = concernShot("concern_too_short", ConcernView.FORM, tried = true)
    @Test fun guardianConcernRealMode() = concernShot("concern_real_mode", ConcernView.FORM, real = true)
    @Test fun guardianConcernRealModeXl() = concernShot("concern_real_mode_xl", ConcernView.FORM, size = DisplaySize.EXTRA_LARGE, real = true)
    @Test fun guardianConcernRealModeDark() = concernShot("concern_real_mode_dark", ConcernView.FORM, dark = true, real = true)
    @Test fun guardianConcernRealModeDarkXl() =
        concernShot("concern_real_mode_xl_dark", ConcernView.FORM, size = DisplaySize.EXTRA_LARGE, dark = true, real = true)

    private fun concernShot(
        name: String, view: ConcernView, size: DisplaySize = DisplaySize.DEFAULT, dark: Boolean = false, real: Boolean = false,
        tried: Boolean = false,
    ) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val demo = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }, nowTime = { "09:40" })
        // Real mode: the same screen over a source that says it is the platform, so the screen shows "not available".
        val source = if (real) object : SchoolDataSource by demo { override val mode = SchoolDataSource.Mode.PLATFORM } else demo
        shot("demo_guardian_$name", familyFace = true, size = size, dark = dark) {
            val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK) }
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                RaiseConcernScreen(PaddingValues(0.dp), model, startWith = view, triedForTest = tried)
            }
        }
    }

    // ---- dark (D-058), at Default and Extra large ----

    private val xl = DisplaySize.EXTRA_LARGE
    @Test fun welcomeDark() = shot("welcome_dark", dark = true) {
        WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {})
    }
    @Test fun welcomeDarkXl() = shot("welcome_xl_dark", size = xl, dark = true) {
        WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {})
    }
    @Test fun signInDark() = shot("sign_in_dark", dark = true) { SignInContent(Screen.SignIn(), origin, {}, { _, _ -> }) }
    @Test fun guardianTodayDark() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_dark", dark = true)
    @Test fun guardianTodayDarkXl() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_xl_dark", size = xl, dark = true)
    @Test fun guardianSignaturesDark() = demo(Role.GUARDIAN, Tab.Feature(Module.SIGNATURES), "signatures_dark", dark = true)
    @Test fun guardianFeesDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_dark", dark = true)
    // ---- fees from the platform (wiring step 4a): every status, and the note that paying in the app is not available ----
    @Test fun guardianFeesPlatform() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_platform", wrap = { feesSource(it, arabic) })
    @Test fun guardianFeesPlatformDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_platform_dark", dark = true, wrap = { feesSource(it, arabic) })
    @Test fun guardianFeesPlatformLargeText() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_platform_text200", fontScale = 2f, wrap = { feesSource(it, arabic) })
    // ---- paying by card (wiring step 4b): back from the checkout page, and the step-up prompt before it opens ----
    @Test fun guardianFeesCheckout() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_checkout", wrap = { checkoutSource(it, arabic) }, prepare = ::payFirst)
    @Test fun guardianFeesCheckoutDark() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_checkout_dark", dark = true, wrap = { checkoutSource(it, arabic) }, prepare = ::payFirst)
    @Test fun guardianFeesStepUp() = demo(Role.GUARDIAN, Tab.Feature(Module.FEES), "fees_step_up", wrap = { checkoutSource(it, arabic, stepUp = true) }, prepare = ::payFirst)
    @Test fun studentTodayDark() = demo(Role.STUDENT, Tab.Feature(Module.TODAY), "today_dark", dark = true)
    @Test fun principalTodayDark() = demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today_dark", dark = true)
    @Test fun principalTodayDarkXl() = demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today_xl_dark", size = xl, dark = true)
    @Test fun principalApprovalsDark() = demo(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), "approvals_dark", dark = true)
    @Test fun principalApprovalsDarkXl() = demo(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), "approvals_xl_dark", size = xl, dark = true)
    @Test fun teacherAttendanceDark() = demo(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), "attendance_dark", dark = true)
    @Test fun teacherAttendanceDarkXl() = demo(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), "attendance_xl_dark", size = xl, dark = true)
    @Test fun appearanceDark() = shot("appearance_dark", dark = true) { AppearanceFrame(DisplaySize.DEFAULT) }
    @Test fun reviewSheetDark() = shot("demo_principal_approval_review_dark", familyFace = false, dark = true) {
        SheetFrame { ApprovalReviewContent(sampleRequest(), {}, {}) }
    }
    @Test fun kitFamilyHomeDark() = shot("kit_family_home_dark", dark = true) { KitFamilyHome(arabic) }
    @Test fun kitControlsDark() = shot("kit_controls_dark", dark = true) { KitControls() }
    @Test fun kitPicturesDark() = shot("kit_pictures_dark", dark = true) { KitPictures() }
    @Test fun kitLauncherIconDark() = shot("kit_launcher_icon_dark", dark = true) { KitLauncherIcon() }

    // ---- display size (Appearance sheet), on top of the phone's text size ----

    @Test fun welcomeExtraLarge() = shot("welcome_xl", size = DisplaySize.EXTRA_LARGE) {
        WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {})
    }
    @Test fun principalTodayExtraLarge() = demo(Role.PRINCIPAL, Tab.Feature(Module.TODAY), "today_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun principalApprovalsExtraLarge() =
        demo(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), "approvals_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun teacherTodayExtraLarge() = demo(Role.TEACHER, Tab.Feature(Module.TODAY), "today_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun studentTodayExtraLarge() = demo(Role.STUDENT, Tab.Feature(Module.TODAY), "today_xl", size = DisplaySize.EXTRA_LARGE)

    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeSmall() = displaySize(Role.STUDENT, DisplaySize.SMALL, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeSmallDark() = displaySize(Role.STUDENT, DisplaySize.SMALL, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeDefault() = displaySize(Role.STUDENT, DisplaySize.DEFAULT, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeDefaultDark() = displaySize(Role.STUDENT, DisplaySize.DEFAULT, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeLarge() = displaySize(Role.STUDENT, DisplaySize.LARGE, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeLargeDark() = displaySize(Role.STUDENT, DisplaySize.LARGE, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeXl() = displaySize(Role.STUDENT, DisplaySize.EXTRA_LARGE, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentHomeXlDark() = displaySize(Role.STUDENT, DisplaySize.EXTRA_LARGE, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetSmall() = displaySize(Role.STUDENT, DisplaySize.SMALL, dark = false, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetSmallDark() = displaySize(Role.STUDENT, DisplaySize.SMALL, dark = true, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetDefault() = displaySize(Role.STUDENT, DisplaySize.DEFAULT, dark = false, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetDefaultDark() = displaySize(Role.STUDENT, DisplaySize.DEFAULT, dark = true, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetLarge() = displaySize(Role.STUDENT, DisplaySize.LARGE, dark = false, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetLargeDark() = displaySize(Role.STUDENT, DisplaySize.LARGE, dark = true, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetXl() = displaySize(Role.STUDENT, DisplaySize.EXTRA_LARGE, dark = false, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayStudentSheetXlDark() = displaySize(Role.STUDENT, DisplaySize.EXTRA_LARGE, dark = true, sheet = true)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeSmall() = displaySize(Role.PRINCIPAL, DisplaySize.SMALL, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeSmallDark() = displaySize(Role.PRINCIPAL, DisplaySize.SMALL, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeDefault() = displaySize(Role.PRINCIPAL, DisplaySize.DEFAULT, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeDefaultDark() = displaySize(Role.PRINCIPAL, DisplaySize.DEFAULT, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeLarge() = displaySize(Role.PRINCIPAL, DisplaySize.LARGE, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeLargeDark() = displaySize(Role.PRINCIPAL, DisplaySize.LARGE, dark = true, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeXl() = displaySize(Role.PRINCIPAL, DisplaySize.EXTRA_LARGE, dark = false, sheet = false)
    @Test @Config(qualifiers = PHONE_DENSITY) fun displayPrincipalHomeXlDark() = displaySize(Role.PRINCIPAL, DisplaySize.EXTRA_LARGE, dark = true, sheet = false)

    @Test fun guardianTodaySmall() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_small", size = DisplaySize.SMALL)
    @Test fun guardianTodayLarge() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_large", size = DisplaySize.LARGE)
    @Test fun guardianTodayExtraLarge() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_xl", size = DisplaySize.EXTRA_LARGE)
    @Test fun guardianTodayLargest() =
        demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "today_xl_text200", fontScale = 2f, size = DisplaySize.EXTRA_LARGE)
    @Test fun teacherAttendanceLargest() =
        demo(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), "attendance_xl_text200", fontScale = 2f, size = DisplaySize.EXTRA_LARGE)
    @Test fun appearanceSheet() = shot("appearance") { AppearanceFrame(DisplaySize.DEFAULT) }
    @Test fun appearanceSheetExtraLarge() = shot("appearance_xl", size = DisplaySize.EXTRA_LARGE) { AppearanceFrame(DisplaySize.EXTRA_LARGE) }
    @Test fun appearanceDarkExtraLarge() =
        shot("appearance_xl_dark", size = DisplaySize.EXTRA_LARGE, dark = true) { AppearanceFrame(DisplaySize.EXTRA_LARGE) }
    @Test fun appearanceExtraLargeScrolled() =
        shot("appearance_xl_end", size = DisplaySize.EXTRA_LARGE) { AppearanceFrame(DisplaySize.EXTRA_LARGE, atEnd = true) }
    @Test fun appearanceExtraLargeScrolledDark() =
        shot("appearance_xl_end_dark", size = DisplaySize.EXTRA_LARGE, dark = true) { AppearanceFrame(DisplaySize.EXTRA_LARGE, atEnd = true) }
    @Test fun appearanceVibrationOff() = shot("appearance_vibration_off") { AppearanceFrame(DisplaySize.DEFAULT, haptics = false) }

    @Test fun principalApprovalReview() = shot("demo_principal_approval_review", familyFace = false) {
        SheetFrame {
            ApprovalReviewContent(sampleRequest(), {}, {})
        }
    }
    @Test fun principalApprovalReviewExtraLarge() =
        shot("demo_principal_approval_review_xl", familyFace = false, size = DisplaySize.EXTRA_LARGE) {
            SheetFrame { ApprovalReviewContent(sampleRequest(), {}, {}) }
        }

    private fun sampleRequest() = ApprovalRequest(
        "x", ApprovalKind.EXPENSE, if (arabic) "مستلزمات نادي العلوم" else "Science club supplies",
        if (arabic) "أ. ليلى حسن" else "Ms Laila Hassan", Money(35750, "QAR"), null,
    )

    @Test fun teacherAttendanceLargeText() = demo(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), "attendance_text200", fontScale = 2f)

    // ---- a teacher's classes and rosters (wiring step 6a) ----
    @Test fun teacherClasses() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "classes")
    @Test fun teacherClassesDark() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "classes_dark", dark = true)
    @Test fun teacherClassesLargeText() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "classes_text200", fontScale = 2f)
    @Test fun teacherRoster() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "roster", prepare = ::openFirstRoster)
    @Test fun teacherRosterDark() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "roster_dark", dark = true, prepare = ::openFirstRoster)
    @Test fun teacherRosterLargeText() = demo(Role.TEACHER, Tab.Feature(Module.CLASSES), "roster_text200", fontScale = 2f, prepare = ::openFirstRoster)

    // ---- a teacher's assignments and grading queue, read only (wiring step 6b) ----
    // These pass the web address the signed-in app has, so the shots show "Open the web to mark" as a teacher sees it.
    private val work = Tab.Feature(Module.HOMEWORK)
    private val queue = Tab.Feature(Module.GRADES)
    @Test fun teacherAssignments() = demo(Role.TEACHER, work, "assignments", webOrigin = origin)
    @Test fun teacherAssignmentsDark() = demo(Role.TEACHER, work, "assignments_dark", dark = true, webOrigin = origin)
    @Test fun teacherAssignmentsLargeText() = demo(Role.TEACHER, work, "assignments_text200", fontScale = 2f, webOrigin = origin)
    @Test fun teacherGradingQueue() = demo(Role.TEACHER, queue, "grading_queue", webOrigin = origin)
    @Test fun teacherGradingQueueDark() = demo(Role.TEACHER, queue, "grading_queue_dark", dark = true, webOrigin = origin)
    @Test fun teacherGradingQueueLargeText() = demo(Role.TEACHER, queue, "grading_queue_text200", fontScale = 2f, webOrigin = origin)
}

/** The demo's notifications with every other one carrying no route and a web path, as a real one outside the app's screens does. */
private fun someOnTheWeb(demo: SchoolDataSource): SchoolDataSource = object : SchoolDataSource by demo {
    override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean) =
        when (val page = demo.notifications(before, limit, unreadOnly)) {
            is ApiResult.Ok -> ApiResult.Ok(
                page.value.copy(items = page.value.items.mapIndexed { i, n -> if (i % 2 == 1) n.copy(route = null, link = "/portal/notices") else n }),
            )
            else -> page
        }
}

/**
 * The demo data as an offline copy: saved once while "online" at 08:15 UTC on 7 Dec 2026, then every read
 * answers Offline, so the screens show the saved copy and its time.
 */
private fun offlineCopyOf(demo: DemoSource): OfflineSource {
    var online = true
    val network = object : SchoolDataSource by demo {
        override suspend fun today(childId: String?) = if (online) demo.today(childId) else ApiResult.Failed(ApiError.Offline)
        override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean) =
            if (online) demo.notifications(before, limit, unreadOnly) else ApiResult.Failed(ApiError.Offline)
    }
    val saved = mutableMapOf<String, String>()
    val store = object : OfflineStore {
        override fun read(name: String) = saved[name]
        override fun write(name: String, value: String) { saved[name] = value }
        override fun clear() = saved.clear()
    }
    val copy = OfflineSource(network, store) { SAVED_AT }
    runBlocking {
        val children = (demo.children() as? ApiResult.Ok)?.value.orEmpty()
        (children.map { it.id } + listOf<String?>(null)).forEach { copy.today(it) }
        copy.notifications(null, 20, false)
    }
    online = false
    return copy
}

/** A made-up shop receipt for the expense shots: no real shop, no person. */
private fun madeUpReceipt(currency: String): ByteArray {
    val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(StarLightColors.surface.toArgb())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = StarLightColors.ink.toArgb(); textSize = 30f; typeface = Typeface.MONOSPACE }
    listOf(
        "GREENLEAF ART SUPPLIES", "", "05/12/2026  14:12", "", "Glue sticks x12      8.40", "Card paper A4        4.59",
        "", "TOTAL $currency        12.99", "", "Paid in cash", "", "Thank you",
    ).forEachIndexed { i, line -> canvas.drawText(line, 40f, 90f + i * 52f, paint) }
    return ByteArrayOutputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out); out.toByteArray() }
}

/** Opens the first class's roster, as a tap on its card does. */
private fun openFirstRoster(shell: ShellModel) {
    shell.teaching.refresh(withRegister = false)
    (shell.teaching.state.value.classes as? Load.Ready)?.value?.firstOrNull()?.let { shell.teaching.showRoster(it.id) }
}

private class Memory : DemoProgressStore {
    private var saved: String? = null
    override fun load() = saved
    override fun save(json: String) { saved = json }
    override fun clear() { saved = null }
}

private object NoConfig : ConfigStore {
    override fun current(): StoredConfig? = null
    override fun commit(config: StoredConfig) = Unit
    override fun rollback(): ConfigVersion? = null
    override val state = UpdaterState()
    override fun updateState(change: (UpdaterState) -> UpdaterState) = Unit
}

private const val SAVED_AT = 1_796_631_300_000L // 2026-12-07T08:15:00Z

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishScreenshots : ScreenScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicScreenshots : ScreenScreenshots("ar")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-w412dp-h915dp-xhdpi")
class FrenchScreenshots : ScreenScreenshots("fr")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "de-w412dp-h915dp-xhdpi")
class GermanScreenshots : ScreenScreenshots("de")

/**
 * The screens French and German draw (names as passed to shot, without the language): every main screen once in
 * light and dark, the Extra large and 200% text cases where long words wrap, and More > Language.
 */
private val LATIN_SET = setOf(
    "welcome", "welcome_dark", "welcome_xl", "sign_in", "sign_in_dark", "two_step_wrong", "refusal_two_step_setup_required",
    "update_required", "demo_choose_role", "settings",
    "demo_guardian_today", "demo_guardian_today_dark", "demo_guardian_today_xl", "demo_guardian_today_xl_dark",
    "demo_guardian_today_text200", "demo_guardian_more", "demo_guardian_more_dark",
    "demo_guardian_language", "demo_guardian_language_dark", "demo_guardian_language_xl",
    "demo_guardian_signatures", "demo_guardian_signatures_dark", "demo_guardian_fees", "demo_guardian_fees_dark",
    "demo_guardian_concern", "demo_guardian_concern_dark", "demo_guardian_events", "demo_guardian_event_dark", "demo_guardian_forms", "demo_guardian_slip_dark",
    "demo_guardian_notice_cancel_dark",
    "demo_guardian_notice_absence_dark",
    "demo_guardian_notifications",
    "demo_student_today", "demo_student_today_dark", "demo_student_homework", "demo_student_homework_dark",
    "demo_student_grades", "demo_student_grades_dark",
    "demo_teacher_today", "demo_teacher_today_xl", "demo_teacher_attendance", "demo_teacher_attendance_dark",
    "demo_teacher_attendance_xl_dark", "demo_teacher_expenses_new", "demo_teacher_expenses_new_dark",
    "demo_principal_today", "demo_principal_today_dark", "demo_principal_today_xl_dark",
    "demo_principal_today_other_script", "demo_principal_today_other_script_dark",
    "demo_principal_approvals", "demo_principal_approvals_dark", "demo_principal_approval_review",
    "demo_principal_approval_review_dark", "demo_staff_today", "appearance", "appearance_dark", "appearance_xl",
)

/** The demo's priced class trip, the event page with the most on it. */
private const val TRIP = "demo-event-trip"
private const val SLIP = "demo-form-trip-slip"

/** Opens the demo slip and fills it in as a person would: a decision, both answers, the name and the consent tick. */
private fun fillSlip(m: ShellModel, arabic: Boolean) {
    m.forms.open(SLIP)
    val child = (m.forms.state.value.detail as Load.Ready).value.slip!!.children.first().id
    m.forms.choose(child, SlipDecision.GRANTED)
    m.forms.answer("slip-contact", "0100 000 000")
    m.forms.answer("slip-notes", if (arabic) "يحمل بخاخ الربو في حقيبته." else "Carries an asthma inhaler in the bag.")
    val lunch = (m.forms.state.value.detail as Load.Ready).value.fields.first { it.id == "slip-lunch" }.options.first()
    m.forms.answer("slip-lunch", lunch)
    m.forms.typeName(if (arabic) "ولي الأمر" else "A Guardian")
    m.forms.agree(true)
}

/**
 * Scrolls the slip page to its "Questions" heading, then checks that the first answer is on screen (at 200% text the
 * name falls below), so a new item above the questions fails the shot instead of silently moving what it shows.
 */
private fun scrollToSlipQuestions(compose: ComposeContentTestRule) {
    compose.onNode(hasScrollAction()).performScrollToIndex(SLIP_QUESTIONS_INDEX)
    compose.onAllNodes(hasSetTextAction())[0].assertIsDisplayed()
}

/** The slip page's "Questions" heading: back, title, header, description, consent title and text, children title, child. */
private const val SLIP_QUESTIONS_INDEX = 8

/** The demo's open absence notice, the one a guardian can still cancel. */
private const val DEMO_ABSENCE = "demo-notice-absence"

/** An absence being written for the day after the screenshots' today, with a reason chosen (wiring step 3d-3b). */
private fun absenceDraft(notices: NoticesModel, childId: String) {
    notices.write(childId, NoticeKind.ABSENCE)
    notices.edit { it.copy(firstDay = CalendarDate(2026, 12, 8), reason = AbsenceReason.ILLNESS) }
}

/** A pickup change sent with no name yet: the form says what is missing, and nothing is sent. */
private fun pickupTried(notices: NoticesModel, childId: String) {
    notices.write(childId, NoticeKind.PICKUP)
    notices.edit { it.copy(firstDay = CalendarDate(2026, 12, 7)) }
    notices.send()
}

/** A common phone density (420 dpi, not whole pixels per dp), on top of each class's language and screen size. */
private const val PHONE_DENSITY = "+420dpi"
private const val TALL_SCREEN = "+h1100dp"


/** How far the receipt shots scroll into the new-claim card (pixels), so the receipt shows. */
private const val RECEIPT_SCROLL = 1100
private const val FORM_END_OFFSET = 100_000

/** The screenshots' fixed clock; items "hours ago" are dated from it, as the app does from the real one. */
internal val SHOT_NOW: Instant = Instant.parse("2026-12-07T09:40:00Z")

/** 2026-12-07 09:40 at the River school (Vancouver), the demo's fixed day. */
private val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

/** Made-up messages in the school's language: unread, starred, with replies, a long preview, and a sent one whose names are withheld. */
internal fun inboxMail(arabic: Boolean): List<MailItem> {
    fun m(id: String, from: String, subject: String, preview: String, hoursAgo: Long, read: Boolean, starred: Boolean = false, replies: Int = 0) = MailItem(
        id = id, mailId = "m-$id", subject = subject, preview = preview, sender = MailPerson("u-$id", from, "TEACHER"),
        recipients = listOf(MailPerson("g1", if (arabic) "ولي الأمر الأول" else "Guardian One", "GUARDIAN")), recipientCount = 1,
        recipientsWithheld = false, createdAt = SHOT_NOW.minusSeconds(hoursAgo * 3600).toString(),
        readAt = if (read) SHOT_NOW.toString() else null, starred = starred, archived = false, replyCount = replies, isSystem = false, parentId = null,
    )
    return if (arabic) {
        listOf(
            m("a", "المعلمة الأولى", "رحلة الصف إلى المتحف", "يرجى قراءة الرسالة المرفقة على موقع المدرسة وإرسال الموافقة قبل يوم الخميس. سنغادر المدرسة صباحًا ونعود قبل نهاية اليوم الدراسي، ويحتاج كل طفل إلى وجبة غداء.", 3, read = false, replies = 2),
            m("b", "مكتب المدرسة", "تذكير بموعد اجتماع أولياء الأمور", "الاجتماع يوم الثلاثاء في القاعة الكبرى.", 30, read = true, starred = true),
            m("c", "المعلم الثاني", "", "شكرًا على مساعدتكم في معرض الكتاب.", 80, read = true),
        )
    } else {
        listOf(
            m("a", "Teacher One", "Class trip to the museum", "Please read the letter on the school's website and send your consent before Thursday. We leave school in the morning and are back before the end of the day; every child needs a packed lunch.", 3, read = false, replies = 2),
            m("b", "School Office", "Reminder: parents' evening", "The meeting is on Tuesday in the main hall.", 30, read = true, starred = true),
            m("c", "Teacher Two", "", "Thank you for your help at the book fair.", 80, read = true),
        )
    }
}

/** A made-up safeguarding notice in the school's language, as a school might word it. */
private fun shotNotice(arabic: Boolean): String = if (arabic) {
    "شكرًا لرسالتك. وفق سياسة الحماية في المدرسة، سيقرأ أحد أعضاء الفريق رسالتك قبل وصولها إلى المعلم. إذا كنت قلقًا على سلامة طفل، فاتصل بمكتب المدرسة."
} else {
    "Thank you for your message. Under the school's safeguarding policy, a member of staff will read it before it reaches the teacher. If you are worried about a child's safety, call the school office."
}

/** The demo source with [inboxMail] in the inbox and one sent message, and a reply that the school flags with [shotNotice]. */
internal fun inboxSource(inner: SchoolDataSource, arabic: Boolean): SchoolDataSource =
    object : SchoolDataSource by inner {
        override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> {
            val items = when (folder) {
                MailFolder.INBOX -> inboxMail(arabic)
                MailFolder.SENT -> inboxMail(arabic).take(1).map { it.copy(id = "s", recipients = emptyList(), recipientsWithheld = true, recipientCount = 28, readAt = SHOT_NOW.toString(), replyCount = 0) }
                else -> emptyList()
            }
            return ApiResult.Ok(MailPage(items, if (folder == MailFolder.INBOX) 40 else items.size, items.count { it.unread }, page, MailFolder.PAGE_SIZE))
        }

        override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> =
            ApiResult.Ok(MailSent("m-sent", 1, flagged = true, heldFromGuardian = true, notice = shotNotice(arabic)))

        override suspend fun recipients(): ApiResult<MailDirectory> = ApiResult.Ok(shotDirectory(arabic))
    }

/** Opens a new message: with one teacher, a subject and a line written, or [tried] with nothing so the checks show. */
private fun startNew(shell: ShellModel, arabic: Boolean, tried: Boolean) {
    val compose = shell.inbox.compose
    shell.inbox.open(MailFolder.INBOX)
    compose.start()
    if (tried) {
        compose.send()
        return
    }
    val d = (compose.state.value.directory as Load.Ready).value
    compose.toggle(d.users.first())
    compose.editSubject(if (arabic) "موعد مع المعلمة" else "A meeting with the teacher")
    compose.editText(if (arabic) "هل يمكننا اللقاء يوم الأربعاء بعد المدرسة؟" else "Could we meet on Wednesday after school?")
}

/** Made-up people and groups a family may write to, in the school's language. */
private fun shotDirectory(arabic: Boolean): MailDirectory = if (arabic) {
    MailDirectory(
        users = listOf(
            MailContact("u-a", "المعلمة الأولى", "TEACHER", "معلمة الصف"),
            MailContact("u-c", "المعلم الثاني", "TEACHER", "معلم"),
            MailContact("u-o", "مكتب المدرسة", "STAFF", "الإدارة"),
        ),
        groups = listOf(MailGroup("role:TEACHER", "معلمو المدرسة", 12)),
        readOnly = false, monitored = false, staffScreened = false,
    )
} else {
    MailDirectory(
        users = listOf(
            MailContact("u-a", "Teacher One", "TEACHER", "Class teacher"),
            MailContact("u-c", "Teacher Two", "TEACHER", "Teacher"),
            MailContact("u-o", "School Office", "STAFF", "Office"),
        ),
        groups = listOf(MailGroup("role:TEACHER", "The school's teachers", 12)),
        readOnly = false, monitored = false, staffScreened = false,
    )
}

/**
 * Made-up invoices as the platform lists them (wiring step 4a), in the school's language and currency: one overdue, one
 * pending with no due day, one paid with its receipt, one cancelled and one refunded. None offers "Pay" unless [payable].
 */
private fun feesSource(inner: SchoolDataSource, arabic: Boolean, payable: Boolean = false): SchoolDataSource =
    object : SchoolDataSource by inner {
        override suspend fun fees(): ApiResult<List<Invoice>> {
            val cur = if (arabic) "QAR" else "CAD"
            fun inv(id: String, title: String, open: Long, status: FeeStatus, due: CalendarDate?, receipt: Receipt? = null) = Invoice(
                id, title, if (arabic) "الطفل الأول" else "Child One", Money(open, cur), due, receipt, status, "INV-10$id", canPay = payable && open > 0,
            )
            val titles = if (arabic) {
                listOf("رحلة الصف إلى المتحف", "رسوم الكتب", "الرسوم الدراسية للفصل الأول", "نادي الشطرنج", "الزي المدرسي")
            } else {
                listOf("Class trip to the museum", "Book fees", "Term one tuition", "Chess club", "School uniform")
            }
            return ApiResult.Ok(
                listOf(
                    inv("1", titles[0], 4500, FeeStatus.OVERDUE, CalendarDate(2026, 12, 1)),
                    inv("2", titles[1], 2000, FeeStatus.PENDING, null),
                    inv("3", titles[2], 0, FeeStatus.PAID, CalendarDate(2026, 9, 15), Receipt("R-2041", Money(120000, cur))),
                    inv("4", titles[3], 0, FeeStatus.CANCELLED, CalendarDate(2026, 10, 1)),
                    inv("5", titles[4], 0, FeeStatus.REFUNDED, CalendarDate(2026, 9, 1)),
                ).sortedWith(Invoice.ORDER),
            )
        }
    }

/**
 * The same invoices, payable by card (wiring step 4b): the checkout answers with a made-up Stripe page, or first asks for
 * a step-up when [stepUp], and the payment has not arrived yet when the screen asks.
 */
private fun checkoutSource(inner: SchoolDataSource, arabic: Boolean, stepUp: Boolean = false): SchoolDataSource =
    object : SchoolDataSource by feesSource(inner, arabic, payable = true) {
        override suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep> =
            if (stepUp) ApiResult.Failed(ApiError.StepUpRequired) else ApiResult.Ok(CheckoutStep.Hosted("AbCdEfGhIjKlMnOpQr_-12", "https://checkout.stripe.com/c/pay/cs_test_a1B2c3"))
        override suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus> = ApiResult.Ok(CheckoutStatus.PENDING)
    }

/** The guardian has just tapped "Pay" on the overdue class trip. Nothing opens in a screenshot. */
private fun payFirst(model: ShellModel) = model.pay.pay("1") { }

@Composable
private fun AppearanceFrame(size: DisplaySize, haptics: Boolean = true, atEnd: Boolean = false) = SheetFrame {
    // atEnd: the sheet scrolled to its bottom, where the vibration switch is at Extra large.
    AppearanceContent(
        AppearanceChoice(StarThemeName.CLASSIC, {}, size, {}, haptics = haptics),
        scroll = rememberScrollState(if (atEnd) Int.MAX_VALUE else 0),
    )
}

/** A sheet as it opens over the screen: rounded top, handle, its content (the real ModalBottomSheet is a popup). */
@Composable
private fun SheetFrame(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(StarLightColors.ink.copy(alpha = 0.32f))) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(StarColors.canvas, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(width = 32.dp, height = 4.dp).background(StarColors.divider, RoundedCornerShape(2.dp)))
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}
