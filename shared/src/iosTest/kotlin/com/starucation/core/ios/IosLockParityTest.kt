package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.platform.PlatformLock
import com.starucation.core.session.LOCK_FAR
import com.starucation.core.session.LOCK_PARITY
import com.starucation.core.session.LockParityRig
import com.starucation.core.session.LockSeen
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.Who
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.RoutedTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I5f2b1 (D-400, condition 7): the lock parity table (commonTest's LockParityTable.kt, the same rows Android's
 * AppLockStores runs in androidApp's tests) over IosSessionLock, each row on a new rig; and the iOS-only cases the
 * table cannot hold (H1's failed turn-on, the stable "unsupported", LockChoice.Held, every call under the account lock).
 * Demo accounts and demo text only; no key material is in any name or value.
 */
class IosLockParityTest {
    /** The ids this harness runs, in the table's order (L1 of R3's review): a gate checks both harnesses list them. */
    private val rowIds = listOf(
        "1-save-lock-off", "2-save-lock-on-new-key", "3-save-lock-on-open-key", "4-save-lock-on-closed-key",
        "5-seal-fails-after-new-key", "6-locked-sealed-and-closed", "7-sealed-start-is-no-session",
        "8-unavailable-asks-sign-in-family", "8-unavailable-asks-sign-in-staff", "9-close-counts-and-tells",
        "10-forget-own-session", "10-forget-leaves-another-session", "11-forget-account", "12-a-401-closes-the-key",
        "13-copy-sealed-while-open", "13-copy-unread-while-closed", "13-copy-in-the-clear-while-off",
        "14-an-account-wipe-turns-the-layer-off", "15-reseal-on-to-off", "15-reseal-off-to-on",
        "15-reseal-off-keeps-the-layer-off", "16-the-last-window-closes-the-key", "17-a-first-read-learns-the-key",
        "19-seals-at-a-start-with-a-sealed-store",
    )

    /** What the Keychain keeps of the layer across a relaunch: which data key is wrapped; the open one is memory's. */
    private class LayerKept {
        var wrapped: Int? = null
        var next = 1
    }

    /** Swift's StarLockLayer's contract in memory; every call records whether the account lock was held. */
    private class FakeLayer(
        private val kept: LayerKept,
        private val held: HeldLock,
        private val unlocked: MutableList<String>,
    ) : LockLayerSeam {
        var open: Int? = null
        var failNextSeal = false
        var turnOnFails = false
        var makeKeyFails = false

        private fun call(name: String) {
            if (held.depth == 0) unlocked += name
        }

        override fun makeKey(): Boolean = !makeKeyFails
        override fun holdsWrappedKey(): Boolean = kept.wrapped != null
        override fun isOpen(): Boolean = open != null

        override fun turnOn(): Boolean {
            call("turnOn")
            if (turnOnFails) return false
            val id = kept.next++
            kept.wrapped = id
            open = id
            return true
        }

        override fun turnOff() {
            call("turnOff")
            kept.wrapped = null
            open = null
        }

        override fun closeKey() {
            open = null
        }

        override fun openKey(): Boolean {
            open = kept.wrapped
            return open != null
        }

        override fun sealWords(entry: String, words: String): String? {
            call("sealWords")
            val id = open ?: return null
            if (failNextSeal) {
                failNextSeal = false
                return null
            }
            // the words are turned around, so nothing of them is kept as written, as the real layer's AES-GCM keeps none
            return "L1:$id|$entry|${words.reversed()}"
        }

        override fun openWords(entry: String, stored: String): String? {
            val id = open ?: return null
            val parts = stored.removePrefix("L1:").split("|", limit = 3)
            return parts.takeIf { it.size == 3 && it[0] == id.toString() && it[1] == entry }?.get(2)?.reversed()
        }
    }

    /** A lock that counts how deep it is held, so a fake can tell a call made without it. */
    private class HeldLock : PlatformLock {
        var depth = 0
        override fun <T> withLock(block: () -> T): T {
            depth++
            try {
                return block()
            } finally {
                depth--
            }
        }
    }

    /** The offline copy's encrypted files in memory. */
    private class MemoryFiles : EncryptedEntries {
        val kept = mutableMapOf<String, String>()
        override fun read(entry: String): EntryRead =
            kept[entry]?.let { EntryRead(EntryOutcome.PRESENT, it) } ?: EntryRead(EntryOutcome.MISSING, null)
        override fun put(entry: String, words: String): Boolean {
            kept[entry] = words
            return true
        }
        override fun clear() {
            kept.clear()
        }
    }

    /** One rig per row: the Keychain, the files and the layer's kept key last across its relaunches. */
    private class Rig(private val base: LockChoice? = null) : LockParityRig {
        val stores = MemorySecureStores()
        val files = MemoryFiles()
        private val layerKept = LayerKept()
        private var on: Boolean? = null
        private val choice = object : LockChoice {
            override fun lockOn(role: Role): Boolean = on ?: base?.lockOn(role) ?: (role != Role.GUARDIAN && role != Role.STUDENT)
        }
        val held = HeldLock()

        /** Every layer call made without the account lock, across relaunches. */
        val unlocked = mutableListOf<String>()
        lateinit var layer: FakeLayer
        lateinit var run: IosSessionRun
        lateinit var graph: IosAppGraph

        init {
            relaunch()
        }

        override fun relaunch(unavailable: Boolean) {
            stores.named(IosSessionStore.SESSION_STORE).answers = !unavailable
            layer = FakeLayer(layerKept, held, unlocked)
            run = IosSessionRun(stores::store, files, LockRun(held, layer = layer), choice = choice)
            graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", transport = { RoutedTransport() }, sessions = run)
        }

        override fun services() = graph

        override fun session(who: Who): SchoolSession {
            val id = who.name.lowercase()
            return SchoolSession(ApiHost.production, "token-$id", LOCK_FAR, Me("$id-1", "Demo Person", who.role, "River School", null, "river"))
        }

        override fun failNextSeal() {
            layer.failNextSeal = true
        }

        override fun openKey() {
            layer.openKey()
        }

        override fun setLockOn(on: Boolean) {
            this.on = on
        }

        override fun dropKeyBeside() {
            stores.named(IosSessionStore.SESSION_STORE).kept.remove(IosSessionStore.SESSION_KEY)
        }

        override fun writeCopy(who: Who) = graph.offlineStore(session(who)).write("c", "copy")

        override fun readCopy(who: Who): String? = graph.offlineStore(session(who)).read("c")

        override fun seen(): LockSeen {
            val kept = stores.named(IosSessionStore.SESSION_STORE).kept
            val raw = kept[IosSessionStore.SESSIONS]
            val key = kept[IosSessionStore.SESSION_KEY]
            return LockSeen(
                stored = when {
                    raw == null -> "none"
                    raw.startsWith("L1:") -> "sealed"
                    else -> "clear"
                },
                keyFor = Who.entries.firstOrNull { Refusals.tokenKey(session(it).token) == key },
                lockInfo = kept[IosSessionStore.LOCK_INFO],
                layer = when {
                    !layer.holdsWrappedKey() -> "off"
                    layer.isOpen() -> "open"
                    else -> "closed"
                },
                seals = graph.sessionLock.sealsSession(),
                locked = graph.sessionLock.lockedSession()?.role?.wire,
            )
        }
    }

    @Test
    fun everyRowOfTheParityTableHoldsOnIos() {
        assertEquals(rowIds, LOCK_PARITY.map { it.id }, "this harness lists the table's rows")
        var ran = 0
        for (row in LOCK_PARITY) {
            val rig = Rig()
            val answer = row.steps(rig)
            assertEquals(row.expect, rig.seen(), row.id)
            assertEquals(row.answer, answer, row.id)
            ran++
        }
        assertEquals(LOCK_PARITY.size, ran, "every row ran")
    }

    @Test
    fun aTurnOnThatFailsWhileSupportedWritesAndDeletesNothing() {
        // H1 (scenario 5b): a turn-on that fails while the phone can make the key is a seal failure, never the clear path
        val rig = Rig()
        rig.services().saveSession(rig.session(Who.STAFF))
        rig.services().sessionLock.closeLock()
        val before = rig.seen()
        rig.layer.turnOnFails = true
        rig.services().saveSession(rig.session(Who.STAFF))
        assertEquals(before, rig.seen(), "the earlier sealed session, its key and lock-info stay; the layer is untouched")
        val fresh = Rig()
        fresh.layer.turnOnFails = true
        fresh.services().saveSession(fresh.session(Who.STAFF))
        assertEquals(LockSeen("none", null, null, "off", false, null), fresh.seen(), "nothing in the clear")
    }

    @Test
    fun aKeyThatCannotBeMadeIsNoUnsupported() {
        // H1 at R3's re-check: makeKey false (no Enclave, a locked phone, the main thread) is never the lock-off path
        // until D-401's supported(): the lock wanted, nothing is written and nothing is in the clear
        val rig = Rig()
        rig.layer.makeKeyFails = true
        rig.layer.turnOnFails = true
        rig.services().saveSession(rig.session(Who.STAFF))
        assertEquals(LockSeen("none", null, null, "off", false, null), rig.seen())
        assertEquals("welcome", com.starucation.core.session.startAnswer(rig), "the person signs in at the next launch")
    }

    @Test
    fun noLayerWhileTheLockIsWantedWritesNothing() {
        val stores = MemorySecureStores()
        val wanted = object : LockChoice {
            override fun lockOn(role: Role): Boolean = true
        }
        val run = IosSessionRun(stores::store, choice = wanted)
        run.store.save(SchoolSession(ApiHost.production, "token-staff", LOCK_FAR, Me("staff-1", "Demo Person", Role.TEACHER, "River School", null, "river")))
        assertTrue(stores.named(IosSessionStore.SESSION_STORE).kept.isEmpty(), "never the session in the clear")
    }

    @Test
    fun theHeldChoiceKeepsEveryRoleOff() {
        for (role in Role.entries) assertFalse(LockChoice.Held.lockOn(role), role.wire)
        val rig = Rig(base = LockChoice.Held)
        rig.services().saveSession(rig.session(Who.STAFF))
        assertEquals(LockSeen("clear", Who.STAFF, null, "off", false, null), rig.seen(), "staff too, until I5f3")
        assertTrue(IosSessionRun({ IosSecureStore.KeepsNothing }).lock.lockedSession() == null)
    }

    @Test
    fun everyLayerCallIsMadeUnderTheAccountLock() {
        // scenario 18: the layer is reached under the account lock alone, so no call waits for it on the main thread
        val rig = Rig()
        for (row in LOCK_PARITY) row.steps(rig)
        assertTrue(rig.unlocked.isEmpty(), "called without the account lock: ${rig.unlocked}")
    }

    @Test
    fun aSealedValueOpensOnlyUnderItsOwnKeyAndEntry() {
        val rig = Rig()
        rig.services().saveSession(rig.session(Who.STAFF))
        val raw = rig.stores.named(IosSessionStore.SESSION_STORE).kept.getValue(IosSessionStore.SESSIONS)
        assertTrue(raw.startsWith(IosSessionLock.SEALED))
        assertNull(rig.run.lock.fromStore("another", raw), "bound to its entry")
        assertFalse(raw.contains("token-staff"), "the token is never in the clear")
    }
}
