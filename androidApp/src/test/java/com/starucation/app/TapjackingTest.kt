package com.starucation.app

import android.app.Application
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.starucation.app.ui.components.SecureWindow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-262 (MASVS-PLATFORM-3's tapjacking residual): while a secure screen shows (a real session's shell, SecureWindow), a
 * tap the system marks as having passed through another app's window covering ours is dropped; a plain tap still works.
 * A window with no secure screen (the demo, Welcome) takes both, as before. On the real activity the shell is the only
 * holder (ShellSecureWindowTest); what a phone's overlays do is for the device round (docs/DEVICE-ROUND.md).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TapjackingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var clicks = 0

    /** A tap in the middle of the window, as one finger's down and up; [obscured] as when an overlay covers us. */
    private fun tap(obscured: Boolean) {
        val root = compose.activity.window.decorView
        val x = root.width / 2f
        val y = root.height / 2f
        val flags = if (obscured) MotionEvent.FLAG_WINDOW_IS_OBSCURED else 0
        val at = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val coords = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }
            val event = MotionEvent.obtain(
                at, at + if (action == MotionEvent.ACTION_UP) 50 else 0, action, 1, arrayOf(pointer), arrayOf(coords),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags,
            )
            compose.runOnUiThread { root.dispatchTouchEvent(event) }
            event.recycle()
        }
        compose.waitForIdle()
    }

    private fun content(secure: () -> Boolean) = compose.setContent {
        if (secure()) SecureWindow()
        Box(Modifier.fillMaxSize().clickable { clicks++ })
    }

    @Test
    fun aSecureScreenDropsATapThroughAnotherAppsWindowAndTakesAPlainOne() {
        content { true }
        assertTrue(compose.activity.window.decorView.filterTouchesWhenObscured, "the window's root filters")
        tap(obscured = true)
        assertEquals(0, clicks, "a tap through an overlay is dropped")
        tap(obscured = false)
        assertEquals(1, clicks, "a plain tap still works")
    }

    @Test
    fun aWindowWithNoSecureScreenTakesBothAsBefore() {
        content { false }
        assertFalse(compose.activity.window.decorView.filterTouchesWhenObscured)
        tap(obscured = true)
        tap(obscured = false)
        assertEquals(2, clicks, "the demo and Welcome are not filtered")
    }

    @Test
    fun theFilterGoesWithTheLastSecureScreen() {
        var shown by mutableStateOf(true)
        content { shown }
        assertTrue(compose.activity.window.decorView.filterTouchesWhenObscured)
        shown = false
        compose.waitForIdle()
        assertFalse(compose.activity.window.decorView.filterTouchesWhenObscured, "signed out: no filter left behind")
        tap(obscured = true)
        assertEquals(1, clicks)
    }
}
