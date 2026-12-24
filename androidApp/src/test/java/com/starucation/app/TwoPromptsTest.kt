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
 * pinned here, on the raw source: `AppLockPrompt.open()` and `confirm()` exactly (the success needs the key's cipher and
 * an open key; no guard before authenticate), no error or failure handler and no other prompt in the app's or the
 * shared module's Android code, the lock box exactly (its button calls askToUnlock, never disabled or wrapped) and
 * askToUnlock exactly (no guard before the prompt). Run: another window's unlock leaves a locked window locked, unread,
 * until its own unlock. Not pinned here: PrimaryButton itself taking every click. Checked by reading, not run: a system
 * cancel runs none of the app's handlers (only the inherited no-op error callback); the library's side is for the
 * device round.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TwoPromptsTest {
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: LockFake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    private fun root(dir: String) = listOf(dir, "androidApp/$dir").map(::File).first { it.exists() }

    /** A main source file's raw text: every pin below is matched on it as written, comments included. */
    private fun source(path: String): String = File(root("src/main/java/com/starucation/app"), path).readText()

    /** The text from the line holding [from] to the next line that is exactly [until], each line trimmed, blanks dropped. */
    private fun block(text: String, from: String, until: String): List<String> {
        val lines = text.lines()
        val start = lines.indexOfFirst { from in it }
        assertTrue(start >= 0, "not found: $from")
        assertEquals(1, lines.count { from in it }, "once: $from")
        val end = (start + 1 until lines.size).first { lines[it] == until }
        return lines.subList(start, end + 1).map { it.trim() }.filter { it.isNotEmpty() }
    }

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
        assertEquals(readsBefore + 1, fake.reads, "only A's unlock read the session (one shared count)")
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "B stays on its lock")
        assertEquals(0, fake.accountFilesWiped, "A's unlock wipes nothing")
        // B's own unlock reads and shows the session (the reads are one shared count).
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
        assertEquals(readsBefore + 2, fake.reads, "B read at its own unlock")
        assertEquals(0, fake.accountFilesWiped, "and nothing was wiped")
    }

    @Test
    fun thePromptsOpenAndConfirmAreExactlyAsPinned() {
        // The success needs the key's cipher and an open key; no guard before authenticate in either; nothing else runs.
        val prompt = source("platform/AppLockPrompt.kt")
        assertEquals(2, Regex("BiometricPrompt\\(").findAll(prompt).count(), "two prompts: open() and confirm()")
        assertEquals(
            listOf(
                "fun open(onOpened: () -> Unit, onGone: () -> Unit) {",
                "val cipher = try {",
                "lock.unlockCipher()",
                "} catch (ignored: LockKeys.Gone) {",
                "onGone()",
                "return",
                "} catch (ignored: Exception) {",
                "// The Keystore failing for now: stay locked; the lock screen's button asks again.",
                "return",
                "}",
                "val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {",
                "override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {",
                "val given = result.cryptoObject?.cipher ?: return",
                "if (lock.open(given)) onOpened()",
                "}",
                "})",
                "prompt.authenticate(info(withCredential = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R), BiometricPrompt.CryptoObject(cipher))",
                "}",
            ),
            block(prompt, "fun open(onOpened: () -> Unit, onGone: () -> Unit) {", "    }"),
            "open() as pinned",
        )
        assertEquals(
            listOf(
                "fun confirm(onOk: () -> Unit) {",
                "val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {",
                "override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()",
                "})",
                "prompt.authenticate(withoutKey())",
                "}",
            ),
            block(prompt, "fun confirm(onOk: () -> Unit) {", "    }"),
            "confirm() as pinned",
        )
    }

    @Test
    fun noOtherCodeHandlesAPromptsErrorOrMakesAPrompt() {
        // Raw text of every Kotlin and Java file of the app's and the shared module's Android code, tests aside.
        val app = root("src").canonicalFile
        val prompt = File(app, "main/java/com/starucation/app/platform/AppLockPrompt.kt").invariantSeparatorsPath
        val roots = listOf(app, File(app.parentFile.parentFile, "shared/src/androidMain"))
        assertTrue(roots.all { it.isDirectory }, "both trees walked: $roots")
        var sawPrompt = false
        for (r in roots) for (f in r.walk().filter { it.extension == "kt" || it.extension == "java" }) {
            val path = f.canonicalFile.invariantSeparatorsPath
            if ("/src/test/" in path || "/src/androidTest/" in path) continue
            val text = f.readText()
            assertFalse("onAuthenticationError" in text, "no error handler: $path")
            assertFalse("onAuthenticationFailed" in text, "no failure handler: $path")
            if (path == prompt) { sawPrompt = true; continue }
            assertFalse("BiometricPrompt" in text, "no other prompt: $path")
            assertFalse("android.hardware.biometrics" in text, "no framework prompt: $path")
        }
        assertTrue(sawPrompt, "the walk saw AppLockPrompt.kt")
    }

    @Test
    fun theLockBoxsButtonAndItsAskHaveNoGuard() {
        val activity = source("MainActivity.kt")
        assertEquals(1, activity.lines().count { "private val keyPrompt by lazy { com.starucation.app.platform.AppLockPrompt(this, graph.sessionLock.lock) }" in it })
        assertEquals(
            listOf(
                "if (isLocked) {",
                "// Nothing of the session shows while locked; the button asks again if the prompt was cancelled.",
                "Box(",
                "Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing),",
                "contentAlignment = androidx.compose.ui.Alignment.Center,",
                ") {",
                "androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {",
                "com.starucation.app.ui.components.PrimaryButton(",
                "androidx.compose.ui.res.stringResource(R.string.settings_app_lock), ::askToUnlock,",
                "Modifier.padding(com.starucation.app.ui.theme.StarSpace.xl),",
                ")",
                "// A sealed session that will not open (a sensor that fails, a key the phone broke) is never a",
                "// dead end: it can be left, unread, to sign in again (D-142).",
                "if (screen is Screen.Locked) {",
            ),
            activity.lines().let { l ->
                val a = l.indexOfFirst { it.trim() == "if (isLocked) {" }
                val b = (a until l.size).first { l[it].trim() == "if (screen is Screen.Locked) {" }
                l.subList(a, b + 1).map { it.trim() }.filter { it.isNotEmpty() }
            },
            "the lock box as pinned: its button calls askToUnlock, never disabled or wrapped",
        )
        assertEquals(
            listOf(
                "private fun askToUnlock() {",
                "// A sealed session opens only with the key the prompt releases (D-142).",
                "if (vm.screen.value is Screen.Locked) {",
                "keyPrompt.open(onOpened = { setLocked(false); vm.locking.unlocked() }, onGone = ::signInFromLock)",
                "return",
                "}",
                "// No key on this phone: the screen-only lock, as before (on Android 9 and 10 with a prompt the library accepts).",
                "keyPrompt.confirm { setLocked(false) }",
                "}",
            ),
            block(activity, "private fun askToUnlock() {", "    }"),
            "askToUnlock has no guard that could stop a second ask",
        )
    }
}
