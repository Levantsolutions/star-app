package com.starucation.app.update

import android.app.Application
import android.content.Intent
import com.google.firebase.FirebaseApp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The config push (D-103): only the exact config data message, delivered as a received message, starts an update;
 * a message with a notification block, any other content or any other intent starts nothing, and a build without
 * the push values never starts Firebase.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ConfigPushServiceTest {
    private fun intent(vararg data: Pair<String, String>, action: String = "com.google.android.c2dm.intent.RECEIVE") =
        Intent(action).apply {
            data.forEach { (k, v) -> putExtra(k, v) }
            putExtra("wake", true)
        }

    @Test
    fun theConfigMessageIsAPush() {
        assertTrue(ConfigPushService.isConfigPush(intent("kind" to "config", "v" to "1", "from" to "/topics/config-dev")))
    }

    @Test
    fun anythingElseIsNot() {
        listOf(
            intent("kind" to "config", "v" to "1", "gcm.n.title" to "x"),
            intent("kind" to "config", "v" to "1", "gcm.notification.body" to "x"),
            intent("kind" to "config", "v" to "2"),
            intent("kind" to "message", "v" to "1"),
            intent(),
            Intent("com.google.android.c2dm.intent.RECEIVE"),
            intent("kind" to "config", "v" to "1", action = "x.other"),
        ).forEach { assertFalse(ConfigPushService.isConfigPush(it), it.toString()) }
    }

    @Test
    fun aBuildWithoutThePushValuesNeverStartsFirebase() {
        val context = RuntimeEnvironment.getApplication()
        ConfigPushSetup.start(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())
    }

    @Test
    fun allFourValuesAreNeeded() {
        assertNull(ConfigPushSetup.options("", "1:2:android:3", "key", "2"))
        assertNull(ConfigPushSetup.options("p", " ", "key", "2"))
        assertNull(ConfigPushSetup.options("p", "1:2:android:3", "", "2"))
        assertNull(ConfigPushSetup.options("p", "1:2:android:3", "key", ""))
        val options = assertNotNull(ConfigPushSetup.options("p", "1:2:android:3", "key", "2"))
        assertEquals("p", options.projectId)
        assertEquals("2", options.gcmSenderId)
    }
}
