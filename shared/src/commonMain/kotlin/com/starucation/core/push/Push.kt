package com.starucation.core.push

/**
 * Push messages are content-free (section 15). The app accepts exactly the
 * platform's two kinds and ignores anything else, so a push can never carry
 * personal data onto the lock screen or trigger an unknown action.
 */
sealed interface PushMessage {
    /** title "STARUCATION", body "You have new notifications." -> fetch notifications, update badges and Today. */
    data object NewNotifications : PushMessage
    /** Content-free silent push: a new config bundle is published (APIs needed #16). Proposed kind. */
    data object ConfigChanged : PushMessage
    data object Ignored : PushMessage
}

fun parsePush(data: Map<String, String>): PushMessage {
    // Only these keys are ever expected; extra keys mean the message is not ours.
    if (data.keys.any { it !in setOf("kind", "v") }) return PushMessage.Ignored
    return when {
        data["kind"] == "notifications" && data["v"] == "1" -> PushMessage.NewNotifications
        data["kind"] == "config" && data["v"] == "1" -> PushMessage.ConfigChanged
        else -> PushMessage.Ignored
    }
}

/** Device registration rules from the contract. */
object DeviceRegistration {
    const val LIFETIME_DAYS = 30
    const val MAX_DEVICES_PER_ACCOUNT = 10
    const val MAX_REGISTRATIONS_PER_HOUR = 20

    /** When to (re)register: after every sign-in, on each app start, and on a new FCM token. */
    enum class Trigger { SIGNED_IN, APP_START, NEW_TOKEN }
}
