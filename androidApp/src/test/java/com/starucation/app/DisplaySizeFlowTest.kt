package com.starucation.app

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import com.starucation.app.ui.displaySizeKey
import com.starucation.app.ui.rememberDisplaySize
import com.starucation.app.ui.screens.APPEARANCE_PREVIEW_TAG
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.HOME_TILE_TAG
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoPersona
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

/**
 * Display size, the way a person uses it (owner report on 0.1.0-dev.8: "it does not change anything"): open Appearance
 * from the top bar, pick Large then Extra large. The pick moves, a home tile and the sheet's preview grow each time,
 * and the choice is still there after the sheet closes and the activity is made again (kept under the hashed key).
 */
abstract class DisplaySizeFlowTest(private val lang: String, private val role: Role) {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val school = if (lang == "ar") "arabic" else "river"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }
    private val persona: DemoPersona by lazy { data.personasOf(school).first { it.role == role } }
    private val key by lazy { displaySizeKey("demo:" + persona.id) }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    /** What MainActivity draws for a demo person: their kept display size, the theme over it, and the shell. */
    @Composable
    private fun App() {
        val context = LocalContext.current
        val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
        val (size, onSize) = rememberDisplaySize(prefs, key)
        AsTheApp {
            StarTheme(StarThemeName.CLASSIC, familyFace = role.usesFamilyFace, arabic = lang == "ar", displaySize = size, dark = false) {
                val model = remember {
                    val source = DemoSource(
                        data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
                        nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
                    )
                    ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                }
                Shell(
                    model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(role), {}, {}) }, settings = null,
                    displaySize = size, onDisplaySize = onSize, language = LanguageChoice(null) {},
                )
            }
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

    private fun text(id: Int) = compose.activity.getString(id)

    private val homeTile = SemanticsMatcher("a home tile") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(HOME_TILE_TAG) == true }

    /** Heights in pixels: the same on every screen whatever density the test node reports. */
    private fun tileHeight() = compose.onAllNodes(homeTile).onFirst().fetchSemanticsNode().size.height
    private fun previewHeight() = compose.onNodeWithTag(APPEARANCE_PREVIEW_TAG).fetchSemanticsNode().size.height

    private fun pick(id: Int) {
        compose.onNodeWithText(text(id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(id)).assertIsSelected()
    }

    @Test
    fun displaySizeGrowsHomeAndSheetAndIsKept() {
        compose.setContent { App() }
        compose.waitForIdle()
        val tileDefault = tileHeight()

        compose.onNodeWithContentDescription(text(R.string.appearance)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.display_default)).assertIsSelected()
        val previewDefault = previewHeight()

        pick(R.string.display_large)
        compose.onNodeWithText(text(R.string.display_default)).assertIsNotSelected()
        val tileLarge = tileHeight()
        val previewLarge = previewHeight()
        assertTrue("$lang $role: home tile grows at Large ($tileDefault -> $tileLarge px)", tileLarge > tileDefault)
        assertTrue("$lang $role: sheet preview grows at Large ($previewDefault -> $previewLarge px)", previewLarge > previewDefault)

        pick(R.string.display_extra_large)
        compose.onNodeWithText(text(R.string.display_large)).assertIsNotSelected()
        val tileXl = tileHeight()
        val previewXl = previewHeight()
        assertTrue("$lang $role: home tile grows at Extra large ($tileLarge -> $tileXl px)", tileXl > tileLarge)
        assertTrue("$lang $role: sheet preview grows at Extra large ($previewLarge -> $previewXl px)", previewXl > previewLarge)

        // Close the sheet: the choice stays.
        Espresso.pressBack()
        compose.waitForIdle()
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, APPEARANCE_PREVIEW_TAG)).assertCountEquals(0)
        assertEquals("$lang $role: home tile after closing the sheet", tileXl, tileHeight())

        // Kept on this phone under the person's hashed key, with no id in the clear.
        val prefs = compose.activity.getSharedPreferences("ui", Context.MODE_PRIVATE)
        assertEquals("EXTRA_LARGE", prefs.getString(key, null))
        assertTrue("no person id in the kept keys", prefs.all.keys.none { persona.id in it })

        // The activity is made again (rotation, language, process): the choice is read back.
        compose.activityRule.scenario.recreate()
        compose.runOnUiThread { compose.activity.setContent { App() } }
        compose.waitForIdle()
        assertEquals("$lang $role: home tile after the activity is made again", tileXl, tileHeight())
        compose.onNodeWithContentDescription(text(R.string.appearance)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.display_extra_large)).assertIsSelected()
        assertEquals("$lang $role: sheet preview after the activity is made again", previewXl, previewHeight())
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishStudentDisplaySizeFlowTest : DisplaySizeFlowTest("en", Role.STUDENT)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishPrincipalDisplaySizeFlowTest : DisplaySizeFlowTest("en", Role.PRINCIPAL)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicStudentDisplaySizeFlowTest : DisplaySizeFlowTest("ar", Role.STUDENT)
