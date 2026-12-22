package com.starucation.app

import android.app.Application
import android.content.Context
import com.starucation.app.ui.displaySizeKey
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * MASVS-GAP-6 (D-141): what the phone keeps for an account is gone after the wipe that sign-out and a refused session
 * share (AppGraph.wipeAccount): the session, offline copy and checkout files in secure/, the whole cache (with
 * cache/sign-view/), downloads/ and the remembered child. The demo's progress and a pending sign-out stay, by design.
 * The files are written directly, with made-up contents: emptying a store deletes files and needs no Keystore key.
 * Sign-out itself first seals the token as a pending sign-out, which needs the Keystore, so it is not run here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccountWipeTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    private fun put(dir: File, name: String) = File(dir, name).apply { parentFile?.mkdirs(); writeText("made-up") }

    @Test
    fun aRefusedSessionLeavesNothingOfTheAccountOnThePhone() {
        val secure = File(context.noBackupFilesDir, "secure")
        listOf("session-a", "offline-a", "offline-b", "checkout-a", "demo-a", "pending-a").forEach { put(secure, it) }
        put(context.cacheDir, "sign-view/doc.pdf")
        put(context.cacheDir, "photo.jpg")
        put(File(context.noBackupFilesDir, "downloads"), "slip.pdf")
        val ui = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        val child = displaySizeKey("user:person-1") + ".child"
        val other = displaySizeKey("user:person-2") + ".child"
        ui.edit().putString(child, "hash").putString(other, "hash").commit()

        AppGraph(context).dropRefusedSession("person-1")

        assertEquals(listOf("demo-a", "pending-a"), secure.list()!!.sorted(), "only the demo and a pending sign-out stay")
        assertTrue(context.cacheDir.listFiles().isNullOrEmpty(), "cache emptied, sign-view/ with it")
        assertFalse(File(context.noBackupFilesDir, "downloads").exists(), "downloads removed")
        assertNull(ui.getString(child, null), "the remembered child of this person is forgotten")
        assertEquals("hash", ui.getString(other, null), "another person's is kept")
    }
}
