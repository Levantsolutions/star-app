package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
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
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * D-263 on the real graph (the cold review's lows 1 and 2): a session saved in the clear while the person's lock choice
 * was off; the choice is on again, so a new process's start reseals it under a new data key (AppGraph's resealIfNeeded),
 * which opens that key. The start runs on held IO threads, as in production (the window is counted before the start
 * ends). Software lock and store keys (Robolectric has no Keystore), on a phone with a screen lock.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StartResealHolderTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val keys = SoftKeys()

    private fun graph() = AppGraph(app, keys) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }

    private fun onDisk(): String? =
        SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(AppLockStores.SESSIONS)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        // The earlier run: a staff member turned the lock off (the session saved in the clear), then on again in a way
        // that left the session as it was (the choice is read again at the next start).
        graph().let { first ->
            val s = SchoolSession(first.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
            first.saveSession(s)
            first.sessionLock.setLockChoice(false)
            first.saveSession(s)
            first.sessionLock.setLockChoice(true)
        }
        assertFalse(graph().sessionLock.lock.isSealed(onDisk()!!), "saved in the clear")
    }

    @After fun clean() = com.starucation.app.ui.screens.ConcernDraft.clear()

    /** A window on [g] whose ViewModel can be cleared as when it closes for good, its IO on [io]. */
    private fun window(g: AppGraph, io: HeldIo): Pair<AppViewModel, ViewModelStore> {
        val store = ViewModelStore()
        val m = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(app, g, io) as T
        })[AppViewModel::class.java]
        idle()
        return m to store
    }

    @Test
    fun aStartsResealWhoseWindowClosedLeavesNoKeyOpen() {
        val g = graph()
        val io = HeldIo()
        lateinit var store: ViewModelStore
        // The window closes for good while its read runs on the IO threads, before the read reseals the session.
        g.afterOpenForTest = { g.afterOpenForTest = null; store.clear() }
        val (_, s) = window(g, io)
        store = s
        repeat(5) { io.release(); idle() }
        assertTrue(g.sessionLock.lock.isSealed(onDisk()!!), "the start's read resealed the session under a new key")
        assertFalse(g.sessionLock.lock.isOpen(), "no window holds that key: it is closed")
    }

    @Test
    fun aStartsResealKeepsTheKeyForTheWindowThatShowsTheSession() {
        val g = graph()
        val io = HeldIo()
        val (m, _) = window(g, io)
        repeat(5) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(g.sessionLock.lock.isSealed(onDisk()!!), "resealed")
        assertTrue(g.sessionLock.lock.isOpen(), "the window showing the session holds the key")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
