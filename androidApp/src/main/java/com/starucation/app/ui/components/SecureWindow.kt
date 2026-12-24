package com.starucation.app.ui.components

import android.app.Activity
import android.os.Build
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * While this is in the composition, the window is secure: no screenshots, no screen recording, and a
 * blank thumbnail in the recent apps list (FLAG_SECURE). Nested uses are counted. Touches that reach the window through
 * another app's window covering it are dropped too (tapjacking, MASVS-PLATFORM-3, D-262), so an overlay cannot trick a
 * pay, sign, consent or sign-out tap in a real session; the demo and Welcome hold none of this.
 */
@Composable
fun SecureWindow() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity) {
        SecureFlag.acquire(activity)
        onDispose { SecureFlag.release(activity) }
    }
}

internal object SecureFlag {
    /** Holders per window: a second window of the app (a new window, another task) gets its own flag (E2). */
    private val holders = java.util.WeakHashMap<Activity, Int>()

    /** How many holders [activity]'s window has; for tests. */
    internal fun holdersOf(activity: Activity): Int = holders[activity] ?: 0

    fun acquire(activity: Activity) {
        val before = holders[activity] ?: 0
        holders[activity] = before + 1
        if (before == 0) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            // The window's root drops a touch the system marks as passed through another app's window (D-262).
            activity.window.decorView.filterTouchesWhenObscured = true
            // Android 13 and later: no snapshot of the app for Recents either (MASVS-GAP-2, D-138).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
        }
    }

    fun release(activity: Activity) {
        val left = ((holders[activity] ?: 0) - 1).coerceAtLeast(0)
        if (left == 0) holders.remove(activity) else holders[activity] = left
        if (left == 0) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            activity.window.decorView.filterTouchesWhenObscured = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(true)
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
