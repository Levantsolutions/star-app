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
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** The real app with a software store key (Robolectric has no Keystore); the Dev host is unset, so nothing is reached. */
class ShellTestApp : StarApplication() {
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

    private fun settle(times: Int = 1) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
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
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.waitFor("the signed-in shell") { it is Screen.Signed }
        settle(times = 3)
        assertTrue(activity.isSecure(), "the signed-in shell sets FLAG_SECURE")

        activity.vm().signOut(session) // its platform calls go to the unset Dev host and fail; the phone is wiped first
        activity.waitFor("Welcome after sign-out") { it == Screen.Welcome }
        settle(times = 3)
        assertFalse(activity.isSecure(), "released with the shell; Welcome holds nothing of a person")

        activity.vm().startDemo("river-principal")
        activity.waitFor("the demo") { it is Screen.Demo }
        settle(times = 3)
        assertFalse(activity.isSecure(), "the demo, with made-up data, stays capturable")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
        const val SETTLE_MS = 20L
        const val MAX_WAITS = 250
    }
}
