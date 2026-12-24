package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.Screen
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The ViewModel's side of the app lock bound to a key (MASVS-GAP-7, D-142), over a fake app graph: a sealed session
 * starts locked with nothing personal in memory, locking drops the session, an unlock reads it again, and a key that is
 * gone wipes the session and asks to sign in. The key itself is tested in LockLayerTest; the prompt on a phone.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppLockKeyFlowTest {
    private val future = 4_102_444_800_000L // 2100-01-01
    private val session = SchoolSession(ApiHost.production, "T", future, Me("u1", "Person", Role.TEACHER, "River School", null))

    /** The graph as the lock sees it: [sealed] while the session is sealed, [open] while the data key is in memory. */
    private class Fake(var saved: SchoolSession?, var sealed: Boolean, var open: Boolean) : AppServices {
        var forgotten = 0
        /** The role and expiry beside the sealed session could not be read. */
        var roleUnknown = false
        /** Times the account's checkouts, cache and downloads went with the sealed session (D-153). */
        var accountFilesWiped = 0
        override val host = ApiHost.production
        override val demoProgress = DemoProgress(object : DemoProgressStore {
            override fun load(): String? = null
            override fun save(json: String) = Unit
            override fun clear() = Unit
        })
        /** Answers the platform gives, in order; then 503. */
        val queue = ArrayDeque<HttpResponse>()
        /** The saves and wipes in the order they ran (D-214). */
        val events = mutableListOf<String>()
        override fun api() = MobileApi(object : HttpTransport {
            override suspend fun execute(request: HttpRequest) = queue.removeFirstOrNull() ?: HttpResponse(503, emptyMap())
        }, host, "0.1.0", delay = {})
        override fun updateRequiredByConfig() = false
        override fun demoDataset() =
            DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        // As the real graph: a sealed session reads as nothing while the key is closed.
        /** Times the saved session was read. */
        var reads = 0
        /** The session store cannot be read (the Keystore failing). */
        var unreadable = false
        /** Another window locks between the read's two looks at the key (D-223 review). */
        var closeAtRead = false
        override fun savedSession(): SchoolSession? {
            reads++
            if (closeAtRead) { closeAtRead = false; sessionLock.closeLock() }
            if (unreadable) error("store unavailable")
            return if (sealed && !open) null else saved
        }
        override fun saveSession(s: SchoolSession) { saved = s; events += "save:${s.token}" }
        override fun clearSession() { saved = null }
        override fun signOut(s: SchoolSession) { saved = null }
        override fun dropRefusedSession(personId: String?) { saved = null }
        /** A refusal's mark on disk (D-219), and the refused accounts' wipes. */
        var mark: String? = null
        /** The last mark written, with its earlier key (D-224); kept after its wipe. */
        var lastMark: Pair<String, String?>? = null
        /** Every mark written, each with all its keys, in order (D-226). */
        val marksWritten = mutableListOf<List<String>>()
        var refusedDrops = 0
        override val accountRefusals = object : AccountRefusals {
            override fun drop(account: String?) { refusedDrops++; saved = null; sealed = false; open = false; mark = null }
            override fun forgetChild(account: String) { if (mark == account) mark = null }
            override fun mark(account: String, vararg others: String?) {
                mark = account
                val more = others.filterNotNull().filter { it != account }.distinct()
                marksWritten += listOf(listOf(account) + more)
                lastMark = account to more.firstOrNull()
            }
            override fun marks() = listOfNotNull(mark).map { listOf(it) }
        }
        override fun offlineStore(s: SchoolSession) = object : OfflineStore {
            override fun read(name: String): String? = null
            override fun write(name: String, value: String) = Unit
            override fun clear() = Unit
        }
        /** Runs inside a read's entering of the session, just after its token was noted (D-225). */
        var duringRead: (() -> Unit)? = null
        override fun checkoutMemory(s: SchoolSession): CheckoutMemory {
            duringRead?.let { duringRead = null; it() }
            return CheckoutMemory.None
        }
        override suspend fun awaitSignOutsSettled() = CompletableDeferred(Unit).await()
        override val sessionLock = object : SessionLock {
            override fun lockedSession(): LockedSession? =
                saved?.takeIf { sealed && !open }?.let { LockedSession(it.me.role.takeUnless { roleUnknown }, it.expiresAtMillis) }
            override fun sealsSession() = sealed
            // As the real lock (D-230): every close tells the windows.
            override fun closeLock() { open = false; closeCount++; noteWindowLock() }
            override val closes get() = closeCount
            override fun forgetLockedSession() { forgotten++; saved = null; sealed = false; open = false }
            override fun forgetLockedAccount() { accountFilesWiped++; events += "wipe"; forgetLockedSession() }
            override fun prepareLock() { prepared++ }
            override val windowLocks = kotlinx.coroutines.flow.MutableStateFlow(0)
            override fun noteWindowLock() { windowLocks.value++ }
        }
        var prepared = 0
        var closeCount = 0
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: Fake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    /** IO work that waits until [release] (D-214): the order of an unlock and "Sign in again instead" can be set. */
    private class HeldIo : kotlinx.coroutines.CoroutineDispatcher() {
        val held = mutableListOf<Runnable>()
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { held += block }
        fun release() { while (held.isNotEmpty()) held.removeAt(0).run() }
    }

    @Test
    fun signInAgainInsteadDuringAnUnlockNeverShowsTheSession() {
        // D-214: the prompt opened the key and its unlock is reading the session when the person taps "Sign in again
        // instead" (or the key is found gone). The session never shows; it is wiped after the unlock's read.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        fake.open = true
        m.locking.unlocked(); idle() // its read of the session waits for the IO threads
        m.locking.keyGone(); idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "at once: the lock is left for sign-in")
        repeat(3) { io.release(); idle() }
        watch.cancel()
        assertTrue(seen.none { it is Screen.Signed }, "the session was never shown: $seen")
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.accountFilesWiped, "what sign-out wipes went, once")
        assertNull(fake.saved)
    }

    @Test
    fun aSignInRightAfterSignInAgainInsteadIsNeverWipedByIt() {
        // D-214: the wipe runs in turn with the saves, so the next person's save always lands after it.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        m.locking.keyGone(); idle() // the wipe waits for the IO threads
        val platform = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)
        val json = mapOf("Content-Type" to "application/json; charset=utf-8")
        fake.queue += HttpResponse(401, platform + json, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u2","name":"Other","role":"GUARDIAN","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
        m.signIn("someone else", "secret"); idle()
        m.submitCode("123456"); idle()
        // The newest IO work first, one at a time: out of order unless the saves' lock orders them.
        repeat(12) {
            if (io.held.isNotEmpty()) {
                io.held.removeAt(io.held.size - 1).run()
            }
            idle()
        }
        assertEquals(listOf("wipe", "save:T2"), fake.events, "screen ${m.screen.value}")
        assertEquals("T2", fake.saved?.token)
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aLateSignInAgainInsteadOverASignedSessionDoesNothing() {
        // D-214 (cold review): a stale tap or a late "key gone" after the unlock finished never wipes a live session.
        val fake = Fake(session, sealed = true, open = true)
        val m = vm(fake)
        assertIs<Screen.Signed>(m.screen.value)
        assertFalse(m.locking.keyGone(), "it did nothing, so the activity keeps its own lock"); idle()
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals(0, fake.accountFilesWiped)
        assertEquals(session, fake.saved)
    }

    @Test
    fun aLockWhileAnUnlockReadsNeverShowsTheSessionAndTheNextUnlockAsksForTheKey() {
        // D-217: the prompt opened the key and its unlock is reading the session when the app is sent away and locked
        // again. What it read never shows under the activity's lock, the key is closed again, nothing is wiped, and
        // the next unlock reads the session afresh.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        fake.open = true
        m.locking.unlocked(); idle() // its read of the session waits for the IO threads
        assertTrue(m.locking.lockNow(), "locked again: the activity keeps its lock")
        repeat(3) { io.release(); idle() }
        assertTrue(seen.none { it is Screen.Signed }, "the session was never shown: $seen")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value, "still on the lock, so the next unlock asks for the key")
        assertFalse(fake.open, "the key the read used is closed again")
        assertEquals(0, fake.accountFilesWiped, "nothing is wiped: the session is the same person's")
        assertEquals(session, fake.saved)
        fake.open = true // the next prompt opened the key
        m.locking.unlocked()
        repeat(3) { io.release(); idle() }
        watch.cancel()
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aLockWhileAnUnlockOpensNothingWipesNothing() {
        // D-217: an unlock that opened nothing, locked again before it ended, leaves the lock as it is: the next unlock
        // decides, rather than a wipe the person never saw the reason for.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        m.locking.unlocked(); idle() // the key stayed closed
        assertTrue(m.locking.lockNow())
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.accountFilesWiped)
        assertEquals(session, fake.saved)
    }

    @Test
    fun aSecondUnlockAfterTheLockReadsAndShowsTheSession() {
        // D-217: unlock A is still reading when the lock comes; the person returns and prompt B opens the key. A's read
        // is dropped but never closes B's key; B reads and shows the session, and nothing is wiped.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        fake.open = true
        m.locking.unlocked(); idle() // A reads
        assertTrue(m.locking.lockNow())
        assertTrue(fake.open, "a read is running: its key is not closed under it")
        fake.open = true // prompt B opened the key
        m.locking.unlocked(); idle() // B waits its turn
        repeat(4) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(fake.open)
        assertEquals(0, fake.accountFilesWiped)
        assertFalse(m.locking.unlockPending)
    }

    @Test
    fun anUnlockWaitingItsTurnWhenTheLockComesReadsNothing() {
        // D-217: two unlocks on their way when the lock comes: the one reading ends and is dropped; the one waiting its
        // turn reads nothing at all; the key closes at the end; nothing shows and nothing is wiped.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        fake.open = true
        m.locking.unlocked(); idle()
        m.locking.unlocked(); idle()
        assertTrue(m.locking.unlockPending)
        val readsBefore = fake.reads
        assertTrue(m.locking.lockNow())
        repeat(4) { io.release(); idle() }
        watch.cancel()
        assertEquals(readsBefore + 1, fake.reads, "only the read already running read the session")
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertFalse(fake.open, "the key closes once the last unlock ends")
        assertEquals(0, fake.accountFilesWiped)
        assertFalse(m.locking.unlockPending)
    }

    @Test
    fun aReturnAfterLongEnoughAwayLocksAnUnlockStillOnItsWay() {
        // D-217: the background timer may not run (the phone asleep); the return locks the unlock still on its way,
        // only on the lock (a shown session is lockAtStart's, with the person's lock choice).
        val locked = Screen.Locked(Role.TEACHER)
        assertTrue(lockUnlockOnItsWay(locked, unlockPending = true, awayLongEnough = true))
        assertFalse(lockUnlockOnItsWay(locked, unlockPending = true, awayLongEnough = false))
        assertFalse(lockUnlockOnItsWay(locked, unlockPending = false, awayLongEnough = true))
        assertFalse(lockUnlockOnItsWay(Screen.SignIn(again = true), unlockPending = true, awayLongEnough = true))
        // Re-verifier's low: the activity takes it at every start and return, before lockAtStart, and locks the session.
        val activity = listOf("src/main/java/com/starucation/app/MainActivity.kt", "androidApp/src/main/java/com/starucation/app/MainActivity.kt")
            .map(::File).first { it.exists() }.readText()
        val noteLock = activity.substringAfter("private fun noteLock() {").substringBefore("\n    }\n")
        val taken = "if (lockUnlockOnItsWay(vm.screen.value, vm.locking.unlockPending, awayLongEnough())) {\n" +
            "            setLocked(true); vm.locking.lockNow(); return\n        }"
        assertTrue(taken in noteLock, "noteLock locks an unlock on its way")
        assertTrue(noteLock.indexOf(taken) < noteLock.indexOf("lockAtStart("), "before lockAtStart")
        assertTrue("noteLock()\n        if (locked.value) askToUnlock()" in activity, "a return asks for the key after it")
    }

    @Test
    fun aRefusalMarkForASealedSessionWaitsForTheUnlockThenWipesIt() {
        // D-219: whose a sealed session is cannot be read at the start, so its mark waits; the unlock reads it, and the
        // refused account's session is wiped whole, never shown.
        val fake = Fake(session, sealed = true, open = false)
        fake.mark = AccountKeys.account(com.starucation.core.session.AccountScope.person(session))
        val m = vm(fake)
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.refusedDrops, "nothing is wiped while whose it is cannot be read")
        assertEquals(AccountKeys.account(com.starucation.core.session.AccountScope.person(session)), fake.mark)
        fake.open = true
        m.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "never shown")
        assertEquals(1, fake.refusedDrops)
        assertNull(fake.mark)
    }

    @Test
    fun aRefusalMarkWithAnExpiredSealedSessionWipesTheAccountWhole() {
        // D-219 review round 1: expired and sealed, its checkouts would wait for the same person (D-139); refused, the
        // account goes whole at once, with its files, so nothing of it waits for whoever signs in next.
        val expired = session.copy(expiresAtMillis = 1L)
        val fake = Fake(expired, sealed = true, open = false)
        fake.mark = AccountKeys.account(com.starucation.core.session.AccountScope.person(expired))
        val m = vm(fake)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.accountFilesWiped, "wiped whole, as at sign-out")
    }

    @Test
    fun aRefusalMarkWithAStoreThatCannotBeReadWipesTheAccount() {
        // D-219 review round 1: whose the session is cannot be read, but a refusal for good waits: wiped, as none left.
        val fake = Fake(session, sealed = false, open = false)
        fake.mark = AccountKeys.account(com.starucation.core.session.AccountScope.person(session))
        fake.unreadable = true
        val m = vm(fake)
        assertEquals(Screen.SignIn(again = true), m.screen.value, "unreadable: sign in again, as without a mark (D-139)")
        assertEquals(1, fake.refusedDrops)
        assertNull(fake.mark)
    }

    @Test
    fun anotherWindowsLockDuringAnUnlockWipesNothing() {
        // D-223 (D-217's low): the key is every window's. This window's unlock is reading when another window, signed
        // in beside it, locks and closes the key: the read finds the session sealed. That is not a key that failed to
        // open: nothing is wiped, and this window stays on its lock.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        fake.open = true
        m.locking.unlocked(); idle() // its read waits for the IO threads
        fake.sessionLock.closeLock() // the other window's lock
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value, "still on the lock")
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals(session, fake.saved)
        fake.open = true // the button asks again; the key opens
        m.locking.unlocked()
        repeat(3) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun anotherWindowsLockBetweenTheReadsTwoLooksWipesNothing() {
        // D-223 review (M1): the key is open when the read checks it, and closed when it unseals the session.
        val fake = Fake(session, sealed = true, open = false)
        val m = vm(fake)
        fake.open = true
        fake.closeAtRead = true
        m.locking.unlocked(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value, "still on the lock")
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals(session, fake.saved)
    }

    @Test
    fun anotherWindowsLockBetweenTheReadsTwoLooksSettlesNoRefusalMark() {
        // D-223 re-verifier (L-b): with a refusal's mark waiting, the stay settles nothing; the next unlock reads the
        // session and settles it whole, never showing it (D-219).
        val fake = Fake(session, sealed = true, open = false)
        fake.mark = AccountKeys.account(com.starucation.core.session.AccountScope.person(session))
        val m = vm(fake)
        fake.open = true
        fake.closeAtRead = true
        m.locking.unlocked(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertEquals(0, fake.refusedDrops, "nothing settled while the key was closed")
        assertEquals(AccountKeys.account(com.starucation.core.session.AccountScope.person(session)), fake.mark)
        fake.open = true
        m.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "never shown")
        assertEquals(1, fake.refusedDrops)
    }

    @Test
    fun aStayAfterAReadThatLearntTheSchoolMatchesARefusalToTheSessionAsRead() {
        // D-223 re-verifier (M1): shown without its school, saved with it since (D-199); locked; the unlock reads it with
        // its school and notes its token so; a lock comes during the read and it stays locked. A refusal is matched.
        val fake = Fake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
        fake.saved = session.copy(me = session.me.copy(schoolId = "school-1")) // GET /me named the school
        assertTrue(m.locking.lockNow())
        fake.open = true
        m.locking.unlocked(); idle() // its read waits for the IO threads
        assertTrue(m.locking.lockNow(), "locked again during the read (D-217)")
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(m.screen.value, "the locked account ends")
        // D-224: the stay took both keys from the session as read, so the mark holds both.
        val read = session.copy(me = session.me.copy(schoolId = "school-1"))
        assertEquals(
            AccountKeys.account(com.starucation.core.session.AccountScope.person(read)) to
                AccountKeys.account(com.starucation.core.session.AccountScope.earlierPerson(read)),
            fake.lastMark,
        )
    }

    @Test
    fun aRefusalAfterAnotherWindowsLockStillEndsTheLockedAccount() {
        // D-223 review (M2): staying on the lock keeps the lock's account, so a late refusal for it is matched (D-208).
        val fake = Fake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(m.locking.lockNow())
        fake.open = true
        m.locking.unlocked(); idle()
        fake.sessionLock.closeLock() // the other window's lock
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(m.screen.value, "the locked account ends, with its own screen")
    }

    @Test
    fun aRefusalWhileLockedMarksBothKeysOfAnAccountWithItsSchool() {
        // D-224 (D-219's low 2): a scoped account, locked, refused: the mark holds its id-only key too, so a password
        // change's new session saved without its school is still matched at the next start, as when it was shown.
        val scoped = session.copy(me = session.me.copy(schoolId = "school-1"))
        val fake = Fake(scoped, sealed = true, open = true)
        val m = vm(fake)
        assertIs<Screen.Signed>(m.screen.value)
        assertTrue(m.locking.lockNow())
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(m.screen.value)
        assertEquals(
            AccountKeys.account(com.starucation.core.session.AccountScope.person(scoped)) to
                AccountKeys.account(com.starucation.core.session.AccountScope.earlierPerson(scoped)),
            fake.lastMark,
        )
    }

    @Test
    fun aRefusalWhileLockedMarksOneKeyForAnAccountWithoutItsSchool() {
        val fake = Fake(session, sealed = true, open = true)
        val m = vm(fake)
        assertTrue(m.locking.lockNow())
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertEquals(AccountKeys.account(com.starucation.core.session.AccountScope.person(session)) to null, fake.lastMark, "one key")
    }

    @Test
    fun aRefusalDuringAnUnlocksReadThatLearntTheSchoolEndsTheAccount() {
        // D-225 (D-223's low): shown without its school, saved with it since (D-199), locked under its earlier key; the
        // unlock's read notes the token under the key with the school; a refusal for that token answers inside the read.
        // The locked session's own token: it ends, never shown, its mark holding both keys.
        val fake = Fake(session, sealed = true, open = true)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        assertIs<Screen.Signed>(m.screen.value)
        val read = session.copy(me = session.me.copy(schoolId = "school-1"))
        fake.saved = read
        assertTrue(m.locking.lockNow())
        fake.open = true
        val seen = mutableListOf<Screen>()
        val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        fake.duringRead = { m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T") }
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        watch.cancel()
        assertIs<Screen.Refused>(m.screen.value, "the account ends")
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        assertEquals(
            AccountKeys.account(com.starucation.core.session.AccountScope.person(session)) to
                AccountKeys.account(com.starucation.core.session.AccountScope.person(read)),
            fake.lastMark,
            "the mark holds the key the token has now too, so its last child goes",
        )
        assertEquals(1, fake.marksWritten.size, "one write for all its keys (D-226)")
    }

    @Test
    fun theActivityLiftsItsLockOnlyWhenTheViewModelLeftItsOwn() {
        // D-214 (re-verifier's low): MainActivity lifts its lock only when keyGone acted.
        val activity = listOf("src/main/java/com/starucation/app/MainActivity.kt", "androidApp/src/main/java/com/starucation/app/MainActivity.kt")
            .map(::File).first { it.exists() }.readText()
        assertTrue("if (vm.locking.keyGone()) setLocked(false)" in activity)
        val fake = Fake(session, sealed = true, open = false)
        assertTrue(vm(fake).locking.keyGone(), "from the lock it acts")
    }

    @Test
    fun theStartsLockChoiceIsClaimedUnderTheAccountLock() {
        // D-214 (the D-209 re-verifier's low): a wipe never runs half way through the start's claim.
        val graph = listOf("src/main/java/com/starucation/app/AppGraph.kt", "androidApp/src/main/java/com/starucation/app/AppGraph.kt")
            .map(::File).first { it.exists() }.readText()
        assertTrue("accountLock.withLock { sessionLock.claimChoiceAtStart(it) }" in graph)
    }

    @After fun clean() = ConcernDraft.clear()

    @Test
    fun aSealedSessionStartsLockedWithOnlyItsRole() {
        val m = vm(Fake(session, sealed = true, open = false))
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        // Nothing of the person: the locked screen prints only the role.
        assertFalse(m.screen.value.toString().contains("Person"))
    }

    @Test
    fun anUnlockReadsTheSessionAgain() {
        val fake = Fake(session, sealed = true, open = false)
        val m = vm(fake)
        fake.open = true // the prompt opened the key
        m.locking.unlocked()
        idle()
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun anUnlockThatOpensNothingNeverShowsTheSessionAndAsksToSignIn() {
        val fake = Fake(session, sealed = true, open = false)
        val m = vm(fake)
        // Defensive: the prompt reports an unlock but the key stayed closed. Never shown; sign in again.
        m.locking.unlocked()
        idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.forgotten)
        assertEquals(1, fake.accountFilesWiped, "the key did not open: wiped as at sign-out (D-153)")
    }

    @Test
    fun lockingASealedSessionDropsItAndTheKeyAndKeptWork() {
        val fake = Fake(session, sealed = true, open = true)
        val m = vm(fake)
        assertIs<Screen.Signed>(m.screen.value)
        ConcernDraft.update("a child's health")
        assertTrue(m.locking.lockNow())
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        assertFalse(fake.open)
        assertEquals("", ConcernDraft.text)
        assertEquals("KeptHolder(kept=false, waiting=false)", m.kept.toString())
    }

    @Test
    fun aSessionThatIsNotSealedKeepsTheScreenOnlyLock() {
        val fake = Fake(session, sealed = false, open = false)
        val m = vm(fake)
        assertFalse(m.locking.lockNow())
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aKeyThatIsGoneWipesTheSealedSessionAndAsksToSignIn() {
        val fake = Fake(session, sealed = true, open = false)
        val m = vm(fake)
        m.locking.keyGone()
        idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.forgotten)
        assertEquals(1, fake.accountFilesWiped, "checkouts, cache and downloads go as at sign-out (D-153)")
        assertNull(fake.saved)
    }

    @Test
    fun anExpiredSealedSessionGoesAtStart() {
        val fake = Fake(session.copy(expiresAtMillis = 1_000L), sealed = true, open = false)
        val m = vm(fake)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.forgotten)
        // Expiry is like a 401: the same person signs in again, so checkouts wait for them (D-139).
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun anUnlockThatOpensTheKeyButNotTheSessionWipesAndAsksToSignIn() {
        val fake = Fake(session, sealed = true, open = false)
        val m = vm(fake)
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        // The key opened, but the sealed session cannot be read (damaged, or sealed under another data key).
        fake.open = true
        fake.saved = null
        m.locking.unlocked()
        idle()
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.accountFilesWiped, "it opened nothing: wiped as at sign-out (D-153)")
    }

    @Test
    fun anExpiredSealedSessionWhoseOwnerIsUnknownWipesAsAtSignOut() {
        val fake = Fake(session.copy(expiresAtMillis = 1_000L), sealed = true, open = false)
        fake.roleUnknown = true
        val m = vm(fake)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(1, fake.accountFilesWiped)
    }

    @Test
    fun lockingTwiceStaysLocked() {
        val fake = Fake(session, sealed = true, open = true)
        val m = vm(fake)
        m.locking.lockNow()
        assertTrue(m.locking.lockNow())
        assertIs<Screen.Locked>(m.screen.value)
    }

    @Test
    fun aSignInMakesTheKeyAheadOffTheMainThread() {
        val fake = Fake(null, sealed = false, open = false)
        val m = vm(fake)
        m.chooseSignIn()
        m.signIn("someone", "secret")
        idle()
        assertEquals(1, fake.prepared)
    }

    @Test
    fun aLockInOneWindowLocksTheOtherWindowShowingTheSession() {
        // D-227 (D-223's low): the key is every window's. Two windows show the sealed session; one locks. The other
        // leaves it too, on its own lock, and the key is closed once: that window's lock never closes it again.
        val fake = Fake(session, sealed = true, open = true)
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
        val fake = Fake(session, sealed = true, open = true)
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
        val fake = Fake(session, sealed = false, open = true)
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
        val fake = Fake(session, sealed = true, open = false)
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
        val fake = Fake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(a.locking.lockNow()); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        b.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertIs<Screen.Refused>(b.screen.value, "the locked account ends in the told window")
    }

    @Test
    fun anUnlocksOwnResealThatTurnsTheLockOffStillShowsTheSession() {
        // D-227 re-verifier (round 2, M): the read's own reseal turns the lock off (a lock choice reset) and so closes
        // the key: the session is no longer sealed, so that close is not another window's lock, and it shows.
        val fake = Fake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        io.release(); idle()
        fake.open = true
        fake.duringRead = { fake.sessionLock.closeLock(); fake.sealed = false }
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead, "the reseal came during the read")
        assertIs<Screen.Signed>(m.screen.value, "the unlock shows the session")
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun anotherWindowsLockWhileThisWindowStartsShowsNothingOfItsRead() {
        // D-227 low (b): this window is still Starting (its first read of the session, with the key open) when another
        // window locks and closes the key. Not yet told of locks while Starting, it counts the close itself, as an
        // unlock does: what was read never shows; it starts on its lock, nothing wiped, the key not closed again.
        val fake = Fake(session, sealed = true, open = true)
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
    fun aStartsOwnResealThatTurnsTheLockOffStillShowsTheSession() {
        // D-227 low (b): a close under the start's read that also leaves the session unsealed (its reseal turning the
        // lock off) is no other window's lock: the session shows.
        val fake = Fake(session, sealed = true, open = true)
        val io = HeldIo()
        fake.duringRead = { fake.sessionLock.closeLock(); fake.sealed = false }
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io)
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead)
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aStaleUnlocksCloseLocksAnotherWindowShowingTheSession() {
        // D-230 (D-227 low): window A's unlock is locked again on its way (D-217), so its read is dropped and it closes
        // the key, which window B's prompt opened since. B shows the session: that close tells it, and it locks too.
        val fake = Fake(session, sealed = true, open = true)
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
        val fake = Fake(session, sealed = true, open = true)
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
