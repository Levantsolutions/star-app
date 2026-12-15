package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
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

    @Test
    fun theLastOpenedTileScrollsWithItsRow() {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {}) }
                Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, language = LanguageChoice(null) {})
            }
        }
        compose.waitForIdle()
        val list = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        list.performScrollToNode(isHomeTile)
        assertTrue(tiles().fetchSemanticsNodes().size >= 2, "the guardian demo has tiles")
        assertEquals(top(0), top(1), "the first two tiles share a row")

        // Open the first tile, then come back to Today from the bottom bar.
        tiles()[0].performScrollTo().performClick()
        compose.waitForIdle()
        val today = RuntimeEnvironment.getApplication().getString(R.string.module_today)
        compose.onAllNodes(hasText(today) and isBottomItem).onFirst().performClick()
        compose.waitForIdle()
        // Today starts at the top again and composes its tiles only once scrolled to.
        list.performScrollToNode(isHomeTile)
        compose.waitForIdle()

        // Scroll Today down and up, frame by frame: the opened tile never leaves its row. A frame where the row is
        // scrolled out of the list has nothing to compare.
        compose.mainClock.autoAdvance = false
        var compared = 0
        listOf(true, false).forEach { up ->
            list.performTouchInput { if (up) swipeUp() else swipeDown() }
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
}
