package com.starucation.app

import android.app.Application
import com.starucation.app.update.UpdateScheduling
import com.starucation.core.update.UpdateSchedule

class StarApplication : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // A safeguarding concern being written is cleared the moment the screen turns off (D-065).
        com.starucation.app.ui.screens.ConcernDraft.watchScreenOff(this)
        // A photo the camera wrote just before the app stopped is deleted at the next start.
        com.starucation.app.platform.AndroidScratchFiles.scratch(this).sweep()
        // A document to sign left by a stop mid-view (API 26 to 29 only) is deleted at the next start (D-097).
        com.starucation.app.platform.SignView.sweep(this)
        // Failed-start counting happens in MainActivity, so background wake-ups (WorkManager, push) never count.
        graph.retryPendingSignOut()
        UpdateScheduling.scheduleNightly(this)
        if (UpdateSchedule.isStale(graph.configStore.state.lastSuccessMillis, System.currentTimeMillis())) {
            UpdateScheduling.runSoon(this)
        }
        // The silent config push (D-103); does nothing in a build without the push values.
        com.starucation.app.update.ConfigPushSetup.start(this)
    }
}
