package com.starucation.app

import android.os.Looper
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.core.state.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

/** The real app with a bundled demo dataset that does not parse (and no update has stored one), as ShellTestApp is built. */
class NoDemoTestApp : StarApplication(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setExecutor { it.run() }.setTaskExecutor { it.run() }.build()

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    override fun startConfigPush() = Unit

    override fun makeGraph(): AppGraph = AppGraph(this, SoftKeys(), bundledDemoText = { "{ not a dataset" }) { name, exposed ->
        SecureStore(this, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
}

/**
 * D-326 (the #270 review's D-M1): with no demo dataset that parses, the main content still composes; Welcome offers
 * no demo, and asking for one leaves Welcome, never a crash.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = NoDemoTestApp::class)
class NoDemoDatasetTest {
    private val app = RuntimeEnvironment.getApplication() as NoDemoTestApp

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(FRAME_MS))
        Thread.sleep(SETTLE_MS)
    }

    @Test
    fun theMainContentComposesAndOffersNoDemo() {
        assertFalse(app.graph.offersDemo)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val vm = controller.get().appViewModel()
            // D-326: the model is this test's application's, whatever test ran before in this JVM
            assertSame(app, vm.getApplication<android.app.Application>())
            repeat(MAX_WAITS) {
                settle()
                if (vm.screen.value is Screen.Welcome) {
                    assertFalse(vm.demoEnabled)
                    assertNull(vm.demoDatasetOrNull())
                    vm.openDemo()
                    repeat(FRAMES_AFTER) { settle() }  // the content composes again with no dataset
                    assertIs<Screen.Welcome>(vm.screen.value)
                    return
                }
            }
            fail("never reached Welcome (screen ${vm.screen.value::class.simpleName})")
        } finally {
            // Run 53068840774 (H1): the window ends as ShellSecureWindowTest's do, so nothing of it stays in the test JVM.
            controller.pause().stop().destroy()
            settle()
        }
    }

    private companion object {
        const val SETTLE_MS = 20L
        const val FRAME_MS = 50L
        const val MAX_WAITS = 250
        const val FRAMES_AFTER = 5
    }
}
