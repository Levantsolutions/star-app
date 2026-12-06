package com.starucation.app.ui.components

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * For text that must not outlive the screen (a safeguarding concern). Inside [content]:
 * - the keyboard is asked not to learn what is typed (IME_FLAG_NO_PERSONALIZED_LEARNING), so no word joins the
 *   phone's personal dictionary or suggestions;
 * - the text menu offers Paste and Select all only, never Copy or Cut, so nothing reaches the clipboard or the
 *   keyboard's clipboard history.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateTextInput(content: @Composable () -> Unit) {
    val platformToolbar = LocalTextToolbar.current
    val toolbar = remember(platformToolbar) { NoCopyToolbar(platformToolbar) }
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            val private = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    return connection
                }
            }
            next.startInputMethod(private)
        },
    ) {
        CompositionLocalProvider(LocalTextToolbar provides toolbar, content = content)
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
