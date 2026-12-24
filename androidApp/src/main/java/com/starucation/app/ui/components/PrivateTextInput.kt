package com.starucation.app.ui.components

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.FillableData
import androidx.compose.ui.autofill.createFromText
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.fillableData
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import java.util.WeakHashMap

/**
 * For private text: a safeguarding concern, and text that can hold a child's health or personal details (see the
 * overload below). Inside [content]:
 * - the keyboard is asked not to learn what is typed (IME_FLAG_NO_PERSONALIZED_LEARNING); a keyboard may ignore the
 *   request, Gboard honours it;
 * - the keyboard is asked for no extract view (IME_FLAG_NO_EXTRACT_UI, and IME_FLAG_NO_FULLSCREEN, which Compose
 *   also sets): a full-screen keyboard copies the text into a view of its own, outside every guard here. A keyboard
 *   that ignores IME_FLAG_NO_FULLSCREEN (usually in landscape) still shows no extract view, unless it shows that view
 *   itself (overriding onUpdateExtractingVisibility or calling setExtractViewShown). In AOSP's extract view Copy and
 *   Cut come back to this field's connection, which refuses them, and text-processing apps and Share are not offered
 *   (a keyboard's context cannot start an activity for a result: TextView.canShare, read in Android 14 and 16). It
 *   does offer the text classifier's suggested actions, which need no activity and run before the field's own menu
 *   handling, so one can open another app with the selected text, outside every guard here (read in Android 14 and
 *   16): this flag closes that for keyboards that keep AOSP's onUpdateExtractingVisibility (D-244, the device round);
 * - nothing can be copied or cut to the clipboard by any route on the field's side: the text menu keeps only Paste
 *   and Select all (no Copy, Cut or text-processing apps: [privateMenuKeeps]; the older menu through
 *   [NoCopyToolbar]), the clipboard the field sees takes nothing in (so TalkBack's Copy and Ctrl+C do nothing) while
 *   Paste still works, and the keyboard's own Copy and Cut buttons are refused at the input connection; Ctrl+X and
 *   the Cut key are taken before the field ([isCutKey]). A keyboard can still read the text through the connection
 *   (getExtractedText, getSelectedText, or getTextBeforeCursor and getTextAfterCursor), as it must to work, and copy
 *   it itself: that is outside the app's control.
 * - autofill never reads the text (D-248): Compose 1.11.4 makes every text field autofillable, with no opt-out of its
 *   own. While a private field is shown, the view above the screen's Compose view excludes its descendants from
 *   autofill ([AutofillShield]), so no ordinary autofill structure holds the text; and the field itself, given
 *   [content]'s modifier, is no text to autofill (ContentDataType.None) and shows autofill one unchanging empty value,
 *   so Compose sends the autofill session none of its values, and a structure that includes unimportant views (which
 *   the shield does not cover) holds the empty value, not the text (D-248 round 2; device round: D-250). Focusing
 *   it still tells autofill it was entered (its id and bounds, no text): Compose enters every text field, with no
 *   acceptable opt-out (the S4 residual). Other fields on that screen get no autofill meanwhile; sign-in and the
 *   step-up code have no private field;
 * - the keyboard is asked to offer no writing tools (Android 16, EditorInfo.setWritingToolsEnabled; D-248);
 * - the field's data is sensitive (D-248): on Android 14 and later its node is withheld from services that do not
 *   declare themselves accessibility tools (the declaration is the service's own; Play reviews it), while TalkBack
 *   and other tools keep it; every service still gets it below Android 14; the platform's filtering of its
 *   text-changed events is unverified;
 * - a Cut that is refused must not delete the text either: every refused copy arms [guard] until the current event is
 *   over, and the field ignores a deletion that arrives while it is armed; a deletion is held to the end of its event,
 *   so a refused copy just after it, in the same event, cancels it ([CutGuard.pass]). A cut that reaches the field
 *   (TalkBack's action; Ctrl+X and the Cut key are taken before it, this is their backup) is one call that deletes,
 *   then copies through [LocalClipboard].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateTextInput(guard: CutGuard, content: @Composable (privateField: Modifier) -> Unit) {
    val platformToolbar = LocalTextToolbar.current
    val platformClipboard = LocalClipboard.current
    val toolbar = remember(platformToolbar) { NoCopyToolbar(platformToolbar) }
    val view = LocalView.current
    DisposableEffect(view) {
        // The view above the Compose view: setContent always puts one there (ComposeView, a dialog's or a popup's layout).
        // A Compose view that is its window's root would have none, and its own structure is not excluded: not expected.
        val host = view.parent as? View
        AutofillShield.cover(host)
        onDispose { AutofillShield.uncover(host) }
    }
    val clipboard = remember(platformClipboard, guard) { PasteOnlyClipboard(platformClipboard, guard) }
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            val private = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    outAttributes.imeOptions = outAttributes.imeOptions or
                        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                        EditorInfo.IME_FLAG_NO_FULLSCREEN
                    // Android 16's writing tools rewrite a field's text, possibly off the phone: never a private one (D-248).
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) outAttributes.isWritingToolsEnabled = false
                    return NoCopyConnection(connection)
                }
            }
            next.startInputMethod(private)
        },
    ) {
        CompositionLocalProvider(
            LocalTextToolbar provides toolbar,
            LocalClipboard provides clipboard,
        ) {
            // Compose 1.11's text menu does not use LocalTextToolbar: its items are filtered here instead (D-228).
            // Ctrl+X and the Cut key never reach the field (D-228). After a refused cut the field is made again, so it
            // forgets the deletion it was refused: the same deletion typed later reaches the app (review, lastTextValue).
            val focus = remember { FocusRequester() }
            val refused = guard.refused
            Box(
                Modifier
                    .filterTextContextMenuComponents(::privateMenuKeeps)
                    .onPreviewKeyEvent { isCutKey(it.nativeKeyEvent) }
                    .focusRequester(focus)
                    .focusGroup(),
                propagateMinConstraints = true,
            ) {
                key(refused) { content(PrivateField) }
            }
            // The field made again keeps the person's place: it takes the focus back (only after a refused cut).
            LaunchedEffect(refused) { if (refused > 0) runCatching { focus.requestFocus() } }
        }
    }
}

/**
 * [PrivateTextInput] around one field, with its own [CutGuard]: for slip answers, notes, messages and other text that
 * can hold a child's health or personal details (MASVS-GAP-3). [field] gets the change handler to give its text field:
 * it passes every change on to [onValueChange] except the deletion half of a refused cut. Paste still works. It also
 * gets the modifier its text field must carry (D-248: no text to autofill).
 */
