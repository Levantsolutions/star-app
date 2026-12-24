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
 * D-231 (D-227's low): two windows on the lock can ask for the key at once, and the system cancels one prompt. What is
 * pinned here: the prompt acts only on a success that carries the key's cipher and opens the key (no error or failure
 * handler, no other prompt in the app), the lock button and its ask have no guard that would stop a second ask, and
 * another window's unlock leaves a locked window locked, unread, until its own unlock. What a cancel does on a phone
 * (the system dismisses the prompt and runs none of these callbacks) was checked by reading, not run.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TwoPromptsTest {
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: LockFake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    /** A main source file's text, its comments stripped, so a pin never matches a comment. */
    private fun source(path: String): String =
        listOf("src/main/java/com/starucation/app/$path", "androidApp/src/main/java/com/starucation/app/$path")
            .map(::File).first { it.exists() }.readText().let(::code)

    private fun code(text: String) = text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        .lines().joinToString("\n") { it.substringBefore("//") }

    @Test
    fun anotherWindowsUnlockLeavesALockedWindowLockedAndItReadsAtItsOwnUnlock() {
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        val b = vm(fake)
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        // A's prompt succeeds and opens the key; B's unlock does not run.
        fake.open = true
        val readsBefore = fake.reads
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        assertEquals(readsBefore + 1, fake.reads, "only A's unlock read the session: nothing of it in B")
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "B stays on its lock")
        assertEquals(0, fake.accountFilesWiped, "A's unlock wipes nothing")
        // B's own unlock reads and shows the session.
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
    }

    @Test
    fun thePromptActsOnlyOnAGatedSuccessAndTheLockButtonAlwaysAsksAgain() {
        val prompt = source("platform/AppLockPrompt.kt")
        // The success opens nothing without the key's cipher, and runs the unlock only once the key opened.
        assertTrue("val given = result.cryptoObject?.cipher ?: return\n" in prompt, "the success needs the key's cipher")
        assertTrue("if (lock.open(given)) onOpened()" in prompt, "the unlock runs only after the key opened")
        // No error or failure handler anywhere, and no other prompt in the app: a cancel runs nothing.
        val all = File(listOf("src/main/java", "androidApp/src/main/java").first { File(it).exists() }).walk()
            .filter { it.extension == "kt" }.toList()
        for (f in all) {
            val text = code(f.readText())
            assertFalse("onAuthenticationError" in text, "no error handler: ${f.name}")
            assertFalse("onAuthenticationFailed" in text, "no failure handler: ${f.name}")
            if (f.name != "AppLockPrompt.kt") assertFalse("BiometricPrompt(" in text, "no other prompt: ${f.name}")
        }
        // The lock box's button asks every time, with no guard before the key's prompt.
        val activity = source("MainActivity.kt")
        assertTrue("stringResource(R.string.settings_app_lock), ::askToUnlock" in activity, "the lock button asks")
        val ask = activity.substringAfter("private fun askToUnlock() {").substringBefore("\n    }")
        assertEquals(
            listOf(
                "if (vm.screen.value is Screen.Locked) {",
                "keyPrompt.open(onOpened = { setLocked(false); vm.locking.unlocked() }, onGone = ::signInFromLock)",
                "return",
                "}",
                "keyPrompt.confirm { setLocked(false) }",
            ),
            ask.lines().map { it.trim() }.filter { it.isNotEmpty() },
            "askToUnlock has no guard that could stop a second ask",
        )
    }
}
