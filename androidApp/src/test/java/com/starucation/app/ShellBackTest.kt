package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasClickAction
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.HOME_TILE_TAG
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.ShellNav
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rules of the shell's back stack, without the screen. */
class ShellNavTest {
    private val today = ShellNav.TODAY
    private val calendar = Tab.Feature(Module.CALENDAR)
    private val forms = Tab.Feature(Module.FORMS)
    private val concern = Tab.Feature(Module.SAFEGUARDING_RAISE)

    @Test fun startsOnTodayAndCannotGoBack() {
        assertEquals(listOf(today), ShellNav.HOME.stack)
        assertFalse(ShellNav.HOME.canGoBack)
        assertEquals(ShellNav.HOME, ShellNav.HOME.back())
    }

    @Test fun aTileReturnsToToday() {
        val nav = ShellNav.HOME.open(calendar)
        assertEquals(calendar, nav.current)
        assertTrue(nav.canGoBack)
        assertEquals(ShellNav.HOME, nav.back())
    }

    @Test fun aMoreRowReturnsToMoreThenToday() {
        val nav = ShellNav.HOME.open(Tab.More, fromBottomBar = true).open(forms)
        assertEquals(listOf(today, Tab.More, forms), nav.stack)
        assertEquals(Tab.More, nav.back().current)
        assertEquals(ShellNav.HOME, nav.back().back())
    }

    @Test fun aBottomBarTabStartsAgainFromToday() {
        val nav = ShellNav.HOME.open(Tab.More, fromBottomBar = true).open(forms).open(calendar, fromBottomBar = true)
        assertEquals(listOf(today, calendar), nav.stack)
    }

    @Test fun openingAScreenAlreadyInTheStackGoesBackToItWithoutALoop() {
        val nav = ShellNav.HOME.open(Tab.More, fromBottomBar = true).open(Tab.Language).open(Tab.More)
        assertEquals(listOf(today, Tab.More), nav.stack)
    }

    @Test fun reopeningTheSameScreenChangesNothing() {
        val nav = ShellNav.HOME.open(calendar)
        assertEquals(nav, nav.open(calendar))
        assertEquals(nav, nav.open(calendar, fromBottomBar = true))
    }

    @Test fun languageStartsUnderMore() {
        assertEquals(listOf(ShellNav.TODAY, Tab.More, Tab.Language), ShellNav.startingAt(Tab.Language).stack)
        assertEquals(listOf(ShellNav.TODAY, Tab.More), ShellNav.startingAt(Tab.Language).back().stack)
    }

    @Test fun todayClearsTheStack() {
        assertEquals(ShellNav.HOME, ShellNav.HOME.open(Tab.More).open(forms).open(today))
    }

    @Test fun theConcernScreenIsNeverRestored() {
        val nav = ShellNav.HOME.open(Tab.More).open(concern)
        assertEquals(listOf(today, Tab.More), nav.restorable().stack)
        assertEquals(listOf(today, Tab.More), ShellNav.of(nav.stack).stack)
    }

    @Test fun aSavedStackIsRebuiltByTheSameRules() {
        assertEquals(listOf(today, Tab.More, forms), ShellNav.of(listOf(today, Tab.More, forms)).stack)
        assertEquals(listOf(today, calendar), ShellNav.of(listOf(today, today, calendar)).stack)
        assertEquals(ShellNav.HOME, ShellNav.of(emptyList()))
    }
}

