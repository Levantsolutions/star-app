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
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A ViewStructure that keeps every piece of text given to it, in it or any child. */
class RecordingStructure(private val texts: MutableList<String> = mutableListOf()) : ViewStructure() {
    val all: List<String> get() = texts
    private var count = 0
    private val children = mutableMapOf<Int, RecordingStructure>()
    private fun keep(t: CharSequence?) { if (t != null && t.isNotEmpty()) texts += t.toString() }
    override fun setId(id: Int, packageName: String?, typeName: String?, entryName: String?) {}
    override fun setDimens(left: Int, top: Int, scrollX: Int, scrollY: Int, width: Int, height: Int) {}
    override fun setTransformation(matrix: Matrix?) {}
    override fun setElevation(elevation: Float) {}
    override fun setAlpha(alpha: Float) {}
    override fun setVisibility(visibility: Int) {}
    override fun setEnabled(state: Boolean) {}
    override fun setClickable(state: Boolean) {}
    override fun setLongClickable(state: Boolean) {}
    override fun setContextClickable(state: Boolean) {}
    override fun setFocusable(state: Boolean) {}
    override fun setFocused(state: Boolean) {}
    override fun setAccessibilityFocused(state: Boolean) {}
    override fun setCheckable(state: Boolean) {}
    override fun setChecked(state: Boolean) {}
    override fun setSelected(state: Boolean) {}
    override fun setActivated(state: Boolean) {}
    override fun setOpaque(opaque: Boolean) {}
    override fun setClassName(className: String?) {}
    override fun setContentDescription(contentDescription: CharSequence?) = keep(contentDescription)
    override fun setText(text: CharSequence?) = keep(text)
    override fun setText(text: CharSequence?, selectionStart: Int, selectionEnd: Int) = keep(text)
    override fun setTextStyle(size: Float, fgColor: Int, bgColor: Int, style: Int) {}
    override fun setTextLines(charOffsets: IntArray?, baselines: IntArray?) {}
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
    override fun newChild(index: Int): ViewStructure = children.getOrPut(index) { RecordingStructure(texts) }
    override fun asyncNewChild(index: Int): ViewStructure = newChild(index)
    override fun getAutofillId(): AutofillId? = null
    override fun setAutofillId(id: AutofillId) {}
    override fun setAutofillId(parentId: AutofillId, virtualId: Int) {}
    override fun setAutofillType(type: Int) {}
    override fun setAutofillHints(hint: Array<out String>?) { hint?.forEach { texts += "hint:$it" } }
    override fun setAutofillValue(value: AutofillValue?) { if (value != null && value.isText) keep(value.textValue) }
    override fun setAutofillOptions(options: Array<out CharSequence>?) {}
    override fun setInputType(inputType: Int) {}
    override fun setDataIsSensitive(sensitive: Boolean) { texts += "sensitive:$sensitive" }
    override fun asyncCommit() {}
    override fun setWebDomain(domain: String?) {}
    override fun setLocaleList(localeList: LocaleList?) {}
    override fun newHtmlInfoBuilder(tagName: String): HtmlInfo.Builder = throw UnsupportedOperationException()
    override fun setHtmlInfo(htmlInfo: HtmlInfo) {}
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
}
