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
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * For private text: a safeguarding concern, and text that can hold a child's health or personal details (see the
 * overload below). Inside [content]:
 * - the keyboard is asked not to learn what is typed (IME_FLAG_NO_PERSONALIZED_LEARNING); a keyboard may ignore the
 *   request, Gboard honours it;
 * - nothing can be copied or cut to the clipboard by any route: the text menu has no Copy or Cut, the clipboard the
 *   field sees takes nothing in (so TalkBack's Copy and Ctrl+C or Ctrl+X do nothing) while Paste still works, and the
 *   keyboard's own Copy and Cut buttons are refused at the input connection.
 * - a Cut that is refused must not delete the text either: every refused copy arms [guard] until the current event is
 *   over, and the field ignores a deletion that arrives while it is armed; a deletion that came just before its copy, in
 *   the same event, is put back ([CutGuard.pass]).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateTextInput(guard: CutGuard, content: @Composable () -> Unit) {
    val platformToolbar = LocalTextToolbar.current
    val platformClipboard = LocalClipboard.current
    val toolbar = remember(platformToolbar) { NoCopyToolbar(platformToolbar) }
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
    PrivateTextInput(guard) { field { guard.pass(value, it, onValueChange) } }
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
 * A cut is a copy and a delete, in either order: the copy is refused, so the delete must be too, or the words would
 * simply vanish. A refused copy arms the guard until the current event has been handled, and a shorter text arriving
 * meanwhile is the cut's delete and is ignored. Since Compose 1.11 a cut deletes first and copies straight after, in
 * the same event: so a refused copy also puts back the text a deletion took earlier in that event. Typing is never
 * held up. A copy without a delete (Copy, Ctrl+C) leaves the text alone, and the guard disarms.
 */
class CutGuard {
    private val main = Handler(Looper.getMainLooper())
    private var armed = false
    // The text before a deletion made in the current event, and where to put it back: until that event is over.
    private var undo: (() -> Unit)? = null

    fun arm() {
        armed = true
        // A deletion in this event is the first half of this refused cut: the text goes back as it was.
        undo?.invoke()
        undo = null
        main.post { armed = false }
    }

    /** Gives [new] to [apply], except the deletion of a refused cut (which is ignored, or put back by [arm]). */
    fun pass(old: String, new: String, apply: (String) -> Unit) {
        if (new.length < old.length) {
            if (armed) return
            undo = { apply(old) }
            main.post { undo = null }
        }
        apply(new)
    }
}
