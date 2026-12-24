package com.starucation.app

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.starucation.app.screenshots.AsTheAppDoes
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
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The top bar is a surface (D-189), and a surface takes the touches on its area. Its own controls still answer, and a
 * tap on its empty part opens nothing (before, it fell through to the screen under it, where nothing could be pressed).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class TopBarTouchTest {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun string(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Test
    fun theBarsControlsAnswerAndItsEmptyPartOpensNothing() {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        var switched = 0
        compose.setContent {
            AsTheAppDoes(1f) {
                StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = false) {
                    val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                    val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), { switched++ }, {}) }, settings = null,
                        initialTab = Tab.Feature(Module.TODAY), language = LanguageChoice(null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val greeting = hasText(string(R.string.home_greeting_morning).substringBefore("%").trim(), substring = true)
        compose.onNode(greeting).assertExists()

        // The empty part of the bar: between the end of the school name and the first tool button, on the name's row.
        val name = compose.onNode(hasText(data.school(persona.schoolId).name, substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val bell = compose.onNode(hasContentDescription(string(R.string.cd_notifications), substring = true)).fetchSemanticsNode().boundsInRoot
        check(bell.left > name.right + 8f) { "no empty part of the bar between the name and the buttons" }
        compose.onRoot().performTouchInput { click(Offset((name.right + bell.left) / 2f, name.center.y)) }
        compose.waitForIdle()
        compose.onNode(greeting).assertExists() // still on Today: nothing opened

        // The demo bar's control and the bell still answer.
        compose.onNode(hasText(string(R.string.demo_switch_role))).performClick()
        compose.waitForIdle()
        check(switched == 1) { "Switch role did not answer" }
        compose.onNode(hasContentDescription(string(R.string.cd_notifications), substring = true)).performClick()
        compose.waitForIdle()
        compose.onNode(greeting).assertDoesNotExist() // Notifications opened
    }
}
