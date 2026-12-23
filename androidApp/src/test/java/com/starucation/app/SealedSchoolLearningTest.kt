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
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-199's learn path for a session sealed under the app lock (D-207). A running session learns its school from
 * `GET /me` while the lock is open; the keys move at the unlock, which reads the saved session again through the same
 * start path the ViewModel's `unlocked()` uses (`openAtStart`, then `savedSession`). While the lock is closed nothing is
 * learnt or moved. A guardian who turned the lock on, so the choice carried is the stricter "on", not a role default.
 * The real graph, with a software lock key and store key, on a phone with a screen lock.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SealedSchoolLearningTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val keys = SoftKeys()
    private val graph by lazy {
        AppGraph(app, keys) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
    }
    private val prefs get() = app.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val earlier by lazy { SchoolSession(graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.GUARDIAN, "River School", null)) }
    private val sizeEarlier = displaySizeKey("user:person-1")

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        prefs.edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    private fun onDisk(store: String, name: String): String? =
        SecureStore(app, store) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(name)

    /** Signed in without the school, the lock turned on, and data kept under the earlier key, all sealed. */
    private fun sealedWithEarlierData() {
        graph.sessionLock.prepareLock()
        graph.saveSession(earlier)
        graph.sessionLock.setLockChoice(true)
        graph.saveSession(earlier)
        assertTrue(graph.sessionLock.sealsSession(), "the session is sealed")
        graph.offlineStore(earlier).write("today", "earlier copy")
        graph.checkoutMemory(earlier).save("""{"held":"a"}""")
        prefs.edit().putString(sizeEarlier, "LARGE").putString("$sizeEarlier.child", "hash").commit()
        assertTrue(graph.sessionLock.lock.isSealed(onDisk("offline", "copy:today")!!), "the copy is sealed on disk")
        assertTrue(graph.sessionLock.lock.isSealed(onDisk("checkout", "held")!!), "and the checkouts")
    }

    /** The unlock: the prompt's cipher opens the key, then the session is read again as `unlocked()` does. */
    private fun unlock(): SchoolSession? {
        assertNotNull(graph.sessionLock.lockedSession(), "locked before the unlock")
        assertTrue(graph.sessionLock.lock.open(graph.sessionLock.lock.unlockCipher()))
        assertNull(graph.sessionLock.lockedSession(), "open after it")
        return graph.savedSession()
    }

    @Test
    fun aSealedSessionLearntWhileOpenMovesItsKeysAtTheUnlock() {
        sealedWithEarlierData()
        graph.schoolLearning.learn(earlier, "school-a") // GET /me named the school while the lock was open
        assertTrue(graph.sessionLock.lock.isSealed(onDisk("session", "sessions")!!), "saved with its school, still sealed")
        assertEquals("earlier copy", graph.offlineStore(earlier).read("today"), "this run keeps the keys its screens opened with")

        graph.sessionLock.closeLock() // the app locks
        assertNotNull(onDisk("offline", "copy:today"), "nothing moved while locked")
        assertTrue(prefs.contains(sizeEarlier))

        val opened = unlock()
        assertEquals("school-a", opened?.me?.schoolId, "the unlock reads the session with its school")
        val sizeNow = displaySizeKey("user:" + AccountScope.person(opened!!))
        assertFalse(prefs.contains(sizeNow), "the earlier display size is not carried")
        assertFalse(prefs.contains(sizeEarlier), "nor left under the earlier key")
        assertFalse(prefs.contains("$sizeEarlier.child"), "the earlier last child went")
        assertNull(onDisk("offline", "copy:today"), "the earlier copy went at the unlock, before anything opened it")
        assertNull(onDisk("checkout", "held"), "and the earlier checkouts")
        assertNull(graph.offlineStore(opened).read("today"), "the new keys read nothing of the earlier ones")
        assertNull(graph.checkoutMemory(opened).load())
        assertEquals(AccountKeys.lockOwner(opened), prefs.getString("appLock.owner", null), "the lock choice moved to the new key")
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN), "the earlier \"on\" is carried as the stricter choice")
        assertTrue(graph.sessionLock.sealsSession(), "and the session stays sealed")
    }

    @Test
    fun aSealedSessionLearnsNothingWhileLocked() {
        sealedWithEarlierData()
        graph.sessionLock.closeLock() // the app locks before the answer arrives
        val before = onDisk("session", "sessions")
        graph.schoolLearning.learn(earlier, "school-a") // a late GET /me answer: the stored session cannot be read
        assertEquals(before, onDisk("session", "sessions"), "nothing written while locked")

        val opened = unlock()
        assertNull(opened?.me?.schoolId, "not learnt: the next start's answer tries again")
        assertEquals("earlier copy", graph.offlineStore(opened!!).read("today"), "the earlier keys stay")
        assertNotNull(graph.checkoutMemory(opened).load())
        assertTrue(prefs.contains(sizeEarlier))
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
