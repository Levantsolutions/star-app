package com.starucation.app

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.screens.DemoBar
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
 * Tile colours on every role's home (owner, Step B2), at Default and Extra large, laid out left to right (English)
 * and right to left (Arabic):
 * 1. unrelated tiles never share a colour family; related ones may (the groups below, as the owner chose them);
 * 2. tiles that touch, side by side or directly above or below, never share a colour family, even when related.
 * Also: the principal sees at least 8 whole tiles above the fold at Default size.
 */
abstract class HomeColourTest(private val lang: String) {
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

    /** One laid-out tile: its area and where it is. */
    private data class Placed(val module: Module, val left: Float, val top: Float, val width: Float, val height: Float, val wholeOnScreen: Boolean)

    private fun home(role: Role, size: DisplaySize, scroll: Boolean = true): List<Placed> {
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
        if (scroll) {
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(isHomeTile)
            compose.waitForIdle()
        }
        return compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes().map {
            val key = it.config.getOrNull(SemanticsProperties.TestTag)!!.substringAfter(':')
            val p = it.positionInRoot
            Placed(
                Module.fromKey(key)!!, p.x, p.y, it.size.width.toFloat(), it.size.height.toFloat(),
                wholeOnScreen = abs(it.boundsInRoot.height - it.size.height) < TOLERANCE,
            )
        }
    }

    private fun family(m: Module) = TileAccents.of(m).solid

    private fun related(a: Module, b: Module) = RELATED.any { a in it && b in it }

    private fun touching(tiles: List<Placed>): List<Pair<Placed, Placed>> = tiles.flatMap { a ->
        tiles.filter { b -> b != a && (sideBySide(tiles, a, b) || aboveAndBelow(tiles, a, b)) }.map { a to it }
    }

    /** The same row, next to each other, with no tile between. */
    private fun sideBySide(tiles: List<Placed>, a: Placed, b: Placed): Boolean =
        abs(a.top - b.top) < TOLERANCE && b.left > a.left &&
            tiles.none { c -> abs(c.top - a.top) < TOLERANCE && c.left > a.left && c.left < b.left }

    /** The same column, next rows, with no tile between. */
    private fun aboveAndBelow(tiles: List<Placed>, a: Placed, b: Placed): Boolean =
        abs(a.left - b.left) < TOLERANCE && b.top > a.top &&
            tiles.none { c -> abs(c.left - a.left) < TOLERANCE && c.top > a.top && c.top < b.top }

    private fun check(role: Role, size: DisplaySize) {
        val tiles = home(role, size)
        val where = "$lang, $role, $size"
        assertTrue("$where: no tiles", tiles.isNotEmpty())
        val problems = mutableListOf<String>()
        for ((i, a) in tiles.withIndex()) {
            for (b in tiles.drop(i + 1)) {
                if (!related(a.module, b.module) && family(a.module) == family(b.module)) {
                    problems += "unrelated ${a.module} and ${b.module} share a colour family"
                }
            }
        }
        for ((a, b) in touching(tiles)) {
            if (family(a.module) == family(b.module)) problems += "${a.module} and ${b.module} touch and share a colour family"
        }
        assertTrue("$where:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    // One test per role and size: a compose rule draws one screen per test.
    @Test fun principal() = check(Role.PRINCIPAL, DisplaySize.DEFAULT)
    @Test fun principalXl() = check(Role.PRINCIPAL, DisplaySize.EXTRA_LARGE)
    @Test fun vicePrincipal() = check(Role.VICE_PRINCIPAL, DisplaySize.DEFAULT)
    @Test fun vicePrincipalXl() = check(Role.VICE_PRINCIPAL, DisplaySize.EXTRA_LARGE)
    @Test fun board() = check(Role.BOARD, DisplaySize.DEFAULT)
    @Test fun boardXl() = check(Role.BOARD, DisplaySize.EXTRA_LARGE)
    @Test fun staff() = check(Role.STAFF, DisplaySize.DEFAULT)
    @Test fun staffXl() = check(Role.STAFF, DisplaySize.EXTRA_LARGE)
    @Test fun teacher() = check(Role.TEACHER, DisplaySize.DEFAULT)
    @Test fun teacherXl() = check(Role.TEACHER, DisplaySize.EXTRA_LARGE)
    @Test fun guardian() = check(Role.GUARDIAN, DisplaySize.DEFAULT)
    @Test fun guardianXl() = check(Role.GUARDIAN, DisplaySize.EXTRA_LARGE)
    @Test fun student() = check(Role.STUDENT, DisplaySize.DEFAULT)
    @Test fun studentXl() = check(Role.STUDENT, DisplaySize.EXTRA_LARGE)

    @Test
    fun principalSeesEightTilesAboveTheFold() {
        val tiles = home(Role.PRINCIPAL, DisplaySize.DEFAULT, scroll = false)
        val whole = tiles.count { it.wholeOnScreen }
        val first = tiles.minByOrNull { it.top }
        assertTrue("$lang: the principal sees $whole whole tiles above the fold (tile ${first?.height} px high, first at ${first?.top})", whole >= 8)
    }

    @Composable
    private fun AsTheApp(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config) { content() }
    }
}

/** The related areas the owner chose on 9 Dec: they may share a colour family when they do not touch. */
private val RELATED: List<Set<Module>> = listOf(
    setOf(Module.SIGNATURES, Module.SEND_FOR_SIGNATURE, Module.FORMS, Module.POLICIES, Module.DOCUMENTS),
    setOf(Module.TIMETABLE, Module.CALENDAR, Module.EVENTS),
    setOf(Module.FEES, Module.EXPENSES),
    setOf(Module.APPROVALS, Module.EXPENSE_APPROVALS, Module.LEAVE),
    setOf(Module.ATTENDANCE, Module.CLASSES),
)

private const val TOLERANCE = 1.5f
private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishHomeColourTest : HomeColourTest("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicHomeColourTest : HomeColourTest("ar")
