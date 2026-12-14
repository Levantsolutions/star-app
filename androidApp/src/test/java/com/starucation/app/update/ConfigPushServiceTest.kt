package com.starucation.app.update

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The config push (D-103): only the exact config data message schedules one update, a message with a notification
 * block or any other content schedules nothing, and a build without the push values never starts Firebase.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConfigPushServiceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        // The install value at its top: the update waits the full 10 minutes, so it stays queued for the check.
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit().putFloat("install", 1f).commit()
    }

    private fun deliver(vararg data: Pair<String, String>, action: String = "com.google.android.c2dm.intent.RECEIVE") {
        val service = Robolectric.buildService(ConfigPushService::class.java).create().get()
        val intent = Intent(action)
        data.forEach { (k, v) -> intent.putExtra(k, v) }
        intent.putExtra("com.google.firebase.iid.WakeLockHolder.wakefulintent", true)
        service.handleIntent(intent)
    }

    private fun queued(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork("star-update-push").get()

    @Test
    fun theConfigMessageSchedulesOneUpdate() {
        deliver("kind" to "config", "v" to "1", "from" to "/topics/config-dev")
        deliver("kind" to "config", "v" to "1", "from" to "/topics/config-dev")
        val work = queued()
        assertEquals(1, work.size)
        assertEquals(WorkInfo.State.ENQUEUED, work.single().state)
    }

    @Test
    fun anythingElseSchedulesNothing() {
        deliver("kind" to "config", "v" to "1", "gcm.n.title" to "x")
        deliver("kind" to "config", "v" to "1", "gcm.notification.body" to "x")
        deliver("kind" to "config", "v" to "2")
        deliver("kind" to "message", "v" to "1")
        deliver()
        deliver("kind" to "config", "v" to "1", action = "com.google.firebase.messaging.NEW_TOKEN")
        assertTrue(queued().isEmpty())
    }

    @Test
    fun aBuildWithoutThePushValuesNeverStartsFirebase() {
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
