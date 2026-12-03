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
        // Must run before any bundle is read: counts an unconfirmed start and rolls back after two.
        graph.updater.onAppStart()
        UpdateScheduling.scheduleNightly(this)
        if (UpdateSchedule.isStale(graph.bundles.state.lastSuccessMillis, System.currentTimeMillis())) {
            UpdateScheduling.runSoon(this)
        }
    }
}
