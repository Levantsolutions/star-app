package com.starucation.app

import android.app.Application
import android.graphics.Matrix
import android.os.Bundle
import android.os.LocaleList
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import androidx.activity.ComponentActivity
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.starucation.core.state.Screen
import com.starucation.app.ui.components.AutofillShield
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.screens.NewPasswordContent
import com.starucation.app.ui.screens.SignInContent
import com.starucation.app.ui.screens.TwoStepContent
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A ViewStructure that keeps every piece of text given to it, in it or any child. A node's autofill value is kept as
 * the platform's builder keeps it: the last one set wins (D-248 review: Compose sets it twice, from the text and then
 * from fillableData, and AssistStructure's builder stores only the last).
 */
class RecordingStructure(
    private val texts: MutableList<String> = mutableListOf(),
    private val values: MutableMap<RecordingStructure, String> = LinkedHashMap(),
) : ViewStructure() {
    val all: List<String> get() = texts + values.values.filter { it.isNotEmpty() }
    private var count = 0
    private val children = mutableMapOf<Int, RecordingStructure>()
    private fun keep(t: CharSequence?) { if (t != null && t.isNotEmpty()) texts += t.toString() }
    override fun setId(id: Int, packageName: String?, typeName: String?, entryName: String?) = Unit
    override fun setDimens(left: Int, top: Int, scrollX: Int, scrollY: Int, width: Int, height: Int) = Unit
    override fun setTransformation(matrix: Matrix?) = Unit
    override fun setElevation(elevation: Float) = Unit
    override fun setAlpha(alpha: Float) = Unit
    override fun setVisibility(visibility: Int) = Unit
    override fun setEnabled(state: Boolean) = Unit
    override fun setClickable(state: Boolean) = Unit
    override fun setLongClickable(state: Boolean) = Unit
    override fun setContextClickable(state: Boolean) = Unit
    override fun setFocusable(state: Boolean) = Unit
    override fun setFocused(state: Boolean) = Unit
    override fun setAccessibilityFocused(state: Boolean) = Unit
    override fun setCheckable(state: Boolean) = Unit
    override fun setChecked(state: Boolean) = Unit
    override fun setSelected(state: Boolean) = Unit
    override fun setActivated(state: Boolean) = Unit
    override fun setOpaque(opaque: Boolean) = Unit
    override fun setClassName(className: String?) = Unit
    override fun setContentDescription(contentDescription: CharSequence?) = keep(contentDescription)
    override fun setText(text: CharSequence?) = keep(text)
    override fun setText(text: CharSequence?, selectionStart: Int, selectionEnd: Int) = keep(text)
    override fun setTextStyle(size: Float, fgColor: Int, bgColor: Int, style: Int) = Unit
    override fun setTextLines(charOffsets: IntArray?, baselines: IntArray?) = Unit
    override fun setHint(hint: CharSequence?) = keep(hint)
    override fun getText(): CharSequence? = null
    override fun getTextSelectionStart(): Int = -1
    override fun getTextSelectionEnd(): Int = -1
    override fun getHint(): CharSequence? = null
    override fun getExtras(): Bundle = Bundle()
    override fun hasExtras(): Boolean = false
    override fun setChildCount(num: Int) { count = num }
    override fun addChildCount(num: Int): Int { val at = count; count += num; return at }
    override fun getChildCount(): Int = count
    override fun newChild(index: Int): ViewStructure = children.getOrPut(index) { RecordingStructure(texts, values) }
    override fun asyncNewChild(index: Int): ViewStructure = newChild(index)
    override fun getAutofillId(): AutofillId? = null
    override fun setAutofillId(id: AutofillId) = Unit
    override fun setAutofillId(parentId: AutofillId, virtualId: Int) = Unit
    override fun setAutofillType(type: Int) = Unit
    override fun setAutofillHints(hint: Array<out String>?) { hint?.forEach { texts += "hint:$it" } }
    override fun setAutofillValue(value: AutofillValue?) { if (value != null && value.isText) values[this] = value.textValue.toString() else values.remove(this) }
    override fun setAutofillOptions(options: Array<out CharSequence>?) = Unit
    override fun setInputType(inputType: Int) = Unit
    override fun setDataIsSensitive(sensitive: Boolean) { texts += "sensitive:$sensitive" }
    override fun asyncCommit() = Unit
    override fun setWebDomain(domain: String?) = Unit
    override fun setLocaleList(localeList: LocaleList?) = Unit
    override fun newHtmlInfoBuilder(tagName: String): HtmlInfo.Builder = throw UnsupportedOperationException()
    override fun setHtmlInfo(htmlInfo: HtmlInfo) = Unit
}

