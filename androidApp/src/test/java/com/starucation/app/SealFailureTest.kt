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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.SecureRandom
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-249 (the liaison's MED-1 on #218): a seal that fails after the new data key, through the real graph's save. The save
 * fails quietly: no crash, nothing written (never the session in the clear), the layer still on with the new key, and the
 * session, still the caller's in memory, seals at its next save. Software lock and store keys (Robolectric has no
 * Keystore), on a phone with a screen lock; the layer's random fails once, at the seal's IV.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SealFailureTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    /** The layer's random: its second draw (the first seal's IV, after the new key's draw) fails, once. */
    private val failsTheFirstSeal = object : SecureRandom() {
        var calls = 0
        override fun nextBytes(bytes: ByteArray) {
            if (++calls == 2) error("no entropy for the IV")
            super.nextBytes(bytes)
        }
    }

    private val graph by lazy {
        AppGraph(app, SoftKeys(), failsTheFirstSeal) { name, exposed ->
            SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
        }
    }

    /** The saved session as it is on disk, read with the store's key. */
    private fun onDisk(): String? =
        SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(AppLockStores.SESSIONS)

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    @Test
    fun aSealThatFailsAfterTheNewKeySavesNothingAndNeverCrashes() {
        val session = SchoolSession(graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
        graph.sessionLock.prepareLock()
        graph.saveSession(session) // a staff member: the lock is on, so the save makes a new key and seals; the seal fails
        assertNull(onDisk(), "nothing written: never the session in the clear")
        assertNull(runCatching { SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(AppLockStores.SESSION_KEY) }.getOrNull())
        assertFalse(graph.sessionLock.sealsSession(), "no sealed session saved")
        assertTrue(graph.sessionLock.lock.active(), "the layer stays on, with the new key")
        // The session is still the caller's, in memory: its next save seals it under that key.
        graph.saveSession(session)
        val stored = onDisk()
        assertTrue(stored != null && graph.sessionLock.lock.isSealed(stored), "the next save seals it")
        assertFalse(stored.contains("token-a"))
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
