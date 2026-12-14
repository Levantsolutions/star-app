package com.starucation.core.update

/**
 * The silent "configuration changed" push (PLANNED-STEPS 1.1b, D-103).
 *
 * The app subscribes to the topic `config-<environment>`. The only message it acts on is a data message that
 * carries exactly `{ kind: "config", v: "1" }` and no notification block; anything else is ignored. The push never
 * carries personal data and the app never shows a notification for it: it only starts the ordinary signed update,
 * 0 to 10 minutes later ([UpdateSchedule.pushDelay]).
 */
object ConfigPush {
    const val KIND = "config"
    const val VERSION = "1"

    /** FCM topic names allow letters, digits and `-_.~%`; an environment name is far shorter than the limit. */
    private val TOPIC_SAFE = Regex("[A-Za-z0-9_.~-]{1,64}")

    /** Topic for one environment, or null when the environment name is not usable as a topic. */
    fun topic(env: String): String? = env.takeIf { TOPIC_SAFE.matches(it) }?.let { "config-$it" }

    /**
     * True only for a config data message: `kind` and `v` match exactly and no notification key is present
     * (`notification`, `gcm.n.*`, `gcm.notification.*`). Other keys (FCM's own routing fields) are never read.
     */
    fun accepts(data: Map<String, String?>): Boolean =
        data["kind"] == KIND && data["v"] == VERSION && data.keys.none { isNotificationKey(it) }

    private fun isNotificationKey(key: String) =
        key == "notification" || key.startsWith("gcm.n.") || key.startsWith("gcm.notification.")
}
