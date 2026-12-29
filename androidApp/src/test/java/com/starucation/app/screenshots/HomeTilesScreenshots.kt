package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.isHomeTile
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.roleName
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * The whole tile grid of the family and student homes, light and dark (owner device test of dev.10, finding 5,
 * D-110), on a tall window so every tile is on screen at once: the colours side by side as a person sees them.
 */
abstract class HomeTilesScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val school = if (lang == "ar") "arabic" else "river"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun home(role: Role, dark: Boolean) {
        val persona = data.personasOf(school).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            AsTheApp {
                StarTheme(StarThemeName.CLASSIC, familyFace = role.usesFamilyFace, arabic = lang == "ar", dark = dark) {
                    val model = remember {
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = CLOCK)
                    }
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                        initialTab = Tab.Feature(Module.TODAY), language = LanguageChoice(null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
        // Every tile is whole on screen, so the image shows the full grid; a taller home needs a taller window.
        val tiles = compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("$role: tiles on the home", tiles.isNotEmpty())
        tiles.forEach { assertTrue("$role: every tile is whole on screen", abs(it.boundsInRoot.height - it.size.height) < 1.5f) }
        val name = "home_tiles_${role.name.lowercase()}${if (dark) "_dark" else ""}_$lang"
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test fun guardian() = home(Role.GUARDIAN, dark = false)
    @Test fun guardianDark() = home(Role.GUARDIAN, dark = true)
    @Test fun student() = home(Role.STUDENT, dark = false)
    @Test fun studentDark() = home(Role.STUDENT, dark = true)

    /** Arabic shows Western digits, as in the app. */
    @Composable
    private fun AsTheApp(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config) { content() }
    }
}

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h2400dp-xhdpi")
class EnglishHomeTilesScreenshots : HomeTilesScreenshots("en")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h2400dp-xhdpi")
class ArabicHomeTilesScreenshots : HomeTilesScreenshots("ar")
