package com.starucation.app

import android.app.Application
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * D-242: every route that can copy or cut a private field's text, end to end in this Robolectric setup (D-228's device
 * round items): the keys Compose 1.11 maps to copy and cut (its KeyMapping: Ctrl+C, Ctrl+Insert, Ctrl+NumPadInsert and
 * the Copy key copy; Ctrl+X and the Cut key cut; Shift+Delete is no cut there), the keyboard's own route on the field's
 * input connection (performContextMenuAction and sendKeyEvent, with a selection and while composing, in English and
 * Arabic), and undo and redo after a refused cut. For each: nothing of the text reaches the clipboard and the text stays.
 * An ordinary field in the same setup is the control: there each route really copies or cuts.
 */
@RunWith(StarTestRunner::class)
// The phone's character map for key chords (Robolectric's gives Ctrl+C a `c`, which Compose would type).
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi", shadows = [GenericKeyCharacterMap::class])
class PrivateRoutesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val clipboard get() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    private fun clipText(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    /** Every value the app's handler was given. */
    private val given = mutableListOf<String>()

    private val words = "Child One has asthma"
    private val arabic = "الطفل لديه ربو"

    /** A field holding [initial], private or [ordinary]; gives what the app holds. The field is focused. */
    private fun field(initial: String, ordinary: Boolean = false, rtl: Boolean = false, masked: Boolean = false): () -> String {
        var value by mutableStateOf(initial)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = rtl) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    val change: (String) -> Unit = { given += it; value = it }
                    if (masked) {
                        // As the step-up code fields are (D-167): masked, not a private input.
                        OutlinedTextField(value, change, modifier = Modifier.semantics { contentDescription = "field" },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    } else if (ordinary) {
                        OutlinedTextField(value, change, modifier = Modifier.semantics { contentDescription = "field" })
                    } else {
                        PrivateTextInput(value, change) { guarded, privateField ->
                            OutlinedTextField(value, guarded, modifier = privateField then Modifier.semantics { contentDescription = "field" })
                        }
                    }
                }
            }
        }
        node().performClick()
        compose.waitForIdle()
        clipboard.clearPrimaryClip()
        return { value }
    }

    private fun node() = compose.onNodeWithContentDescription("field")

    private fun SemanticsNodeInteraction.select(start: Int, end: Int) {
        performSemanticsAction(SemanticsActions.SetSelection) { it(start, end, false) }
        compose.waitForIdle()
    }

    /** The field shows [text] (as text: while composing, the composed part carries an underline). */
    private fun SemanticsNodeInteraction.shows(text: String) =
        assertEquals(text, fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

    /** The focused field's input connection, as the keyboard gets it (through PrivateTextInput's interceptor). */
    private fun connection(): InputConnection {
        var made: InputConnection? = null
        compose.runOnUiThread {
            val focused: View? = compose.activity.window.decorView.findFocus()
            made = focused?.onCreateInputConnection(EditorInfo())
        }
        return assertNotNull(made, "the focused field gives the keyboard a connection")
    }

    private fun onUi(block: () -> Unit) {
        compose.runOnUiThread(block)
        compose.waitForIdle()
    }

    /** After a route on a private field: nothing of [text] on the clipboard, the app and the field hold [text]. */
    private fun nothingLeft(value: () -> String, text: String) {
        assertTrue(clipText()?.let { it.isNotEmpty() && (it in text || text.contains(it)) } != true, "clipboard: ${clipText()}")
        assertEquals(text, value())
        node().shows(text)
        assertEquals(emptyList(), given.filter { it != text }, "the app never saw the text change")
    }

    private fun keys(block: KeyInjectionScope.() -> Unit) {
        node().performKeyInput(block)
        compose.waitForIdle()
    }

    private fun press(block: KeyInjectionScope.() -> Unit) = block

    private fun ctrl(key: Key) = press { withKeyDown(Key.CtrlLeft) { pressKey(key) } }

    private val shiftDelete = press { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }

    private val copyKeys = listOf("Ctrl+C" to ctrl(Key.C), "Ctrl+Insert" to ctrl(Key.Insert),
        "Ctrl+NumPadInsert" to ctrl(Key.NumPadInsert), "Copy" to press { pressKey(Key.Copy) })
    private val cutKeys = listOf("Ctrl+X" to ctrl(Key.X), "Cut" to press { pressKey(Key.Cut) })

    @Test
    fun noCopyKeyCopiesAPrivateField() {
        val value = field(words)
        for ((name, press) in copyKeys) {
            node().select(0, 9)
            keys(press)
            assertEquals(null, clipText(), name)
            nothingLeft(value, words)
        }
    }

    @Test
    fun noCutKeyCutsAPrivateField() {
        val value = field(words)
        for ((name, press) in cutKeys + ("Shift+Delete" to shiftDelete)) {
            node().select(6, 9)
            keys(press)
            assertEquals(null, clipText(), name)
            nothingLeft(value, words)
        }
    }

    @Test
    fun controlEachCopyKeyCopiesAnOrdinaryField() {
        val value = field(words, ordinary = true)
        for ((name, press) in copyKeys) {
            clipboard.clearPrimaryClip()
            node().select(0, 9)
            keys(press)
            assertEquals("Child One", clipText(), name)
        }
        assertEquals(words, value())
    }

    @Test
    fun controlEachCutKeyCutsAnOrdinaryField() {
        val value = field(words, ordinary = true)
        for ((name, press) in cutKeys) {
            clipboard.clearPrimaryClip()
            node().performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(words)) }
            compose.waitForIdle()
            node().select(6, 10)
            keys(press)
            assertEquals("One ", clipText(), name)
            assertEquals("Child has asthma", value(), name)
        }
        // Shift+Delete is not a cut in Compose 1.11 (its KeyMapping has no such chord): nothing is copied there either.
        clipboard.clearPrimaryClip()
        node().select(0, 5)
        keys(shiftDelete)
        assertEquals(null, clipText())
    }

    /** The keyboard's own copy and cut, by menu action and by key, on [text] selected or being composed. */
    private fun keyboardRoutes(value: () -> String, text: String, composing: Boolean) {
        val routes = listOf<Pair<String, (InputConnection) -> Unit>>(
            "menu copy" to { it.performContextMenuAction(android.R.id.copy) },
            "menu cut" to { it.performContextMenuAction(android.R.id.cut) },
            "key copy" to { it.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_COPY)); it.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_COPY)) },
            "key cut" to { it.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_CUT)); it.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_CUT)) },
        )
        var expected = text
        if (composing) {
            val ic = connection()
            onUi { ic.setComposingText(" x", 1) }
            expected = value()
            assertTrue(expected.endsWith(" x"), "composing reaches the app: $expected")
            given.clear()
            given += expected
        }
        for ((name, route) in routes) {
            val ic = connection()  // a fresh connection for each route, then a plain key on it (as keyboardChords)
            onUi { ic.setSelection(0, 5) }
            onUi { route(ic) }
            assertEquals(null, clipText(), name)
            nothingLeft(value, expected)
            onUi { ic.setSelection(expected.length, expected.length) }
            chord(ic, android.view.KeyEvent.KEYCODE_Z, 0)
            assertEquals(expected + "z", value(), "after $name, a plain key on the same connection reaches the field")
            chord(ic, android.view.KeyEvent.KEYCODE_DEL, 0)
            assertEquals(expected, value(), "and its deletion")
            given.clear()
            given += expected
        }
    }

    private val ctrlMeta = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
    private val shiftMeta = android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON

    /** The shortcut keys a keyboard can send through the connection (D-244): key code and modifier state. */
    private val connectionChords = listOf(
        "Ctrl+C" to (android.view.KeyEvent.KEYCODE_C to ctrlMeta),
        "Ctrl+X" to (android.view.KeyEvent.KEYCODE_X to ctrlMeta),
        "Ctrl+Insert" to (android.view.KeyEvent.KEYCODE_INSERT to ctrlMeta),
        "Shift+Delete" to (android.view.KeyEvent.KEYCODE_FORWARD_DEL to shiftMeta),
    )

    /**
     * Sends [code] with [meta] down and up through the keyboard's connection, as a keyboard's shortcut keys do. The
     * events carry no FLAG_SOFT_KEYBOARD: Compose reads the key and its modifiers, not that flag.
     */
    private fun chord(ic: InputConnection, code: Int, meta: Int) = onUi {
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_UP, code, 0, meta))
    }

    /**
     * The keyboard's shortcut keys on [text], selected or being composed: nothing copied, the text unchanged. Each key
     * goes through a fresh connection, and after it a plain key through that same connection must reach the field
     * (then is deleted): so a refusal never passes by not arriving, and a field made again never leaves later keys on
     * a stale connection (D-244 review).
     */
    private fun keyboardChords(value: () -> String, text: String, composing: Boolean) {
        var expected = text
        if (composing) {
            val ic = connection()
            onUi { ic.setComposingText(" x", 1) }
            expected = value()
            assertTrue(expected.endsWith(" x"), "composing reaches the app: $expected")
            given.clear()
            given += expected
        }
        for ((name, key) in connectionChords) {
            val ic = connection()
            onUi { ic.setSelection(0, 5) }
            chord(ic, key.first, key.second)
            assertEquals(null, clipText(), name)
            nothingLeft(value, expected)
            onUi { ic.setSelection(expected.length, expected.length) }
            chord(ic, android.view.KeyEvent.KEYCODE_Z, 0)
            assertEquals(expected + "z", value(), "after $name, a plain key on the same connection reaches the field")
            chord(ic, android.view.KeyEvent.KEYCODE_DEL, 0)
            assertEquals(expected, value(), "and its deletion")
            given.clear()
            given += expected
        }
    }

    @Test
    fun theKeyboardsShortcutKeysNeverCopyOrCutAPrivateField() = keyboardChords(field(words), words, composing = false)

    @Test
    fun theKeyboardsShortcutKeysNeverCopyOrCutAPrivateFieldWhileComposing() = keyboardChords(field(words), words, composing = true)

    @Test
    fun theKeyboardsShortcutKeysNeverCopyOrCutAPrivateFieldInArabic() =
        keyboardChords(field(arabic, rtl = true), arabic, composing = false)

    @Test
    fun theKeyboardsShortcutKeysNeverCopyOrCutAPrivateFieldInArabicWhileComposing() =
        keyboardChords(field(arabic, rtl = true), arabic, composing = true)

    @Test
    fun controlTheKeyboardsShortcutKeysCopyAndCutAnOrdinaryField() {
        val value = field(words, ordinary = true)
        val ic = connection()
        for ((name, key, copied) in listOf(Triple("Ctrl+C", android.view.KeyEvent.KEYCODE_C, "Child"),
                                           Triple("Ctrl+Insert", android.view.KeyEvent.KEYCODE_INSERT, "Child"))) {
            clipboard.clearPrimaryClip()
            onUi { ic.setSelection(0, 5) }
            chord(ic, key, ctrlMeta)
            assertEquals(copied, clipText(), name)
        }
        clipboard.clearPrimaryClip()
        onUi { ic.setSelection(0, 6) }
        chord(ic, android.view.KeyEvent.KEYCODE_X, ctrlMeta)
        assertEquals("Child ", clipText(), "Ctrl+X")
        assertEquals("One has asthma", value())
        // Shift+Delete is no cut in Compose 1.11.4 (its KeyMapping): nothing is copied on an ordinary field either.
        clipboard.clearPrimaryClip()
        onUi { ic.setSelection(0, 3) }
        chord(ic, android.view.KeyEvent.KEYCODE_FORWARD_DEL, shiftMeta)
        assertEquals(null, clipText(), "Shift+Delete")
    }

    @Test
    fun theKeyboardsCopyAndCutNeverReachAPrivateField() = keyboardRoutes(field(words), words, composing = false)

    @Test
    fun theKeyboardsCopyAndCutNeverReachAPrivateFieldWhileComposing() = keyboardRoutes(field(words), words, composing = true)

    @Test
    fun theKeyboardsCopyAndCutNeverReachAPrivateFieldInArabic() = keyboardRoutes(field(arabic, rtl = true), arabic, composing = false)

    @Test
    fun theKeyboardsCopyAndCutNeverReachAPrivateFieldInArabicWhileComposing() =
        keyboardRoutes(field(arabic, rtl = true), arabic, composing = true)

    @Test
    fun controlTheKeyboardsCopyAndCutWorkOnAnOrdinaryField() {
        val value = field(words, ordinary = true)
        val ic = connection()
        onUi { ic.setSelection(0, 5) }
        onUi { ic.performContextMenuAction(android.R.id.copy) }
        assertEquals("Child", clipText(), "menu copy")
        clipboard.clearPrimaryClip()
        onUi { ic.setSelection(0, 6) }
        onUi { ic.performContextMenuAction(android.R.id.cut) }
        assertEquals("Child ", clipText(), "menu cut")
        assertEquals("One has asthma", value())
        clipboard.clearPrimaryClip()
        onUi { ic.setSelection(0, 3) }
        onUi { ic.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_COPY)) }
        assertEquals("One", clipText(), "key copy")
    }

    @Test
    fun aMaskedCodeFieldCopiesAndCutsNothingByAnyRoute() {
        // D-248 S6: the step-up code fields are masked (D-167), not private inputs; Compose offers no copy or cut on a
        // password field. Every key and keyboard route, as on the private fields: nothing reaches the clipboard and the
        // code stays.
        val code = "482913"
        val value = field(code, masked = true)
        for ((name, chordKey) in connectionChords) {
            val ic = connection()
            clipboard.clearPrimaryClip()
            onUi { ic.setSelection(0, 3) }
            chord(ic, chordKey.first, chordKey.second)
            assertEquals(null, clipText(), name)
            assertEquals(code, value(), name)
        }
        for (id in listOf(android.R.id.copy, android.R.id.cut)) {
            val ic = connection()
            onUi { ic.setSelection(0, 3) }
            onUi { ic.performContextMenuAction(id) }
            assertEquals(null, clipText(), "menu $id")
            assertEquals(code, value())
        }
        for (key in listOf(android.view.KeyEvent.KEYCODE_COPY, android.view.KeyEvent.KEYCODE_CUT)) {
            val ic = connection()
            onUi { ic.setSelection(0, 3) }
            chord(ic, key, 0)
            assertEquals(null, clipText(), "key $key")
            assertEquals(code, value())
        }
        // Compose's own keys on the field, as a hardware keyboard sends them.
        // (The controls above show each of these routes copying or cutting an ordinary field in this same setup.)
        for ((name, keys) in copyKeys + cutKeys) {
            node().select(0, 3)
            keys(keys)
            assertEquals(null, clipText(), name)
            assertEquals(code, value(), name)
        }
    }

    /** An input connection that records every call made to it. */
    private fun recording(calls: MutableList<String>): InputConnection =
        java.lang.reflect.Proxy.newProxyInstance(InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java)) { _, method, args ->
            val detail = args.orEmpty().joinToString(",") { a ->
                if (a is android.view.KeyEvent) "key(${a.action},${a.keyCode},${a.metaState})" else "$a"
            }
            calls += "${method.name}($detail)"
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> true
                Int::class.javaPrimitiveType -> 0
                else -> null
            }
        } as InputConnection

    /**
     * The connection inside Compose's own wrapper (NullableInputConnectionWrapper, Compose 1.11.4: a private field
     * `delegate`), read by reflection: what the field's request made.
     */
    private fun unwrapped(ic: InputConnection): InputConnection {
        var type: Class<*>? = ic.javaClass
        while (type != null && type.declaredFields.none { it.name == "delegate" }) type = type.superclass
        val field = assertNotNull(type, "Compose wraps the connection in a class with a delegate: ${ic.javaClass}")
            .getDeclaredField("delegate").apply { isAccessible = true }
        return field.get(ic) as InputConnection
    }

    @Test
    fun aPrivateFieldGivesTheKeyboardItsConnectionThroughNoCopyConnection() {
        // D-244 review (T208-6): the routes above pass with the clipboard guard alone, so the wrapping is pinned here.
        field(words)
        val inner = unwrapped(connection())
        assertTrue(inner is com.starucation.app.ui.components.NoCopyConnection, "the private field's connection: ${inner.javaClass}")
    }

    @Test
    fun controlAnOrdinaryFieldsConnectionIsNotWrapped() {
        field(words, ordinary = true)
        assertTrue(unwrapped(connection()) !is com.starucation.app.ui.components.NoCopyConnection)
    }

    @Test
    fun theKeyboardsCopyAndCutNeverReachTheWrappedConnection() {
        // D-244: NoCopyConnection on its own (in the routes above the clipboard guard stands behind it too).
        val calls = mutableListOf<String>()
        val guarded = com.starucation.app.ui.components.NoCopyConnection(recording(calls))
        fun key(code: Int) = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
        assertTrue(!guarded.performContextMenuAction(android.R.id.copy), "menu copy refused")
        assertTrue(!guarded.performContextMenuAction(android.R.id.cut), "menu cut refused")
        assertTrue(!guarded.sendKeyEvent(key(android.view.KeyEvent.KEYCODE_COPY)), "copy key refused")
        assertTrue(!guarded.sendKeyEvent(key(android.view.KeyEvent.KEYCODE_CUT)), "cut key refused")
        assertEquals(emptyList(), calls, "nothing reached the wrapped connection")
        // Everything else is passed on as it is, its arguments unchanged. (ConcernScreenTest pins the four refusals
        // with Paste and Select all; this test stays for the keys, the text and the selection passed on with them.)
        val up = android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_A, 0, ctrlMeta)
        assertTrue(guarded.performContextMenuAction(android.R.id.paste))
        assertTrue(guarded.performContextMenuAction(android.R.id.selectAll))
        assertTrue(guarded.sendKeyEvent(key(android.view.KeyEvent.KEYCODE_A)))
        assertTrue(guarded.sendKeyEvent(up))
        assertTrue(guarded.sendKeyEvent(key(android.view.KeyEvent.KEYCODE_PASTE)))
        guarded.commitText("x", 1)
        guarded.setSelection(2, 4)
        assertEquals(
            listOf("performContextMenuAction(${android.R.id.paste})", "performContextMenuAction(${android.R.id.selectAll})",
                "sendKeyEvent(key(0,${android.view.KeyEvent.KEYCODE_A},0))",
                "sendKeyEvent(key(1,${android.view.KeyEvent.KEYCODE_A},$ctrlMeta))",
                "sendKeyEvent(key(0,${android.view.KeyEvent.KEYCODE_PASTE},0))", "commitText(x,1)", "setSelection(2,4)"),
            calls,
        )
    }

    @Test
    fun undoAndRedoAfterARefusedCutNeverBringBackOrHideText() {
        val value = field(words)
        node().select(6, 10)
        keys(ctrl(Key.X))
        nothingLeft(value, words)
        for ((name, press) in listOf("Ctrl+Z" to ctrl(Key.Z), "Ctrl+Shift+Z" to press { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Z) } } }, "Ctrl+Y" to ctrl(Key.Y))) {
            keys(press)
            // The field shows only what the app holds, and the app holds the text whole.
            val shown = node().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            assertEquals(value(), shown, name)
            assertEquals(words, value(), name)
        }
        assertEquals(null, clipText())
    }

    @Test
    fun controlUndoOnAnOrdinaryFieldBringsBackACut() {
        val value = field(words, ordinary = true)
        node().select(6, 10)
        keys(ctrl(Key.X))
        assertEquals("Child has asthma", value())
        keys(ctrl(Key.Z))
        assertEquals(words, value(), "undo works in this setup")
    }
}
