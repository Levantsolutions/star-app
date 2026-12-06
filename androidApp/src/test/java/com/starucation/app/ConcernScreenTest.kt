package com.starucation.app

import com.starucation.app.ui.components.NoCopyConnection
import android.view.inputmethod.InputConnection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.OutlinedTextField
import kotlin.test.assertFalse
import com.starucation.core.data.SchoolDataSource
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsActions
import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.starucation.app.ui.screens.RaiseConcernScreen
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The demo never claims a concern was sent, and the words are gone once "Send" has gone through. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class ConcernScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun theDemoSaysNothingWasSentAndKeepsNothing() {
        val store = Memory()
        val source = DemoSource(data, DemoProgress(store), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {})
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model) }
        }
        val field = text(R.string.concern_label)
        // Too short: refused, with the reason, and nothing changes.
        compose.onNodeWithContentDescription(field).performTextInput("hello")
        compose.onNode(hasText(text(R.string.concern_send)) and hasClickAction()).performScrollTo().performClick()
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_too_short), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // A real-looking concern: the demo result, never a claim that it was sent.
        compose.onNodeWithContentDescription(field).performTextInput(" there was something at the gate that worried me")
        compose.onNode(hasText(text(R.string.concern_send)) and hasClickAction()).performScrollTo().performClick()
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_demo_result), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodesWithText("has been sent", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        // Starting again gives an empty field; nothing was written to the demo's saved progress.
        compose.onNode(hasText(text(R.string.concern_another)) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription(field).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertEquals(null, store.saved)
    }

    private fun model(store: Memory = Memory(), real: Boolean = false): ShellModel {
        val demo = DemoSource(data, DemoProgress(store), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val source = if (real) object : SchoolDataSource by demo { override val mode = SchoolDataSource.Mode.PLATFORM } else demo
        return ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {})
    }

    private fun systemClipboard() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    /**
     * The control for [nothingReachesTheClipboard]: in exactly the same setup, an ordinary field without the
     * protection does copy, so an empty clipboard there proves the protection and not a setup where Copy never works.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun anOrdinaryFieldDoesCopyInThisSetup() {
        systemClipboard().clearPrimaryClip()
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                var value by remember { mutableStateOf("") }
                OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.semantics { contentDescription = "plain" })
            }
        }
        val field = compose.onNodeWithContentDescription("plain")
        field.performTextInput("words that an ordinary field copies")
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 35, false) }
        field.performSemanticsAction(SemanticsActions.CopyText)
        compose.waitForIdle()
        assertEquals("words that an ordinary field copies", systemClipboard().primaryClip?.getItemAt(0)?.text?.toString())
        systemClipboard().clearPrimaryClip()
        // Key presses go to the focused field.
        field.performSemanticsAction(SemanticsActions.RequestFocus)
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 35, false) }
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals("words that an ordinary field copies", systemClipboard().primaryClip?.getItemAt(0)?.text?.toString())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun nothingReachesTheClipboardAndCutDeletesNothing() {
        systemClipboard().clearPrimaryClip()
        compose.setContent { StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model()) } }
        val words = "words that must never be copied anywhere"
        val field = compose.onNodeWithContentDescription(text(R.string.concern_label))
        field.performTextInput(words)
        val stillThere = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(words))
        // Each attempt starts from the full text, selected, and must leave both the text and the clipboard untouched.
        val attempts = listOf<Pair<String, () -> Unit>>(
            "TalkBack Copy" to { field.performSemanticsAction(SemanticsActions.CopyText) },
            "Ctrl+C" to { field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } } },
            "TalkBack Cut" to { field.performSemanticsAction(SemanticsActions.CutText) },
            "Ctrl+X" to { field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.X) } } },
            "Shift+Delete" to { field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } } },
        )
        for ((name, attempt) in attempts) {
            field.assert(stillThere) { "before $name" }
            field.performSemanticsAction(SemanticsActions.RequestFocus)
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
            attempt()
            compose.waitForIdle()
            assertFalse(systemClipboard().primaryClip?.getItemAt(0)?.text?.contains("never be copied") == true, name)
            field.assert(stillThere) { "after $name" }
        }
    }

    @Test
    fun theKeyboardsOwnCopyAndCutAreRefused() {
        val forwarded = mutableListOf<String>()
        val inner = java.lang.reflect.Proxy.newProxyInstance(
            InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java),
        ) { _, method, args ->
            forwarded += method.name + (args?.firstOrNull()?.let { a -> if (a is android.view.KeyEvent) ":" + a.keyCode else ":$a" } ?: "")
            if (method.returnType == Boolean::class.javaPrimitiveType) true else null
        } as InputConnection
        val connection = NoCopyConnection(inner)
        assertFalse(connection.performContextMenuAction(android.R.id.copy))
        assertFalse(connection.performContextMenuAction(android.R.id.cut))
        assertFalse(connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_COPY)))
        assertFalse(connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_CUT)))
        assertTrue(connection.performContextMenuAction(android.R.id.paste))
        assertTrue(connection.performContextMenuAction(android.R.id.selectAll))
        assertEquals(listOf("performContextMenuAction:${android.R.id.paste}", "performContextMenuAction:${android.R.id.selectAll}"), forwarded)
    }

    @Test
    fun backEmptiesTheFieldAndGoesToToday() {
        var left = 0
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model(), onLeave = { left++ }) }
        }
        val label = text(R.string.concern_label)
        compose.onNodeWithContentDescription(label).performTextInput("something I want to tell the school")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, left)
        compose.onNodeWithContentDescription(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test
    fun leavingTheAppEmptiesTheFieldAndGoesToToday() {
        var left = 0
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model(), onLeave = { left++ }) }
        }
        val label = text(R.string.concern_label)
        compose.onNodeWithContentDescription(label).performTextInput("something I want to tell the school")
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertTrue(left >= 1)
        compose.onNodeWithContentDescription(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test
    fun realModeHasNoFieldToWriteIn() {
        compose.setContent { StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model(real = true)) } }
        assertEquals(0, compose.onAllNodesWithContentDescription(text(R.string.concern_label)).fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_not_available), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
