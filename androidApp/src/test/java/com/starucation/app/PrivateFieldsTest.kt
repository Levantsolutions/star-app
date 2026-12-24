package com.starucation.app

import android.app.Application
import android.content.ClipData
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.KeyboardOptions
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.screens.AccountActions
import com.starucation.app.ui.screens.AccountContent
import com.starucation.app.ui.screens.LabelledField
import com.starucation.app.ui.screens.PasswordField
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.noticeWriting
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.auth.AccountFlow
import com.starucation.core.data.NoticeKind
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Text that can hold a child's health or personal details never reaches the system clipboard, and the keyboard is asked
 * not to learn it (MASVS-GAP-3); step-up codes show as dots (MASVS-GAP-16). Paste into both keeps working.
 * ConcernScreenTest has the control that, in this same setup, an ordinary field does copy and cut.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class PrivateFieldsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun systemClipboard() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    private fun systemClipText(): String? = systemClipboard().primaryClip?.getItemAt(0)?.text?.toString()

    /** The field's own value, before any masking. */
    private fun holds(field: SemanticsNodeInteraction, value: String) =
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.InputText, AnnotatedString(value)))

    private val words = "Child One has asthma and needs an inhaler"

    /** Types [words], selects them all, then tries Copy and Cut as a screen reader would: nothing leaves, nothing goes. */
    private fun copyAndCutReachNothing(field: SemanticsNodeInteraction) {
        systemClipboard().clearPrimaryClip()
        field.performTextInput(words)
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
        field.performSemanticsAction(SemanticsActions.CopyText)
        compose.waitForIdle()
        assertEquals(null, systemClipText())
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
        field.performSemanticsAction(SemanticsActions.CutText)
        compose.waitForIdle()
        assertEquals(null, systemClipText())
        holds(field, words)
    }

    /** Puts [pasted] on the phone's clipboard, empties the field and pastes: the field takes it. */
    private fun pasteStillWorks(field: SemanticsNodeInteraction, pasted: String) {
        field.performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("")) }
        systemClipboard().setPrimaryClip(ClipData.newPlainText("", pasted))
        field.performSemanticsAction(SemanticsActions.PasteText)
        compose.waitForIdle()
        holds(field, pasted)
    }

    /** What the field asks of the keyboard: the editor attributes the focused field hands the input method. */
    private fun imeOptionsOf(field: SemanticsNodeInteraction): Int = editorInfoOf(field).imeOptions

    private fun editorInfoOf(field: SemanticsNodeInteraction): EditorInfo {
        field.performClick()
        compose.waitForIdle()
        val editor = textEditor(compose.activity.window.decorView)
        assertNotNull(editor, "no view takes text input")
        val info = EditorInfo()
        assertNotNull(editor.onCreateInputConnection(info), "the focused field opened no input connection")
        return info
    }

    @Test
    fun theKeyboardOffersNoWritingToolsOnALabelledField() = assertTrue(!editorInfoOf(labelledField()).isWritingToolsEnabled)

    /** The control: an ordinary field leaves Android 16's writing tools on. */
    @Test
    fun anOrdinaryFieldLeavesWritingToolsOn() {
        var value by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.semantics { contentDescription = "plain" })
            }
        }
        assertTrue(editorInfoOf(compose.onNodeWithContentDescription("plain")).isWritingToolsEnabled)
    }

    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) textEditor(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun learns(options: Int) = options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    /**
     * D-244: a full-screen keyboard copies the text into an extract view of its own, outside every guard of the field
     * (AOSP's view offers no text-processing apps or Share there, as a keyboard's context cannot start an activity for
     * a result; it does offer the text classifier's suggested actions, which run outside every guard of the field, read
     * in Android 14 and 16; what a device's TextClassifier returns is Unverified, for the device round). A private
     * field asks for no full screen (Compose 1.11.4 asks it of every field) and for no extract view (PrivateTextInput's
     * interceptor; a keyboard may ignore IME_FLAG_NO_FULLSCREEN, and hides the view for IME_FLAG_NO_EXTRACT_UI
     * separately, which closes the classifier's actions for keyboards that keep onUpdateExtractingVisibility): both
     * requests are pinned. They ask; a keyboard
     * that shows the view itself is outside the app's control.
     */
    private fun asksNoFullScreenOrExtractView(options: Int) =
        options and EditorInfo.IME_FLAG_NO_FULLSCREEN != 0 && options and EditorInfo.IME_FLAG_NO_EXTRACT_UI != 0

    // ---- the absence and pickup note ----

    private fun noticeNote(): SemanticsNodeInteraction {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val source = DemoSource(data, DemoProgress(NoStore), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {})
        val child = persona.children.first()
        runBlocking { model.notices.refresh() }
        model.notices.write(child, NoticeKind.ABSENCE)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                val state by model.notices.state.collectAsState()
                val months = monthNames()
                LazyColumn { noticeWriting(state, child, months, model.notices) }
            }
        }
        return compose.onNode(hasSetTextAction() and SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(text(R.string.notices_note_label))))
    }

    private object NoStore : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    @Test
    fun theNoticeNoteNeverReachesTheClipboard() = copyAndCutReachNothing(noticeNote())

    @Test
    fun theNoticeNoteStillTakesAPaste() = pasteStillWorks(noticeNote(), "Back on Thursday")

    @Test
    fun theKeyboardIsAskedNotToLearnTheNoticeNote() = assertTrue(!learns(imeOptionsOf(noticeNote())))

    /** The control for the test above: an ordinary field in the same setup does not carry the flag. */
    @Test
    fun anOrdinaryFieldLetsTheKeyboardLearn() {
        var value by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.semantics { contentDescription = "plain" })
            }
        }
        assertTrue(learns(imeOptionsOf(compose.onNodeWithContentDescription("plain"))))
    }

    @Test
    fun theKeyboardIsAskedForNoFullScreenOrExtractViewOnTheNoticeNote() =
        assertTrue(asksNoFullScreenOrExtractView(imeOptionsOf(noticeNote())))

    /**
     * The control for the full-screen tests: an ordinary field does not ask the keyboard to hide its extract view, and
     * Compose itself asks it for no full screen (so the interceptor's own IME_FLAG_NO_FULLSCREEN repeats Compose's).
     */
    @Test
    fun anOrdinaryFieldLeavesTheExtractViewToTheKeyboard() {
        var value by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.semantics { contentDescription = "plain" })
            }
        }
        val options = imeOptionsOf(compose.onNodeWithContentDescription("plain"))
        assertTrue(options and EditorInfo.IME_FLAG_NO_EXTRACT_UI == 0, "no extract-view request on an ordinary field")
        assertTrue(options and EditorInfo.IME_FLAG_NO_FULLSCREEN != 0, "Compose asks every field for no full screen")
    }

    // ---- the labelled field every claim, reason for leave, comment and collector's name uses ----

    private fun labelledField(): SemanticsNodeInteraction {
        var value by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                LabelledField("Reason", value, { value = it }, hint = "", isError = false, keyboard = KeyboardOptions(), singleLine = false)
            }
        }
        return compose.onNodeWithContentDescription("Reason")
    }

    @Test
    fun aLabelledFieldNeverReachesTheClipboard() = copyAndCutReachNothing(labelledField())

    @Test
    fun aLabelledFieldStillTakesAPaste() = pasteStillWorks(labelledField(), "Medical appointment")

    @Test
    fun theKeyboardIsAskedNotToLearnALabelledField() = assertTrue(!learns(imeOptionsOf(labelledField())))

    @Test
    fun theKeyboardIsAskedForNoFullScreenOrExtractViewOnALabelledField() =
        assertTrue(asksNoFullScreenOrExtractView(imeOptionsOf(labelledField())))

    // ---- step-up codes ----

    private fun stepUpCode(): SemanticsNodeInteraction {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                AccountContent(PaddingValues(), AccountFlow.State.StepUp(AccountFlow.Task.PASSWORD), AccountActions({}, { _, _ -> }, {}, {}, {}))
            }
        }
        return compose.onNode(hasSetTextAction())
    }

    @Test
    fun aStepUpCodeShowsAsDots() {
        val field = stepUpCode()
        field.performTextInput("123456")
        // A password field: the code is drawn as dots and kept as typed for the request.
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("\u2022".repeat(6))))
        holds(field, "123456")
    }

    @Test
    fun aStepUpCodeCanStillBePasted() = pasteStillWorks(stepUpCode(), "654321")

    // MASVS STORAGE-2 (D-167): a masked field lets nothing out through Copy or Cut, which Compose was believed to block.
    /** With the whole text selected, a masked field does not even offer Copy or Cut (TalkBack has nothing to press). */
    private fun noCopyOrCutOffered(field: SemanticsNodeInteraction, typed: String = words) {
        field.performTextInput(typed)
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, typed.length, false) }
        compose.waitForIdle()
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CopyText))
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CutText))
        holds(field, typed)
    }

    @Test
    fun aMaskedStepUpCodeOffersNoCopyOrCut() = noCopyOrCutOffered(stepUpCode(), "123456")

    private fun passwordField(show: Boolean): SemanticsNodeInteraction {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                var value by remember { mutableStateOf("") }
                PasswordField(value, { value = it }, "Password", show, {}, androidx.compose.ui.autofill.ContentType.NewPassword)
            }
        }
        return compose.onNode(hasSetTextAction())
    }

    @Test
    fun aMaskedPasswordOffersNoCopyOrCut() = noCopyOrCutOffered(passwordField(show = false))

    @Test
    fun aPasswordShownOnPurposeCanBeCopiedAsTheControl() {
        // The person chose "Show": the text is plain, Copy is offered and works, so the tests above tell masked from not.
        val field = passwordField(show = true)
        systemClipboard().clearPrimaryClip()
        field.performTextInput(words)
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
        field.performSemanticsAction(SemanticsActions.CopyText)
        compose.waitForIdle()
        assertEquals(words, systemClipText())
    }

    @Test
    fun theNewCodesAuthenticatorCodeStaysVisible() {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                AccountContent(PaddingValues(), AccountFlow.State.Form(AccountFlow.Task.RECOVERY_CODES), AccountActions({}, { _, _ -> }, {}, {}, {}))
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("123456")
        // Typed while looking at the authenticator, as at sign-in: not a step-up, so not masked (D-140).
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Password))
        holds(field, "123456")
    }
}
