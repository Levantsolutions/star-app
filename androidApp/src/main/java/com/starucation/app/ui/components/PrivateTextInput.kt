package com.starucation.app.ui.components

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString

/**
 * For private text: a safeguarding concern, and text that can hold a child's health or personal details (see the
 * overload below). Inside [content]:
 * - the keyboard is asked not to learn what is typed (IME_FLAG_NO_PERSONALIZED_LEARNING); a keyboard may ignore the
 *   request, Gboard honours it;
 * - nothing can be copied or cut to the clipboard by any route: the text menu has no Copy or Cut, the clipboard the
 *   field sees takes nothing in (so TalkBack's Copy and Ctrl+C or Ctrl+X do nothing) while Paste still works, and the
 *   keyboard's own Copy and Cut buttons are refused at the input connection.
 * - a Cut that is refused must not delete the text either: every refused copy arms [guard] until the current event is
 *   over, and the field ignores a deletion that arrives while it is armed ([CutGuard.allows]).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateTextInput(guard: CutGuard, content: @Composable () -> Unit) {
    val platformToolbar = LocalTextToolbar.current
    val platformClipboardManager = LocalClipboardManager.current
    val platformClipboard = LocalClipboard.current
    val toolbar = remember(platformToolbar) { NoCopyToolbar(platformToolbar) }
    val clipboardManager = remember(platformClipboardManager, guard) { PasteOnlyClipboardManager(platformClipboardManager, guard) }
    val clipboard = remember(platformClipboard, guard) { PasteOnlyClipboard(platformClipboard, guard) }
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            val private = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    return NoCopyConnection(connection)
                }
            }
            next.startInputMethod(private)
        },
    ) {
        CompositionLocalProvider(
            LocalTextToolbar provides toolbar,
            LocalClipboardManager provides clipboardManager,
            LocalClipboard provides clipboard,
            content = content,
        )
    }
}

/**
 * [PrivateTextInput] around one field, with its own [CutGuard]: for slip answers, notes, messages and other text that
 * can hold a child's health or personal details (MASVS-GAP-3). [field] gets the change handler to give its text field:
 * it passes every change on to [onValueChange] except the deletion half of a refused cut. Paste still works.
 */
@Composable
fun PrivateTextInput(value: String, onValueChange: (String) -> Unit, field: @Composable (onValueChange: (String) -> Unit) -> Unit) {
    val guard = remember { CutGuard() }
    PrivateTextInput(guard) { field { if (guard.allows(value, it)) onValueChange(it) } }
}

/** The phone's text menu without Copy and Cut. */
private class NoCopyToolbar(private val inner: TextToolbar) : TextToolbar {
    override val status: TextToolbarStatus get() = inner.status

    override fun hide() = inner.hide()

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) = inner.showMenu(rect, null, onPasteRequested, null, onSelectAllRequested)
}

/** Reads from the phone's clipboard (Paste), never writes to it (Copy, Cut). */
private class PasteOnlyClipboardManager(private val inner: ClipboardManager, private val guard: CutGuard) : ClipboardManager {
    override fun getText(): AnnotatedString? = inner.getText()
    override fun setText(annotatedString: AnnotatedString) = guard.arm()
    override fun hasText(): Boolean = inner.hasText()
    override fun getClip(): ClipEntry? = inner.getClip()
    override fun setClip(clipEntry: ClipEntry?) = guard.arm()
    override val nativeClipboard: NativeClipboard get() = inner.nativeClipboard
}

private class PasteOnlyClipboard(private val inner: Clipboard, private val guard: CutGuard) : Clipboard {
    override suspend fun getClipEntry(): ClipEntry? = inner.getClipEntry()
    override suspend fun setClipEntry(clipEntry: ClipEntry?) = guard.arm()
    override val nativeClipboard: NativeClipboard get() = inner.nativeClipboard
}

/** Refuses the keyboard's own Copy and Cut, whether sent as a menu action or as a key. */
internal class NoCopyConnection(inner: InputConnection) : InputConnectionWrapper(inner, false) {
    override fun performContextMenuAction(id: Int): Boolean =
        if (id == android.R.id.copy || id == android.R.id.cut) false else super.performContextMenuAction(id)

    override fun sendKeyEvent(event: KeyEvent): Boolean =
        if (event.keyCode == KeyEvent.KEYCODE_COPY || event.keyCode == KeyEvent.KEYCODE_CUT) false else super.sendKeyEvent(event)
}

/**
 * Cut is copy, then delete. The copy is refused, so the delete must be too, or the words would simply vanish. A
 * refused copy arms the guard until the current event has been handled; a shorter text arriving meanwhile is the
 * cut's delete and is ignored. A copy without a delete (Copy, Ctrl+C) leaves the text alone, and the guard disarms.
 */
class CutGuard {
    private val main = Handler(Looper.getMainLooper())
    private var armed = false

    fun arm() {
        armed = true
        main.post { armed = false }
    }

    /** False for a deletion that is the second half of a refused cut. */
    fun allows(old: String, new: String): Boolean = !(armed && new.length < old.length)
}
