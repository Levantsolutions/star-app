package com.starucation.app

import android.os.Looper
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.Screen
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The real app with a software store key (Robolectric has no Keystore); the Dev host is unset, so nothing is reached.
 * WorkManager runs its work in place here: the start schedules the nightly config check (it found no WorkManager before
 * and threw on a background thread, failing the next test that collects stray coroutine errors).
 */
class ShellTestApp : StarApplication(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setExecutor { it.run() }.setTaskExecutor { it.run() }.build()

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    override fun makeGraph(): AppGraph = AppGraph(this, SoftKeys()) { name, exposed ->
        SecureStore(this, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
}

/**
 * MASVS-GAP-6 rest (D-141, D-158): the real MainActivity, not a source check. A signed-in session's shell keeps the
 * window out of screenshots, recordings and Recents (FLAG_SECURE, D-138); the demo, with made-up data, and Welcome do not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = ShellTestApp::class)
class ShellSecureWindowTest {
    private val app = RuntimeEnvironment.getApplication() as ShellTestApp

    private fun MainActivity.isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    // The clock moves too: Compose draws on frame callbacks, which a paused looper runs only as time passes.
    private fun settle(times: Int = 1) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(FRAME_MS))
        Thread.sleep(SETTLE_MS)
    }

    private fun MainActivity.vm() = ViewModelProvider(this)[AppViewModel::class.java]

    /** Waits for the start, which reads the saved session on the IO threads. */
    private fun MainActivity.waitFor(what: String, done: (Screen) -> Boolean): Screen {
        repeat(MAX_WAITS) {
            settle()
            val now = vm().screen.value
            if (done(now)) return now
        }
        fail("never reached: $what (screen ${vm().screen.value::class.simpleName})")
    }

    @Test
    fun theSignedInShellIsSecureAndWelcomeAndTheDemoAreNot() {
        val session = SchoolSession(app.graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
        app.graph.saveSession(session)
        val signed = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = signed.get()
        activity.waitFor("the signed-in shell") { it is Screen.Signed }
        assertTrue(activity.drawnUntil { activity.isSecure() }, "the signed-in shell sets FLAG_SECURE")

        // Sign-out (its platform calls go to the unset Dev host and fail; the phone is wiped first), then the window
        // closes: the shell lets go of its flag. Closing, not the screen change, so no transition's timing matters.
        activity.vm().signOut(session)
        activity.waitFor("Welcome after sign-out") { it == Screen.Welcome }
        signed.pause().stop().destroy()
        settle()
        assertEquals(0, com.starucation.app.ui.components.SecureFlag.holdersOf(activity), "released with the shell")

        // A new window of the app with nothing saved: Welcome, then the demo, neither secure.
        val next = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        next.waitFor("Welcome") { it == Screen.Welcome }
        settle(times = DRAWS)
        assertFalse(next.isSecure(), "Welcome holds nothing of a person")
        next.vm().startDemo("river-principal")
        next.waitFor("the demo") { it is Screen.Demo }
        settle(times = DRAWS)
        assertFalse(next.isSecure(), "the demo, with made-up data, stays capturable")
    }

    /**
     * Lets frames be drawn until [done] holds, for at most [MAX_WAITS] rounds: a screen change reaches the window on
     * Compose's next frames, which can take longer when other tests in the same run changed the frame timing.
     */
    private fun MainActivity.drawnUntil(done: () -> Boolean): Boolean {
        repeat(MAX_WAITS) { if (done()) return true; settle() }
        return done()
    }

    private companion object {
        /** Frames drawn on the demo before checking that nothing set the flag. */
        const val DRAWS = 20
        const val FAR_FUTURE = 4_102_444_800_000L
        const val SETTLE_MS = 20L
        const val FRAME_MS = 50L
        const val MAX_WAITS = 250
    }
}
