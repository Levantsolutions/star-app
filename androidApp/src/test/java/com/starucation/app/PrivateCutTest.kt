package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-228: a refused cut on a private field, under Compose 1.11 (which deletes before it copies), as the liaison asked:
 * the deleted text never reaches the app's handler, the text stays as it was and the cursor where the cut began (left
 * to right and right to left, with an input limit, with two private fields on one screen), and nothing reaches the
 * clipboard. The control,
 * an ordinary field cutting normally, is ConcernScreenTest.anOrdinaryFieldCopiesAndCutsInThisSetup.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class PrivateCutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
        field.select(start, end)
        compose.waitForIdle()
        val before = given.toList()
        field.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals(null, clipText(), "nothing reaches the clipboard")
        assertEquals(before, given, "the handler never saw the deleted text")
        assertEquals(words, value())
        // The text stays; the cursor stands where the cut began, with nothing selected, as on main before Compose 1.11
        // (measured on BOM 2025.05.00 with these tests): a field kept as a String cannot be given its selection back.
        field.holds(words, TextRange(start, start))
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
        val (value, _) = privateField("note", limit = 20)
        cutChangesNothing(compose.onNodeWithContentDescription("note"), value, "Child One has asthma", 0, 20)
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
}