@Composable
fun PrivateTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    field: @Composable (onValueChange: (String) -> Unit, privateField: Modifier) -> Unit,
) {
    val guard = remember { CutGuard() }
    PrivateTextInput(guard) { privateField -> field({ guard.pass(value, it, onValueChange) }, privateField) }
}

/**
 * The modifier a private text field carries (D-248): it is no text to autofill, so Compose never sends its value; and
 * its data is sensitive, so on Android 14 and later Compose gives it only to accessibility tools (TalkBack is one), not
 * to other accessibility services; below 14 every service counts as a tool (androidx core), so nothing changes there.
 * ContentDataType.None alone stops only one of Compose 1.11.4's two value paths: it also sends the field's
 * `fillableData` whenever that changes, whatever the type, and its text field sets it to the whole text (D-248 review
 * S4, found by RecordingAutofillManager). So the field's fillableData is one empty value that never changes ([NoText]):
 * this modifier's semantics win over the text field's own for the same key, as for the type.
 */
private val PrivateField = Modifier.semantics {
    contentDataType = ContentDataType.None
    isSensitiveData = true
    NoText?.let { fillableData = it }
}

/** The one fillable value every private field shows autofill: empty, and the same object, so it never changes. */
private val NoText: FillableData? = FillableData.createFromText("")

/**
 * While a private field is shown, the view above the screen's Compose view excludes its descendants from autofill:
 * Compose's view always counts itself important (D-248). Counted, so two private fields need both gone before the
 * view's own setting is put back.
 */
internal object AutofillShield {
    private val held = WeakHashMap<View, IntArray>()  // per view: how many private fields, and its own setting

    fun cover(host: View?) {
        if (host == null) return
        val entry = held.getOrPut(host) { intArrayOf(0, host.importantForAutofill) }
        entry[0]++
        host.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    fun uncover(host: View?) {
        val entry = host?.let { held[it] } ?: return
        if (--entry[0] == 0) {
            host.importantForAutofill = entry[1]
            held.remove(host)
        }
    }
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
 * the same event: so a deletion is held until that event is over (ahead of any input or frame still queued, so typing
 * is never reordered), and a refused copy meanwhile cancels it. The app never sees a refused cut's deleted text. A copy
 * without a delete (Copy) leaves the text alone, and the guard disarms.
 */
class CutGuard {
    private val main = Handler(Looper.getMainLooper())
    private var armed = false
    private var held: Runnable? = null
    private val refusedCuts = mutableIntStateOf(0)

    /** How many cuts were refused: the field is made again after each (see [PrivateTextInput]). */
    val refused: Int get() = refusedCuts.intValue

    fun arm() {
        armed = true
        // A deletion held in this event is the first half of this refused cut: it never reaches the app.
        if (held != null) refusedCuts.intValue++
        drop()
        main.postAtFrontOfQueue { armed = false }
    }

    /**
     * Gives [new] to [apply], except a refused cut's deletion. A deletion is held to the end of the current event; a
     * later change in the same event replaces it, as it was made on the field's text with that deletion in it.
     */
    fun pass(old: String, new: String, apply: (String) -> Unit) {
        drop()
        when {
            new.length >= old.length -> apply(new)
            armed -> refusedCuts.intValue++ // the second half of a refused cut (the older order)
            else -> Runnable { held = null; apply(new) }.also { held = it; main.postAtFrontOfQueue(it) }
        }
    }

    private fun drop() {
        held?.let(main::removeCallbacks)
        held = null
    }
}

/**
 * What a private field's text menu keeps (D-228): Paste and Select all. Cut, Copy, text-processing apps (PROCESS_TEXT),
 * the system's suggested actions and anything later added are left out, so the selected text goes nowhere from it.
 */
internal fun privateMenuKeeps(component: TextContextMenuComponent): Boolean = privateMenuKeepsKey(component.key)

/** [privateMenuKeeps] by the item's key. */
internal fun privateMenuKeepsKey(key: Any): Boolean = key === TextContextMenuKeys.PasteKey || key === TextContextMenuKeys.SelectAllKey

/**
 * The app's text settings (D-228), set as the app starts, before any screen: the system's smart selection is off, so
 * no selected text is sent to the phone's text classifier and no text-processing apps are offered for it.
 */
object TextPrivacy {
    @OptIn(ExperimentalFoundationApi::class)
    fun apply() {
        ComposeFoundationFlags.isSmartSelectionEnabled = false
    }
}

/** Ctrl+X and the Cut key: a cut, never let through to a private field (D-228). */
internal fun isCutKey(event: android.view.KeyEvent): Boolean =
    event.keyCode == android.view.KeyEvent.KEYCODE_CUT ||
        (event.keyCode == android.view.KeyEvent.KEYCODE_X && event.isCtrlPressed)
