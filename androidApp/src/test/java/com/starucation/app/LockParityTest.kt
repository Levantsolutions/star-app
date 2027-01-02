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
import com.starucation.core.session.AppServices
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyStoreException
import java.security.SecureRandom
import kotlin.test.assertEquals

/**
 * D-400 (condition 7): the lock parity table (LockParityTable.kt, the same rows the iOS app lock runs in shared's
 * iosTest) over the real graph's AppLockStores, each row on a new rig. Software lock and store keys (Robolectric has no
 * Keystore), on a phone with a screen lock, as SealFailureTest; a relaunch is a new graph over the same files and key.
 * Android's own lock tests are unchanged. Demo accounts only.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LockParityTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    /** The ids this harness runs, in the table's order (L1 of R3's review): a gate checks both harnesses list them. */
    private val rowIds = listOf(
        "1-save-lock-off", "2-save-lock-on-new-key", "3-save-lock-on-open-key", "4-save-lock-on-closed-key",
        "5-seal-fails-after-new-key", "6-locked-sealed-and-closed", "7-sealed-start-is-no-session",
        "8-unavailable-asks-sign-in-family", "8-unavailable-asks-sign-in-staff", "9-close-counts-and-tells",
        "10-forget-own-session", "10-forget-leaves-another-session", "11-forget-account", "12-a-401-closes-the-key",
        "13-copy-sealed-while-open", "13-copy-unread-while-closed", "13-copy-in-the-clear-while-off",
        "14-an-account-wipe-turns-the-layer-off", "15-reseal-on-to-off", "15-reseal-off-to-on",
        "15-reseal-off-keeps-the-layer-off", "16-the-last-window-closes-the-key", "17-a-first-read-learns-the-key",
        "19-seals-at-a-start-with-a-sealed-store",
    )

    /** The layer's random: the next IV's draw (a seal's, after a new key) fails once when asked to. */
    private class FailingRandom : SecureRandom() {
        var failNextIv = false
        override fun nextBytes(bytes: ByteArray) {
            if (failNextIv && bytes.size == IV_BYTES) {
                failNextIv = false
                error("no entropy for the IV")
            }
            super.nextBytes(bytes)
        }
    }

    /** The store as it is on disk, read with the stores' key. */
    private fun raw(name: String) = SecureStore(app, name, null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }

    private inner class Rig : LockParityRig {
        private val keys = SoftKeys()
        private val random = FailingRandom()
        private var unavailable = false
        lateinit var graph: AppGraph

        init {
            File(app.noBackupFilesDir, "secure").deleteRecursively()
            app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
            relaunch()
        }

        override fun relaunch(unavailable: Boolean) {
            this.unavailable = unavailable
            graph = AppGraph(app, keys, random) { name, exposed ->
                SecureStore(app, name, exposed) {
                    // The session store's Keystore busy at this start: every read of it throws (D-139).
                    if (name == "session" && this.unavailable) throw KeyStoreException("busy")
                    SecureStore.OpenedKeyset(key, usingKeystore = true)
                }
            }
            graph.sessionLock.prepareLock()
        }

        override fun services(): AppServices = graph

        override fun session(who: Who): SchoolSession {
            val id = who.name.lowercase()
            return SchoolSession(graph.host, "token-$id", LOCK_FAR, Me("$id-1", "Demo Person", who.role, "River School", null, "river"))
        }

        override fun failNextSeal() {
            random.failNextIv = true
        }

        override fun openKey() {
            val lock = graph.sessionLock.lock
            lock.open(lock.unlockCipher())
        }

        override fun setLockOn(on: Boolean) = graph.sessionLock.setLockChoice(on)

        override fun dropKeyBeside() {
            raw("session").delete(AppLockStores.SESSION_KEY)
        }

        override fun writeCopy(who: Who) = graph.offlineStore(session(who)).write("c", "copy")

        override fun readCopy(who: Who): String? = graph.offlineStore(session(who)).read("c")

        override fun seen(): LockSeen {
            val store = raw("session")
            val kept = store.read(AppLockStores.SESSIONS)
            val beside = store.read(AppLockStores.SESSION_KEY)
            val lock = graph.sessionLock.lock
            return LockSeen(
                stored = when {
                    kept == null -> "none"
                    lock.isSealed(kept) -> "sealed"
                    else -> "clear"
                },
                keyFor = Who.entries.firstOrNull { Refusals.tokenKey(session(it).token) == beside },
                lockInfo = store.read(LOCK_INFO),
                layer = when {
                    !lock.active() -> "off"
                    lock.isOpen() -> "open"
                    else -> "closed"
                },
                seals = graph.sessionLock.sealsSession(),
                locked = graph.sessionLock.lockedSession()?.role?.wire,
            )
        }
    }

    @Before
    fun setUp() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    @Test
    fun everyRowOfTheParityTableHoldsOnAndroid() {
        assertEquals(rowIds, LOCK_PARITY.map { it.id }, "this harness lists the table's rows")
        var ran = 0
        for (row in LOCK_PARITY) {
            val rig = Rig()
            val answer = row.steps(rig)
            assertEquals(row.expect, rig.seen(), row.id)
            assertEquals(row.answer, answer, row.id)
            ran++
        }
        assertEquals(LOCK_PARITY.size, ran, "every row ran")
    }

    private companion object {
        /** LockLayer's IV size: the one draw of that size is a seal's IV. */
        const val IV_BYTES = 12
        const val LOCK_INFO = "lock-info"
    }
}
