package com.starucation.app

import com.starucation.core.model.Role
import com.starucation.core.session.AppServices
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionLock

// LOCK PARITY TABLE BEGIN
// D-400 (I5f2b1, condition 7): one table of the app lock's scenarios, run over Android's AppLockStores (androidApp's
// tests) and over iOS's IosSessionLock (shared's iosTest). This block is the same text in both copies; a gate fails
// otherwise. Each row's steps act on its platform's rig; its expected state and answer are the same on both.

/** The demo accounts of the table: two staff (the lock on by the role's default, D-010) and a family member (off). */
internal enum class Who(val role: Role) { STAFF(Role.TEACHER), STAFF2(Role.TEACHER), FAMILY(Role.GUARDIAN) }

/** What a platform keeps and shows after a row: the store, the key beside the session, lock-info, the layer, the lock. */
internal data class LockSeen(
    /** "none", "clear" or "sealed". */
    val stored: String,
    val keyFor: Who?,
    val lockInfo: String?,
    /** "off", "open" or "closed". */
    val layer: String,
    val seals: Boolean,
    /** The lock screen's role, or null when the app is not locked. */
    val locked: String?,
)

/** A platform's app lock, as the table drives it. */
internal interface LockParityRig {
    fun services(): AppServices
    fun session(who: Who): SchoolSession
    fun failNextSeal()
    fun openKey()
    fun setLockOn(on: Boolean)
    fun dropKeyBeside()
    fun relaunch(unavailable: Boolean = false)
    fun writeCopy(who: Who)
    fun readCopy(who: Who): String?
    fun seen(): LockSeen
}

/** A start's answer, as the model's openAtStart reads it: the lock first, then the saved session. */
@Suppress("TooGenericExceptionCaught")
internal fun startAnswer(rig: LockParityRig): String {
    val g = rig.services()
    val locked = try { g.sessionLock.lockedSession() } catch (ignored: Exception) { return "sign-in-again" }
    if (locked != null) return "locked:" + (locked.role?.wire ?: "none")
    val saved = try { g.savedSession() } catch (ignored: Exception) { return "sign-in-again" }
    return saved?.let { s -> "session:" + Who.entries.first { rig.session(it).token == s.token }.name } ?: "welcome"
}

internal class LockRow(val id: String, val expect: LockSeen, val answer: String? = null, val steps: (LockParityRig) -> String?)

internal const val LOCK_FAR = 4_102_444_800_000L

private val sealedOpen = LockSeen("sealed", Who.STAFF, "TEACHER|$LOCK_FAR", "open", true, null)
private val sealedClosed = LockSeen("sealed", Who.STAFF, "TEACHER|$LOCK_FAR", "closed", true, "TEACHER")

/** After a relaunch, before any read: nothing sealed was written or read in this process yet (E2, M2). */
private val sealedClosedFresh = LockSeen("sealed", Who.STAFF, "TEACHER|$LOCK_FAR", "closed", false, "TEACHER")
private val familyClear = LockSeen("clear", Who.FAMILY, null, "off", false, null)
private val nothingKept = LockSeen("none", null, null, "off", false, null)

private fun LockParityRig.save(who: Who) = services().saveSession(session(who))
private fun LockParityRig.key(who: Who) = Refusals.tokenKey(session(who).token)

