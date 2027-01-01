package com.starucation.app

import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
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
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBiometricPrompt
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The real app as [ShellTestApp], on a phone that cannot hold the app lock's key: the screen-only lock (D-142). */
class ScreenOnlyLockTestApp : StarApplication(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() {
            WorkConfigAsks.asked(this)
            return androidx.work.Configuration.Builder().setExecutor { it.run() }.setTaskExecutor { it.run() }.build()
        }

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    override fun startConfigPush() = Unit

    override fun makeGraph(): AppGraph = AppGraph(this, SoftKeys(canHold = false)) { name, exposed ->
        SecureStore(this, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
}

/**
 * D-249, on the real MainActivity with Robolectric's system prompt (no Keystore: a software key, D-142):
 * - the lock button (D-231): a click asks, a system cancel runs none of the app's handlers and leaves the lock, a click
 *   asks again, and the key's success then shows the session;
 * - M1: the unlocked window closing (not a configuration change) while a locked window lives closes the key, so a new
 *   window opens on the lock;
 * - CLAIM-1: one window's screen-only unlock never lifts another window's kept lock, which a locale change (the window
 *   made again) keeps.
 * The Dev host is unset here, so nothing is reached.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = ShellTestApp::class)
class LockButtonTest {
    private val app get() = RuntimeEnvironment.getApplication() as StarApplication
    private val windows = mutableListOf<ActivityController<MainActivity>>()
    private val closed = mutableSetOf<ActivityController<MainActivity>>()

    /** Closes [this] window for good (Back), once. */
    private fun ActivityController<MainActivity>.closeForGood() {
        pause().stop().destroy()
        closed += this
        settle()
    }

    @Before fun fresh() {
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        ShadowBiometricPrompt.reset()
        // The activity's ViewModel factory keeps the first test's application (a static of androidx's): each test's
        // window then gets this test's graph.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
    }

    // Every window goes, so the activity's count of live windows starts at none in the next test.
    @After fun close() {
        // Each window not yet closed by its test, once (review L3: a second destroy could run onDestroy twice).
        windows.filterNot { it in closed }.forEach { w -> runCatching { w.pause() }; runCatching { w.stop() }; runCatching { w.destroy() } }
        settle()
        // Not left for a later class (review L2): its windows would get this test's application.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        com.starucation.app.ui.screens.ConcernDraft.clear()
    }

    private fun settle(times: Int = 1) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FRAME_MS))
        Thread.sleep(SETTLE_MS)
    }

    private fun MainActivity.vm() = ViewModelProvider(this)[AppViewModel::class.java]

    private fun ActivityController<MainActivity>.waitFor(what: String, done: (Screen) -> Boolean): Screen {
        repeat(MAX_WAITS) {
            settle()
            val now = get().vm().screen.value
            if (done(now)) return now
        }
        fail("never reached: $what (screen ${get().vm().screen.value::class.simpleName})")
    }

    private fun window(): ActivityController<MainActivity> = Robolectric.buildActivity(MainActivity::class.java).setup().also { windows += it }

    private fun signedIn(): SchoolSession {
        val session = SchoolSession(app.graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
        app.graph.saveSession(session)
        return session
    }

    /** The lock box's button in [w], once drawn. */
    private fun ActivityController<MainActivity>.lockButton(): SemanticsNode? {
        val wanted = get().getString(R.string.settings_app_lock)
        fun roots(v: android.view.View): List<ViewRootForTest> = when (v) {
            is ViewRootForTest -> listOf(v)
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { roots(v.getChildAt(it)) }
            else -> emptyList()
        }
        fun find(node: SemanticsNode): SemanticsNode? =
            node.takeIf { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().any { it.text == wanted } }
                ?: node.children.firstNotNullOfOrNull(::find)
        return roots(get().window.decorView).firstNotNullOfOrNull { find(it.semanticsOwner.rootSemanticsNode) }
    }

    /** Clicks the lock box's button as a person would: its click action (the button merges its text). */
    private fun ActivityController<MainActivity>.clickLockButton() {
        var node: SemanticsNode? = null
        repeat(MAX_WAITS) { if (node == null) { node = lockButton(); if (node == null) settle() } }
        val button = generateSequence(node) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
        assertNotNull(button, "the lock button is drawn and takes a click")
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, "the click ran")
        settle()
    }

    /** Locks [w] as five minutes in the background do, then brings it back. */
    private fun ActivityController<MainActivity>.awayAndBack() {
        pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.LOCK_AFTER_MILLIS + 1_000))
        restart().resume()
        settle()
    }

    private fun cancelBySystem() {
        assertNotNull(ShadowBiometricPrompt.getCurrentPrompt(), "a prompt is showing")
        ShadowBiometricPrompt.authenticateCurrentSessionWithError(android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED, "cancelled")
        settle()
        assertNull(ShadowBiometricPrompt.getCurrentPrompt(), "the system cancelled it")
    }

    /**
     * The system's success for the key's prompt. Robolectric's own success hands back no cipher, so the prompt's callback
     * is given the key's cipher as the system would after the person authenticated (the software key needs no proof).
     */
    private fun succeedWithTheKey() {
        val field = ShadowBiometricPrompt::class.java.getDeclaredField("currentAuthenticateSession").apply { isAccessible = true }
        val session = assertNotNull(field.get(null), "a prompt is showing")
        field.set(null, null)
        val callback = session.javaClass.getDeclaredField("callback").apply { isAccessible = true }.get(session)
            as android.hardware.biometrics.BiometricPrompt.AuthenticationCallback
        val crypto = android.hardware.biometrics.BiometricPrompt.CryptoObject(app.graph.sessionLock.lock.unlockCipher())
        val result = org.robolectric.util.ReflectionHelpers.callConstructor(
            android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java,
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.hardware.biometrics.BiometricPrompt.CryptoObject::class.java, crypto),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 0),
        )
        callback.onAuthenticationSucceeded(result)
        settle()
    }

    @Test
    fun theLockButtonAsksAgainAfterASystemCancel() {
        signedIn()
        val w = window()
        w.waitFor("the session") { it is Screen.Signed }
        w.awayAndBack()
        w.waitFor("the lock") { it is Screen.Locked }
        // The return asks at once; the system cancels that prompt (another window's, a call), as two prompts do (D-231).
        cancelBySystem()
        assertIs<Screen.Locked>(w.get().vm().screen.value, "a cancel unlocks nothing")
        // Click: a prompt; the system cancels it; click: a prompt again, every time.
        w.clickLockButton()
        cancelBySystem()
        assertIs<Screen.Locked>(w.get().vm().screen.value, "still on the lock after the second cancel")
        assertFalse(app.graph.sessionLock.lock.isOpen(), "nothing opened the key")
        w.clickLockButton()
        assertNotNull(ShadowBiometricPrompt.getCurrentPrompt(), "the click after a cancel asks again")
        // The key's prompt succeeds: the session shows.
        succeedWithTheKey()
        w.waitFor("the session after the unlock") { it is Screen.Signed }
        assertTrue(app.graph.sessionLock.lock.isOpen(), "the key is open")
    }

    @Test
    fun theUnlockedWindowClosingWhileALockedOneLivesClosesTheKey() {
        // M1: A and B show the session; B's five minutes away lock the key, and A with it (D-227); A unlocks; A closes
        // for good (Back), B still lives on its lock: the key closes, and a new window opens on the lock.
        signedIn()
        val a = window()
        a.waitFor("A's session") { it is Screen.Signed }
        val b = window()
        b.waitFor("B's session") { it is Screen.Signed }
        b.pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.LOCK_AFTER_MILLIS + 1_000))
        a.waitFor("A locked by B's lock") { it is Screen.Locked }
        b.waitFor("B locked") { it is Screen.Locked }
        a.clickLockButton()
        succeedWithTheKey()
        a.waitFor("A unlocked") { it is Screen.Signed }
        assertTrue(app.graph.sessionLock.lock.isOpen(), "A's unlock opened the key")
        a.closeForGood()
        assertFalse(app.graph.sessionLock.lock.isOpen(), "no window shows the session: the key is closed")
        val c = window()
        assertIs<Screen.Locked>(c.waitFor("C on the lock") { it != Screen.Starting }, "a new window opens on the lock")
        assertIs<Screen.Locked>(b.get().vm().screen.value, "B stays on its lock")
    }

    @Test
    fun aClosingWindowLeavesTheKeyOpenWhileAnotherShowsTheSession() {
        // M1's other side: A closes while B still shows the session: the key stays open for B.
        signedIn()
        val a = window()
        a.waitFor("A's session") { it is Screen.Signed }
        val b = window()
        b.waitFor("B's session") { it is Screen.Signed }
        a.closeForGood()
        assertTrue(app.graph.sessionLock.lock.isOpen(), "B shows the session: the key stays open")
        assertIs<Screen.Signed>(b.get().vm().screen.value)
    }

    @Test
    @Config(application = ScreenOnlyLockTestApp::class)
    fun oneWindowsScreenOnlyUnlockNeverLiftsAnotherWindowsKeptLock() {
        // CLAIM-1: the phone cannot hold the key, so both locks are screen-only. A and B come back after five minutes:
        // both lock and ask. A's prompt is cancelled; B unlocks. B goes to the background; A is made again (a locale
        // change) within the five minutes: A keeps its lock.
        signedIn()
        val a = window()
        a.waitFor("A's session") { it is Screen.Signed }
        val b = window()
        b.waitFor("B's session") { it is Screen.Signed }
        assertFalse(app.graph.sessionLock.sealsSession(), "screen-only: the session is not sealed")
        a.pause().stop()
        b.pause().stop()
        // Five minutes away: the start reads the wall clock against the time saved at the stop.
        a.get().getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
            .putLong("backgroundedAt", System.currentTimeMillis() - MainActivity.LOCK_AFTER_MILLIS - 1_000).commit()
        a.restart().resume(); settle()
        assertNotNull(a.lockButton(), "A is on its lock")
        cancelBySystem()
        b.restart().resume(); settle()
        assertNotNull(b.lockButton(), "B is on its lock")
        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully(); settle()
        assertNull(b.lockButton(), "B unlocked")
        assertTrue(
            b.get().getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("lockedOpen", false),
            "A's kept lock stays saved, for A started again in a new process",
        )
        b.pause().stop() // its stop marks the app as just in the background: no longer away long enough
        a.recreate(); settle()
        assertNotNull(a.lockButton(), "A, made again, keeps its lock")
        assertIs<Screen.Signed>(a.get().vm().screen.value, "the screen-only lock covers the session in memory")
        // B's own lock is lifted for good: B made again shows its session.
        b.recreate(); b.restart().resume()
        // Drawn first (the signed-in shell sets FLAG_SECURE, D-138), so the lock box's absence is a real check (review L5).
        val secure = { b.get().window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0 }
        repeat(MAX_WAITS) { if (!secure()) settle() }
        assertTrue(secure(), "B's signed-in shell is drawn")
        assertNull(b.lockButton(), "B, made again, stays unlocked")
    }

    @Test
    @Config(application = ScreenOnlyLockTestApp::class)
    fun aWindowClosedOnItsKeptLockLeavesTheNextWindowOnTheLock() {
        // The liaison's M1 (R15) on D-249: A comes back after five minutes to its screen-only lock, and closes for good at
        // the prompt. A new window (a fresh ViewModel, no kept lock of its own) reads the preference and opens locked.
        signedIn()
        val a = window()
        a.waitFor("A's session") { it is Screen.Signed }
        a.pause().stop()
        a.get().getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
            .putLong("backgroundedAt", System.currentTimeMillis() - MainActivity.LOCK_AFTER_MILLIS - 1_000).commit()
        a.restart().resume(); settle()
        assertNotNull(a.lockButton(), "A is on its lock")
        cancelBySystem()
        a.closeForGood() // its stop marks the app as just in the background: the next start is not away long enough
        val b = window()
        b.waitFor("B's session") { it is Screen.Signed }
        var button: SemanticsNode? = null
        repeat(MAX_WAITS) { if (button == null) { button = b.lockButton(); if (button == null) settle() } }
        assertNotNull(button, "B opens on the lock A kept")
        assertNull(b.get().vm().locking.lockKept?.takeIf { !it }, "B's own lock is kept, not lifted")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
        const val SETTLE_MS = 20L
        const val FRAME_MS = 50L
        const val MAX_WAITS = 250
    }
}
