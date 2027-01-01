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
import com.starucation.core.state.Screen
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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
// WorkManager's instance then stays bound to this application, running work in place, for the rest of the test JVM:
// a later test that runs StarApplication or WorkManager would reuse it.
/**
 * Run 53073085261's diagnostic (G13 attempt 2): the test apps in the order WorkManager asked them for its configuration.
 * WorkManager keeps the first application that initialised it for the rest of the test JVM, so the first entry is the
 * one its workers use; the list also shows the classes' order. Passive: it only records, and only failure messages read it.
 */
internal object WorkConfigAsks {
    private val order = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun asked(app: Any) {
        val name = app::class.simpleName ?: "?"
        if (counts.merge(name, 1) { a, b -> a + b } == 1) order += name
    }

    fun seen(): String = synchronized(order) { order.joinToString(" > ") { "$it x${counts[it]}" } }.ifEmpty { "none" }
}

class ShellTestApp : StarApplication(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() {
            WorkConfigAsks.asked(this)
            return androidx.work.Configuration.Builder().setExecutor { it.run() }.setTaskExecutor { it.run() }.build()
        }

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    // No push in a test, even on a machine whose build has the push values (D-162).
    override fun startConfigPush() = Unit

    override fun makeGraph(): AppGraph = AppGraph(this, SoftKeys()) { name, exposed ->
        SecureStore(this, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
}

/**
 * MASVS-GAP-6 rest (D-141, D-158): the real MainActivity, not a source check. A signed-in session's shell keeps the
 * window out of screenshots, recordings and Recents (FLAG_SECURE, D-138); the demo, with made-up data, and Welcome do not.
 */
@RunWith(StarTestRunner::class)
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

    /**
     * Run 53068840774's diagnostic, in a failure's message only: whether a saved session reads back now, and whether a
     * refusal's mark waits on disk (either makes the start show Welcome). Nothing here changes what the test waits for.
     */
    private fun ShellTestApp.startState(): String {
        val saved = runCatching { graph.savedSession() }.fold({ if (it == null) "none" else "present" }, { "unreadable (${it::class.simpleName})" })
        val marks = runCatching { graph.accountRefusals.marks() }.fold({ if (it.isEmpty()) "none" else "${it.size}" }, { "unreadable" })
        return "saved session $saved, refusal marks $marks"
    }

    /** The last session end this app's lock recorded: its order and cause only (no token's key). Failure messages only. */
    private fun ShellTestApp.lastEnd(): String =
        runCatching { graph.sessionLock.sessionEnds.value.lastOrNull() }
            .fold({ end -> end?.let { "#${it.seq} ${it.cause}" } ?: "none" }, { "unreadable (${it::class.simpleName})" })

    /** Waits for the start, which reads the saved session on the IO threads. */
    private fun MainActivity.waitFor(what: String, done: (Screen) -> Boolean): Screen {
        val screens = mutableListOf<String>()  // G13 attempt 2: the distinct screens seen, in order (passive)
        repeat(MAX_WAITS) {
            settle()
            val now = vm().screen.value
            now::class.simpleName?.takeIf { it != screens.lastOrNull() }?.let { screens += it }
            if (done(now)) return now
        }
        fail(
            "never reached: $what (screen ${vm().screen.value::class.simpleName}; ${app.startState()}; " +
                "screens seen ${screens.joinToString(">")}; last session end ${app.lastEnd()}; " +
                "WorkManager asked ${WorkConfigAsks.seen()})",
        )
    }

    /** True once [id]'s text is drawn in this window (its own semantics tree), so a "not secure" check tests something. */
    private fun MainActivity.drawn(id: Int): Boolean {
        val wanted = getString(id)
        fun roots(v: android.view.View): List<androidx.compose.ui.platform.ViewRootForTest> = when (v) {
            is androidx.compose.ui.platform.ViewRootForTest -> listOf(v)
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { roots(v.getChildAt(it)) }
            else -> emptyList()
        }
        fun has(node: androidx.compose.ui.semantics.SemanticsNode): Boolean =
            node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().any { it.text == wanted } ||
                node.children.any(::has)
        return roots(window.decorView).any { has(it.semanticsOwner.unmergedRootSemanticsNode) }
    }

    @Test
    fun theSignedInShellIsSecureAndWelcomeAndTheDemoAreNot() {
        // Never a real host: with a Dev host configured on this machine, the sign-out and the reads would reach it.
        org.junit.Assume.assumeTrue(
            "the Dev host must be unset for this test",
            app.graph.host.origin == com.starucation.core.host.ApiHost.UNCONFIGURED_DEV,
        )
        val session = SchoolSession(app.graph.host, "token-a", FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))
        app.graph.saveSession(session)
        val signed = Robolectric.buildActivity(MainActivity::class.java).setup()
        val first = signed.get()
        first.waitFor("the signed-in shell") { it is Screen.Signed }
        assertTrue(first.drawnUntil { first.isSecure() }, "the signed-in shell sets FLAG_SECURE")

        // The window is made again (a language change, a rotation): the new one is secure from its own shell, and the
        // old one holds nothing (D-165).
        signed.recreate()
        val activity = signed.get()
        assertTrue(activity !== first, "a new window")
        // Secure as it comes back, before any frame is let through: the screen was signed in before the change.
        assertTrue(activity.isSecure(), "secure as the remade window comes back")
        activity.waitFor("the signed-in shell again") { it is Screen.Signed }
        assertTrue(activity.drawnUntil { activity.isSecure() }, "the remade window is secure")
        assertEquals(1, com.starucation.app.ui.components.SecureFlag.holdersOf(activity), "one holder: the shell")
        assertEquals(0, com.starucation.app.ui.components.SecureFlag.holdersOf(first), "the old window holds nothing")

        // Sign-out (its platform calls go to the unset Dev host and fail; the phone is wiped first): the same window
        // shows Welcome and lets go of the flag, as on a phone; closing it then leaves no holder behind.
        activity.vm().signOut(session)
        activity.waitFor("Welcome after sign-out") { it == Screen.Welcome }
        assertTrue(activity.drawnUntil { activity.drawn(R.string.welcome_title) }, "Welcome is drawn after sign-out")
        assertTrue(activity.drawnUntil { !activity.isSecure() }, "the signed-out window is capturable again")
        signed.pause().stop().destroy()
        settle()
        assertEquals(0, com.starucation.app.ui.components.SecureFlag.holdersOf(activity), "released with the shell")

        // A new window of the app with nothing saved: Welcome, then the demo, neither secure.
        val next = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        next.waitFor("Welcome") { it == Screen.Welcome }
        assertTrue(next.drawnUntil { next.drawn(R.string.welcome_title) }, "Welcome is drawn")
        assertFalse(next.isSecure(), "Welcome holds nothing of a person")
        next.vm().startDemo("river-principal")
        next.waitFor("the demo") { it is Screen.Demo }
        assertTrue(next.drawnUntil { next.drawn(R.string.demo_badge) }, "the demo is drawn")
        settle(times = DRAWS) // a flag set by the demo's own screens would be in place by now
        assertFalse(next.isSecure(), "the demo, with made-up data, stays capturable")
    }

    /**
     * Lets frames be drawn until [done] holds, for at most [MAX_WAITS] rounds: a screen change reaches the window on
     * Compose's next frames. If this never holds in a full run but does alone, an earlier test most likely wrote Compose
     * state and ran without StarTestRunner (D-158, D-162).
     */
    private fun MainActivity.drawnUntil(done: () -> Boolean): Boolean {
        repeat(MAX_WAITS) {
            if (done()) return true
            settle()
        }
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