/**
 * D-248: other services that can read a private field's text. Autofill: Compose 1.11.4 makes every text field
 * autofillable (onFillData, ContentDataType.Text) and its view always important for autofill, so an autofill service
 * was given a private field's typed text in the structure, and the autofill session each change of it. A private field
 * now hides the screen from autofill while it is shown, and is no text to autofill; an ordinary field is the control.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class PrivateReadersTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val words = "Child One has asthma"
    private var shown by mutableStateOf(2)  // private fields shown: 2, 1 or 0 (then an ordinary field)

    private fun screen(private: Boolean) {
        shown = if (private) 2 else 0
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                var value by remember { mutableStateOf(words) }
                var other by remember { mutableStateOf("Other note") }
                androidx.compose.foundation.layout.Column {
                    if (shown > 0) {
                        PrivateTextInput(value, { value = it }) { guarded, privateField ->
                            OutlinedTextField(value, guarded, modifier = privateField then Modifier.semantics { contentDescription = "field" })
                        }
                    } else {
                        OutlinedTextField(value, { value = it }, modifier = Modifier.semantics { contentDescription = "field" })
                    }
                    if (shown > 1) {
                        PrivateTextInput(other, { other = it }) { guarded, privateField ->
                            OutlinedTextField(other, guarded, modifier = privateField then Modifier.semantics { contentDescription = "other" })
                        }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("field").performClick()
        compose.waitForIdle()
    }

    /** Every text the platform's autofill structure of this window holds, built from the top as the platform does. */
    private fun autofillTexts(): List<String> {
        val s = RecordingStructure()
        compose.runOnUiThread { compose.activity.window.decorView.dispatchProvideAutofillStructure(s, 0) }
        return s.all
    }

    private fun dataType() = compose.onNodeWithContentDescription("field", useUnmergedTree = true).fetchSemanticsNode()
        .config.getOrElseNullable(SemanticsProperties.ContentDataType) { null }

    private fun hostSetting(): Int {
        var mode = -1
        compose.runOnUiThread { mode = (compose.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)).importantForAutofill }
        return mode
    }

    /** Every text a structure that includes unimportant views holds, as a manual Autofill request builds it. */
    private fun everyViewTexts(): List<String> {
        val s = RecordingStructure()
        compose.runOnUiThread {
            compose.activity.window.decorView.dispatchProvideAutofillStructure(s, View.AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS)
        }
        return s.all
    }

    /**
     * Was the D-248 residual (cold review M1): a structure that includes unimportant views (a manual Autofill request,
     * PCC detection, compat mode, or the platform's include-all or trigger-on-unimportant flags) reads every child
     * whatever its importance, and held the private text. Compose writes a field's value twice, from its text and then
     * from its fillableData, and the platform's builder keeps the last; the private field's fillableData is empty
     * (S4), so the structure holds none of its text (round 2, part 2; the recorder keeps the last value, as the
     * platform does). The control below shows such a structure holds an ordinary field's text.
     */
    @Test
    fun aStructureWithUnimportantViewsHoldsNoPrivateText() {
        screen(private = true)
        val texts = everyViewTexts()
        // The private fields' nodes are in it (their content descriptions and sensitive marks), so this is not an
        // empty structure passing: the shield does not stop a request that includes unimportant views.
        assertTrue("field" in texts && "other" in texts && texts.count { it == "sensitive:true" } >= 2, "$texts")
        assertTrue(texts.none { words in it || "Other note" in it }, "$texts")
    }

    @Test
    fun controlAStructureWithUnimportantViewsHoldsAnOrdinaryFieldsText() {
        screen(private = false)
        assertTrue(everyViewTexts().any { words in it }, "${everyViewTexts()}")
    }

    @Test
    fun noAutofillStructureHoldsAPrivateFieldsText() {
        screen(private = true)
        assertTrue(autofillTexts().none { words in it || "Other note" in it }, "${autofillTexts()}")
    }

    @Test
    fun aPrivateFieldIsNoTextToAutofill() {
        screen(private = true)
        assertEquals(ContentDataType.None, dataType())
    }

    /** What Compose told the platform's autofill manager about the field (RecordingAutofillManager), after focus and typing. */
    private fun toldAutofill(private: Boolean): Pair<Boolean, List<String>> {
        RecordingAutofillManager.clear()
        screen(private)
        val field = compose.onNodeWithContentDescription("field", useUnmergedTree = true)
        val id = field.fetchSemanticsNode().id
        compose.onNodeWithContentDescription("field").performTextInput(" today")
        compose.waitForIdle()
        assertEquals("$words today", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text, "the typing reached the field")
        return (id in RecordingAutofillManager.entered) to RecordingAutofillManager.changed.filter { it.startsWith("$id:") }
    }

    /**
     * D-248 review S4: lever 1's effect, not only its property. Focusing and typing in a private field sends autofill
     * none of its values (Compose sends a value only for ContentDataType.Text).
     */
    @Test
    @Config(shadows = [RecordingAutofillManager::class])
    fun aPrivateFieldSendsAutofillNoValueWhenFocusedOrTyped() {
        val (_, values) = toldAutofill(private = true)
        assertEquals(emptyList(), values, "no value of the private field is sent")
    }

    /**
     * The residual S4 found (D-248 review, round 2): focusing a private field still tells autofill it was entered, so a
     * platform session starts for it. Compose 1.11.4 enters any field that has `onFillData`, which its text field core
     * sets with no opt-out, whatever the ContentDataType; the platform checks no importance for a virtual field
     * (Android 16, `notifyViewEnteredLocked`). The session gets the field's id and bounds, no text: the structure it
     * asks for holds none (lever 2) and no value is sent (above). This test pins it as it is; it flips if it is closed.
     */
    @Test
    @Config(shadows = [RecordingAutofillManager::class])
    fun residualAPrivateFieldIsStillEnteredForAutofill() {
        val (entered, _) = toldAutofill(private = true)
        assertTrue(entered, "the residual is as recorded")
    }

    /** The control: an ordinary field in the same setup is entered and its value sent, so the recording works. */
    @Test
    @Config(shadows = [RecordingAutofillManager::class])
    fun controlAnOrdinaryFieldIsEnteredAndItsValueSent() {
        val (entered, values) = toldAutofill(private = false)
        assertTrue(entered, "the ordinary field is entered")
        assertTrue(values.any { "$words today" in it }, "its value is sent: $values")
    }

    /** The field's accessibility node as a service that is not an accessibility tool asks for it (Android 14+). */
    private fun nodeForAService(): android.view.accessibility.AccessibilityNodeInfo? {
        val id = compose.onNodeWithContentDescription("field", useUnmergedTree = true).fetchSemanticsNode().id
        var info: android.view.accessibility.AccessibilityNodeInfo? = null
        compose.runOnUiThread {
            val view = compose.activity.window.decorView.findFocus()!!
            info = view.accessibilityNodeProvider?.createAccessibilityNodeInfo(id)
        }
        return info
    }

    @Test
    fun aPrivateFieldIsSensitiveForAccessibilityServices() {
        screen(private = true)
        val cfg = compose.onNodeWithContentDescription("field", useUnmergedTree = true).fetchSemanticsNode().config
        assertEquals(true, cfg.getOrElseNullable(SemanticsProperties.IsSensitiveData) { null })
        ToolAccessibilityManager.fromTool = false  // a service that is no accessibility tool asks
        assertEquals(null, nodeForAService(), "a service that is no accessibility tool is not given the node")
        ToolAccessibilityManager.fromTool = true
        assertTrue(nodeForAService() != null, "an accessibility tool (TalkBack) is still given it")
    }

    @Test
    fun controlAnOrdinaryFieldIsGivenToAccessibilityServices() {
        screen(private = false)
        ToolAccessibilityManager.fromTool = false
        assertTrue(nodeForAService() != null)
    }

    @Test
    fun controlAnOrdinaryFieldIsGivenToAutofill() {
        screen(private = false)
        assertTrue(autofillTexts().any { words in it }, "${autofillTexts()}")
        assertEquals(ContentDataType.Text, dataType())
    }

    @Test
    fun theScreensOwnSettingComesBackWhenTheLastPrivateFieldGoes() {
        screen(private = true)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, hostSetting())
        shown = 1  // one of the two private fields gone: still hidden
        compose.waitForIdle()
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, hostSetting())
        assertTrue(autofillTexts().none { words in it })
        shown = 0  // both gone, an ordinary field instead: the setting the view had, and autofill reads it again
        compose.waitForIdle()
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_AUTO, hostSetting())
        assertTrue(autofillTexts().any { words in it }, "${autofillTexts()}")
    }

    // ---- D-248 (a): per window, each host's own setting kept; (f): credentials keep autofill ----

    private val held: Map<*, *> get() =
        AutofillShield::class.java.getDeclaredField("held").apply { isAccessible = true }.get(AutofillShield) as Map<*, *>

    private fun texts(window: android.view.Window): List<String> {
        val s = RecordingStructure()
        compose.runOnUiThread { window.decorView.dispatchProvideAutofillStructure(s, 0) }
        return s.all
    }

    @Test
    fun eachWindowsHostIsCountedAndPutBackOnItsOwn() {
        // A dialog's or sheet's Compose view has a host of its own (its window's), so the shield is per window: two hosts
        // with different settings of their own, as two windows. (A text field in a dialog window never lets Compose go
        // idle in this Robolectric setup, so the windows themselves are on the device round.)
        compose.runOnUiThread {
            val context = compose.activity
            val screen = android.widget.FrameLayout(context).apply { importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_AUTO }
            val dialog = android.widget.FrameLayout(context).apply { importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES }
            val hidden = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            AutofillShield.cover(screen)
            AutofillShield.cover(screen)  // two private fields on the screen
            AutofillShield.cover(dialog)
            assertEquals(hidden, screen.importantForAutofill)
            assertEquals(hidden, dialog.importantForAutofill)
            AutofillShield.uncover(dialog)  // the dialog closes: its own setting back, the screen still hidden
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_YES, dialog.importantForAutofill)
            assertEquals(hidden, screen.importantForAutofill)
            AutofillShield.uncover(screen)  // one of the screen's two fields goes: still hidden
            assertEquals(hidden, screen.importantForAutofill)
            AutofillShield.uncover(screen)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_AUTO, screen.importantForAutofill)
            AutofillShield.uncover(screen)  // more than were covered: nothing changes, nothing breaks
            AutofillShield.cover(null)
            AutofillShield.uncover(null)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_AUTO, screen.importantForAutofill)
        }
        assertTrue(held.isEmpty(), "$held")
    }

    @Test
    fun aRecreatedScreenLeavesNoExclusionBehind() {
        screen(private = true)
        assertEquals(1, held.size)
        // A strong reference to the old host and its own setting: the map is weak, so a collection could empty it even
        // if the host were never let go (review).
        val oldHost = held.keys.single() as android.view.View
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertTrue(held.isEmpty(), "the old screen's host is let go: $held")
        // Compared with the platform's default, not the shield's own record of it, which a mutant could get wrong.
        assertEquals(android.view.View.IMPORTANT_FOR_AUTOFILL_AUTO, oldHost.importantForAutofill, "the old host's own setting is put back")
    }

    @Test
    fun controlSignInAndTheTwoStepCodeKeepAutofill() {
        var twoStep by mutableStateOf(false)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                if (twoStep) TwoStepContent(Screen.TwoStep(attemptsLeft = 5, wrong = false), {}, {})
                else SignInContent(Screen.SignIn(), "https://school.example", {}, { _, _ -> })
            }
        }
        compose.waitForIdle()
        val signIn = texts(compose.activity.window)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_AUTO, hostSetting())
        assertTrue(signIn.any { it.startsWith("hint:") && "password" in it.lowercase() }, "$signIn")
        assertTrue(signIn.any { it.startsWith("hint:") && ("username" in it.lowercase() || "email" in it.lowercase()) }, "$signIn")
        twoStep = true
        compose.waitForIdle()
        val code = texts(compose.activity.window)
        assertTrue(code.any { it.startsWith("hint:") && "otp" in it.lowercase() }, "$code")
    }

    @Test
    fun controlThePasswordChangeKeepsAutofill() {
        // The change from a temporary password (the app's only password change): a password manager may offer and
        // save the new password there.
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) {
                NewPasswordContent(Screen.NewPassword(rejected = null), {}, {})
            }
        }
        compose.waitForIdle()
        val change = texts(compose.activity.window)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_AUTO, hostSetting())
        assertTrue(change.any { it.startsWith("hint:") && "newpassword" in it.lowercase().replace("_", "") }, "$change")
    }
}
