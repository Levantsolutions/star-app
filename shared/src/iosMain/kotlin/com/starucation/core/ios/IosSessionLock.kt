package com.starucation.core.ios

import com.starucation.core.model.Role
import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.platformLock
import com.starucation.core.session.KeyWindows
import com.starucation.core.session.LockedSession
import com.starucation.core.session.ProcessWindowTells
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionEnd
import com.starucation.core.session.SessionLock
import com.starucation.core.session.SessionSaves
import com.starucation.core.session.WindowTells
import kotlin.concurrent.Volatile

/**
 * Whether the app lock is on for a role (I5f2b1, D-400). Until I5f3 brings the prompt that opens a sealed session, and
 * with it the person's choice (the role's default, D-010, and its owner, D-157, D-199, D-209), the one choice is [Held]:
 * off for everyone, so nothing is sealed that nothing could open. I5f3's choice is to be named RoleLockChoice; a gate
 * rule refuses requests being turned on (IOS_REQUESTS_ALLOWED) before it is the process's choice (D-400).
 */
interface LockChoice {
    fun lockOn(role: Role): Boolean

    /** Off for every role, until I5f3. */
    object Held : LockChoice {
        override fun lockOn(role: Role): Boolean = false
    }
}

/** How an offline copy's entry is kept under the app lock (D-142, D-400): sealed while the layer is on. */
interface CopySeal {
    /** [value] as it is to be kept under [entry], or null when nothing may be written now (the layer on and closed). */
    fun copyToStore(entry: String, value: String): String?

    /** A kept value, as it reads now: opened when sealed, nothing while closed, nothing in the clear while the layer is on. */
    fun copyFromStore(entry: String, raw: String): String?

    /** No app lock: as it is. */
    object Clear : CopySeal {
        override fun copyToStore(entry: String, value: String): String? = value
        override fun copyFromStore(entry: String, raw: String): String? = raw
    }
}

/**
 * The app lock bound to a key on iOS (I5f2b1, D-400), Android's AppLockStores over D-333's data-key layer
 * ([LockLayerSeam], Swift's StarLockLayer) and D-338's store, one for the process (made in IosSessionRun alone). It is
 * the session's text seam: the session is sealed under the layer while the lock is on ((1) of D-333's conditions), the
 * offline copy too (2); it gives the locked session's role and expiry (3), forgets a locked session or account (4) and
 * reads a sealed session while closed as none at a start (5). Every call is made under the account lock, and none waits
 * on the main thread. Nothing of a key reaches this class: only words to seal and the sealed text.
 */
