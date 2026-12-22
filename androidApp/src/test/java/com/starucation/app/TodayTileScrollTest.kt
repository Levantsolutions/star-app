package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.starucation.app.ui.components.TILE_BOUNDS_MS
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.HOME_TILE_TAG
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner device test: after a tile was opened and Today came back, scrolling Today moved that one tile up and down on
 * its own. A tile must move exactly with its row neighbour while the list scrolls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class TodayTileScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private val isHomeTile = SemanticsMatcher("home tile") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(HOME_TILE_TAG) == true }
    private val isBottomItem = SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

    private fun tiles() = compose.onAllNodes(isHomeTile, useUnmergedTree = true)
    private fun top(i: Int) = tiles()[i].fetchSemanticsNode().boundsInRoot.top

    private fun start() {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}) }
                Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, language = LanguageChoice(null) {})
            }
        }
        compose.waitForIdle()
        list().performScrollToNode(isHomeTile)
        compose.waitForIdle()
        assertTrue(tiles().fetchSemanticsNodes().size >= 2, "the guardian demo has tiles")
        assertEquals(top(0), top(1), "the first two tiles share a row")
    }

    private fun list() = compose.onAllNodes(hasScrollToNodeAction()).onFirst()

    private fun backToToday() {
        val today = RuntimeEnvironment.getApplication().getString(R.string.module_today)
        compose.onAllNodes(hasText(today) and isBottomItem).onFirst().performClick()
    }

    @Test
    fun todayKeepsItsPlaceWhileATileIsOpen() {
        start()
        // Scroll a known amount further, so a Today rebuilt at the top would show the tiles elsewhere (or not at all).
        val first = top(0)
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, NUDGE_PX) }
        compose.waitForIdle()
        assertTrue(top(0) < first, "Today scrolled before the tile was opened")
        val before = tiles()[0].fetchSemanticsNode().boundsInRoot
        tiles()[0].performClick()
        compose.waitForIdle()
        backToToday()
        compose.waitForIdle()
        // Today comes back where it was left, so the opened tile is on screen to shrink back into. Before, Today came
        // back at the top and the tile was composed only when scrolled to, mid-return (owner device test of dev.10).
        assertTrue(tiles().fetchSemanticsNodes().size >= 2, "the tiles are on screen on coming back")
        assertEquals(before, tiles()[0].fetchSemanticsNode().boundsInRoot, "the opened tile is back in its place")
    }

    @Test
    fun aTileGrowsIntoItsScreen() {
        start()
        val rest = tiles()[0].fetchSemanticsNode().boundsInRoot
        val full = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        tiles()[0].performClick()
        repeat(GROW_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        // Part way through, the opening screen is wider than the tile and narrower than the window: it grows, it
        // does not jump.
        val mid = tiles()[0].fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = true
        assertTrue(mid.width > rest.width + GROWN_PX && mid.width < full.width - GROWN_PX, "mid-way width ${mid.width}, tile ${rest.width}")
    }

    @Test
    fun goingBackMidOpenLeavesTheTileInPlace() {
        start()
        val rest = tiles()[0].fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        tiles()[0].performClick()
        repeat(MID_OPEN_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        backToToday()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        // Back pressed while the screen is still growing: the screen shrinks back and the tile ends in its place.
        assertTrue(tiles().fetchSemanticsNodes().size >= 2, "the tiles are on screen after an interrupted open")
        assertEquals(rest, tiles()[0].fetchSemanticsNode().boundsInRoot, "the tile is back in its place")
    }

    @Test
    fun theLastOpenedTileScrollsWithItsRow() {
        start()
        tiles()[0].performClick()
        compose.waitForIdle()
        // Come back and scroll as soon as the screens have changed, as a person does: a tile still flying back, or
        // composed mid-return, would leave its row.
        compose.mainClock.autoAdvance = false
        backToToday()
        repeat(TILE_BOUNDS_MS / FRAME_MS + 2) { compose.mainClock.advanceTimeByFrame() }

        // Scroll Today down and up, frame by frame: the opened tile never leaves its row. A frame where the row is
        // scrolled out of the list has nothing to compare.
        var compared = 0
        listOf(true, false).forEach { up ->
            list().performTouchInput { if (up) swipeUp() else swipeDown() }
            repeat(40) {
                compose.mainClock.advanceTimeByFrame()
                val shown = tiles().fetchSemanticsNodes()
                if (shown.size >= 2) {
                    assertEquals(shown[1].boundsInRoot.top, shown[0].boundsInRoot.top, "frame $it: the opened tile moved apart from its row")
                    compared++
                }
            }
        }
        compose.mainClock.autoAdvance = true
        assertTrue(compared > 10, "the row was on screen while Today scrolled")
    }

    private companion object {
        const val GROW_FRAMES = 9
        const val MID_OPEN_FRAMES = 5
        const val GROWN_PX = 20f
        const val NUDGE_PX = 300f
        const val FRAME_MS = 16
    }
}
