package com.starucation.app

import android.app.Application
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.starucation.app.ui.components.SecureWindow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** MASVS-GAP-1/2 (D-138): a screen with pupils' data keeps the window out of screenshots, recordings and Recents. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecureWindowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun secure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun theWindowIsSecureWhileASecureScreenShowsAndOnlyThen() {
        var shown by mutableStateOf(true)
        var second by mutableStateOf(true)
        compose.setContent {
            if (shown) SecureWindow()
            if (second) SecureWindow()
        }
        compose.waitForIdle()
        assertTrue(secure(), "secure while shown")
        // Two screens holding it: closing one keeps it.
        compose.runOnIdle { second = false }
        compose.waitForIdle()
        assertTrue(secure(), "still held by the other")
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        assertFalse(secure(), "released when the last one closes")
    }

    @Test
    fun aSecondWindowGetsItsOwnFlag() {
        // Two windows of the app (a new window, another task): each is secure while its own session screen shows (E2).
        val first = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val second = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        fun ComponentActivity.isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        com.starucation.app.ui.components.SecureFlag.acquire(first)
        com.starucation.app.ui.components.SecureFlag.acquire(second)
        assertTrue(first.isSecure(), "the first window")
        assertTrue(second.isSecure(), "the second window too")
        com.starucation.app.ui.components.SecureFlag.release(first)
        assertFalse(first.isSecure(), "the first released")
        assertTrue(second.isSecure(), "the second still held")
        com.starucation.app.ui.components.SecureFlag.release(second)
        assertFalse(second.isSecure(), "the second released")
    }
}
