package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-153: when the app lock's key is gone, or the person chooses "Sign in again instead", what sign-out wipes goes too:
 * the session, offline copy and checkout files in secure/, the whole cache (with cache/sign-view/) and downloads/. A
 * pending sign-out and the demo's progress stay. Files are written directly, as in AccountWipeTest.
 */
@RunWith(StarTestRunner::class)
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

    @Test
    fun theOfflineCopyGoesWithItsOwnerSoALateAnswerWritesNothing() {
        File(context.noBackupFilesDir, "secure").deleteRecursively()
        AeadConfig.register()
        val key: Aead = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
        val open = { name: String -> SecureStore(context, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
        val graph = AppGraph(context) { name, exposed ->
            SecureStore(context, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
        }
        val session = SchoolSession(graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
        val copy = graph.offlineStore(session) // the open store of a read still on its way
        copy.write("today", "made-up")

        graph.sessionLock.forgetLockedAccount()

        assertNull(open("offline").read("owner"), "the owner goes, as at sign-out")
        assertNull(open("offline").read("copy:today"))
        copy.write("today", "a late answer")
        assertNull(open("offline").read("copy:today"), "a late answer for the account left behind writes nothing")
    }

    @Test
    fun theLockCountsEveryCloseOfTheKey() {
        // D-223: every window's close is counted, so an unlock in one sees another's.
        val lock = AppGraph(context).sessionLock
        val before = lock.closes
        lock.closeLock()
        lock.closeLock()
        kotlin.test.assertEquals(before + 2, lock.closes)
    }

    @Test
    fun everyCloseOfTheKeyTellsTheWindowsButASessionGoneDoesNot() {
        // D-230: a lock's, a stale unlock's or a password change's close tells every window (counted); a 401's session
        // gone leaves nothing sealed to lock, so it tells none.
        val graph = AppGraph(context)
        val lock = graph.sessionLock
        val before = lock.windowLocks.value
        lock.closeLock()
        assertEquals(before + 1, lock.windowLocks.value)
        val closes = lock.closes
        graph.clearSession("token-a") // no session saved: nothing else to match
        assertEquals(closes + 1, lock.closes, "the session gone closes the key")
        assertEquals(before + 1, lock.windowLocks.value, "and tells no window")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
