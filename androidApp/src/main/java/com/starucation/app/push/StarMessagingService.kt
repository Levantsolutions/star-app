package com.starucation.app.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.starucation.app.StarApplication
import com.starucation.app.update.UpdateScheduling
import com.starucation.core.push.PushMessage
import com.starucation.core.push.parsePush

/**
 * Receives the content-free pushes (section 15). Nothing from the payload is shown;
 * the app fetches notifications from the platform and updates badges and Today.
 * Push is off on the platform until the owner sets the Firebase credentials; the app works without it.
 */
class StarMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val graph = (application as StarApplication).graph
        when (parsePush(message.data)) {
            PushMessage.NewNotifications -> graph.events.tryEmit(AppEvent.RefreshNotifications)
            PushMessage.ConfigChanged -> UpdateScheduling.runAfterPush(this)
            PushMessage.Ignored -> Unit
        }
    }

    override fun onNewToken(token: String) {
        // Registration needs a signed-in session; the graph re-registers every signed-in school.
        (application as StarApplication).graph.onNewPushToken(token)
    }
}

sealed interface AppEvent {
    data object RefreshNotifications : AppEvent
}
