package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StarDropdownMenu
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.app.screenshots.ShotMemory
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
 * The kit's windows opened over the real Shell with its navigation rail drawn (D-196). D-190 ran
 * WindowsFollowDisplaySizeTest side-on but over a bare screen; here the demo's Shell is drawn side-on, the rail is
 * checked to be there, and a dialog, a sheet and a menu are opened from inside it. Each window is drawn with the
 * Shell's density, display size and text size, at Default and at Extra large; and the rail stays on the screen
 * behind: TalkBack's path in the window holds none of the rail's entries. English and Arabic, at 100% and 200% text.
 */
abstract class WindowsBesideTheRailTest(private val school: String, private val fontScale: Float = 1f) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Drawn { var density = 0f; var fontScale = 0f }

    private val onScreen = Drawn()
    private val inWindow = Drawn()

    @Composable
    private fun Seen(into: Drawn) {
        val d = LocalDensity.current
        into.density = d.density
        into.fontScale = d.fontScale
    }

    @Test fun aDialog() = opens(WINDOW_TITLE) { StarAlertDialog({}, title = WINDOW_TITLE, confirmButton = { QuietButton("OK", {}); Seen(inWindow) }) }

    @Test fun aSheet() = opens(WINDOW_TITLE, isDialogWindow = true) { StarBottomSheet({}) { Text(WINDOW_TITLE); Seen(inWindow) } }

    // Two entries, as a real menu has: Compose links TalkBack's order only between two stops or more.
    @Test fun aMenu() = opens(WINDOW_TITLE, isDialogWindow = false) { Box { StarDropdownMenu(expanded = true, onDismissRequest = {}) { Text(WINDOW_TITLE); Text("Second"); Seen(inWindow) } } }

    private fun opens(words: String, isDialogWindow: Boolean = true, window: @Composable () -> Unit) {
        talkBackOn()
        val persona = data.personasOf(school).first()
        var size by mutableStateOf(DisplaySize.DEFAULT)
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = school == "arabic", displaySize = size) {
                    val model = remember {
                        val source = DemoSource(data, DemoProgress(ShotMemory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                    }
                    Seen(onScreen)
                    Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = Tab.Feature(Module.TODAY), language = LanguageChoice(null) {})
                    window()
                }
            }
        }
        compose.waitForIdle()
        val rail = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup), useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull { it.boundsInRoot.height > it.boundsInRoot.width * 2 }
        assertTrue(rail != null, "the Shell shows its rail beside the screen")
        val railBox = rail.boundsInRoot
        val railWords = compose.onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes()
            .filter { it.id != rail.id && railBox.contains(it.boundsInRoot.center) }
            .map { spokenWords(it) }.filter { it.isNotBlank() }.distinct()
        assertTrue(railWords.isNotEmpty(), "the rail's entries have words")
        for (at in listOf("Default", "Extra large")) {
            if (at != "Default") { size = DisplaySize.EXTRA_LARGE; compose.waitForIdle() }
            assertEquals(fontScale, onScreen.fontScale, 0.001f, "the Shell is drawn at the chosen text size ($at)")
            assertEquals(onScreen.fontScale, inWindow.fontScale, 0.001f, "the window keeps the Shell's text size ($at)")
            assertEquals(onScreen.density, inWindow.density, 0.001f, "the window keeps the Shell's density, display size included ($at)")
        }
        // The window's own tree, as TalkBack reads it: the window's words, and none of the rail behind it.
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, roots.size, "the Shell and one window")
        val windowView = if (isDialogWindow) checkNotNull(ShadowDialog.getLatestDialog()).window!!.decorView else popupView()
        val path = compose.talkBackPath(windowView, root = 1)
        val said = path.order.map { it.words }
        assertTrue(said.any { it.contains(words) }, "the window is read: $said")
        val railInWindow = said.filter { w -> railWords.any { it == w } }
        assertTrue(railInWindow.isEmpty(), "the rail is not read inside the window: $railInWindow")
    }

    /** The menu's popup window: the newest root view that is not the activity's own (hidden WindowManagerGlobal API). */
    private fun popupView(): android.view.View {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val wm = global.getMethod("getInstance").invoke(null)
        val names = global.getMethod("getViewRootNames").invoke(wm) as Array<*>
        val views = names.map { global.getMethod("getRootView", String::class.java).invoke(wm, it) as android.view.View }
        return views.last { it !== compose.activity.window.decorView }
    }

    private companion object {
        const val WINDOW_TITLE = "In the window"
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishWindowsBesideTheRailTest : WindowsBesideTheRailTest("river")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicWindowsBesideTheRailTest : WindowsBesideTheRailTest("arabic")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishLargeTextWindowsBesideTheRailTest : WindowsBesideTheRailTest("river", fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicLargeTextWindowsBesideTheRailTest : WindowsBesideTheRailTest("arabic", fontScale = 2f)
