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
        // Failed-start counting happens in MainActivity, so background wake-ups (WorkManager, push) never count.
        graph.retryPendingSignOut()
        UpdateScheduling.scheduleNightly(this)
        if (UpdateSchedule.isStale(graph.configStore.state.lastSuccessMillis, System.currentTimeMillis())) {
            UpdateScheduling.runSoon(this)
        }
    }
}
