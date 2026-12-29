package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.core.state.Screen
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.DemoPickerContent
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.app.ui.screens.SignInContent
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.WelcomeContent
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarColors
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * The screens as a phone draws them edge to edge (Android 15 and later): the app draws under a see-through status bar
 * and gesture bar, so each screen must keep its own content out of them. These shots give the window a 32 dp status
 * bar and a 24 dp gesture bar and draw the bar's clock and icons on top, as the phone does; a header that slides under
 * the status bar shows here as text under the clock.
 */
abstract class InsetScreenshots(private val lang: String) {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val arabic = lang == "ar"
    private val school = if (arabic) "arabic" else "river"
    private val origin = "https://app.starucation.com"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun shot(name: String, dark: Boolean, familyFace: Boolean = true, content: @Composable () -> Unit) {
        val activity = compose.activity
        compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(activity.window, false) }
        compose.setContent {
            AsTheAppDoes {
                StarTheme(StarThemeName.CLASSIC, familyFace = familyFace, arabic = arabic, dark = dark) {
                    Box(Modifier.fillMaxSize()) {
                        content()
                        PhoneBars()
                    }
                }
            }
        }
        compose.runOnIdle {
            val px = activity.resources.displayMetrics.density
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (STATUS_BAR_DP * px).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (GESTURE_BAR_DP * px).toInt()))
                .setVisible(WindowInsetsCompat.Type.statusBars(), true)
                .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, insets)
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/insets_${name}${if (dark) "_dark" else ""}_$lang.png")
    }

    /** The phone's see-through bars, drawn over the app: the clock and icons at the top, the gesture handle below. */
    @Composable
    private fun PhoneBars() {
        // The status bar keeps left-to-right order whatever the app's language.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(STATUS_BAR_DP.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("9:40", color = StarColors.ink, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    repeat(3) { Box(Modifier.padding(start = 6.dp).size(10.dp).background(StarColors.ink, CircleShape)) }
                }
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).width(108.dp).height(4.dp)
                        .background(StarColors.ink, RoundedCornerShape(2.dp)),
                )
            }
        }
    }

    /** Arabic shows Western digits, as in the app. */
    @Composable
    private fun AsTheAppDoes(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config) { content() }
    }

    private fun demo(role: Role, tab: Tab, name: String, dark: Boolean) {
        val persona = data.personasOf(school).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        shot("${role.name.lowercase()}_$name", dark, familyFace = role.usesFamilyFace) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = CLOCK)
            }
            Shell(
                model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                initialTab = tab, language = LanguageChoice(null) {},
            )
        }
    }

    private val today = Tab.Feature(Module.TODAY)

    @Test fun welcome() = shot("welcome", dark = false) { WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {}) }
    @Test fun welcomeDark() = shot("welcome", dark = true) { WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {}) }
    @Test fun signIn() = shot("sign_in", dark = false) { SignInContent(Screen.SignIn(), origin, {}, { _, _ -> }) }
    @Test fun signInDark() = shot("sign_in", dark = true) { SignInContent(Screen.SignIn(), origin, {}, { _, _ -> }) }
    @Test fun demoChooseRole() = shot("demo_choose_role", dark = false) { DemoPickerContent(data, school, {}, {}, onReset = {}) }
    @Test fun guardianToday() = demo(Role.GUARDIAN, today, "today", dark = false)
    @Test fun guardianTodayDark() = demo(Role.GUARDIAN, today, "today", dark = true)
    @Test fun principalToday() = demo(Role.PRINCIPAL, today, "today", dark = false)
    @Test fun principalTodayDark() = demo(Role.PRINCIPAL, today, "today", dark = true)
    @Test fun guardianMore() = demo(Role.GUARDIAN, Tab.More, "more", dark = false)
}

private const val STATUS_BAR_DP = 32
private const val GESTURE_BAR_DP = 24
private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishInsetScreenshots : InsetScreenshots("en")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicInsetScreenshots : InsetScreenshots("ar")
