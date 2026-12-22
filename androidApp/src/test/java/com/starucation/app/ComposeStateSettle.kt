package com.starucation.app

import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * Runs what a write to Compose state left queued on the main looper. Call it after writing Compose state outside a
 * composition (ConcernDraft, for one) at the end of a test, so the write is delivered before the test ends.
 *
 * Why (D-158): Compose sends the news of such a write through one dispatcher for the whole test JVM
 * (GlobalSnapshotManager on AndroidUiDispatcher.Main), and marks the news as sent until the main looper delivers it.
 * Robolectric discards the main looper's queue when a test ends; news still queued then is lost, the mark stays, and
 * no later test's window ever redraws for a state change made outside a composition (ShellSecureWindowTest waited for
 * a screen that never came).
 */
internal fun settleComposeState() = shadowOf(Looper.getMainLooper()).idle()
