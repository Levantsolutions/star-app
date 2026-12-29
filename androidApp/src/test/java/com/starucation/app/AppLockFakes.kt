package com.starucation.app

import com.starucation.core.session.AccountRefusals
import com.starucation.core.session.AppServices
import com.starucation.core.session.KeyWindows
import com.starucation.core.session.LockedSession
import com.starucation.core.session.SessionEnd
import com.starucation.core.session.SessionLock
import com.starucation.core.session.WindowTells
import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.CompletableDeferred
import java.io.File

// The app lock's test graph and IO, shared by AppLockKeyFlowTest and AppLockWindowsTest (D-230: split for detekt's size).

/** The graph as the lock sees it: [sealed] while the session is sealed, [open] while the data key is in memory. */
internal class LockFake(var saved: SchoolSession?, var sealed: Boolean, var open: Boolean) : AppServices {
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
        duringSavedRead?.let { duringSavedRead = null; it() }
        if (closeAtRead) { closeAtRead = false; sessionLock.closeLock() }
        if (unreadable) error("store unavailable")
        if (sealed && !open) return null
        // As the real read (re-check HIGH 1 (i)): a key-less session read is keyed, and its key learnt; only while its
        // token is live, as the real read's claim (D-249: a session wiped under the read teaches nothing).
        if (noKey && saved != null && saved!!.token !in dead) { noKey = false; sessionLock.learntKey = com.starucation.core.session.Refusals.tokenKey(saved!!.token) }
        // As SessionSaves (re-check M5): a read counts its token in this generation.
        saved?.token?.let { if (it !in dead) counted += it }
        return saved
    }
    /** Runs inside a read of the saved session, once (D-263: a reseal under a new key while the window starts). */
    var duringSavedRead: (() -> Unit)? = null
    /** The saved session has no token key beside it (saved before #205): the lock knows no key of it (review H2). */
    var noKey = false

    // As the real graph (D-230): saving another token's session over the saved one tells that one's end; with no key
    // and the earlier session sealed and unreadable, nothing (as AppGraph.saveSession).
    override fun saveSession(s: SchoolSession) {
        val earlier = saved?.token?.takeIf { it != s.token }?.takeUnless { noKey && sealed && !open }
        noKey = false
        if (s.token !in dead) counted += s.token
        saved = s
        events += "save:${s.token}"
        earlier?.let { sessionLock.noteSessionEnd(com.starucation.core.session.Refusals.tokenKey(it), SessionEnd.Cause.ENDED) }
        duringSave?.let { duringSave = null; it() }
    }

    /** Runs inside a save, after its tell and before the save returns (D-230). */
    var duringSave: (() -> Unit)? = null
    /** The tokens a 401 or an expiry cleared for, in order; only that token's saved session goes, as the real graph (D-230). */
    val clearedFor = mutableListOf<String>()
    // As the real graph (the liaison's early read, item 3): a clear of the saved token's session unseals it and closes
    // the key, counted, with no tell; a sign-out turns the layer off, counted too.
    override fun clearSession(token: String) {
        clearedFor += token
        dead += token // as the real wipeToken: the token is no longer live
        if (saved?.token == token) { saved = null; sealed = false; open = false; closeCount++ }
    }
    // As the real graph's whole-store wipes (D-230): the shown tokens end, and every window is told the store-wide end.
    private fun wiped(cause: SessionEnd.Cause = SessionEnd.Cause.ENDED, account: String? = null) {
        // Exactly the counted tokens end, as SessionSaves.wipe (re-check M5).
        dead += counted; counted.clear(); wipes++
        sessionLock.noteSessionEnd(SessionEnd.WIPED, cause, account = account)
    }
    override fun signOut(s: SchoolSession) {
        dead += counted; counted.clear(); wipes++
        saved = null; sealed = false; open = false; closeCount++
        sessionLock.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.SIGNED_OUT, account = AccountKeys.account(com.starucation.core.session.AccountScope.person(s)))
    }
    override fun dropRefusedSession(personId: String?) { wiped(SessionEnd.Cause.REFUSED); saved = null }
    /** A refusal's mark on disk (D-219), and the refused accounts' wipes. */
    var mark: String? = null
    /** The last mark written, with its earlier key (D-224); kept after its wipe. */
    var lastMark: Pair<String, String?>? = null
    /** Every mark written, each with all its keys, in order (D-226). */
    val marksWritten = mutableListOf<List<String>>()
    var refusedDrops = 0
    override val accountRefusals = object : AccountRefusals {
        override fun drop(account: String?) {
            refusedDrops++; wiped(SessionEnd.Cause.REFUSED, account); saved = null; sealed = false; open = false; mark = null
        }
        override fun forgetChild(account: String) { if (mark == account) mark = null }
        override fun mark(account: String, vararg others: String?) {
            mark = account
            val more = others.filterNotNull().filter { it != account }.distinct()
            marksWritten += listOf(listOf(account) + more)
            lastMark = account to more.firstOrNull()
        }
        override fun marks() = listOfNotNull(mark).map { listOf(it) }
    }
    /** Runs inside a start's or unlock's look at the sealed session (D-230). */
    var duringLockedRead: (() -> Unit)? = null
    /** Runs once a start's or unlock's look at the sealed session has found it, before it returns (re-check L13). */
    var afterLockedRead: (() -> Unit)? = null

    /** Tokens wiped or cleared in this run: not live (D-230), as the real graph's saves. */
    val dead = mutableSetOf<String>()
    /** Token keys ended by key alone (a forget that leaves another token's store), as SessionSaves.endKey. */
    val deadKeys = mutableSetOf<String>()
    /** Tokens read or saved since the last whole-store wipe, as SessionSaves' current generation (re-check M5). */
    val counted = mutableSetOf<String>()
    /** Whole-store wipes so far, as SessionSaves.wipes. */
    var wipes = 0

    /** Writes to the offline copy: none may come from a session that was never shown (D-229 review TA-1). */
    var offlineWrites = 0
    override fun offlineStore(s: SchoolSession) = object : OfflineStore {
        override fun read(name: String): String? = null
        override fun write(name: String, value: String) { offlineWrites++ }
        override fun clear() = Unit
    }
    /** Runs inside a read's entering of the session, just after its token was noted (D-225). */
    var duringRead: (() -> Unit)? = null
    override fun checkoutMemory(s: SchoolSession): CheckoutMemory {
        duringRead?.let { duringRead = null; it() }
        return CheckoutMemory.None
    }
    override suspend fun awaitSignOutsSettled() = CompletableDeferred(Unit).await()
    override val sessionLock = FakeLock()

    /** As the real lock; its window tells are the real ones (`ProcessWindowTells`, review CC-5). */
    inner class FakeLock : SessionLock, WindowTells by ProcessWindowTells() {
        override fun lockedSession(): LockedSession? {
            duringLockedRead?.let { duringLockedRead = null; it() }
            return saved?.takeIf { sealed && !open }?.let {
                LockedSession(it.me.role.takeUnless { roleUnknown }, it.expiresAtMillis, com.starucation.core.session.Refusals.tokenKey(it.token).takeUnless { noKey })
            }.also { afterLockedRead?.let { afterLockedRead = null; it() } }
        }
        override fun sealsSession() = sealed
        override fun sessionLive(token: String) = token !in dead && com.starucation.core.session.Refusals.tokenKey(token) !in deadKeys
        override val wipes get() = this@LockFake.wipes
        // As the real lock (D-230): every close tells the windows.
        override fun closeLock() { open = false; closeCount++; noteWindowLock() }
        override val closes get() = closeCount
        override var learntKey: String? = null
        private val storedKey get() = saved?.token?.takeUnless { noKey }?.let(com.starucation.core.session.Refusals::tokenKey)
        // As the real lock (review H1 (b), re-check HIGH 1 (ii)): only while the store holds the lock's own session, or
        // one with no key; a key-less lock's own key is the one a read learnt.
        override fun forgetLockedSession(onlyFor: String?) {
            val stored = storedKey
            val own = onlyFor ?: learntKey
            if (stored != null && stored != own) { own?.let { deadKeys += it }; return }
            forgotten++; wiped(); saved = null; sealed = false; open = false; closeCount++
        }
        override fun forgetLockedAccount(onlyFor: String?) {
            val stored = storedKey
            val own = onlyFor ?: learntKey
            if (stored != null && stored != own) { own?.let { deadKeys += it }; return }
            accountFilesWiped++; events += "wipe"; forgetLockedSession(stored)
        }
        override fun prepareLock() { prepared++ }
        // The real registry (D-249), over the fake key.
        override val windows: KeyWindows = ProcessWindows({ open }, ::closeLock)
    }
    var prepared = 0
    var closeCount = 0
}

/** IO work that waits until [release] (D-214): the order of an unlock and "Sign in again instead" can be set. */
internal class HeldIo : kotlinx.coroutines.CoroutineDispatcher() {
    val held = mutableListOf<Runnable>()
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { held += block }
    fun release() { while (held.isNotEmpty()) held.removeAt(0).run() }
    /** Runs only the oldest held work: what it dispatches stays held (re-check M1). */
    fun releaseOne() { if (held.isNotEmpty()) held.removeAt(0).run() }
}
