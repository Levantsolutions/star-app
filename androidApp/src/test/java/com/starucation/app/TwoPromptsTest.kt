package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.Screen
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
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
 * D-231 (D-227's low): two windows on the lock can ask for the key at once, and the system cancels one prompt. A
 * cancelled prompt opens nothing and runs nothing: its window stays on its lock, shows nothing of the session, and its
 * button asks again. No fix needed (the liaison's bar): tested here, and recorded in HANDOFF.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TwoPromptsTest {
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: LockFake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    @Test
    fun theWindowWhosePromptWasCancelledStaysLockedAndItsNextUnlockReads() {
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        val b = vm(fake)
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        // A's prompt succeeds and opens the key; B's was cancelled by it, so B's unlock never runs.
        fake.open = true
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "the cancelled window stays on its lock, nothing shown")
        assertFalse(b.screen.value.toString().contains("Person"))
        assertEquals(0, fake.accountFilesWiped, "a cancel wipes nothing")
        // Its button asks again; that prompt's success reads and shows the session.
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
    }

    @Test
    fun aCancelledOrFailedPromptRunsNothing() {
        // The prompt's callback acts only on a success with the key's cipher: a cancel (another window's prompt), an
        // error or a failed attempt opens nothing and calls neither the unlock nor "key gone".
        val src = listOf("src/main/java/com/starucation/app/platform/AppLockPrompt.kt", "androidApp/src/main/java/com/starucation/app/platform/AppLockPrompt.kt")
            .map(::File).first { it.exists() }.readText()
        assertTrue("override fun onAuthenticationSucceeded" in src)
        assertFalse("onAuthenticationError" in src, "no error handler: a cancel runs nothing")
        assertFalse("onAuthenticationFailed" in src, "no failure handler")
    }
}
