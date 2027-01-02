package com.starucation.core.ios

import com.starucation.core.api.ContractV1
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionLock
import com.starucation.core.session.parseSavedSession
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.RoutedTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * I8b1 (D-338): the one session store on iOS, as Android's AppGraph keeps it. Every test builds its own run through the
 * internal constructor, so none shares or changes the process's ([IosSessions] is never named here).
 */
class IosSessionStoreTest {
    private val stores = MemorySecureStores()
    private val session: MemorySecureStore get() = stores.named(IosSessionStore.SESSION_STORE)
    private val pending: MemorySecureStore get() = stores.named(IosSessionStore.PENDING_STORE)

    private fun run(text: SessionText = SessionText.Clear, files: EncryptedEntries? = null) =
        IosSessionRun(stores::store, files, text = text)

    private fun graph(run: IosSessionRun, transport: HttpTransport = RoutedTransport()) =
        IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", transport = { transport }, sessions = run)

    /** Seals by marking the text, as I5f2b's will, and opens only while [open]. */
    private class MarkingText(var open: Boolean = true) : SessionText {
        override fun forStore(entry: String, s: SchoolSession, text: String) = StoredSession("sealed:$text", sealed = true)
        override fun fromStore(entry: String, raw: String): String? = if (open) raw.removePrefix("sealed:") else null
    }

    @Test
    fun aSessionIsSavedInAndroidsShapeWithItsKeyAndReadBack() {
        val a = demoSession("a")
        val store = run().store
        assertTrue(store.save(a))
        assertEquals(IosSessionStore.savedText(a), session.kept["sessions"])
        assertEquals(a, parseSavedSession(session.kept.getValue("sessions"), ApiHost.production))
        assertEquals(Refusals.tokenKey(a.token), session.kept["session-key"])
        assertNull(session.kept["lock-info"], "no lock-info for a session kept in the clear (Android's, lock off)")
        assertEquals(a, store.saved())
    }

    @Test
    fun lockInfoIsWrittenOnlyForASealedSession() {
        val a = demoSession("a", expiresAtMillis = 1_700_000_000_000L)
        val text = MarkingText()
        val sealedRun = run(text)
        assertTrue(sealedRun.store.save(a))
        assertEquals("GUARDIAN|1700000000000", session.kept["lock-info"])
        assertTrue(session.kept.getValue("sessions").startsWith("sealed:"))
        assertEquals(a, sealedRun.store.saved())
        assertTrue(run().store.save(a))
        assertNull(session.kept["lock-info"])
    }

    @Test
    fun aSaveRunsInAndroidsOrder() {
        val store = run().store
        store.save(demoSession("a"))
        session.calls.clear()
        store.save(demoSession("b"))
        assertEquals(listOf("delete lock-info", "delete sessions", "delete session-key", "put session-key", "put sessions"), session.calls)
    }

    @Test
    fun anEndAtAnyStepNeverLeavesASessionBesideTheWrongKeyOrWithoutOne() {
        val steps = listOf("delete lock-info", "delete sessions", "delete session-key", "put session-key", "put sessions")
        for (step in steps) {
            val fresh = MemorySecureStores()
            val store = IosSessionRun(fresh::store).store
            assertTrue(store.save(demoSession("a")))
            val kept = fresh.named("session")
            kept.endAt = step
            assertFailsWith<ProcessEnded>(step) { store.save(demoSession("b")) }
            val saved = kept.kept["sessions"]?.let { parseSavedSession(it, ApiHost.production) }
            val key = kept.kept["session-key"]
            if (saved != null) assertEquals(Refusals.tokenKey(saved.token), key, "after an end at $step")
            // the next start reads the session that is there, or none: never the earlier one under the new key
            assertEquals(saved, IosSessionRun(fresh::store).store.saved(), "after an end at $step")
        }
    }

    @Test
    fun aSaveAfterAWipeWritesNothing() {
        val a = demoSession("a")
        val store = run().store
        assertTrue(store.save(a))
        store.wipe(forgetLock = {}, offline = {}, files = {})
        assertTrue(session.kept.isEmpty())
        assertFalse(store.save(a), "a save on its way for a wiped session writes nothing (D-152)")
        assertTrue(session.kept.isEmpty())
        assertTrue(store.save(demoSession("b")), "a new sign-in saves")
    }

