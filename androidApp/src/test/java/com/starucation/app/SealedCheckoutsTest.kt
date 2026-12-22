package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-153: with the app lock on, the open card checkouts are sealed under its key like the session and the offline copy:
 * unreadable and not written while locked, carried across the lock being turned off and on, and gone with the key. The
 * real graph, with a software lock key and a software store key (Robolectric has no Keystore) on a phone with a screen
 * lock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SealedCheckoutsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val keys = SoftKeys()
    private val graph by lazy {
        AppGraph(app, keys) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
    }
    private val session by lazy {
        SchoolSession(graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
    }

    /** The checkouts' entry as it is on disk, read with the store's key. */
    private fun onDisk(): String? =
        SecureStore(app, "checkout") { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read("held")

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    private fun signIn() {
        graph.sessionLock.prepareLock()
        graph.saveSession(session) // a staff member: the lock is on by default (D-010), so the session is sealed
        assertTrue(graph.sessionLock.sealsSession())
    }

    @Test
    fun withTheLockOnACheckoutIsSealedOnDiskAndReadOnlyWhileOpen() {
        signIn()
        val memory = graph.checkoutMemory(session)
        memory.save("{held}")
        val raw = onDisk()!!
        assertTrue(graph.sessionLock.lock.isSealed(raw), "sealed on disk")
        assertFalse(raw.contains("held}"))
        assertEquals("{held}", memory.load())
        graph.sessionLock.closeLock() // the app locks
        assertNull(memory.load(), "unreadable while locked")
        memory.save("{other}")
        assertEquals(raw, onDisk(), "nothing written while locked")
    }

    @Test
    fun turningTheLockOffAndOnCarriesTheCheckout() {
        signIn()
        val memory = graph.checkoutMemory(session)
        memory.save("{held}")
        graph.sessionLock.setLockChoice(false)
        graph.saveSession(session)
        assertEquals("{held}", onDisk(), "in the clear with the lock off, as before")
        assertEquals("{held}", memory.load())
        graph.sessionLock.setLockChoice(true)
        graph.saveSession(session)
        assertTrue(graph.sessionLock.lock.isSealed(onDisk()!!), "sealed again under the new key")
        assertEquals("{held}", memory.load())
    }

    @Test
    fun aSealedCheckoutGoesWithTheKey() {
        signIn()
        graph.checkoutMemory(session).save("{held}")
        graph.sessionLock.closeLock()
        graph.sessionLock.forgetLockedSession() // an expired sealed session at a start: its key goes
        assertNull(onDisk(), "sealed under a key that is gone: removed, not left unreadable")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
