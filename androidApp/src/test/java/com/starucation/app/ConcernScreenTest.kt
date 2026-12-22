package com.starucation.app

import com.starucation.app.ui.screens.ConcernDraft
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import android.util.SparseArray
import android.os.Parcelable
import android.os.Parcel
import android.os.Looper
import android.content.Intent
import org.junit.After
import org.junit.Before
import com.starucation.app.ui.components.NoCopyConnection
import android.view.inputmethod.InputConnection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.OutlinedTextField
import kotlin.test.assertFalse
import com.starucation.core.data.SchoolDataSource
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performSemanticsAction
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
import com.starucation.app.ui.screens.sendConcern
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
@Suppress("UNCHECKED_CAST")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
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
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {})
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
        return ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {})
    }

    private fun systemClipboard() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    private fun systemClipText(): String? = systemClipboard().primaryClip?.getItemAt(0)?.text?.toString()

    /**
     * The control for the two tests below: in exactly the same setup, an ordinary field without the protection does
     * copy and cut through the screen reader's actions, so an empty clipboard there proves the protection, not a setup
     * where Copy never works. Hardware shortcuts can't be exercised here: a one-off diagnosis run showed this test
     * setup types the letter for Ctrl+C and Ctrl+X, and ignores Shift+Delete, on an ordinary field and on the protected
     * one alike, with the clipboard empty for both. They go through the same clipboard layer the protection replaces,
     * and are on the owner's device test list.
     */
    @Test
    fun anOrdinaryFieldCopiesAndCutsInThisSetup() {
        systemClipboard().clearPrimaryClip()
        var value by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.semantics { contentDescription = "plain" })
            }
        }
        val field = compose.onNodeWithContentDescription("plain")
        field.performTextInput("words that an ordinary field copies")
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 35, false) }
        field.performSemanticsAction(SemanticsActions.CopyText)
        compose.waitForIdle()
        assertEquals("words that an ordinary field copies", systemClipText())
        systemClipboard().clearPrimaryClip()
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 35, false) }
        field.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals("words that an ordinary field copies", systemClipText())
        assertEquals("", value)
    }

    private val words = "words that must never be copied anywhere"

    private fun protectedField(): androidx.compose.ui.test.SemanticsNodeInteraction {
        systemClipboard().clearPrimaryClip()
        compose.setContent { StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model()) } }
        val field = compose.onNodeWithContentDescription(text(R.string.concern_label))
        field.performTextInput(words)
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
        return field
    }

    @Test
    fun theScreenReadersCopyReachesNothing() {
        val field = protectedField()
        field.performSemanticsAction(SemanticsActions.CopyText)
        compose.waitForIdle()
        assertEquals(null, systemClipText())
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(words)))
    }

    @Test
    fun theScreenReadersCutReachesNothingAndDeletesNothing() {
        val field = protectedField()
        field.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals(null, systemClipText())
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(words)))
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

    // ---- the draft survives a short interruption, and nothing longer (owner decision of 6 Dec) ----

    private var now = 1_000_000L

    private var awake = 1_000_000L
    private var screenOn = true

    @Before fun freshDraft() {
        ConcernDraft.clear()
        ConcernDraft.clock = { now }
        ConcernDraft.awakeClock = { awake }
        ConcernDraft.screenOn = { screenOn }
    }

    @After fun cleanDraft() {
        ConcernDraft.clear()
        settleComposeState()
        // Put the real clocks and screen state back, so nothing leaks into other tests.
        ConcernDraft.clock = { android.os.SystemClock.elapsedRealtime() }
        ConcernDraft.awakeClock = { android.os.SystemClock.uptimeMillis() }
        ConcernDraft.screenOn = { true }
    }

    private val draft = "something I want to tell the school"

    private fun screenWithWords(onLeave: () -> Unit = {}): String {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model(), onLeave = onLeave) }
        }
        val label = text(R.string.concern_label)
        compose.onNodeWithContentDescription(label).performTextInput(draft)
        return label
    }

    private fun fieldHolds(label: String, value: String) =
        compose.onNodeWithContentDescription(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)))

    /** Home, then back to the app after [awayMs], of which [asleepMs] with the phone asleep (screen off). */
    private fun awayFromTheApp(awayMs: Long, asleepMs: Long = 0) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        now += awayMs
        awake += awayMs - asleepMs
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun aLockWhileAwayClearsThemEvenIfTheScreenOffMessageComesLate() {
        // Android 14 and later hold the screen-off broadcast back while the app is in the background.
        val label = screenWithWords()
        awayFromTheApp(2 * 60 * 1000L, asleepMs = 90 * 1000L)
        fieldHolds(label, "")
    }

    @Test
    fun leavingWithTheScreenAlreadyOffClearsThem() {
        screenWithWords()
        screenOn = false
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun aSecondLeavingNeverExtendsTheFiveMinutes() {
        screenWithWords()
        ConcernDraft.left()
        now += 4 * 60 * 1000L; awake += 4 * 60 * 1000L
        ConcernDraft.left()
        now += 2 * 60 * 1000L; awake += 2 * 60 * 1000L
        ConcernDraft.returned()
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun aReturnWithinFiveMinutesKeepsTheWords() {
        val label = screenWithWords()
        awayFromTheApp(4 * 60 * 1000L)
        fieldHolds(label, draft)
    }

    @Test
    fun aReturnAfterFiveMinutesClearsThem() {
        val label = screenWithWords()
        awayFromTheApp(5 * 60 * 1000L + 1)
        fieldHolds(label, "")
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun fiveMinutesAwayClearsThemEvenWithoutComingBack() {
        screenWithWords()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ConcernDraft.AWAY_LIMIT_MS + 1))
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun lockingThePhoneClearsThem() {
        val label = screenWithWords()
        val app = RuntimeEnvironment.getApplication()
        ConcernDraft.watchScreenOff(app)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        fieldHolds(label, "")
    }

    @Test
    fun backGoesToTodayAndTheWordsWaitAtMostFiveMinutes() {
        var left = 0
        screenWithWords(onLeave = { left++ })
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, left)
        assertEquals(draft, ConcernDraft.text)
        now += ConcernDraft.AWAY_LIMIT_MS + 1
        ConcernDraft.returned()
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun aSuccessfulSendClearsTheWordsAtOnce() {
        screenWithWords()
        compose.onNode(hasText(text(R.string.concern_send)) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("", ConcernDraft.text)
    }

    @Test
    fun comingBackToWordsThatMayHaveReachedTheSchoolNeverOffersAPlainSend() {
        // STATE-8 (D-126): a send with no clear answer, then Back or another tab, then back within five minutes.
        ConcernDraft.update(draft)
        ConcernDraft.markUnsure()
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model()) }
        }
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_unsure), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasText(text(R.string.concern_send_checked)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodes(hasText(text(R.string.concern_send)) and hasClickAction()).fetchSemanticsNodes().size)
        // "Clear what I wrote" ends the words and the warning together.
        compose.onNode(hasText(text(R.string.concern_clear)) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(ConcernDraft.unsure)
        assertTrue(compose.onAllNodes(hasText(text(R.string.concern_send)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theWarningEndsWithTheWords() {
        ConcernDraft.markUnsure()
        assertFalse(ConcernDraft.unsure, "no words, nothing to be unsure about")
        ConcernDraft.update(draft)
        ConcernDraft.markUnsure()
        ConcernDraft.left()
        now += ConcernDraft.AWAY_LIMIT_MS + 1
        ConcernDraft.returned()
        assertEquals("", ConcernDraft.text)
        assertFalse(ConcernDraft.unsure)
    }

    @Test
    fun aSendStoppedPartWayMayHaveReachedTheSchool() {
        ConcernDraft.update(draft)
        val stopped = runCatching {
            kotlinx.coroutines.runBlocking { sendConcern<Unit> { throw kotlinx.coroutines.CancellationException("left the screen") } }
        }
        assertTrue(stopped.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(ConcernDraft.unsure)
    }

    @Test
    fun aSendThatAnswersMarksNothingByItself() {
        ConcernDraft.update(draft)
        kotlinx.coroutines.runBlocking { sendConcern { 1 } }
        assertFalse(ConcernDraft.unsure)
    }

    @Test
    fun nothingIsInSavedState() {
        // The Compose saved-state registry (what rememberSaveable writes to the bundle) and the window's view
        // hierarchy state (what Android restores views from) must hold none of the words.
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model()) }
            }
        }
        compose.onNodeWithContentDescription(text(R.string.concern_label)).performTextInput(draft)
        compose.waitForIdle()
        assertFalse(registry.performSave().toString().contains("tell the school"))
        val views = SparseArray<Parcelable>()
        compose.runOnUiThread { compose.activity.window.decorView.saveHierarchyState(views) }
        val parcel = Parcel.obtain()
        try {
            parcel.writeSparseArray(views as SparseArray<Any>)
            val bytes = parcel.marshall()
            assertFalse(String(bytes, Charsets.UTF_16LE).contains("tell the school"))
            assertFalse(String(bytes, Charsets.UTF_8).contains("tell the school"))
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun realModeHasNoFieldToWriteIn() {
        compose.setContent { StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model(real = true)) } }
        assertEquals(0, compose.onAllNodesWithContentDescription(text(R.string.concern_label)).fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_not_available), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
