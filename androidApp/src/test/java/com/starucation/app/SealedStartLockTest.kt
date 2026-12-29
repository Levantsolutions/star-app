package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import android.os.Looper
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.AppViewModel
import com.starucation.core.state.Screen
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * D-260: a sealed session read at a new process's first unlock is known to be sealed (the read's note, E2), so the next
 * lock takes it out of memory with the key, as a lock does in the run that saved it. Without the note the lock fell back
 * to the screen-only lock and kept the session in memory (a mutation that survived every test before). The real graph,
 * with a software lock key and a software store key (Robolectric has no Keystore), on a phone with a screen lock.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SealedStartLockTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val keys = SoftKeys()

    /** A graph as a new process makes it: the same files and keys on disk, nothing in memory. */
    private fun graph() = AppGraph(app, keys) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    @After fun clean() = com.starucation.app.ui.screens.ConcernDraft.clear()

    @Test
    fun aSessionUnlockedInANewProcessLeavesMemoryAtTheNextLock() {
        // The run that signed in: a staff member, so the lock is on by default (D-010) and the session is saved sealed.
        graph().let { first ->
            first.sessionLock.prepareLock()
            first.saveSession(SchoolSession(first.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null)))
            assertTrue(first.sessionLock.sealsSession(), "saved sealed")
        }
        // A new process: the key is closed, so the window starts on its lock.
        val g = graph()
        val m = AppViewModel(app, g, Dispatchers.Unconfined).also { idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertFalse(g.sessionLock.sealsSession(), "nothing read yet in this process")
        // The person unlocks (the software key needs no proof): the read opens the session and notes it is sealed.
        assertTrue(g.sessionLock.lock.open(g.sessionLock.lock.unlockCipher()))
        m.locking.unlocked(); idle()
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(g.sessionLock.sealsSession(), "the read noted the session is sealed")
        // The next lock (five minutes away): the session and the key leave memory, not a screen-only lock over them.
        assertTrue(m.locking.lockNow(), "a lock with the key, not the screen-only lock")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value, "the session left memory")
        assertFalse(g.sessionLock.lock.isOpen(), "and the key with it")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
