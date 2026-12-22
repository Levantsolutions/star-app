package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.ShellNav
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-139 (MASVS-GAP-18): saved screen state can be written to disk when the system stops the app, so the item a screen
 * was opened on and the child whose page is open stay out of it. The tab (a module name) may be kept.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class ShellSavedStateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    private val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun savedText(): String = compose.runOnIdle { registry.performSave().toString() }

    private fun showShell(initialTab: Tab = ShellNav.TODAY, focus: String? = null) {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}) }
                    Shell(
                        model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                        language = LanguageChoice(null) {}, initialTab = initialTab, initialFocus = focus,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun theItemAScreenOpensOnIsNotSaved() {
        val formId = data.forms.first().id
        showShell(Tab.Feature(Module.FORMS), focus = formId)
        val saved = savedText()
        assertTrue(saved.length > 2, "the registry works: the shell saves its tab")
        assertFalse(formId in saved, "the item id must not be saved")
    }

    @Test
    fun theOpenChildIsNotSaved() {
        showShell()
        val open = RuntimeEnvironment.getApplication().getString(R.string.family_open_page)
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(open))
        compose.onAllNodes(hasText(open)).onFirst().performScrollTo().performClick()
        compose.waitForIdle()
        val pane = RuntimeEnvironment.getApplication().getString(R.string.pane_child_page)
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.PaneTitle, pane,
        )).fetchSemanticsNodes().isNotEmpty(), "the child page is open")
        val saved = savedText()
        data.children.forEach { assertFalse(it.id in saved, "a child's id must not be saved") }
    }
}
