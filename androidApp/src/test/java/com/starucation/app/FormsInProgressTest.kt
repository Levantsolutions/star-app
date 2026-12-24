package com.starucation.app

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Forms in progress and the system ending the app (D-173): what a person types (a note, a reason, a message, a
 * concern, a claim, a password) lives in memory only and is gone if the system ends the app in the background; none
 * of it goes into saved screen state, which the system can write to disk. The tab may be kept (D-139).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class FormsInProgressTest {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    /** Every screen of every role: each field on it gets typed into, then the saved state must not hold the words. */
    @Test
    fun typedWordsNeverReachSavedState() {
        val screens = data.personasOf("river").flatMap { p -> (listOf(Tab.More) + Module.entries.map { Tab.Feature(it) }).map { p to it } }
        var at by mutableStateOf(screens.first())
        var round by mutableStateOf(0)
        var registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        compose.setContent {
            key(at, round) {
                val (persona, tab) = at
                StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = false) {
                    CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                        val model = remember {
                            val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                            ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                        }
                        Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = tab, language = LanguageChoice(null) {})
                    }
                }
            }
        }
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        // The buttons that open a form on a screen (a new claim, a notice, a message): pressed in turn, so each form's
        // fields are typed into too, not only those a screen shows at once.
        // A notice is written on the child page, which opens from Today's child card.
        val openers = listOf(
            listOf(R.string.expenses_new), listOf(R.string.inbox_new),
            listOf(R.string.family_open_page, R.string.notices_write_absence),
            listOf(R.string.family_open_page, R.string.notices_write_pickup),
        ).map { path -> path.map(app::getString) }
        var typedInto = 0
        val formsOpened = mutableSetOf<String>()
        val leaks = mutableListOf<String>()
        fun typeAndCheck(where: String) {
            val fields = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText), useUnmergedTree = true)
            for (i in 0 until fields.fetchSemanticsNodes().size) {
                // Scrolled to first: a form's lower fields are composed but off screen.
                runCatching { fields[i].performScrollTo() }
                runCatching { fields[i].performTextInput(" $MARKER$i") }.onSuccess { typedInto++ }
            }
            compose.waitForIdle()
            val saved = compose.runOnIdle { registry.performSave().toString() }
            if (MARKER in saved) leaks += "$where: typed words in saved state: ${saved.take(200)}"
        }
        for (s in screens) {
            val where = "${s.first.role}/${(s.second as? Tab.Feature)?.module ?: s.second}"
            // More's only field, its search box, is the one kept in saved state (KNOWN: it finds modules by name).
            if (s.second == Tab.More) continue
            for (opener in listOf<List<String>?>(null) + openers) {
                registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
                at = s
                round++
                compose.waitForIdle()
                if (opener != null && !opener.all(::open)) continue
                if (opener != null) formsOpened += "$where: ${opener.joinToString(" > ")}"
                typeAndCheck(if (opener == null) where else "$where > ${opener.joinToString(" > ")}")
            }
        }
        assertTrue(formsOpened.size >= MIN_FORMS, "the sweep opened ${formsOpened.size} forms; expected at least $MIN_FORMS")
        assertTrue(typedInto >= MIN_FIELDS, "the sweep typed into $typedInto fields; expected at least $MIN_FIELDS")
        assertTrue(leaks.isEmpty(), leaks.joinToString("\n"))
    }

    /** Presses the button that opens a form, if this screen has it. */
    private fun open(label: String): Boolean {
        // A list composes only what is on screen: scroll it to the button first (the guardian's notices sit lower on Today).
        runCatching { compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(label)) }
        compose.waitForIdle()
        val button = compose.onAllNodes(hasText(label) and hasClickAction())
        if (button.fetchSemanticsNodes().isEmpty()) return false
        runCatching { button[0].performScrollTo() }
        button[0].performClick()
        compose.waitForIdle()
        return true
    }

    /**
     * Every rememberSaveable in the app's screens, and what it holds. A new one must be added here with what it keeps,
     * so a form's text cannot start going into saved state unnoticed.
     */
    @Test
    fun everySavedValueIsKnown() {
        val root = listOf(File("src/main/java"), File("androidApp/src/main/java")).first { it.exists() }
        val found = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { "rememberSaveable" in it && !it.trimStart().startsWith("import") && !it.trimStart().startsWith("*") }
                .map { "${f.name}: ${Regex("""var (\w+) by rememberSaveable""").find(it)?.groupValues?.get(1) ?: it.trim()}" }
        }.toSortedSet()
        assertEquals(KNOWN.keys.toSortedSet(), found, "rememberSaveable in the app changed: add each new one to KNOWN with what it holds")
        KNOWN.forEach { (k, v) -> assertFalse(v.isBlank(), "$k needs a description") }
    }

    private companion object {
        const val MARKER = "zqxMarker"
        const val MIN_FIELDS = 20
        const val MIN_FORMS = 11
        val KNOWN = mapOf(
            "Onboarding.kt: show" to "whether the password is shown: a yes or no, never the password",
            "Onboarding.kt: recovery" to "whether the sign-in asks for a recovery code instead: a yes or no",
            "AccountSetup.kt: show" to "whether the new password is shown: a yes or no",
            "Account.kt: show" to "whether the password is shown: a yes or no",
            "Shell.kt: nav" to "the open tab and the way back (module names, D-139), never an item or a child",
            "Shell.kt: appearanceOpen" to "whether the Appearance sheet is open",
            "Shell.kt: query" to "the More search words (module names), not personal",
            "Home.kt: showAll" to "whether Today shows all its lines",
            "Demo.kt: wasReset" to "whether the demo was just reset",
        )
    }
}