    @Test
    fun aReadThatSpansAWipeIsNotCountedLive() {
        val a = demoSession("a")
        var store: IosSessionStore? = null
        var wipeOnOpen = false
        val text = object : SessionText {
            override fun forStore(entry: String, s: SchoolSession, text: String) = StoredSession(text, sealed = false)
            override fun fromStore(entry: String, raw: String): String? {
                if (wipeOnOpen) {
                    wipeOnOpen = false
                    store?.wipe(forgetLock = {}, offline = {}, files = {})
                }
                return raw
            }
        }
        // saved by an earlier run: this run has not counted its token, so only the read's wipe count catches it
        assertTrue(run().store.save(a))
        store = IosSessionRun(stores::store, text = text).store
        wipeOnOpen = true
        assertEquals(a, store.saved(), "as Android's: the session read is returned; the start's next reads find none")
        assertFalse(store.claimable(a.token), "wiped under the read: not live (D-230 re-check HIGH 2)")
        assertFalse(store.save(a))
        assertNull(session.kept["sessions"])
    }

    @Test
    fun aClearEndsOnlyItsOwnTokenAndLeavesANewerSession() {
        val a = demoSession("a")
        val b = demoSession("b")
        val store = run().store
        assertTrue(store.save(a))
        assertTrue(store.save(b))
        store.clear(a.token)
        assertEquals(b, store.saved(), "a late 401 for an older token leaves the newer session (D-230)")
        assertFalse(store.save(a), "the cleared token is never saved again")
        assertTrue(store.save(b))
        store.clear(b.token)
        assertNull(store.saved())
        assertNull(session.kept["session-key"])
    }

    @Test
    fun theWipeRunsEveryStepInOrderWhenOneFails() {
        val store = run().store
        store.save(demoSession("a"))
        val order = mutableListOf<String>()
        session.calls.clear()
        assertFailsWith<IllegalStateException> {
            store.wipe(
                forgetLock = { order += "lock"; error("the lock's keys did not go") },
                offline = { order += "offline" },
                files = { order += "files" },
            )
        }
        assertEquals(listOf("clear"), session.calls, "the session store goes first")
        assertEquals(listOf("lock", "offline", "files"), order)
        assertTrue(session.kept.isEmpty())
    }

    @Test
    fun aSealedDamagedOrUnansweredSessionIsNoSessionAtAStart() {
        val a = demoSession("a")
        val text = MarkingText()
        assertTrue(run(text).store.save(a))
        text.open = false
        assertNull(run(text).store.saved(), "sealed and locked: no session, no crash")
        session.kept["sessions"] = "{"
        assertNull(run().store.saved(), "damaged")
        session.kept["sessions"] = "not json at all"
        assertNull(run().store.saved(), "damaged")
        assertTrue(run().store.save(a))
        session.answers = false
        // D-400 (ruling d): a Keychain that does not answer is never taken for signed out; the start asks to sign in again
        assertFailsWith<IosSessionStore.Unavailable>("a Keychain that does not answer") { run().store.saved() }
        session.answers = true
        assertNotNull(session.kept["sessions"], "nothing is wiped on no answer")
        val expired = demoSession("e", expiresAtMillis = 1L)
        assertTrue(run().store.save(expired))
        assertEquals(expired, run().store.saved(), "as Android's: the start ends an expired session")
        // D-400: the graph's lock is the process's one, held off (LockChoice.Held) until I5f3: nothing sealed, none locked
        val held = run()
        val lock = graph(held).sessionLock
        assertNotSame(SessionLock.None, lock)
        // L4: the graph's lock is this run's IosSessionLock, not a stub: a close through the graph is counted by the run's
        // lock (the graph holds a delegating object, prepareLock wired to prepareLockKey, so the count is checked, not the type)
        val closed = held.lock.closes
        lock.closeLock()
        assertEquals(closed + 1, held.lock.closes)
        assertEquals(held.lock.closes, lock.closes)
        assertFalse(lock.sealsSession())
        assertNull(lock.lockedSession())
    }

    @Test
    fun aSessionSavedWithoutItsKeyGetsOneAtItsFirstRead() {
        val a = demoSession("a")
        session.kept["sessions"] = IosSessionStore.savedText(a)
        assertEquals(a, run().store.saved())
        assertEquals(Refusals.tokenKey(a.token), session.kept["session-key"])
    }

