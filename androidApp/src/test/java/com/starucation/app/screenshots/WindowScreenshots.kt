package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.starucation.app.R
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.NEW_CLAIM
import com.starucation.app.ui.screens.SettingsActions
import com.starucation.app.ui.screens.SettingsScreen
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Every dialog, sheet and menu, opened the way a person opens it from its screen, at Default and Extra large, light and
 * dark, in English and Arabic: each must follow the display size like the screen behind it (owner, 2026-12-10). And
 * every role's home at 200% text in French and German at Default and Extra large, where long words must wrap or
 * hyphenate, never be cut. Drawn on a common phone density (420 dpi).
 */
@OptIn(ExperimentalRoborazziApi::class)
abstract class WindowScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"
    private val school = if (arabic) "arabic" else "river"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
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

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    /** The app for [role] on [tab] at [size] (and the phone's text at [fontScale]), as MainActivity draws it. */
    private fun app(
        role: Role, tab: Tab, size: DisplaySize, dark: Boolean, fontScale: Float = 1f, schoolId: String = school,
        focus: String? = null, settings: Boolean = false,
    ) {
        val persona = data.personasOf(schoolId).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = role.usesFamilyFace && !settings, arabic = arabic, displaySize = size, dark = dark) {
                    val model = remember {
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = FIXED_CLOCK)
                    }
                    val demoBar: (@Composable () -> Unit)? = if (settings) null else { { DemoBar(roleName(persona.role), {}, {}) } }
                    val settingsScreen: (@Composable (PaddingValues) -> Unit)? = if (settings) { { padding -> Settings(padding) } } else null
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = demoBar,
                        settings = settingsScreen,
                        initialTab = tab, displaySize = size, initialFocus = focus, language = LanguageChoice(null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Settings(padding: PaddingValues) = SettingsScreen(
        padding,
        SettingsActions(StarThemeName.CLASSIC, {}, appLock = true, onAppLock = {}, schoolOrigin = "https://app.starucation.com", onSignOut = {}),
        updater = null, bundles = NoConfig, metered = { false },
    )

    /** Arabic shows Western digits, as in the app; [fontScale] is the phone's text size. */
    @Composable
    private fun AsTheAppDoes(fontScale: Float, content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val density = LocalDensity.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])); this.fontScale = fontScale } }
        val context = remember { base.createConfigurationContext(config) }
        val registry = checkNotNull(LocalActivityResultRegistryOwner.current)
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides registry,
            LocalContext provides context, LocalConfiguration provides config,
            LocalDensity provides Density(density.density, fontScale),
        ) { content() }
    }

    /** Taps the first control showing [label], scrolling a list to it first if it is further down. */
    private fun tap(label: String) {
        if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty()) {
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(label))
        }
        val node = compose.onAllNodesWithText(label).onFirst()
        // A control outside any scrolling list (a dialog's button, a sheet's) is clicked where it is.
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    /**
     * Like [tap], but through the control's click action rather than a touch at its centre, for a control that may sit
     * partly outside the list's view (a register row under a tall Arabic header at 200% text).
     */
    private fun press(label: String) {
        if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty()) {
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(label))
        }
        val node = compose.onAllNodesWithText(label).onFirst()
        runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Fails the shot early, with a clear reason, if the window did not open. */
    private fun opened(label: String) = check(compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) { "$lang: \"$label\" did not open" }

    private fun window(name: String, size: DisplaySize, dark: Boolean, open: () -> Unit) {
        assumeTrue("dialogs are drawn in English and Arabic", lang == "en" || lang == "ar")
        open()
        val shot = "window_${name}_${size.name.lowercase()}${if (dark) "_dark" else ""}"
        captureScreenRoboImage("src/test/screenshots/${shot}_$lang.png")
    }

    private fun fees(size: DisplaySize, dark: Boolean) = window("fees_pay", size, dark) {
        app(Role.GUARDIAN, Tab.Feature(Module.FEES), size, dark)
        tap(text(R.string.fees_pay))
        opened(text(R.string.fees_continue_to_payment))
    }

    private fun attendance(size: DisplaySize, dark: Boolean) = window("attendance_partial", size, dark) {
        app(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), size, dark)
        press(text(R.string.attendance_present))
        press(text(R.string.attendance_save))
        opened(text(R.string.attendance_partial_title))
    }

    private fun review(size: DisplaySize, dark: Boolean) = window("approval_review", size, dark) {
        app(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), size, dark)
        tap(text(R.string.approvals_review))
    }

    private fun reject(size: DisplaySize, dark: Boolean) = window("approval_reject", size, dark) {
        app(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), size, dark)
        tap(text(R.string.approvals_review))
        tap(text(R.string.approvals_reject))
        opened(text(R.string.approvals_reject_title))
    }

    private fun signOut(size: DisplaySize, dark: Boolean) = window("sign_out", size, dark) {
        app(Role.PRINCIPAL, Tab.Settings, size, dark, settings = true)
        tap(text(R.string.settings_sign_out))
        opened(text(R.string.sign_out_confirm_title))
    }

    // The school's claims are River's in both languages, as in the expenses screenshots.
    private fun datePicker(size: DisplaySize, dark: Boolean) = window("expenses_date", size, dark) {
        app(Role.TEACHER, Tab.Feature(Module.EXPENSES), size, dark, schoolId = "river", focus = NEW_CLAIM)
        tap(text(R.string.expenses_other_day))
        opened(text(R.string.expenses_pick_day))
    }

    // The demo chip and its menu exist only at Large and Extra large (at Default the actions are on the bar itself).
    private fun demoMenu(size: DisplaySize, dark: Boolean) = window("demo_menu", size, dark) {
        app(Role.GUARDIAN, Tab.Feature(Module.TODAY), size, dark)
        val chip = text(R.string.demo_controls)
        compose.onNode(SemanticsMatcher("the demo chip") { it.config.getOrNull(SemanticsActions.OnClick)?.label == chip }).performClick()
        compose.waitForIdle()
        opened(text(R.string.demo_switch_role))
    }

    private val default = DisplaySize.DEFAULT
    private val xl = DisplaySize.EXTRA_LARGE

    @Test fun feesPay() = fees(default, false)
    @Test fun feesPayDark() = fees(default, true)
    @Test fun feesPayXl() = fees(xl, false)
    @Test fun feesPayXlDark() = fees(xl, true)
    @Test fun attendancePartial() = attendance(default, false)
    @Test fun attendancePartialDark() = attendance(default, true)
    @Test fun attendancePartialXl() = attendance(xl, false)
    @Test fun attendancePartialXlDark() = attendance(xl, true)
    @Test fun approvalReview() = review(default, false)
    @Test fun approvalReviewDark() = review(default, true)
    @Test fun approvalReviewXl() = review(xl, false)
    @Test fun approvalReviewXlDark() = review(xl, true)
    @Test fun approvalReject() = reject(default, false)
    @Test fun approvalRejectDark() = reject(default, true)
    @Test fun approvalRejectXl() = reject(xl, false)
    @Test fun approvalRejectXlDark() = reject(xl, true)
    @Test fun signOutConfirm() = signOut(default, false)
    @Test fun signOutConfirmDark() = signOut(default, true)
    @Test fun signOutConfirmXl() = signOut(xl, false)
    @Test fun signOutConfirmXlDark() = signOut(xl, true)
    @Test fun expensesDate() = datePicker(default, false)
    @Test fun expensesDateDark() = datePicker(default, true)
    @Test fun expensesDateXl() = datePicker(xl, false)
    @Test fun expensesDateXlDark() = datePicker(xl, true)
    @Test fun demoMenuLarge() = demoMenu(DisplaySize.LARGE, false)
    @Test fun demoMenuLargeDark() = demoMenu(DisplaySize.LARGE, true)
    @Test fun demoMenuXl() = demoMenu(xl, false)
    @Test fun demoMenuXlDark() = demoMenu(xl, true)

    /** A role's home and bottom bar at 200% text, in French and German. */
    private fun home200(role: Role, size: DisplaySize) {
        assumeTrue("homes at 200% are drawn in French and German", lang == "fr" || lang == "de")
        app(role, Tab.Feature(Module.TODAY), size, dark = false, fontScale = 2f)
        captureScreenRoboImage("src/test/screenshots/home200_${role.name.lowercase()}_${size.name.lowercase()}_$lang.png")
    }

    @Test fun guardianHome200() = home200(Role.GUARDIAN, default)
    @Test fun guardianHome200Xl() = home200(Role.GUARDIAN, xl)
    @Test fun studentHome200() = home200(Role.STUDENT, default)
    @Test fun studentHome200Xl() = home200(Role.STUDENT, xl)
    @Test fun teacherHome200() = home200(Role.TEACHER, default)
    @Test fun teacherHome200Xl() = home200(Role.TEACHER, xl)
    @Test fun principalHome200() = home200(Role.PRINCIPAL, default)
    @Test fun principalHome200Xl() = home200(Role.PRINCIPAL, xl)
    @Test fun vicePrincipalHome200() = home200(Role.VICE_PRINCIPAL, default)
    @Test fun vicePrincipalHome200Xl() = home200(Role.VICE_PRINCIPAL, xl)
    @Test fun boardHome200() = home200(Role.BOARD, default)
    @Test fun boardHome200Xl() = home200(Role.BOARD, xl)
    @Test fun staffHome200() = home200(Role.STAFF, default)
    @Test fun staffHome200Xl() = home200(Role.STAFF, xl)
}

/** 2026-12-07 09:40 at the River school (Vancouver), the demo's fixed day. */
private val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-420dpi")
class EnglishWindowScreenshots : WindowScreenshots("en")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-420dpi")
class ArabicWindowScreenshots : WindowScreenshots("ar")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-w412dp-h915dp-420dpi")
class FrenchWindowScreenshots : WindowScreenshots("fr")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "de-w412dp-h915dp-420dpi")
class GermanWindowScreenshots : WindowScreenshots("de")
