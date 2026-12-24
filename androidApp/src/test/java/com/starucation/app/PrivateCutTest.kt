package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import kotlinx.coroutines.awaitCancellation
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-228: a refused cut on a private field, under Compose 1.11 (which deletes before it copies), as the liaison asked:
 * the deleted text never reaches the app's handler, the text stays as it was and the cursor at its start (left
 * to right and right to left, with an input limit, with two private fields on one screen), and nothing reaches the
 * clipboard. The control,
 * an ordinary field cutting normally, is ConcernScreenTest.anOrdinaryFieldCopiesAndCutsInThisSetup.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class PrivateCutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // The Robolectric sandbox keeps Compose's flags from one test to the next (D-228 hardening): each test leaves them
    // as it found them.
    @OptIn(ExperimentalFoundationApi::class)
    private val flagsBefore = ComposeFoundationFlags.isSmartSelectionEnabled to ComposeFoundationFlags.isNewContextMenuEnabled

    @OptIn(ExperimentalFoundationApi::class)
    @After
    fun theSharedFlagsAreAsTheTestFoundThem() {
        assertEquals(flagsBefore, ComposeFoundationFlags.isSmartSelectionEnabled to ComposeFoundationFlags.isNewContextMenuEnabled)
    }

    private fun clipboard() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    private fun clipText(): String? = clipboard().primaryClip?.getItemAt(0)?.text?.toString()

    /** Every value the app's handler was given. */
    private val given = mutableListOf<String>()

    private fun privateField(
        name: String,
        initial: String = "",
        limit: Int = Int.MAX_VALUE,
        direction: LayoutDirection = LayoutDirection.Ltr,
        second: Boolean = false,
    ): Pair<() -> String, () -> String> {
        var value by mutableStateOf(initial)
        var other by mutableStateOf("other words stay")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = direction == LayoutDirection.Rtl) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Column {
                        PrivateTextInput(value, { given += it; value = it.take(limit) }) { guarded ->
                            OutlinedTextField(value, guarded, modifier = Modifier.semantics { contentDescription = name })
                        }
                        if (second) {
                            PrivateTextInput(other, { other = it }) { guarded ->
                                OutlinedTextField(other, guarded, modifier = Modifier.semantics { contentDescription = "other" })
                            }
                        }
                    }
                }
            }
        }
        return { value } to { other }
    }

    private fun SemanticsNodeInteraction.select(start: Int, end: Int) =
        performSemanticsAction(SemanticsActions.SetSelection) { it(start, end, false) }

    private fun SemanticsNodeInteraction.holds(text: String, selection: TextRange) {
        assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))
        assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, selection))
    }

    /** Types [words], selects [start] to [end] and cuts: nothing reaches the clipboard or the handler; the text stays. */
    private fun cutChangesNothing(field: SemanticsNodeInteraction, value: () -> String, words: String, start: Int, end: Int) {
        clipboard().clearPrimaryClip()
        field.performTextInput(words)
        val typed = value() // after the field's own input limit
        field.select(start, end)
        compose.waitForIdle()
        val before = given.toList()
        field.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals(null, clipText(), "nothing reaches the clipboard")
        // Only the text as it was may reach the handler (the field made again may hand it over once more), never less.
        assertEquals(listOf(), given.drop(before.size).filter { it != typed }, "the handler never saw the deleted text")
        field.assertIsFocused() // made again after the refusal, it keeps the person's place
        assertEquals(typed, value())
        // The text stays. The field is made again after the refusal (so it forgets the refused deletion), so its cursor
        // stands at the start, with nothing selected: a field kept as a String cannot be given its selection back (on
        // main, before Compose 1.11, it stood where the cut began).
        field.holds(typed, TextRange(0, 0))
    }

    @Test
    fun aCutOfPartOfThePrivateTextLeavesItsTextAsItWas() {
        val (value, _) = privateField("note")
        cutChangesNothing(compose.onNodeWithContentDescription("note"), value, "Child One has asthma", 6, 9)
    }

    @Test
    fun aCutInArabicRightToLeftLeavesItsTextAsItWas() {
        val (value, _) = privateField("note", direction = LayoutDirection.Rtl)
        cutChangesNothing(compose.onNodeWithContentDescription("note"), value, "الطفل لديه ربو", 6, 10)
    }

    @Test
    fun aCutInAFieldWithAnInputLimitLeavesItsTextAsItWas() {
        // The limit (as the concern's) shortens what is typed; a refused cut then changes nothing of what is kept.
        val (value, _) = privateField("note", limit = 9)
        cutChangesNothing(compose.onNodeWithContentDescription("note"), value, "Child One has asthma", 0, 5)
        assertEquals("Child One", value())
    }

    @Test
    fun aPrivateFieldsTextMenuKeepsOnlyPasteAndSelectAll() {
        // D-228 review (high): Compose 1.11's text menu does not use LocalTextToolbar, so its items are filtered.
        val keys = androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
        val keeps: (Any) -> Boolean = { com.starucation.app.ui.components.privateMenuKeepsKey(it) }
        assertTrue(keeps(keys.PasteKey))
        assertTrue(keeps(keys.SelectAllKey))
        for (gone in listOf(keys.CutKey, keys.CopyKey, keys.AutofillKey, Any())) assertTrue(!keeps(gone), "$gone is left out")
        assertTrue(!com.starucation.app.ui.components.privateMenuKeeps(androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator))
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun smartSelectionIsOffFromTheAppsStart() {
        // D-228 review (medium): no selected text goes to the text classifier or to text-processing apps.
        val before = ComposeFoundationFlags.isSmartSelectionEnabled
        try {
            ComposeFoundationFlags.isSmartSelectionEnabled = true
            com.starucation.app.ui.components.TextPrivacy.apply()
            assertTrue(!ComposeFoundationFlags.isSmartSelectionEnabled)
        } finally {
            ComposeFoundationFlags.isSmartSelectionEnabled = before // the sandbox shares the flag with later tests
        }
        val app = listOf("src/main", "androidApp/src/main").map { java.io.File(it) }.first { it.exists() }
            .resolve("java/com/starucation/app/StarApplication.kt").readText()
        val onCreate = app.substringAfter("override fun onCreate() {")
        assertTrue(onCreate.indexOf("TextPrivacy.apply()") in 0 until onCreate.indexOf("super.onCreate()"), "first, before Compose")
        val field = listOf("src/main", "androidApp/src/main").map { java.io.File(it) }.first { it.exists() }
            .resolve("java/com/starucation/app/ui/components/PrivateTextInput.kt").readText()
        assertTrue("filterTextContextMenuComponents(::privateMenuKeeps)" in field, "every private field filters its menu")
    }

    @Test
    fun aCutInOneOfTwoPrivateFieldsChangesNeither() {
        val (value, other) = privateField("note", second = true)
        cutChangesNothing(compose.onNodeWithContentDescription("note"), value, "Child One has asthma", 0, 9)
        assertEquals("other words stay", other(), "the other field is untouched")
        val second = compose.onNodeWithContentDescription("other")
        second.select(0, 5)
        second.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals("other words stay", other())
        assertEquals("Child One has asthma", value(), "nothing is put into the first")
        assertEquals(null, clipText())
    }

    @Test
    fun deletingAfterARefusedCutStillWorks() {
        val (value, _) = privateField("note")
        val field = compose.onNodeWithContentDescription("note")
        cutChangesNothing(field, value, "Child One has asthma", 0, 6)
        field.performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Child")) }
        compose.waitForIdle()
        assertEquals("Child", value(), "an ordinary deletion reaches the app at the end of its event")
        assertTrue(given.last() == "Child")
    }

    @Test
    fun theSameDeletionAfterARefusedCutReachesTheApp() {
        // D-228 review (medium, as on main before): the field remembered the refused cut's text as its last one, so the
        // same deletion made by hand never reached the app. The field is made again after a refused cut.
        val (value, _) = privateField("note")
        val field = compose.onNodeWithContentDescription("note")
        cutChangesNothing(field, value, "Child One has asthma", 0, 6)
        field.performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("One has asthma")) }
        compose.waitForIdle()
        assertEquals("One has asthma", value())
    }

    /** Records the items of every text menu shown under it, as Compose 1.11's menu hands them to the phone. */
    private class RecordingMenu : TextContextMenuProvider {
        val shown = mutableListOf<List<Any>>()

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            shown += dataProvider.data().components.map { it.key }
            awaitCancellation()
        }
    }

    /**
     * Selects all of a field holding [words], private or not, right-clicks it and gives the keys of the menu the right
     * click opened: the dropdown's, recorded apart from the toolbar's (D-245: with smart selection off, as the app runs,
     * selecting shows the toolbar too, with other items; one recorder for both read whichever came last).
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun menuShownOn(private: Boolean, words: String): List<Any> {
        val toolbar = RecordingMenu()
        val dropdown = RecordingMenu()
        var value by mutableStateOf(words)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbar, LocalTextContextMenuDropdownProvider provides dropdown) {
                    if (private) {
                        PrivateTextInput(value, { value = it }) { guarded ->
                            OutlinedTextField(value, guarded, modifier = Modifier.semantics { contentDescription = "field" })
                        }
                    } else {
                        OutlinedTextField(value, { value = it }, modifier = Modifier.semantics { contentDescription = "field" })
                    }
                }
            }
        }
        // A right click opens the menu as a mouse does (a long press opens the phone's magnifier, which Robolectric
        // cannot draw); the items are the same, read from the same data.
        val field = compose.onNodeWithContentDescription("field")
        field.select(0, words.length)
        compose.waitForIdle()
        field.performMouseInput { rightClick(androidx.compose.ui.geometry.Offset(width * 0.1f, height / 2f)) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(5_000)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS)
        compose.waitForIdle()
        // Whatever the toolbar showed, it held no Cut or Copy for a private field either.
        assertTrue(!private || toolbar.shown.flatten().none { it === TextContextMenuKeys.CutKey || it === TextContextMenuKeys.CopyKey }, "toolbar")
        return dropdown.shown.lastOrNull() ?: error("the right click opened no menu")
    }

    private fun names(keys: List<Any>): String {
        val k = TextContextMenuKeys
        val known = mapOf(k.CutKey to "Cut", k.CopyKey to "Copy", k.PasteKey to "Paste", k.SelectAllKey to "Select all", k.AutofillKey to "Autofill")
        return keys.joinToString { known[it] ?: it.toString() }
    }

    /**
     * Runs [check] with Compose 1.11's menu on, smart selection as [smart] (off is how the app runs, D-228) and a text to
     * paste, leaving all three as they were. Each menu test sets the flags it reads (D-245).
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun withTheMenu(smart: Boolean, check: () -> Unit) {
        val before = ComposeFoundationFlags.isNewContextMenuEnabled to ComposeFoundationFlags.isSmartSelectionEnabled
        ComposeFoundationFlags.isNewContextMenuEnabled = true
        ComposeFoundationFlags.isSmartSelectionEnabled = smart
        try {
            clipboard().setPrimaryClip(android.content.ClipData.newPlainText("", "pasted words"))
            check()
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = before.first
            ComposeFoundationFlags.isSmartSelectionEnabled = before.second
            clipboard().clearPrimaryClip()
        }
    }

    @Test
    fun aPrivateFieldsMenuAsShownHoldsOnlyPasteAndSelectAll() = privateMenuHoldsOnlyPasteAndSelectAll(smart = false)

    @Test
    fun anOrdinaryFieldsMenuAsShownHoldsCutAndCopy() = ordinaryMenuHoldsCutAndCopy(smart = false)

    private fun privateMenuHoldsOnlyPasteAndSelectAll(smart: Boolean) = withTheMenu(smart) {
        // D-228 hardening: end to end, the filter reaches the field's own menu (Compose 1.11's, not LocalTextToolbar),
        // under the app's setting, smart selection off (D-245). With it on, the menu waits for the text classifier's work,
        // which Robolectric delivers only sometimes (the control then saw no menu in 2 of 3 runs): not run that way.
        val shown = menuShownOn(private = true, words = "Child One has asthma")
        assertTrue(shown.all { it === TextContextMenuKeys.PasteKey || it === TextContextMenuKeys.SelectAllKey }, names(shown))
        assertTrue(TextContextMenuKeys.PasteKey in shown, "Paste still works: ${names(shown)}")
    }

    private fun ordinaryMenuHoldsCutAndCopy(smart: Boolean) = withTheMenu(smart) {
        // The control in the same setup: the recording sees the real menu, so a filter that stopped working would show.
        val shown = menuShownOn(private = false, words = "Child One has asthma")
        assertTrue(TextContextMenuKeys.CutKey in shown && TextContextMenuKeys.CopyKey in shown, names(shown))
    }

    @Test
    fun ctrlXAndTheCutKeyNeverReachAPrivateField() {
        // D-228 review: taken before the field. The key test itself; the keys pressed on a field, with the phone's
        // character map for chords, are PrivateRoutesTest's (D-242).
        fun key(code: Int, meta: Int = 0) = android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, code, 0, meta)
        val ctrl = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
        assertTrue(com.starucation.app.ui.components.isCutKey(key(android.view.KeyEvent.KEYCODE_X, ctrl)))
        assertTrue(com.starucation.app.ui.components.isCutKey(key(android.view.KeyEvent.KEYCODE_CUT)))
        assertTrue(!com.starucation.app.ui.components.isCutKey(key(android.view.KeyEvent.KEYCODE_X)), "typing x")
        assertTrue(!com.starucation.app.ui.components.isCutKey(key(android.view.KeyEvent.KEYCODE_V, ctrl)), "paste")
        assertTrue(!com.starucation.app.ui.components.isCutKey(key(android.view.KeyEvent.KEYCODE_DEL)), "backspace")
    }

    @Test
    fun noPrivateFieldKeepsItsTextInATextFieldState() {
        // D-228 review (low): CutGuard sees changes only through onValueChange; a field kept in a TextFieldState edits
        // its state directly on a cut, unguarded. No file with a private field may use one.
        val main = listOf("src/main", "androidApp/src/main").map { java.io.File(it) }.first { it.exists() }
        val users = main.walkTopDown().filter { it.extension == "kt" }
            .filter { "PrivateTextInput(" in it.readText() && ("TextFieldState" in it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList(), users)
    }
}