    @Test
    fun signOutKeepsThePendingTokenWipesAndSendsNothing() {
        // L5 of R3's review: the app's transport is the held one, so an offline answer below is the switch, never a
        // switched-on transport that found no network
        assertSame<Any>(HeldTransport, StarCoreBridge.transport(), "the app's transport is held (D-339)")
        val a = demoSession("a")
        // The app's own transport, recorded (the #296 race, D-400): the checks follow the platform's part settling
        val transport = AppTransportRecord()
        val files = RecordingEntries()
        val g = graph(run(files = files), transport)
        g.saveSession(a)
        g.signOut(a)
        runBlocking { g.awaitSignOutsSettled() }
        // A guardian's: the device's unregistering (a DELETE, tried again twice when offline: MobileApi's maxRetries),
        // then the sessions' end (a POST, never repeated)
        val device = ContractV1.DEVICE_DELETE.path
        val end = ContractV1.SIGN_OUT.path
        assertEquals(listOf(device, device, device, end), transport.attempts.map { it.first.substringAfter(ApiHost.production.origin) })
        assertTrue(transport.attempts.all { it.second is NetworkUnavailable }, "each refused by the held switch (D-339)")
        assertNull(session.kept["sessions"])
        assertEquals(1, files.clears, "the offline copy goes with the account")
        assertEquals(listOf(a.token), run().store.pendingTokens(), "kept for the platform's part (D-030)")
        assertTrue(transport.sent.isEmpty(), "no request: the platform's part waits for the held switch (D-339)")
        assertNull(g.savedSession())
        g.saveSession(a)
        assertNull(session.kept["sessions"], "the signed-out session is not saved again")
    }

    @Test
    fun pendingSignOutsAreKeptOnceAndDropped() {
        val store = run().store
        assertTrue(store.keepPending("t1"))
        assertTrue(store.keepPending("t2"))
        assertTrue(store.keepPending("t1"))
        assertEquals(listOf("t2", "t1"), store.pendingTokens())
        store.dropPending("t2")
        assertEquals(listOf("t1"), store.pendingTokens())
        store.dropPending("t1")
        assertNull(pending.kept["pending-sign-out"])
    }

    @Test
    fun twoWindowsOfOneRunShareOneStoreOneLockAndOneGeneration() {
        val a = demoSession("a", role = Role.TEACHER)
        val shared = run()
        val first = graph(shared)
        val second = graph(shared)
        first.saveSession(a)
        assertEquals(a, second.savedSession())
        second.signOut(a)
        runBlocking { second.awaitSignOutsSettled() }
        assertNull(first.savedSession())
        first.saveSession(a)
        assertNull(session.kept["sessions"], "one generation: the other window's sign-out ends this window's saves")
        assertSame(first.secureStore, second.secureStore)
    }

    @Test
    fun aRunIsMadeOnceAndATestsOwnSharesNothing() {
        val once = Once<IosSessionRun>()
        var made = 0
        val first = once.get { made++; run() }
        val second = once.get { made++; run() }
        assertSame(first, second)
        assertEquals(1, made)
        // another run, with its own stores: nothing of the first is seen, so no test's session reaches the next test
        assertTrue(first.store.save(demoSession("a")))
        val other = MemorySecureStores()
        assertNull(IosSessionRun(other::store).store.saved())
        assertNull(graph(IosSessionRun.keepsNothing()).savedSession())
        assertNull(IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0").savedSession())
    }

    /** The offline files, counting clears only. */
    private class RecordingEntries : EncryptedEntries {
        var clears = 0
        override fun read(entry: String) = EntryRead(EntryOutcome.MISSING, null)
        override fun put(entry: String, words: String) = false
        override fun clear() { clears++ }
    }

    @Test
    fun theDefaultGraphKeepsNothing() {
        val g = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0")
        g.saveSession(demoSession("a"))
        assertNull(g.savedSession())
        assertNotNull(g.secureStore("session"))
    }
}

/**
 * The app's own transport, StarCoreBridge.transport() (HeldTransport while IOS_REQUESTS_ALLOWED is false, D-339),
 * recorded: every attempt with what it threw, and in [sent] only a request an answer came back for, so a request sent.
 */
private class AppTransportRecord : HttpTransport {
    private val app = StarCoreBridge.transport()
    val attempts = mutableListOf<Pair<String, Throwable?>>()
    val sent = mutableListOf<String>()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val answer = runCatching { app.execute(request) }
        attempts += request.url to answer.exceptionOrNull()
        return answer.getOrThrow().also { sent += request.url }
    }
}
