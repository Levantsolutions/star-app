package com.starucation.app

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-153: when the app lock's key is gone, or the person chooses "Sign in again instead", what sign-out wipes goes too:
 * the session, offline copy and checkout files in secure/, the whole cache (with cache/sign-view/) and downloads/. A
 * pending sign-out and the demo's progress stay. Files are written directly, as in AccountWipeTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LockedAccountWipeTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    private fun put(dir: File, name: String) = File(dir, name).apply { parentFile?.mkdirs(); writeText("made-up") }

    @Test
    fun aLockedAccountForgottenLeavesWhatSignOutLeaves() {
        val secure = File(context.noBackupFilesDir, "secure").apply { deleteRecursively() }
        listOf("session-a", "offline-a", "checkout-a", "demo-a", "pending-a").forEach { put(secure, it) }
        put(context.cacheDir, "sign-view/doc.pdf")
        put(context.cacheDir, "photo.jpg")
        put(File(context.noBackupFilesDir, "downloads"), "slip.pdf")

        AppGraph(context).sessionLock.forgetLockedAccount()

        assertEquals(listOf("demo-a", "pending-a"), secure.list()!!.filterNot { it.startsWith("lock") }.sorted(),
            "only the demo and a pending sign-out stay")
        assertTrue(context.cacheDir.listFiles().isNullOrEmpty(), "cache emptied, sign-view/ with it")
        assertFalse(File(context.noBackupFilesDir, "downloads").exists(), "downloads removed")
    }

    @Test
    fun anExpiredLockedSessionKeepsCheckoutsForTheSamePersonAsA401Does() {
        val secure = File(context.noBackupFilesDir, "secure").apply { deleteRecursively() }
        listOf("session-a", "checkout-a").forEach { put(secure, it) }
        put(File(context.noBackupFilesDir, "downloads"), "slip.pdf")

        AppGraph(context).sessionLock.forgetLockedSession()

        assertTrue("checkout-a" in secure.list()!!, "checkouts wait for the same person (D-139)")
        assertTrue(File(context.noBackupFilesDir, "downloads").exists())
    }
}
