package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.platformLock
import com.starucation.core.session.SchoolSession
import com.starucation.core.state.MINIMAL_DEMO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I5e (D-330): the offline copy over the encrypted files, one account at a time, as Android's AppGraph keeps it. */
class IosOfflineStoreTest {
    /** The encrypted files' contract in memory: what Swift's StarEncryptedFiles keeps on disk. */
    private class MemoryEntries(var refuse: Boolean = false, val lock: HeldLock? = null) : EncryptedEntries {
        val kept = mutableMapOf<String, String>()
        /** Entries that cannot be read now (a Keychain that does not answer, a locked device). */
        val unreadable = mutableSetOf<String>()
        var clears = 0
        var puts = 0
        /** Every call made while the graph's lock was not held. */
        val unlocked = mutableListOf<String>()
        private fun held(call: String) { if (lock != null && lock.depth == 0) unlocked += call }
        override fun read(entry: String): EntryRead {
            held("read $entry")
            return when {
                entry in unreadable -> EntryRead(EntryOutcome.UNREADABLE, null)
                entry in kept -> EntryRead(EntryOutcome.PRESENT, kept[entry])
                else -> EntryRead(EntryOutcome.MISSING, null)
            }
        }
        override fun put(entry: String, words: String): Boolean {
            held("put $entry")
            if (refuse) return false
            kept[entry] = words
            puts++
            return true
        }
        override fun clear() { held("clear"); kept.clear(); clears++ }
    }

    /** A re-entrant lock that counts how deep it is held, so the fake can tell a call made outside it. */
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

    private fun claim(files: EncryptedEntries, s: SchoolSession, live: () -> Boolean = { true }, at: Long = 1L,
                      lock: PlatformLock = platformLock()) =
        claimOfflineCopy(files, s, live = live, nowMillis = { at }, lock = lock)

    private fun session(id: String, school: String = "river") =
        SchoolSession(ApiHost.production, "token-$id", Long.MAX_VALUE, Me(id, "Demo Person", Role.GUARDIAN, "River School", null, school))

    @Test
    fun aCopyIsReadAndWrittenForItsAccountAndMarkedWhenWritten() {
        val files = MemoryEntries()
        val copy = assertNotNull(claim(files, session("a"), at = 42L))
        copy.write("homework", "demo text")
        assertEquals("demo text", copy.read("homework"))
        assertEquals("demo text", files.kept["copy:homework"])
        assertEquals("42", files.kept["written"])
        copy.clear()
        assertTrue(files.kept.isEmpty())
    }

    @Test
    fun anotherAccountsCopyIsShreddedBeforeItIsClaimed() {
        val files = MemoryEntries()
        claim(files, session("a"), at = 1L)!!.write("homework", "a's copy")
        val clearsBefore = files.clears
        val b = assertNotNull(claim(files, session("b"), at = 2L))
        assertEquals(clearsBefore + 1, files.clears)
        assertNull(b.read("homework"))
        assertNull(files.kept["copy:homework"])
        // the same account again keeps its copy
        b.write("homework", "b's copy")
        val again = assertNotNull(claim(files, session("b"), at = 3L))
        assertEquals("b's copy", again.read("homework"))
    }

    @Test
    fun nothingIsReadOrWrittenOnceTheSessionIsNotLive() {
        val files = MemoryEntries()
        var live = true
        val copy = assertNotNull(claim(files, session("a"), live = { live }, at = 1L))
        copy.write("homework", "kept")
        live = false
        assertNull(copy.read("homework"))
        copy.write("grades", "late answer")
        assertNull(files.kept["copy:grades"])
        copy.clear()
        assertEquals("kept", files.kept["copy:homework"])  // a copy that is not its own is not cleared by it
        assertNull(claim(files, session("a"), live = { false }, at = 1L))
    }

    @Test
    fun aCopyClaimedByAnotherAccountMeanwhileIsNotTouched() {
        val files = MemoryEntries()
        val a = assertNotNull(claim(files, session("a"), at = 1L))
        claim(files, session("b"), at = 2L)!!.write("homework", "b's copy")
        assertNull(a.read("homework"))
        a.write("homework", "a's late answer")
        assertEquals("b's copy", files.kept["copy:homework"])
    }

    @Test
    fun filesThatWriteNothingKeepNoCopy() {
        assertNull(claim(MemoryEntries(refuse = true), session("a"), at = 1L))
    }

    @Test
    fun theGraphUsesItsFilesAndOtherwiseKeepsNothing() {
        val files = MemoryEntries()
        val keychain = MemorySecureStores()
        val graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", sessions = IosSessionRun(keychain::store, files))
        // D-338: a copy is claimed only for the saved, live session (D-229 RV-1, Android's claimable)
        graph.offlineStore(session("a")).write("homework", "demo text")
        assertNull(files.kept["copy:homework"], "no saved session: no copy")
        graph.saveSession(session("a"))
        graph.offlineStore(session("a")).write("homework", "demo text")
        assertEquals("demo text", files.kept["copy:homework"])
        val none = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0").offlineStore(session("a"))
        none.write("homework", "demo text")
        assertNull(none.read("homework"))
        // the session ended (a 401): its copy is neither read nor written
        graph.clearSession(session("a").token)
        val ended = graph.offlineStore(session("a"))
        ended.write("homework", "other text")
        assertNull(ended.read("homework"))
        assertEquals("demo text", files.kept["copy:homework"])
    }

    @Test
    fun anOwnerThatCannotBeReadNowClaimsNothingAndClearsNothing() {
        // R3's E-M1 on #278: unavailable is never absent (D-324), so the same account's good copy is not shredded
        val files = MemoryEntries()
        claim(files, session("a"))!!.write("homework", "a's copy")
        val clearsBefore = files.clears
        val putsBefore = files.puts
        files.unreadable += "owner"
        assertNull(claim(files, session("a")))
        assertNull(claim(files, session("b")))
        assertEquals(clearsBefore, files.clears)
        assertEquals(putsBefore, files.puts)
        assertEquals("a's copy", files.kept["copy:homework"])
        // once it can be read again, the copy is its owner's as before
        files.unreadable.clear()
        assertEquals("a's copy", assertNotNull(claim(files, session("a"))).read("homework"))
    }

    @Test
    fun anUnreadableEntryOrOwnerReadsAndWritesNothing() {
        val files = MemoryEntries()
        val copy = assertNotNull(claim(files, session("a")))
        copy.write("homework", "kept")
        files.unreadable += "copy:homework"
        assertNull(copy.read("homework"))
        files.unreadable.clear()
        files.unreadable += "owner"
        copy.write("grades", "an answer while the owner cannot be read")
        assertNull(files.kept["copy:grades"])
        copy.clear()
        assertEquals("kept", files.kept["copy:homework"])
    }

    @Test
    fun everyCallIsMadeUnderTheGraphsLockAndAPutAfterAClearWritesNothing() {
        // R3's E-L1 on #278: mine() and the call it guards, and every clear, under one lock (Android's accountLock, D-152)
        val lock = HeldLock()
        val files = MemoryEntries(lock = lock)
        val copy = assertNotNull(claim(files, session("a"), lock = lock))
        copy.write("homework", "demo text")
        assertEquals("demo text", copy.read("homework"))
        copy.clear()
        val putsAfterClear = files.puts
        copy.write("homework", "an answer that lands after the clear")
        assertEquals(putsAfterClear, files.puts)
        assertTrue(files.kept.isEmpty())
        assertNull(copy.read("homework"))
        assertEquals(emptyList<String>(), files.unlocked)
        assertEquals(0, lock.depth)
        assertFalse(files.clears == 0)
    }
}
