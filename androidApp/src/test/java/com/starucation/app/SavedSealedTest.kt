package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-403: the graph's sealed flag (E2, `savedSealed`) over the real AppLockStores, with software lock and store keys
 * (Robolectric has no Keystore), on a phone with a screen lock, as LockParityTest. Demo accounts only.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SavedSealedTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val keys = SoftKeys()

    private fun session(graph: AppGraph, token: String, role: Role) =
        SchoolSession(graph.host, token, FAR_FUTURE, Me("$token-1", "Demo Person", role, "River School", null, "river"))

    /**
     * The session store's key, whose decrypt of [SESSIONS] on [on]'s thread is held once, or fails once when [fails]
     * (a busy Keystore), at [holdAt]: after the start's open, its reads are its reseal's first (when a session opened),
     * then the flag's. The failure is error(...), an IllegalStateException, which SecureStore.read does not catch, so the
     * read throws as a busy Keystore's does; a GeneralSecurityException would be taken for a damaged entry, which read
     * deletes and answers null. While [refusesWrites], an encrypt of the session fails, as a write that does not land.
     */
    private class HeldSessionsRead(
        private val inner: Aead,
        private val fails: Boolean = false,
        private val holdAt: Int = 2,
    ) : Aead by inner {
        @Volatile var on: Thread? = null
        @Volatile var refusesWrites = false
        @Volatile private var seen = 0
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)

        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
            if (Thread.currentThread() === on && associatedData.decodeToString() == AppLockStores.SESSIONS && ++seen == holdAt) {
                if (fails) error("the Keystore is busy")
                reading.countDown()
                release.await()
            }
            return inner.decrypt(ciphertext, associatedData)
        }

        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
            if (refusesWrites && associatedData.decodeToString() == AppLockStores.SESSIONS) {
                throw GeneralSecurityException("the write does not land")
            }
            return inner.encrypt(plaintext, associatedData)
        }
    }

    /** The store as it is on disk, read with the stores' key. */
    private fun raw(name: String) = SecureStore(app, name, null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }

    private fun graph(sessionKey: Aead = key, lockBusy: Boolean = false) = AppGraph(app, keys) { name, exposed ->
        SecureStore(app, name, exposed) {
            // The lock store's Keystore busy at this start: every read of it throws (D-139).
            if (name == "lock" && lockBusy) throw KeyStoreException("busy")
            SecureStore.OpenedKeyset(if (name == "session") sessionKey else key, usingKeystore = true)
        }
    }.also { it.sessionLock.prepareLock() }

    @Before
    fun setUp() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun aSealedSaveThatLandsWhileTheStartReadsIsNeverUndone() {
        // L1 of R3's review of D-402: the start's flag was read and set outside the account lock, so a save sealed while
        // that read was on its way was set back to "not sealed" by what the read saw before it
        val first = graph()
        first.saveSession(session(first, "token-family", Role.GUARDIAN))
        val held = HeldSessionsRead(key)
        val relaunched = graph(sessionKey = held)
        relaunched.afterOpenForTest = { held.on = Thread.currentThread() }
        val start = thread { relaunched.savedSession() }
        // The hold is on the start's second read after its open, the flag's (the reseal's is the first): were the reseal
        // ever to save here, the hold would land on another read and this wait would hang rather than pass
        held.reading.await()
        val save = thread { relaunched.saveSession(session(relaunched, "token-staff", Role.TEACHER)) }
        // The save either ends, the start holding no lock, or waits for the account lock itself (R3's L1 on D-403: any
        // other wait, a first load of the preferences, is not taken for it)
        while (save.isAlive && !relaunched.accountLockQueuedForTest(save)) Thread.yield()
        held.release.countDown()
        start.join()
        save.join()
        assertTrue(relaunched.sessionLock.sealsSession(), "the staff session was sealed and written: it stays sealed")
    }

    @Test
    fun aStartWhoseFlagReadFailsAnswersSealed() {
        // R3's M1 on D-403: the session opened and its reseal read it, then the flag's read fails (a busy Keystore); the
        // answer is the protective one: sealed
        val first = graph()
        first.saveSession(session(first, "token-staff", Role.TEACHER))
        val held = HeldSessionsRead(key, fails = true)
        val relaunched = graph(sessionKey = held)
        val lock = relaunched.sessionLock.lock
        assertTrue(lock.open(lock.unlockCipher()), "the key opened, as at an unlock")
        relaunched.afterOpenForTest = { held.on = Thread.currentThread() }
        assertNotNull(relaunched.savedSession(), "the sealed session opens under the open key")
        assertTrue(relaunched.sessionLock.sealsSession(), "a flag read that fails reads as sealed")
    }

    @Test
    fun aSaveThatDoesNotLandAfterItsDeleteLeavesNoneSealed() {
        // R3's M2 on D-403: a start that opened nothing (sealed and locked) but whose flag read failed reads as sealed;
        // the person signs in, the save deletes the earlier session and its write does not land, so none is kept: a
        // lock must not drop the only copy of the session from memory (E2)
        val first = graph()
        first.saveSession(session(first, "token-staff", Role.TEACHER))
        val held = HeldSessionsRead(key, fails = true, holdAt = 1)
        val relaunched = graph(sessionKey = held)
        relaunched.afterOpenForTest = { held.on = Thread.currentThread() }
        assertNull(relaunched.savedSession(), "sealed and locked: no session read")
        assertTrue(relaunched.sessionLock.sealsSession(), "the failed flag read answers sealed (R3's M1)")
        held.refusesWrites = true
        relaunched.saveSession(session(relaunched, "token-staff-again", Role.TEACHER))
        assertNull(raw("session").read(AppLockStores.SESSIONS), "the earlier session went and the new one did not land")
        assertFalse(relaunched.sessionLock.sealsSession(), "none kept: nothing sealed to drop the session for")
    }

    @Test
    fun aLockStoreThatCannotBeReadAnswersSealed() {
        // L2: a sealed session was really written; the lock store's Keystore is busy at the next start, so the layer's
        // first read throws. The answer is the protective one (D-324, as iOS's): sealed
        val first = graph()
        first.saveSession(session(first, "token-staff", Role.TEACHER))
        val relaunched = graph(lockBusy = true)
        assertNull(relaunched.savedSession(), "sealed and locked: no session read")
        assertTrue(relaunched.sessionLock.sealsSession(), "a sealed session with an unreadable lock store reads as sealed")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
