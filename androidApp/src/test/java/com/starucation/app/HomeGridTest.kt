package com.starucation.app

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.HOME_TILE_TAG
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * The home grid (owner, Step B): every tile exactly the same width and height, on one grid of columns, whatever the
 * labels and counts, in all four languages, at Default and Extra large.
 */
abstract class HomeGridTest(private val lang: String) {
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

    private fun check(role: Role, size: DisplaySize = DisplaySize.DEFAULT) {
        val persona = data.personasOf(school).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            AsTheApp {
                StarTheme(StarThemeName.CLASSIC, familyFace = role.usesFamilyFace, arabic = lang == "ar", displaySize = size, dark = false) {
                    val model = remember {
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = CLOCK)
                    }
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                        initialTab = Tab.Feature(Module.TODAY), displaySize = size, language = LanguageChoice(null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
        // The tiles sit below the greeting and "Needs you today": bring them into view, as a person would scroll.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(isHomeTile)
        compose.waitForIdle()
        // The full size and place of each tile, not the part on screen.
        val tiles = compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes().map {
            Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }
        val where = "$lang, $role, $size"
        assertTrue("$where: no tiles laid out", tiles.size >= 2)
        val first = tiles.first()
        for (t in tiles) {
            assertEquals("$where: tile width", first.width, t.width, TOLERANCE)
            assertEquals("$where: tile height", first.height, t.height, TOLERANCE)
        }
        // One grid: every tile starts on one of the column lines, and every row's tiles share a top.
        val columns = tiles.map { it.left }.distinctBy { (it / TOLERANCE).toInt() }
        assertTrue("$where: ${columns.size} column lines", columns.size <= 2)
        tiles.groupBy { (it.top / TOLERANCE).toInt() }.values.forEach { row ->
            assertTrue("$where: a row's tiles start at the same height", row.all { abs(it.top - row.first().top) < TOLERANCE })
        }
    }

    @Composable
    private fun AsTheApp(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config) { content() }
    }

    @Test fun guardian() = check(Role.GUARDIAN)
    @Test fun guardianXl() = check(Role.GUARDIAN, DisplaySize.EXTRA_LARGE)
    @Test fun student() = check(Role.STUDENT)
    @Test fun teacher() = check(Role.TEACHER)
    @Test fun principal() = check(Role.PRINCIPAL)
    @Test fun principalXl() = check(Role.PRINCIPAL, DisplaySize.EXTRA_LARGE)
    @Test fun staff() = check(Role.STAFF)
}

private const val TOLERANCE = 1.5f

/** A home tile, whatever its area ("home-tile:homework"). */
val isHomeTile = SemanticsMatcher("a home tile") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$HOME_TILE_TAG:") == true }
private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishHomeGridTest : HomeGridTest("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicHomeGridTest : HomeGridTest("ar")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-w412dp-h915dp-xhdpi")
class FrenchHomeGridTest : HomeGridTest("fr")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "de-w412dp-h915dp-xhdpi")
class GermanHomeGridTest : HomeGridTest("de")