/** The system Back walks back through the app's screens and leaves the app only from Today (owner device test). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class ShellBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private val isHomeTile = SemanticsMatcher("home tile") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(HOME_TILE_TAG) == true }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** True when the app still handles Back itself; false means the system Back would now leave the app. */
    private fun appHandlesBack(): Boolean {
        var handles = false
        compose.runOnUiThread { handles = compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() }
        return handles
    }

    private fun tilesShown() = compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes().size

    /**
     * True on Today: its bottom-bar item is the selected one. Tiles are not a sign of it, because Today's list starts
     * at the top again and composes its tiles only once scrolled to.
     */
    private fun onToday() = compose.onAllNodes(
        hasText(text(R.string.module_today)) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
    ).fetchSemanticsNodes().isNotEmpty()

    private fun scrollTodayTo(matcher: SemanticsMatcher) {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(matcher)
        compose.waitForIdle()
    }

    private fun showShell(initialTab: Tab = ShellNav.TODAY, focus: String? = null) {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                val model = remember { ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}) }
                Shell(
                    model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                    language = LanguageChoice(null) {}, initialTab = initialTab, initialFocus = focus,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun backFromATileReturnsToTodayAndOnlyTodayLeavesTheApp() {
        showShell()
        assertTrue(onToday())
        assertFalse(appHandlesBack(), "on Today the system Back leaves the app")
        scrollTodayTo(isHomeTile)
        val tags = compose.onAllNodes(isHomeTile, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }
        assertTrue(tags.size >= 2, "the guardian demo has tiles")
        // Every tile: open it, then the system Back brings Today back instead of closing the app.
        tags.forEach { tag ->
            scrollTodayTo(hasTestTag(tag))
            compose.onNode(hasTestTag(tag), useUnmergedTree = true).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(0, tilesShown(), "$tag opened its screen")
            assertFalse(onToday(), "$tag: left Today")
            assertTrue(appHandlesBack(), "$tag: the app handles Back")
            pressBack()
            assertTrue(onToday(), "$tag: Back returned to Today")
            assertFalse(appHandlesBack(), "$tag: back on Today, the system Back leaves the app")
        }
    }

    @Test
    fun backFromLanguageReturnsToMoreThenToday() {
        showShell()
        compose.onAllNodes(hasText(text(R.string.nav_more))).onFirst().performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasText(text(R.string.settings_language)) and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        assertTrue(appHandlesBack())
        pressBack()
        // One step back: More, not Today, and Back is still the app's.
        assertFalse(onToday(), "back on More, not Today")
        assertTrue(compose.onAllNodes(hasText(text(R.string.settings_language)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        assertTrue(appHandlesBack())
        pressBack()
        assertTrue(onToday(), "back on Today")
        assertFalse(appHandlesBack())
    }

    @Test
    fun aScreensOwnBackComesBeforeTheShells() {
        // A form opened from a Today line: the first Back closes the form, the next one returns to Today.
        showShell(Tab.Feature(Module.FORMS), focus = "demo-form-trip-slip")
        val pageBack = hasText(text(R.string.cd_back)) and hasClickAction()
        assertTrue(compose.onAllNodes(pageBack).fetchSemanticsNodes().isNotEmpty(), "the form's page is open")
        pressBack()
        assertTrue(compose.onAllNodes(pageBack).fetchSemanticsNodes().isEmpty(), "Back closed the form first")
        assertFalse(onToday(), "still on Forms, not Today")
        assertTrue(appHandlesBack())
        pressBack()
        assertTrue(onToday(), "then back on Today")
        assertFalse(appHandlesBack())
    }

    @Test
    fun aScreenBackReturnsToDoesNotReopenTheItemItOpenedBefore() {
        // Forms opened on a form, the form closed, then Notifications from the top bar: Back shows the list, not the
        // form again.
        showShell(Tab.Feature(Module.FORMS), focus = "demo-form-trip-slip")
        val pageBack = hasText(text(R.string.cd_back)) and hasClickAction()
        pressBack()
        compose.onAllNodes(hasContentDescription(text(R.string.cd_notifications), substring = true)).onFirst().performClick()
        compose.waitForIdle()
        pressBack()
        assertFalse(onToday(), "Back from Notifications did not reach Today")
        assertTrue(compose.onAllNodes(pageBack).fetchSemanticsNodes().isEmpty(), "the closed form stayed closed")
        assertTrue(appHandlesBack())
    }

    @Test
    fun aNotificationOpensTheScreenItsRouteNamesAndBackReturnsToTheList() {
        // Every demo notification is an announcement, routed to Announcements (contract step 1.1). A read one still opens.
        showShell(Tab.Feature(Module.NOTIFICATIONS))
        val announcementsTitle = hasText(text(R.string.module_announcements)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        compose.onAllNodes(hasText("Library hours") and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(announcementsTitle).fetchSemanticsNodes().isNotEmpty(), "the route opened Announcements")
        pressBack()
        assertTrue(compose.onAllNodes(hasText(text(R.string.module_notifications))).fetchSemanticsNodes().isNotEmpty(), "Back shows the list")
        assertTrue(compose.onAllNodes(announcementsTitle).fetchSemanticsNodes().isEmpty(), "and Announcements is closed")
    }

    @Test
    fun aFormScreenFollowsTheSystemBackOnlyWhenItHasABackButton() {
        var backs by mutableIntStateOf(0)
        var withBack by mutableStateOf(true)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, dark = false) {
                FormScreen("Title", onBack = if (withBack) ({ backs++ }) else null) { Text("Body") }
            }
        }
        compose.waitForIdle()
        assertTrue(appHandlesBack())
        pressBack()
        assertEquals(1, backs)
        withBack = false
        compose.waitForIdle()
        assertFalse(appHandlesBack(), "no Back button: the system Back is left to the activity")
    }
}
