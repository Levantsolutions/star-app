package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.Screen
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.api.MobileApi
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The app lock's key is every window's (D-227): a lock, or any other close of the key (D-230), in one window locks every
 * window still showing the sealed session, also one still opening (D-229), without closing the key again. Over the
 * fake graph `LockFake` (AppLockFakes.kt).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppLockWindowsTest {
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: LockFake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    @After fun clean() = ConcernDraft.clear()

    @Test
    fun aLockInOneWindowLocksTheOtherWindowShowingTheSession() {
        // D-227 (D-223's low): the key is every window's. Two windows show the sealed session; one locks. The other
        // leaves it too, on its own lock, and the key is closed once: that window's lock never closes it again.
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertIs<Screen.Signed>(a.screen.value)
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(a.locking.lockNow()); idle()
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "the other window locks too")
        assertEquals(1, fake.closeCount, "the key closed once")
        assertEquals(1, fake.sessionLock.windowLocks.value, "one lock told")
        assertEquals(0, fake.accountFilesWiped)
        assertEquals(session, fake.saved, "the sealed session stays for the unlock")
    }

    @Test
    fun aWindowLockedByAnotherNeverClosesTheKeyItself() {
        // D-227: window C unlocked after A's lock, and B opened since. A later lock elsewhere (told after its own close)
        // locks both, but neither closes the key again: only the window that locked closes it.
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val c = vm(fake)
        assertTrue(a.locking.lockNow()); idle()
        assertEquals(Screen.Locked(Role.TEACHER), c.screen.value)
        fake.open = true
        c.locking.unlocked(); idle()
        assertIs<Screen.Signed>(c.screen.value)
        val b = vm(fake)
        assertIs<Screen.Signed>(b.screen.value, "a window opened after a lock is not locked by it")
        fake.sessionLock.noteWindowLock(); idle() // a lock elsewhere, told after its own close
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        assertEquals(Screen.Locked(Role.TEACHER), c.screen.value)
        assertEquals(1, fake.closeCount, "no window closed the key for another's lock")
        assertTrue(fake.open)
    }

    @Test
    fun aLockOfASessionThatIsNotSealedTellsNoOtherWindow() {
        // D-227: no key on this phone: the screen-only lock is its window's alone, as before, and nothing leaves memory.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertFalse(a.locking.lockNow()); idle()
        assertEquals(0, fake.sessionLock.windowLocks.value)
        assertIs<Screen.Signed>(b.screen.value)
        fake.sessionLock.noteWindowLock(); idle()
        assertIs<Screen.Signed>(b.screen.value, "a session that is not sealed is not locked by a count")
    }

    @Test
    fun anotherWindowsLockDuringThisWindowsUnlockShowsNothingOfItsRead() {
        // D-227 review (M1): this window's unlock has read the session with the key open, and its turn back has not
        // come, when another window locks and closes the key. The told lock counts here too: what was read never shows.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        fake.open = true
        // The other window's lock, once the session was read with the key open and before this window's turn back.
        fake.duringRead = { fake.sessionLock.closeLock() } // its close tells the windows
        val readsBefore = fake.reads
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        assertTrue(fake.reads > readsBefore, "the session was read")
        assertNull(fake.duringRead, "the lock came during the read")
        watch.cancel()
        assertTrue(seen.none { it is Screen.Signed }, "the session read never shows")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals(1, fake.closeCount, "closed once, by the other window")
    }

    @Test
    fun aRefusalAfterAToldLockEndsTheLockedAccount() {
        // D-227 review (low 7): a window locked by another's lock keeps its session's keys, so a refusal is matched.
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(a.locking.lockNow()); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        b.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(b.screen.value, "the locked account ends in the told window")
    }

    @Test
    fun anotherWindowsLockWhileThisWindowStartsShowsNothingOfItsRead() {
        // D-227 low (b): this window is still Starting (its first read of the session, with the key open) when another
        // window locks and closes the key. Not yet told of locks while Starting, it counts the close itself, as an
        // unlock does: what was read never shows; it starts on its lock, nothing wiped, the key not closed again.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        fake.duringRead = { fake.sessionLock.closeLock() } // its close tells the windows
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        repeat(3) { io.release(); idle() }
        watch.cancel()
        assertNull(fake.duringRead, "the lock came during the start's read")
        assertTrue(seen.none { it is Screen.Signed }, "the session read never shows: $seen")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals(1, fake.closeCount, "closed once, by the other window")
        assertEquals(session, fake.saved, "the sealed session stays for the unlock")
        // Its keys are held: a refusal while locked ends the locked account here too.
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(m.screen.value)
    }

    @Test
    fun aStaleUnlocksCloseLocksAnotherWindowShowingTheSession() {
        // D-230 (D-227 low): window A's unlock is locked again on its way (D-217), so its read is dropped and it closes
        // the key, which window B's prompt opened since. B shows the session: that close tells it, and it locks too.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val a = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        val b = vm(fake)
        assertTrue(a.locking.lockNow()); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        fake.open = true // A's prompt opened the key
        a.locking.unlocked(); idle() // its read waits for the IO threads
        assertTrue(a.locking.lockNow(), "locked again on its way")
        b.locking.unlocked(); idle() // B's prompt: the key is open, B reads and shows the session
        assertIs<Screen.Signed>(b.screen.value)
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        assertFalse(fake.open, "A's stale unlock closed the key")
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "the window shown with the key closed locks too")
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals(session, fake.saved)
    }

    @Test
    fun aPasswordChangeSavedUnderTheLockLocksAnotherWindowShowingTheSession() {
        // D-230 (D-227 low): window A's password change is saved after A locked; its save opened the key, and closing it
        // tells window B, which unlocked meanwhile and shows the session: B locks too, and reads the new session next.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val a = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        val b = vm(fake)
        fake.queue += HttpResponse(
            200, mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE),
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        a.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        a.account.changePassword("old-secret", "new-secret-long-enough"); idle() // its save waits for the IO threads
        assertTrue(fake.queue.isEmpty(), "the change was answered")
        assertTrue(a.locking.lockNow()); idle()
        fake.open = true
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value, "B unlocked while A's save waits")
        repeat(3) { io.release(); idle() }
        assertEquals("T2", fake.saved?.token, "the new session is saved for the unlock")
        assertIs<Screen.Locked>(a.screen.value)
        assertFalse(fake.open, "the key the save opened was closed")
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "the window shown with the key closed locks too")
        fake.open = true
        b.locking.unlocked(); idle()
        assertEquals("T2", (b.screen.value as Screen.Signed).session.token, "B's next unlock reads the new session")
    }
}
