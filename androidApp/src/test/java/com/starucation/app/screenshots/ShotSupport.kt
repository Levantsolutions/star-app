package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.starucation.app.ui.schoolInstant
import com.starucation.app.ui.screens.ConcernView
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.RaiseConcernScreen
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.capability.KillSwitches
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Rule
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * What the screen shots share (ScreenScreenshots, AccountScreenshots, ProblemScreenshots): the compose rule, the demo
 * data, one shot drawn as the app draws it, and a demo persona's shell. Each subclass is one language.
 */
abstract class ShotBase(protected val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    protected val arabic = lang == "ar"
    protected val school = if (arabic) "arabic" else "river"
    /** English and Arabic draw every screen; French and German the set in [LATIN_SET], to keep CI time down. */
    protected val everyScreen = lang == "en" || lang == "ar"
    protected val origin = "https://app.starucation.com"
    protected val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    protected fun shot(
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

    protected fun demo(
        role: Role, tab: Tab, name: String, fontScale: Float = 1f, size: DisplaySize = DisplaySize.DEFAULT, dark: Boolean = false,
        offline: Boolean = false, focus: String? = null, schoolId: String = school,
        wrap: (SchoolDataSource) -> SchoolDataSource = { it }, prepare: (ShellModel) -> Unit = {}, webOrigin: String? = null, act: () -> Unit = {},
    ) {
        val persona = data.personasOf(schoolId).first { it.role == role }
        val zone = data.school(persona.schoolId).timeZone
        val demoSource = DemoSource(
            data, DemoProgress(ShotMemory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
            atSchoolTime = { day, clock -> schoolInstant(zone, day, clock) },
        )
        val source = wrap(if (offline) offlineCopyOf(demoSource) else demoSource)
        // Family and student screens use the friendly face, staff screens the dense one, as in the app.
        shot("demo_${role.name.lowercase()}_$name", familyFace = role.usesFamilyFace, fontScale = fontScale, size = size, dark = dark, act = act) {
            val model = remember {
                // A fixed "now", so a note on data kept after a failed refresh always shows the same time.
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, now = { SAVED_AT }, hourOfDay = { 9 }, clock = SCREEN_CLOCK)
                    .also { it.webOrigin = webOrigin }.also(prepare)
            }
            Shell(
                model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                initialTab = tab, initialFocus = focus, language = LanguageChoice(null) {},
            )
        }
    }

    /** The concern screen on its own, at [view]; [real] over a source that says it is the platform. Never any concern text. */
    protected fun concernShot(
        name: String, view: ConcernView, size: DisplaySize = DisplaySize.DEFAULT, dark: Boolean = false, real: Boolean = false,
        tried: Boolean = false, fontScale: Float = 1f, act: () -> Unit = {},
    ) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val demo = DemoSource(data, DemoProgress(ShotMemory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }, nowTime = { "09:40" })
        // Real mode: the same screen over a source that says it is the platform, so the screen shows "not available".
        val source = if (real) object : SchoolDataSource by demo { override val mode = SchoolDataSource.Mode.PLATFORM } else demo
        shot("demo_guardian_$name", familyFace = true, fontScale = fontScale, size = size, dark = dark, act = act) {
            val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = SCREEN_CLOCK) }
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                RaiseConcernScreen(PaddingValues(0.dp), model, startWith = view, triedForTest = tried)
            }
        }
    }

    protected fun context() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
}

/** Arabic shows Western digits, as in the app (MainActivity.attachBaseContext); [fontScale] is the phone's text size. */
@Composable
internal fun AsTheAppDoes(fontScale: Float, content: @Composable () -> Unit) {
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

/** The demo's saved progress, in memory only: nothing a shot does outlives it. */
internal class ShotMemory : DemoProgressStore {
    private var saved: String? = null
    override fun load() = saved
    override fun save(json: String) { saved = json }
    override fun clear() { saved = null }
}

internal const val SAVED_AT = 1_796_631_300_000L // 2026-12-07T08:15:00Z

/** 2026-12-07 09:40 at the River school (Vancouver), the demo's fixed day. */
internal val SCREEN_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

/**
 * The screens French and German draw (names as passed to shot, without the language): every main screen once in
 * light and dark, the Extra large and 200% text cases where long words wrap, and More > Language.
 */
internal val LATIN_SET = setOf(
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
