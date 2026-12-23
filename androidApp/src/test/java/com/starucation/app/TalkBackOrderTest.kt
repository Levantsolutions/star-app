package com.starucation.app

import android.app.Application
import android.graphics.Rect
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TalkBack's order and headings on every screen of every demo role, in English and Arabic (D-169). The order is the one
 * Compose gives TalkBack itself (its traversal links, read through the view's accessibility node provider with an
 * accessibility service switched on), not the order of the semantics tree. Checked for each screen:
 * - every heading can take TalkBack's focus and has words to read, so "next heading" lands on it;
 * - the screen has a heading below the top bar and demo bar, and nothing below that heading is read before it;
 * - the order follows the page: top to bottom, and within one row in the reading direction (right to left in Arabic);
 * - every stop is on screen: nothing a list lays out past its end, under the bottom bar, is read (D-181).
 * Graphics run natively: Compose leaves out of TalkBack's path what the bars cover, by working out screen areas with
 * android.graphics.Region, and Robolectric's legacy graphics do no such sums (each area stays whole), which kept a list's
 * item past its end, under the bottom bar, on the path and sorted first (the D-169 known issue, not seen on a phone).
 */
abstract class TalkBackOrderTest(
    private val school: String, private val rtl: Boolean, private val fontScale: Float = 1f, private val railed: Boolean = false,
) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    @Test
    fun headingsAndOrderFollowThePage() {
        talkBackOn()

        val screens = data.personasOf(school).flatMap { p -> (listOf(Tab.More) + Module.entries.map { Tab.Feature(it) }).map { p to it } }
        var at by mutableStateOf(screens.first())
        compose.setContent {
            AsTheAppDoes(fontScale) {
                key(at) {
                    val (persona, tab) = at
                    StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = rtl) {
                        val model = remember {
                            val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                            ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                        }
                        Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = tab, language = LanguageChoice(null) {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (s in screens) {
            at = s
            compose.waitForIdle()
            val where = "${s.first.role}/${(s.second as? Tab.Feature)?.module ?: s.second}"
            val order = spokenOrder()
            check(order.size > 3) { "$where: TalkBack's order could not be read (${order.size} nodes)" }
            check((railNow != null) == railed) { "$where: a rail was ${if (railed) "expected" else "not expected"}" }
            problems += pageProblems(where, order)
            problems += titleProblems(where, order.filterNot(::inRail))
            problems += contextProblems(where, order.filterNot(::inRail))
            // A list composes only what is on screen: page down to its end and check each page the same way (the liaison's
            // review of D-168: controls further down were never checked).
            var page = 1
            while (page < MAX_PAGES && scrollDownOnePage()) {
                problems += pageProblems("$where (page ${++page})", spokenOrder())
            }
            // And back up: rows then sit under the top bar, half hidden by it (D-189).
            var up = 0
            while (up < MAX_PAGES && scrollOnePage(down = false)) {
                problems += pageProblems("$where (back up ${++up})", spokenOrder())
            }
        }
        problems += offTreeWithWords.map { "TalkBack is led to words outside the screen's tree: $it" }
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    /** The screen's title: a heading below the bars, and nothing below it read before it. */
    private fun titleProblems(where: String, order: List<Spoken>): List<String> {
        // The bars: the demo bar's last control is "End demo"; everything up to it belongs to the top and demo bars.
        val title = order.firstOrNull { it.heading && it.bounds.top >= barsBottom(order) } ?: return listOf("$where: no heading below the bars")
        return order.takeWhile { it !== title }.filter { it.bounds.top >= title.bounds.bottom }
            .map { "$where: \"${it.words}\" (below the title) is read before the title \"${title.words}\"" }
    }

    private val childNames = childNamePattern(data)

    /**
     * Money and children in context on the demo's screens (D-198, as D-192 on the real-mode ones): below the bars and
     * before the screen's title, TalkBack reads no amount and no child's or pupil's name.
     */
    private fun contextProblems(where: String, order: List<Spoken>): List<String> {
        val bars = barsBottom(order)
        val title = order.firstOrNull { it.heading && it.bounds.top >= bars } ?: return emptyList()
        return order.takeWhile { it !== title }.filter { it.bounds.top >= bars }
            .filter { RealScreensTalkBackOrderTest.AMOUNT.containsMatchIn(it.words) || childNames.containsMatchIn(it.words) }
            .map { "$where: \"${it.words}\" (an amount or a child's name) is read before the screen's title \"${title.words}\"" }
    }

    /** The navigation rail's area, when the window is wider than tall (D-164); null with a bottom bar. */
    private fun rail(): Rect? = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup), useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.boundsInRoot }.firstOrNull { it.height > it.width * 2 }
        ?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }

    private var railNow: Rect? = null

    private fun inRail(s: Spoken) = railNow?.contains(s.bounds.centerX(), s.bounds.centerY()) == true

    /** What every page of a screen must hold: headings on TalkBack's path, no silent stop, and the page's order. Beside a
     * rail, the rail is read as one block, top to bottom, before the screen (D-164); the screen's order is then checked
     * on its own. */
    private fun pageProblems(where: String, all: List<Spoken>): List<String> {
        val problems = mutableListOf<String>()
        val railStops = all.filter(::inRail)
        if (railStops.isNotEmpty()) {
            val at = all.indices.filter { inRail(all[it]) }
            if (at.last() - at.first() + 1 != at.size) problems += "$where: the rail is not read as one block"
            // Only the top and demo bars come before the rail.
            all.take(at.first()).filter { it.bounds.top >= barsBottom(all) }
                .forEach { problems += "$where: \"${it.words}\" on the screen is read before the rail" }
            railStops.zipWithNext().forEach { (a, b) -> if (b.bounds.top < a.bounds.top) problems += "$where: rail \"${b.words}\" is read after \"${a.words}\"" }
        }
        val order = all.filterNot(::inRail)
        headingsOffTheWay.forEach { problems += "$where: a heading TalkBack cannot land on ($it)" }
        problems += orderProblems(where, order, rtl)
        return problems
    }

    /** Scrolls the screen's main list (the tallest that scrolls up and down) one page down; false at its end. */
    private fun scrollDownOnePage(): Boolean = scrollOnePage(down = true)

    /** Scrolls the screen's main list one page down or up; false when it is already at that end. */
    private fun scrollOnePage(down: Boolean): Boolean {
        val lists = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && !it.boundsInRoot.isEmpty }
        val list = lists.maxByOrNull { it.boundsInRoot.height } ?: return false
        val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
        if (if (down) range.value() >= range.maxValue() - 1f else range.value() <= 1f) return false
        compose.runOnIdle { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, list.boundsInRoot.height * PAGE * if (down) 1 else -1) }
        compose.waitForIdle()
        return true
    }

    /** The bottom of the top bar and demo bar: the lowest edge among the nodes TalkBack reads before the first heading
     * that sits under the demo bar's "End demo" control. */
    private fun barsBottom(order: List<Spoken>): Int {
        val end = order.indexOfFirst { it.words.contains(endDemo, ignoreCase = true) }
        return if (end < 0) 0 else order.take(end + 1).maxOf { it.bounds.bottom }
    }

    private val endDemo: String get() = compose.activity.resources.getString(R.string.demo_end)

    /** A dialog is a window of its own, with its own root: its title first, then its answers in the reading direction.
     * Material's Surface makes the dialog a traversal group, so it already follows the layout's direction; this keeps it so. */
    @Test
    fun aDialogReadsInTheLayoutDirection() {
        talkBackOn()
        compose.setContent {
            AsTheAppDoes(1f) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = rtl) {
                    StarAlertDialog({}, title = "Sign out?", confirmButton = { QuietButton("Sign out", {}) }, dismissButton = { QuietButton("Cancel", {}) })
                }
            }
        }
        compose.waitForIdle()
        val window = checkNotNull(ShadowDialog.getLatestDialog()).window!!.decorView
        val order = spokenOrder(window, root = 1)
        assertEquals(listOf("Sign out?", "Cancel", "Sign out"), order.map { it.words }, "TalkBack's order in the dialog")
        val (cancel, signOut) = order[1].bounds to order[2].bounds
        assertTrue(if (rtl) cancel.left > signOut.left else cancel.left < signOut.left, "Cancel comes first in the reading direction")
    }

    private var headingsOffTheWay: List<String> = emptyList()
    private val offTreeWithWords = mutableListOf<String>()

    /** TalkBack's order in the window [window] shows, whose semantics root is the [root]th of the test's roots. */
    private fun spokenOrder(window: View = compose.activity.window.decorView, root: Int = 0): List<Spoken> {
        railNow = if (root == 0) rail() else null
        val path = compose.talkBackPath(window, root)
        headingsOffTheWay = path.headingsOffTheWay
        // A link to a list item put aside for reuse (D-191) is followed; it must have nothing to read.
        offTreeWithWords += path.offTree.filter { it.words.isNotBlank() }.map { "\"${it.words}\" at ${it.bounds.toShortString()}" }
        return path.order
    }

    private companion object {
        const val MAX_PAGES = 40
        const val PAGE = 0.8f
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishTalkBackOrderTest : TalkBackOrderTest("river", rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicTalkBackOrderTest : TalkBackOrderTest("arabic", rtl = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextTalkBackOrderTest : TalkBackOrderTest("river", rtl = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextTalkBackOrderTest : TalkBackOrderTest("arabic", rtl = true, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishRailTalkBackOrderTest : TalkBackOrderTest("river", rtl = false, railed = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicRailTalkBackOrderTest : TalkBackOrderTest("arabic", rtl = true, railed = true)
