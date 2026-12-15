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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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
import kotlin.test.fail

/** Diagnostic only (record ref, never merged): frame-by-frame bounds of the opened tile and its screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class TileDiagTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }
    private fun tag(n: androidx.compose.ui.semantics.SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag)
    private val isHomeTile = SemanticsMatcher("home tile") { tag(it)?.startsWith(HOME_TILE_TAG) == true }
    private val isBottomItem = SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

    @Test
    fun diag() {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {}) }
                Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, language = LanguageChoice(null) {})
            }
        }
        compose.waitForIdle()
        val out = StringBuilder()
        val list = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        list.performScrollToNode(isHomeTile)
        compose.waitForIdle()
        val tiles = compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes()
        val opened = tag(tiles[0])!!
        val neighbour = tag(tiles[1])!!
        out.append("root=").append(compose.onRoot().fetchSemanticsNode().boundsInRoot).append(" opened=").append(opened).append('\n')
        fun b(t: String) = compose.onAllNodes(SemanticsMatcher("t") { tag(it) == t }, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        compose.mainClock.autoAdvance = false
        compose.onAllNodes(SemanticsMatcher("t") { tag(it) == opened }, useUnmergedTree = true).onFirst().performClick()
        repeat(24) { f ->
            compose.mainClock.advanceTimeByFrame()
            out.append("open f").append(f).append(" tile=").append(b(opened)).append('\n')
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        try {
        val today = RuntimeEnvironment.getApplication().getString(R.string.module_today)
        for (dy in listOf(-250f, 250f)) {
            compose.mainClock.autoAdvance = false
            compose.onAllNodes(hasText(today) and isBottomItem).onFirst().performClick()
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            val t0 = compose.mainClock.currentTime
            list.performTouchInput { swipe(center, center.copy(y = center.y + dy), 150) }
            out.append("swipe dy=").append(dy).append(" clock advanced ").append(compose.mainClock.currentTime - t0).append('\n')
            repeat(40) { f ->
                compose.mainClock.advanceTimeByFrame()
                val a = b(opened).map { it.top }; val n = b(neighbour).map { it.top }
                out.append("ret f").append(f).append(" tile=").append(a).append(" nb=").append(n).append('\n')
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            out.append("idle tile=").append(b(opened)).append(" nb=").append(b(neighbour)).append('\n')
            if (dy < 0f) {
                list.performScrollToNode(SemanticsMatcher("t") { tag(it) == opened })
                compose.waitForIdle()
                compose.onAllNodes(SemanticsMatcher("t") { tag(it) == opened }, useUnmergedTree = true).onFirst().performClick()
                compose.waitForIdle()
            }
        }
        } catch (e: Throwable) { out.append("ERR ").append(e.message).append('\n') }
        fail("DIAG\n$out")
    }
}
