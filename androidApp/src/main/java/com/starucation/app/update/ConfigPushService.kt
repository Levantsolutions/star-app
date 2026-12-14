package com.starucation.app.update

import android.content.Context
import android.content.Intent
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.starucation.app.BuildConfig
import com.starucation.core.update.ConfigPush
import com.starucation.core.update.UpdateSchedule

/**
 * Receives the silent "configuration changed" push (PLANNED-STEPS 1.1b, D-103).
 *
 * It handles the delivered intent itself and never passes it to the library, so the library's notification path
 * never runs and no notification is ever shown. A message is acted on only when it is exactly the config data
 * message ([ConfigPush.accepts]); it then starts the ordinary signed update 0 to 10 minutes later. Nothing is
 * read from the message beyond `kind` and `v`, nothing is stored and nothing is logged.
 */
class ConfigPushService : FirebaseMessagingService() {
    // Skipping the library also skips its delivery acknowledgement to Play services and its duplicate check; a
    // repeated push only joins the waiting update (D-103).
    override fun handleIntent(intent: Intent) {
        if (isConfigPush(intent)) UpdateScheduling.runAfterPush(this)
    }

    // Tokens are never read or sent anywhere by the app; the topic subscription is all it needs.
    override fun onNewToken(token: String) = Unit

    companion object {
        private const val RECEIVE = "com.google.android.c2dm.intent.RECEIVE"

        /** Only a delivered message that is exactly the config data message; every other intent is ignored. */
        internal fun isConfigPush(intent: Intent): Boolean {
            if (intent.action != RECEIVE) return false
            val extras = intent.extras ?: return false
            @Suppress("DEPRECATION")
            val data = extras.keySet().associateWith { extras.get(it) as? String }
            return ConfigPush.accepts(data)
        }
    }
}

/**
 * Starts the push only when the build carries all four values (docs/RUNBOOK.md, "Build configuration"). A build
 * without them simply has no push: the nightly and launch-time updates still run. The values come from CI secrets
 * at build time; no Firebase file or value is in the repository.
 */
object ConfigPushSetup {
    fun start(context: Context) {
        val options = options(BuildConfig.FCM_PROJECT_ID, BuildConfig.FCM_APP_ID, BuildConfig.FCM_API_KEY, BuildConfig.FCM_SENDER_ID)
            ?: return
        val topic = ConfigPush.topic(BuildConfig.CONFIG_ENV) ?: return
        // Push is optional: any failure here leaves the app on its nightly and launch-time updates.
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) FirebaseApp.initializeApp(context, options)
            FirebaseMessaging.getInstance().subscribeToTopic(topic)
        }
    }

    internal fun options(projectId: String, appId: String, apiKey: String, senderId: String): FirebaseOptions? {
        if (listOf(projectId, appId, apiKey, senderId).any { it.isBlank() }) return null
        return FirebaseOptions.Builder()
            .setProjectId(projectId)
            .setApplicationId(appId)
            .setApiKey(apiKey)
            .setGcmSenderId(senderId)
            .build()
    }
}