internal val LOCK_PARITY: List<LockRow> = listOf(
    LockRow("1-save-lock-off", familyClear) { it.save(Who.FAMILY); null },
    LockRow("2-save-lock-on-new-key", sealedOpen) { it.save(Who.STAFF); null },
    LockRow("3-save-lock-on-open-key", sealedOpen, "copy") {
        it.save(Who.STAFF); it.writeCopy(Who.STAFF); it.save(Who.STAFF); it.readCopy(Who.STAFF)
    },
    LockRow("4-save-lock-on-closed-key", sealedOpen, "none") {
        it.save(Who.STAFF); it.writeCopy(Who.STAFF); it.services().sessionLock.closeLock(); it.save(Who.STAFF)
        it.readCopy(Who.STAFF) ?: "none"
    },
    LockRow("5-seal-fails-after-new-key", LockSeen("none", null, null, "open", false, null)) {
        it.failNextSeal(); it.save(Who.STAFF); null
    },
    LockRow("6-locked-sealed-and-closed", sealedClosed) { it.save(Who.STAFF); it.services().sessionLock.closeLock(); null },
    LockRow("7-sealed-start-is-no-session", sealedClosedFresh, "locked:TEACHER") {
        it.save(Who.STAFF); it.relaunch(); startAnswer(it)
    },
    LockRow("8-unavailable-asks-sign-in-family", familyClear, "sign-in-again") {
        it.save(Who.FAMILY); it.relaunch(unavailable = true); val answer = startAnswer(it); it.relaunch(); answer
    },
    LockRow("8-unavailable-asks-sign-in-staff", sealedClosedFresh, "sign-in-again") {
        it.save(Who.STAFF); it.relaunch(unavailable = true); val answer = startAnswer(it); it.relaunch(); answer
    },
    LockRow("9-close-counts-and-tells", sealedClosed, "1:1") {
        it.save(Who.STAFF)
        val lock = it.services().sessionLock
        val closes = lock.closes
        val told = lock.windowLocks.value
        lock.closeLock()
        "${lock.closes - closes}:${lock.windowLocks.value - told}"
    },
    LockRow("10-forget-own-session", nothingKept) {
        it.save(Who.STAFF); it.services().sessionLock.closeLock(); it.services().sessionLock.forgetLockedSession(it.key(Who.STAFF)); null
    },
    LockRow("10-forget-leaves-another-session", sealedClosed) {
        it.save(Who.STAFF); it.services().sessionLock.closeLock(); it.services().sessionLock.forgetLockedSession(it.key(Who.STAFF2)); null
    },
    LockRow("11-forget-account", nothingKept, "none") {
        it.save(Who.STAFF); it.writeCopy(Who.STAFF); it.services().sessionLock.closeLock()
        it.services().sessionLock.forgetLockedAccount(it.key(Who.STAFF))
        it.readCopy(Who.STAFF) ?: "none"
    },
    LockRow("12-a-401-closes-the-key", LockSeen("none", null, "TEACHER|$LOCK_FAR", "closed", false, null)) {
        it.save(Who.STAFF); it.services().clearSession(it.session(Who.STAFF).token); null
    },
    LockRow("13-copy-sealed-while-open", sealedOpen, "copy") { it.save(Who.STAFF); it.writeCopy(Who.STAFF); it.readCopy(Who.STAFF) },
    LockRow("13-copy-unread-while-closed", sealedClosed, "none") {
        it.save(Who.STAFF); it.writeCopy(Who.STAFF); it.services().sessionLock.closeLock(); it.readCopy(Who.STAFF) ?: "none"
    },
    LockRow("13-copy-in-the-clear-while-off", familyClear, "copy") { it.save(Who.FAMILY); it.writeCopy(Who.FAMILY); it.readCopy(Who.FAMILY) },
    LockRow("14-an-account-wipe-turns-the-layer-off", nothingKept) { it.save(Who.STAFF); it.services().dropRefusedSession(null); null },
    LockRow("15-reseal-on-to-off", LockSeen("clear", Who.STAFF, null, "off", false, null), "session:STAFF") {
        it.save(Who.STAFF); it.setLockOn(false); startAnswer(it)
    },
    LockRow("15-reseal-off-to-on", LockSeen("sealed", Who.FAMILY, "GUARDIAN|$LOCK_FAR", "open", true, null), "session:FAMILY") {
        it.save(Who.FAMILY); it.setLockOn(true); startAnswer(it)
    },
    LockRow("15-reseal-off-keeps-the-layer-off", familyClear, "session:FAMILY") { it.save(Who.FAMILY); startAnswer(it) },
    LockRow("16-the-last-window-closes-the-key", sealedClosed, "kept") {
        it.save(Who.STAFF)
        val windows = it.services().sessionLock.windows
        val window = SessionLock.Window { false }
        windows.opened(window)
        val kept = windows.keep(window, true)
        windows.closed(window)
        if (kept) "kept" else "lifted"
    },
    LockRow("17-a-first-read-learns-the-key", sealedOpen, "learnt") {
        it.save(Who.STAFF); it.dropKeyBeside(); it.services().savedSession()
        if (it.services().sessionLock.learntKey == it.key(Who.STAFF)) "learnt" else "not learnt"
    },
    LockRow("19-seals-at-a-start-with-a-sealed-store", sealedOpen, "session:STAFF") {
        it.save(Who.STAFF); it.relaunch(); it.openKey(); startAnswer(it)
    },
)
// LOCK PARITY TABLE END
