package com.starucation.app

import android.app.Application
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.StarDropdownMenu
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals

/**
 * D-248 S10: for assist, the platform gives a FLAG_SECURE window only its root, marked assist-blocked (AssistStructure,
 * Android 16 bytecode), so every window that can show the signed-in shell's text must be secure too. The kit's dialog,
 * sheet and menu popup take the flag from the window they open over (Compose's secure policy Inherit, read at open):
 * secure over the signed-in shell, and not over a window that is not (the control).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class WindowsInheritSecureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun secure(flags: Int) = flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun open(shellSecure: Boolean, window: @Composable () -> Unit) {
        compose.runOnUiThread {
            if (shellSecure) compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        compose.setContent { StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false) { window() } }
        compose.waitForIdle()
    }

    private fun dialogFlags(): Int = checkNotNull(ShadowDialog.getLatestDialog()).window!!.attributes.flags

    /** The menu's popup window's flags: the newest root view that is not the activity's own (WindowManagerGlobal). */
    private fun popupFlags(): Int {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val wm = global.getMethod("getInstance").invoke(null)
        val names = global.getMethod("getViewRootNames").invoke(wm) as Array<*>
        val views = names.map { global.getMethod("getRootView", String::class.java).invoke(wm, it) as android.view.View }
        val popup = views.last { it !== compose.activity.window.decorView }
        return (popup.layoutParams as WindowManager.LayoutParams).flags
    }

    private val dialog: @Composable () -> Unit = { StarAlertDialog({}, title = "Title", confirmButton = { Text("OK") }) }
    private val sheet: @Composable () -> Unit = { StarBottomSheet({}) { Text("In the sheet") } }
    private val menu: @Composable () -> Unit = { StarDropdownMenu(expanded = true, onDismissRequest = {}) { Text("In the menu") } }
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    private val date: @Composable () -> Unit = {
        StarDatePickerDialog({}, confirmButton = { Text("OK") }, dismissButton = { Text("Cancel") }) {
            StarDatePicker(androidx.compose.material3.rememberDatePickerState())
        }
    }

    @Test fun theDateDialogOverTheSignedInShellIsSecure() { open(true, date); assertEquals(true, secure(dialogFlags())) }

    @Test fun controlTheDateDialogOverAWindowThatIsNotSecureIsNot() { open(false, date); assertEquals(false, secure(dialogFlags())) }

    /**
     * D-248 S1: the date dialog offers no typed date, so no ordinary text field opens in its window, whose Autofill
     * request would read a private field's text below. Material's toggle ("Switch to text input mode") is gone, and no
     * node takes text.
     */
    @Test
    fun theDateDialogHasNoTextFieldAndNoTypedDateToggle() {
        open(true, date)
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(
            androidx.compose.ui.semantics.SemanticsProperties.EditableText)).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithContentDescription("text input", substring = true, ignoreCase = true)
            .fetchSemanticsNodes().size, "no typed-date toggle")
        assertEquals(true, compose.onAllNodesWithText("OK").fetchSemanticsNodes().isNotEmpty(), "the dialog is open")
    }

    @Test fun aDialogOverTheSignedInShellIsSecure() { open(true, dialog); assertEquals(true, secure(dialogFlags())) }

    @Test fun aSheetOverTheSignedInShellIsSecure() { open(true, sheet); assertEquals(true, secure(dialogFlags())) }

    @Test fun aMenuPopupOverTheSignedInShellIsSecure() { open(true, menu); assertEquals(true, secure(popupFlags())) }

    @Test fun controlADialogOverAWindowThatIsNotSecureIsNot() { open(false, dialog); assertEquals(false, secure(dialogFlags())) }

    @Test fun controlASheetOverAWindowThatIsNotSecureIsNot() { open(false, sheet); assertEquals(false, secure(dialogFlags())) }

    @Test fun controlAMenuPopupOverAWindowThatIsNotSecureIsNot() { open(false, menu); assertEquals(false, secure(popupFlags())) }
}