internal class IosSessionLock(
    private val layer: LockLayerSeam?,
    private val choice: LockChoice,
    private val accountLock: PlatformLock,
    private val saves: SessionSaves,
    private val offlineFiles: EncryptedEntries?,
) : SessionLock, SessionText, CopySeal, WindowTells by ProcessWindowTells() {
    /** The store this lock is the text seam of; set once, by IosSessionRun, before any call. */
    lateinit var store: IosSessionStore

    /**
     * Whether the phone could make the lock key, as prepareLockKey last found (H1 of R3's design review): false is the
     * stable "unsupported" that takes the lock-off path; true, or not yet known, tries the seal, and a seal that fails
     * writes nothing. D-401 replaces it with the seam's own supported().
     */
    @Volatile private var keyMade: Boolean? = null

    fun noteKeyMade(made: Boolean) {
        keyMade = made
    }

    /** Whether a sealed session was really written, or found at a start (Android's E2): read without the lock (M2). */
    @Volatile private var savedSealed = false

    @Volatile override var learntKey: String? = null

    private val counting: PlatformLock = platformLock()

    @Volatile private var closeCount = 0

    override val closes: Int get() = closeCount

    private fun wanted(role: Role): Boolean = layer != null && choice.lockOn(role) && keyMade != false

    /** The key leaves memory, counted as every close is (D-223). */
    private fun closeKey() {
        layer?.closeKey()
        counting.withLock { closeCount += 1 }
    }

    /** The layer's one turn-off: the data key, its wrapped copy and the lock key go, counted as a close. */
    private fun turnOffLayer() {
        layer?.turnOff()
        counting.withLock { closeCount += 1 }
    }

    // ---- the session's text (1, 5) ------------------------------------------------------------------------------

    override fun forStore(entry: String, s: SchoolSession, text: String): StoredSession? = accountLock.withLock {
        val layer = layer
        if (layer != null && wanted(s.me.role)) {
            val sealed = if (layer.isOpen()) layer.sealWords(entry, text) else null
            if (sealed != null) return@withLock StoredSession(sealed, sealed = true)
            // A new key and its seal in one hold of the account lock (D-249). A turn-on that fails while the phone can
            // make the key is a seal failure, never the clear path (H1): nothing is written, and the layer stays.
            if (!layer.turnOn()) return@withLock null
            val fresh = layer.sealWords(entry, text)
            // The offline copy under the earlier key can never open now; a failed clear never undoes the seal (D-263).
            runCatching { clearOfflineCopy() }
            return@withLock fresh?.let { StoredSession(it, sealed = true) }
        }
        val wasActive = layer?.holdsWrappedKey() == true
        turnOffLayer()
        if (wasActive) clearOfflineCopy()
        StoredSession(text, sealed = false)
    }

    override fun fromStore(entry: String, raw: String): String? = if (isSealed(raw)) layer?.openWords(entry, raw) else raw

    override fun isSealed(raw: String): Boolean = raw.startsWith(SEALED)

    override fun keyOpen(): Boolean = layer?.isOpen() == true

    override fun noteStored(sealed: Boolean) {
        savedSealed = sealed
    }

    /** At a start: the session saved again when its seal no longer matches the lock, or the layer off (D-142). */
    override fun started(s: SchoolSession, sealedNow: Boolean, reseal: () -> Unit) {
        val wanted = wanted(s.me.role)
        if (sealedNow != wanted) reseal() else if (!wanted) turnOffLayer()
    }

    override fun learnt(key: String) {
        learntKey = key
    }

    /** The saved session is gone (a 401, an expiry): the key leaves memory; no window is told of a lock (E2). */
    override fun gone() {
        savedSealed = false
        closeKey()
    }

    // ---- the offline copy (2) -----------------------------------------------------------------------------------

    override fun copyToStore(entry: String, value: String): String? = accountLock.withLock {
        val layer = layer
        if (layer != null && layer.holdsWrappedKey()) layer.sealWords(entry, value) else value
    }

    override fun copyFromStore(entry: String, raw: String): String? = accountLock.withLock {
        when {
            isSealed(raw) -> layer?.openWords(entry, raw)
            layer?.holdsWrappedKey() == true -> null
            else -> raw
        }
    }

    /** The offline copy's entries go; its owner stays, so the account's open copy keeps working (D-142). */
    private fun clearOfflineCopy() {
        accountLock.withLock {
            val files = offlineFiles ?: return@withLock
            val owner = files.read(OWNER).takeIf { it.outcome == EntryOutcome.PRESENT }?.entryText
            files.clear()
            if (owner != null) files.put(OWNER, owner)
        }
    }

    // ---- the lock (3, 4) ----------------------------------------------------------------------------------------

    override fun lockedSession(): LockedSession? = store.lockedSession(this)

    override fun sealsSession(): Boolean = savedSealed && layer?.holdsWrappedKey() == true

    override val wipes: Int get() = saves.wipes

    override fun sessionLive(token: String): Boolean = saves.live(token)

    override fun closeLock() {
        closeKey()
        noteWindowLock()
    }

    override fun forgetLockedSession(onlyFor: String?) = store.forgetSession(onlyFor, learntKey) { forgetSession() }

    override fun forgetLockedAccount(onlyFor: String?) =
        store.forgetAccount(onlyFor, learntKey, session = { forgetSession() }, offline = { offlineFiles?.clear() })

    /** What a forgotten session takes with it, after its entries: the copy's entries, the layer, and every window told. */
    private fun forgetSession() {
        savedSealed = false
        clearOfflineCopy()
        turnOffLayer()
        noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED)
    }

    /** Sign-out and every account wipe (D-338's forgetLock): the layer goes; the next sign-in makes a new one. */
    fun forget() {
        savedSealed = false
        turnOffLayer()
    }

    /** The graph's prepareLockKey makes the key (D-333); IosAppGraph's sessionLock wires it (L3 of R3's review). */
    override fun prepareLock() = Unit

    override val windows: KeyWindows = IosWindows({ layer?.isOpen() == true }, ::closeLock)

    companion object {
        /** A value sealed under the layer: StarEncryptedFiles.lockSeal's prefix, and Android LockLayer's. */
        const val SEALED = "L1:"
        private const val OWNER = "owner"
    }
}

/**
 * The windows of the process (D-249), Android's ProcessWindows: which hold the key, and which keep their lock. In
 * memory only, and lost with the process, which fails closed. Called from the main thread and from a save's, an
 * unlock's or a start's end, so every call holds one lock.
 */
internal class IosWindows(private val keyOpen: () -> Boolean, private val closeKey: () -> Unit) : KeyWindows {
    private val held: PlatformLock = platformLock()
    private val live = LinkedHashSet<SessionLock.Window>()
    private val kept = HashSet<SessionLock.Window>()

    override fun opened(window: SessionLock.Window) = held.withLock { live += window }

    override fun closed(window: SessionLock.Window) = held.withLock {
        live -= window
        kept -= window
        recheck()
    }

    override fun recheck() = held.withLock {
        if (keyOpen() && live.none { it.holdsKey() }) closeKey()
    }

    override fun keep(window: SessionLock.Window, on: Boolean): Boolean = held.withLock {
        if (on && window in live) kept += window else if (!on) kept -= window
        on || kept.isNotEmpty()
    }
}
