package com.starucation.app

import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * Runs what a write to Compose state left queued on the main looper, so a write at a test's end is delivered before the
 * test ends. StarTestRunner calls it after every Robolectric test (D-162).
 *
 * Why (D-158): Compose sends the news of such a write through one dispatcher for the whole test JVM
 * (GlobalSnapshotManager on AndroidUiDispatcher.Main), and marks the news as sent until the main looper delivers it.
 * Robolectric discards the main looper's queue when a test ends; news still queued then is lost, the mark stays, and
 * no later test's window ever redraws for a state change made outside a composition (ShellSecureWindowTest waited for
 * a screen that never came).
 */
internal fun settleComposeState() = shadowOf(Looper.getMainLooper()).idle()
