package com.starucation.app

import android.app.Application
import com.starucation.app.update.UpdateScheduling
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

open class StarApplication : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        // Before anything of Compose is loaded: no smart selection, so no selected text leaves the app that way (D-228).
        com.starucation.app.ui.components.TextPrivacy.apply()
        super.onCreate()
        graph = makeGraph()
        // A safeguarding concern being written is cleared the moment the screen turns off (D-065).
        com.starucation.app.ui.screens.ConcernDraft.watchScreenOff(this)
        // A photo the camera wrote just before the app stopped is deleted at the next start.
        com.starucation.app.platform.AndroidScratchFiles.scratch(this).sweep()
        // A document to sign left by a stop mid-view (API 26 to 29 only) is deleted at the next start (D-097).
        com.starucation.app.platform.SignView.sweep(this)
        // Failed-start counting happens in MainActivity, so background wake-ups (WorkManager, push) never count.
        // The rest of the start-up work runs in order, off the main thread, so the first frame is not held back
        // (PERF-9): the pending sign-out is decrypted, WorkManager is set up, then the config check. The sweeps above
        // stay first and on this thread, so they finish before any screen can open a photo or a document to sign.
        graph.scope.launch(Dispatchers.IO) {
            // A store that cannot be opened now keeps the pending sign-out for the next start, and never stops the app.
            @Suppress("TooGenericExceptionCaught")
            try { graph.retryPendingSignOut() } catch (ignored: Exception) { }
            UpdateScheduling.scheduleNightly(this@StarApplication)
            graph.updateIfDue(this@StarApplication)
        }
        // The silent config push (D-103); does nothing in a build without the push values.
        startConfigPush()
    }

    /** Starts the silent config push; a test application starts none, so a test never reaches Firebase (D-162). */
    internal open fun startConfigPush() = com.starucation.app.update.ConfigPushSetup.start(this)

    /** The app's graph; a test application gives one with software keys, as Robolectric has no Keystore. */
    internal open fun makeGraph(): AppGraph = AppGraph(this)
}
