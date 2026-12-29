package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.core.session.Refusals
import com.starucation.core.state.Screen
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.api.MobileApi
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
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

    /** A window whose ViewModel is cleared as when it closes for good, not by a configuration change (D-249). */
    private fun closable(fake: LockFake, io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Unconfined): Pair<AppViewModel, ViewModelStore> {
        val store = ViewModelStore()
        val m = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(RuntimeEnvironment.getApplication(), fake, io) as T
        })[AppViewModel::class.java]
        idle()
        return m to store
    }

    @Test
    fun theUnlockedWindowClosingWhileALockedOneLivesClosesTheKey() {
        // D-249 M1: A and B on the lock; A unlocks and then closes for good; B lives on its lock. No window shows the
        // session, so the key closes, and a new window opens on the lock, not on the session unprompted.
        val fake = LockFake(session, sealed = true, open = false)
        val (a, aStore) = closable(fake)
        val b = vm(fake)
        fake.open = true
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        aStore.clear(); idle()
        assertFalse(fake.open, "the key is closed")
        assertEquals(Screen.Locked(Role.TEACHER), vm(fake).screen.value, "a new window opens on the lock")
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun anUnlockOnItsWayKeepsTheKeyOpenWhenAnotherWindowCloses() {
        // D-249 M1: B's unlock is reading (its IO held) when A, showing the session, closes for good: B's unlock holds the
        // key, so it stays open and B shows the session.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val (b, _) = closable(fake, io)
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        val (a, aStore) = closable(fake)
        fake.open = true
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        b.locking.unlocked(); idle()
        assertTrue(b.locking.unlockPending, "B's read is on its way")
        aStore.clear(); idle()
        assertTrue(fake.open, "B's unlock holds the key")
        repeat(3) { io.release(); idle() }
        assertIs<Screen.Signed>(b.screen.value)
    }

    private val platform = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)

    /** [m] signs in on held [io] until its save is on its way, the save itself still held (D-249 review M1-race). */
    private fun signInUpToSave(m: AppViewModel, fake: LockFake, io: HeldIo) {
        fake.queue += HttpResponse(401, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
        m.chooseSignIn()
        m.signIn("someone", "secret")
        repeat(3) { io.release(); idle() }
        m.submitCode("123456"); idle()
        var rounds = 0
        while (!m.locking.window.holdsKey() && rounds++ < 30) { io.releaseOne(); idle() }
        assertTrue(m.locking.window.holdsKey(), "the save is on its way")
        assertFalse("save:T2" in fake.events, "and still held")
    }

    @Test
    fun aSaveOnItsWayHoldsTheKeyWhenALockedWindowCloses() {
        // D-249 review M1-race: A is on its lock, B's sign-in is being saved (its seal opened a new key). A closing for
        // good leaves the key open: B's save holds it, and B shows its session with the key open.
        val fake = LockFake(null, sealed = true, open = false)
        val io = HeldIo()
        val b = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Welcome, b.screen.value)
        fake.saved = session
        val (a, aStore) = closable(fake)
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        signInUpToSave(b, fake, io)
        fake.open = true // the save's seal made and opened a new key
        aStore.clear(); idle()
        assertTrue(fake.open, "B's save holds the key")
        repeat(5) { io.release(); idle() }
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(fake.open)
    }

    @Test
    fun aSaveWhoseWindowClosedClosesTheKeyItOpened() {
        // D-249 review M1-race (b): B closes for good while its save is on its way; the save still runs and its seal opens
        // a key: at the save's end no window holds it, so it closes.
        val fake = LockFake(null, sealed = false, open = false)
        val io = HeldIo()
        val (b, bStore) = closable(fake, io)
        repeat(3) { io.release(); idle() }
        signInUpToSave(b, fake, io)
        // B closes while its save runs on the IO threads (a save already running is not stopped by the close), and the
        // save's seal then opens a key.
        fake.duringSave = { bStore.clear(); fake.sealed = true; fake.open = true }
        repeat(5) { io.release(); idle() }
        assertTrue(fake.events.contains("save:T2"), "the save ran")
        assertFalse(fake.open, "no window holds the key its save opened")
    }

    @Test
    fun aSaveThatEndedHoldsTheKeyNoMore() {
        // The liaison's L3 (R17) on D-249: B signs in (its save seals under a new key), then locks. A starts on the lock,
        // unlocks, and closes for good. B's save is long done, so B holds nothing: the key closes.
        val fake = LockFake(null, sealed = false, open = false)
        val io = HeldIo()
        val b = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        signInUpToSave(b, fake, io)
        fake.duringSave = { fake.sealed = true; fake.open = true }
        repeat(5) { io.release(); idle() }
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(b.locking.lockNow()); idle()
        assertFalse(fake.open, "B's lock closed the key")
        val (a, aStore) = closable(fake)
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        fake.open = true
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        aStore.clear(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        assertFalse(fake.open, "no window holds the key: B's save ended long ago")
    }

    @Test
    fun anUnlockWhoseReadIsNotShownClosesTheKeyItOpened() {
        // D-249 review L1: A's unlock reads a newer session (another window's sign-in saved it): it is not shown, and the
        // key A's prompt opened closes, as no window holds it.
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        fake.saved = session.copy(token = "T-newer")
        fake.open = true
        a.locking.unlocked(); idle()
        assertFalse(a.screen.value is Screen.Signed, "${a.screen.value}")
        assertFalse(fake.open, "the key its prompt opened is closed")
    }

    @Test
    fun anUnlockWhoseStoreFailsClosesTheKeyItOpened() {
        // D-249 re-verifier L-a: A's prompt opens the key but the store cannot be read now: A asks to sign in again,
        // and the key its prompt opened closes, as no window holds it (a new window would read the session through it).
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        fake.open = true
        fake.unreadable = true
        a.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertFalse(fake.open, "the key its prompt opened is closed")
    }

    @Test
    fun aPromptsSuccessAfterItsWindowClosedClosesTheKey() {
        // D-249 review L1: the prompt's success comes after its window closed for good: nothing reads, and the key closes.
        val fake = LockFake(session, sealed = true, open = false)
        val (a, aStore) = closable(fake)
        aStore.clear(); idle()
        fake.open = true
        a.locking.unlocked(); idle()
        assertFalse(fake.open, "no window holds the key")
    }

    @Test
    fun aWindowStillStartingHoldsNoKeyWhenTheLastShownWindowCloses() {
        // D-249's rule, pinned (the liaison's L-1 on #222, mutant S7): a window still starting is not a key holder. A shows
        // the sealed session; B's start read hangs (its IO held). A closes for good: the key closes, and B, once its read
        // runs, lands on its lock, never on the session through a key no window shows.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, aStore) = closable(fake)
        assertIs<Screen.Signed>(a.screen.value)
        val io = HeldIo()
        val (b, _) = closable(fake, io)
        assertEquals(Screen.Starting, b.screen.value, "B's start is still reading")
        aStore.clear(); idle()
        assertFalse(fake.open, "no window shows the session: the key closes")
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "B lands on its lock")
    }

    @Test
    fun aStartsResealWhoseWindowClosedClosesTheKeyItOpened() {
        // D-263 (the liaison's L1 on #218): a window starts on a session saved before the lock was bound to a key; the
        // start's read reseals it under a new key, and the window closes for good while that read runs on the IO threads.
        // When the start ends no window holds the key, so it closes.
        val fake = LockFake(session, sealed = false, open = false)
        val io = HeldIo()
        val (b, bStore) = closable(fake, io)
        fake.duringSavedRead = { bStore.clear(); fake.sealed = true; fake.open = true }
        repeat(3) { io.release(); idle() }
        assertTrue(fake.reads > 0, "the read ran")
        assertFalse(b.screen.value is Screen.Signed, "the closed window shows nothing")
        assertFalse(fake.open, "no window holds the key the reseal opened")
    }

    @Test
    fun aStartEndedBeforeItsWindowWasCountedStillClosesTheKey() {
        // D-263: the start runs in place while the ViewModel is made (before its window is counted). Its read reseals
        // under a new key, but the session was wiped in this run (not live), so nothing is shown: the key closes once the
        // window is counted, as no window holds it.
        val fake = LockFake(session, sealed = false, open = false)
        fake.dead += "T"
        fake.duringSavedRead = { fake.sealed = true; fake.open = true }
        val m = vm(fake)
        assertFalse(m.screen.value is Screen.Signed, "${m.screen.value}")
        assertFalse(fake.open, "no window holds the key the reseal opened")
    }

    @Test
    fun aStartsResealKeepsTheKeyForTheWindowItShowsIn() {
        // D-263's other side: the same reseal while the window stays: it shows the session and holds the key.
        val fake = LockFake(session, sealed = false, open = false)
        fake.duringSavedRead = { fake.sealed = true; fake.open = true }
        val m = vm(fake)
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(fake.open, "the window showing the session holds the key")
    }

    @Test
    fun aWindowClosingWithTheKeyShutTellsNoLock() {
        // D-249 M1: only an open key is closed when a window goes; a shut one is left, and no lock is told (a told lock
        // would send a window still starting to its lock, D-229 review F1).
        val fake = LockFake(session, sealed = true, open = false)
        val (a, aStore) = closable(fake)
        assertEquals(Screen.Locked(Role.TEACHER), a.screen.value)
        aStore.clear(); idle()
        assertEquals(0, fake.sessionLock.windowLocks.value, "no lock told")
        assertEquals(0, fake.closeCount)
    }

    @Test
    fun aWindowsOwnKeptLockStaysWhenAnotherWindowUnlocks() {
        // D-249 CLAIM-1, as the activity keeps it: A keeps its lock; B's lock is kept, then lifted: the preference stays
        // set for A, and A's own kept lock is still there for A made again. A closing for good keeps nothing.
        val fake = LockFake(session, sealed = false, open = false)
        val (a, aStore) = closable(fake)
        val b = vm(fake)
        assertNull(a.locking.lockKept, "a new window reads the preference")
        assertTrue(a.locking.keepLock(true))
        assertTrue(b.locking.keepLock(true))
        assertTrue(b.locking.keepLock(false), "B's unlock leaves A's kept lock in the preference")
        assertEquals(true, a.locking.lockKept)
        assertEquals(false, b.locking.lockKept)
        aStore.clear()
        assertFalse(b.locking.keepLock(false), "no live window keeps a lock")
    }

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
    fun aPasswordChangeSavedUnderTheLockSendsTheReplacedWindowToSignInAndTheChangingWindowReadsItsNewSession() {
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
        // The save of T2 over T tells T's end (D-230): B, showing T, signs in again; the changing window A, on its lock
        // under its own save, is exempt (D-156, D-220) and its unlock reads the new session.
        assertEquals(Screen.SignIn(again = true), b.screen.value, "the window on the replaced session leaves it")
        fake.open = true
        a.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() } // its read, on the IO threads
        assertEquals("T2", (a.screen.value as? Screen.Signed)?.session?.token, "the changing window's unlock reads T2")
    }

    /** A ViewModel whose start read waits for [io]; [during] runs inside that read, with the ViewModel at hand. */
    private fun starting(fake: LockFake, io: HeldIo, during: (AppViewModel) -> Unit): AppViewModel {
        lateinit var m: AppViewModel
        fake.duringRead = { during(m) }
        m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        return m
    }

    /** What the read itself held, so its drop is seen: kept work, the recovery hint and the concern (review TA-3). */
    private fun holdWork(m: AppViewModel) {
        m.kept.keepFor(session, com.starucation.core.state.KeptWork(chatDraft = "made-up"))
        m.recoveryHint.fewLeft()
        ConcernDraft.update("made-up")
    }

    private fun assertWorkDropped(m: AppViewModel) {
        assertEquals("KeptHolder(kept=false, waiting=false)", m.kept.toString(), "kept work dropped")
        assertNull(m.recoveryHintState.value, "the recovery hint cleared")
        assertEquals("", ConcernDraft.text, "the concern cleared")
    }

    /** A close of the key that tells no window: every `closeLock` tells since D-230, so the close is made by hand. */
    private fun closeUntold(fake: LockFake) { fake.open = false; fake.closeCount++ }

    private fun watch(m: AppViewModel, seen: MutableList<Screen>) =
        kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }

    @Test
    fun aLockThenAWipeInAnotherWindowWhileThisWindowStartsShowsNothing() {
        // D-229 review F1 (i): another window locks and at once wipes (its key gone, or "Sign in again instead"): the
        // session is no longer sealed, as after a reseal turning the lock off, but a lock was told: what was read never
        // shows, and nothing of it is written.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = starting(fake, io) {
            holdWork(it)
            fake.sessionLock.closeLock(); fake.sessionLock.noteWindowLock(); fake.sessionLock.forgetLockedAccount(Refusals.tokenKey("T"))
        }
        val seen = mutableListOf<Screen>()
        val w = watch(m, seen)
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(fake.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        // On its lock, or sent to sign in again as the wipe ended its token (D-230): either way nothing shows.
        assertTrue(m.screen.value == Screen.Locked(Role.TEACHER) || m.screen.value == Screen.SignIn(again = true), "${m.screen.value}")
        assertEquals(0, fake.offlineWrites, "nothing of it written")
        assertWorkDropped(m)
    }

    @Test
    fun aToldLockWithTheSessionUnsealedAndNoWipeStillStartsOnTheLock() {
        // Re-check L9: the told term alone. Another window locks and the session reads as unsealed (as after a reseal
        // turning the lock off), with no wipe: a lock was told under the read, so this start lands on its lock.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = starting(fake, io) {
            holdWork(it)
            fake.sessionLock.closeLock(); fake.sessionLock.noteWindowLock(); fake.sealed = false
        }
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.offlineWrites, "nothing of it written")
    }

    @Test
    fun aCloseWithNoToldLockWhileThisWindowStartsStillLocksIt() {
        // D-229 review TA-1 (ii): the close itself counts, before or without its word: still sealed, it starts locked.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = starting(fake, io) { holdWork(it); closeUntold(fake) }
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead)
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertWorkDropped(m)
    }

    @Test
    fun aLockThenAWipeInAnotherWindowDuringThisWindowsUnlockShowsNothing() {
        // D-229 review F1 (i), at an unlock: the same lock and wipe under the unlock's read.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        fake.open = true
        fake.duringRead = {
            holdWork(m)
            fake.sessionLock.closeLock(); fake.sessionLock.noteWindowLock(); fake.sessionLock.forgetLockedAccount(Refusals.tokenKey("T"))
        }
        val seen = mutableListOf<Screen>()
        val w = watch(m, seen)
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(fake.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.offlineWrites)
        assertWorkDropped(m)
    }

    @Test
    fun aCloseWithNoToldLockDuringThisWindowsUnlockShowsNothing() {
        // D-229 review TA-1 (ii), at an unlock: the close alone, still sealed.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        fake.open = true
        fake.duringRead = { holdWork(m); closeUntold(fake) }
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead)
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(1, fake.closeCount, "closed once, by the other window")
        assertWorkDropped(m)
    }
}
