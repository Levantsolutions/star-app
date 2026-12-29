package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.core.state.Screen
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
 * D-231 (D-227's low): two windows on the lock can ask for the key at once, and the system cancels one prompt. Run here:
 * another window's unlock leaves a locked window locked, unread, until its own unlock.
 *
 * Pinned on the raw source:
 * - `AppLockPrompt.open()` and `confirm()` line for line (the success needs the key's cipher and an open key; no guard
 *   before authenticate), each declared once in the class MainActivity builds;
 * - in that file's code with its comments taken out (so a comment between `BiometricPrompt` and `(`, or after `::`, counts):
 *   `BiometricPrompt(` exactly twice, no import alias, typealias or `::BiometricPrompt`, and no class reference or reflection;
 * - what locks the lock box, the inside of the box line for line (its button calls askToUnlock, not disabled), and
 *   askToUnlock line for line (no guard before the prompt);
 * - in the main sources of androidApp and of shared's Android sets (every test set aside, androidInstrumentedTest too):
 *   no prompt error or failure handler, no other prompt API named (BiometricPrompt, android.hardware.biometrics,
 *   FingerprintManager, createConfirmDeviceCredentialIntent) outside AppLockPrompt.kt, no reflection that could make one,
 *   and `AppLockPrompt` named once in its own file and once in MainActivity (by its exact path), nowhere else.
 *
 * The pins hold code in the file's usual spelling: a respelled declaration beside a commented copy of the old one is not
 * caught. Not pinned here: what encloses the lock box, LockLayer.unlockCipher's and LockLayer.open's bodies, onStart's ask,
 * Root()'s other start ask (on Screen.Locked) and the Settings switch's prompt; the cold-start lock's effect is pinned (D-249: decided with the live screen). PrimaryButton taking every click, with a click, a system cancel
 * and a click, is run on the real MainActivity in LockButtonTest (D-249). Checked by reading, not run: a system cancel runs
 * none of the app's handlers (only the inherited no-op error callback); the library's side is for the device round. A change
 * to a pinned region is checked with `--rerun-tasks`: the test task declares no source inputs, so a comment-only edit can
 * be reported up to date.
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

    /** [text] with its comments taken out, each a space: a comment inside a name or before `(` then counts as a gap. */
    private fun code(text: String): String =
        text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ").replace(Regex("//[^\n]*"), " ")

    /** Calls that make or find a class at run time: a prompt made this way would pass every name check. */
    private val reflection = listOf("Class.forName", "java.lang.reflect", "kotlin.reflect", "getDeclaredConstructor", "getConstructor", "newInstance", "ReflectionHelpers")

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
        // On the code with comments out (review N2): a comment between a name and its `(` or after `::` is a gap.
        val bare = code(prompt)
        assertEquals(2, Regex("BiometricPrompt\\s*\\(").findAll(bare).count(), "two prompts: open() and confirm()")
        assertFalse(Regex("import\\s+androidx\\.biometric\\.BiometricPrompt\\s+as").containsMatchIn(bare), "no aliased prompt")
        assertFalse(Regex("\\btypealias\\b").containsMatchIn(bare), "no type alias")
        assertFalse(Regex("::\\s*BiometricPrompt\\b").containsMatchIn(bare), "no constructor reference")
        assertFalse(Regex("::\\s*class\\b|\\.javaClass\\b").containsMatchIn(bare), "no class reference")
        for (call in reflection) assertFalse(call in bare, "no reflection ($call)")
        for (name in listOf("open", "confirm")) assertEquals(1, Regex("\\bfun\\s+$name\\b").findAll(prompt).count(), "one $name()")
        assertEquals(
            1,
            prompt.lines().count { it.trim() == "internal class AppLockPrompt(private val activity: FragmentActivity, private val lock: LockLayer) {" },
            "the class MainActivity builds, once",
        )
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
        val activity = File(app, "main/java/com/starucation/app/MainActivity.kt").canonicalFile.invariantSeparatorsPath
        val shared = File(app.parentFile.parentFile, "shared/src")
        // Every test set aside (review N4): androidUnitTest, androidInstrumentedTest and any other android*Test.
        fun testSet(name: String) = name.startsWith("test") || name.startsWith("androidTest") || name.startsWith("androidUnitTest") ||
            name.startsWith("androidInstrumentedTest") || (name.startsWith("android") && name.endsWith("Test"))
        val roots = listOf(app) + shared.listFiles().orEmpty().filter { it.name.startsWith("android") && !testSet(it.name) }
        assertTrue(roots.size >= 2 && roots.all { it.isDirectory }, "the app's and shared's Android trees walked: $roots")
        var sawPrompt = false
        for (r in roots) for (f in r.walk().filter { it.extension == "kt" || it.extension == "java" }) {
            val path = f.canonicalFile.invariantSeparatorsPath
            // Tests aside, by their source set's folder (test, androidTest, androidUnitTest and the like), taken below the
            // walk's root, so a checkout under a folder named src is no matter: androidApp/src's first folder, or shared's set.
            val set = if (r == app) f.relativeTo(r).invariantSeparatorsPath.substringBefore("/") else r.name
            if (testSet(set)) continue
            val text = f.readText()
            val bare = code(text)
            for (call in reflection) assertFalse(call in bare, "no reflection ($call): $path")
            assertFalse("onAuthenticationError" in text, "no error handler: $path")
            assertFalse("onAuthenticationFailed" in text, "no failure handler: $path")
            // Who names AppLockPrompt, before AppLockPrompt.kt's exemption below: the class itself, and MainActivity once.
            val uses = Regex("\\bAppLockPrompt\\b").findAll(text).count()
            when {
                path == prompt -> assertEquals(1, uses, "AppLockPrompt.kt names it once (its class)")
                path == activity -> assertEquals(1, uses, "MainActivity builds it once")
                else -> assertEquals(0, uses, "no other user of AppLockPrompt: $path")
            }
            if (path == prompt) { sawPrompt = true; continue }
            for (name in listOf("BiometricPrompt", "android.hardware.biometrics", "FingerprintManager", "createConfirmDeviceCredentialIntent")) {
                assertFalse(name in text, "no other prompt ($name): $path")
            }
        }
        assertTrue(sawPrompt, "the walk saw AppLockPrompt.kt")
    }

    @Test
    fun theColdStartLockIsDecidedWithTheLiveScreen() {
        // D-249 (a fault found on main): the effect read the live screen but decided with a value captured from the frame
        // that launched it (Starting's), so a session read just then showed unlocked. Pinned: the effect decides with the
        // live screen, and no captured value stands in for it.
        val activity = source("MainActivity.kt")
        assertEquals(
            listOf(
                "LaunchedEffect(screen, pendingLock) {",
                "if (pendingLock && screen != Screen.Starting) {",
                "vm.coldLockPending.value = false",
                "// A sealed session drops out of memory here too, so the unlock is the key's prompt, not the screen-only one (E2).",
                "// Decided with the screen as it is now, as the line above: the value of the frame that launched this effect",
                "// may be Starting's, which would drop the pending lock unlocked (D-249, a fault found on main).",
                "if (holdForColdLock(screen, true, ::lockOnFor)) { setLocked(true); vm.locking.lockNow(); askToUnlock() }",
                "}",
                "}",
            ),
            block(activity, "LaunchedEffect(screen, pendingLock) {", "        }"),
            "the cold-start lock's effect as pinned",
        )
        assertEquals(1, Regex("\\bholdForColdLock\\(screen, true, ::lockOnFor\\)").findAll(code(activity)).count(), "decided live, once")
        assertFalse(Regex("if\\s*\\(\\s*holdForLock\\s*\\)").containsMatchIn(code(activity)), "no captured value decides it")
    }

    @Test
    fun theLockBoxsButtonAndItsAskHaveNoGuard() {
        val activity = source("MainActivity.kt")
        val lines = activity.lines()
        assertEquals(
            1,
            lines.count { it.trim() == "private val keyPrompt by lazy { com.starucation.app.platform.AppLockPrompt(this, graph.sessionLock.lock) }" },
            "the keyPrompt line, once",
        )
        assertEquals(1, lines.count { it.trim() == "val isLocked = locked.value || holdForLock || screen is Screen.Locked" }, "what locks the box")
        for (marker in listOf("if (isLocked) {", "if (screen is Screen.Locked) {", "} else when (val s = screen) {")) {
            assertEquals(1, lines.count { it.trim() == marker }, "once: $marker")
        }
        assertEquals(1, Regex("\\bfun\\s+askToUnlock\\b").findAll(activity).count(), "one askToUnlock()")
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
                "com.starucation.app.ui.components.QuietButton(",
                "androidx.compose.ui.res.stringResource(R.string.lock_sign_in_again), ::signInFromLock,",
                ")",
                "}",
                "}",
                "}",
                "} else when (val s = screen) {",
            ),
            lines.let { l ->
                val a = l.indexOfFirst { it.trim() == "if (isLocked) {" }
                val b = (a until l.size).first { l[it].trim() == "} else when (val s = screen) {" }
                l.subList(a, b + 1).map { it.trim() }.filter { it.isNotEmpty() }
            },
            "inside the lock box as pinned: its button calls askToUnlock, not disabled",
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
