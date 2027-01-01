package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import com.starucation.core.state.MINIMAL_DEMO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I5e (D-330): the offline copy over the encrypted files, one account at a time, as Android's AppGraph keeps it. */
class IosOfflineStoreTest {
    /** The encrypted files' contract in memory: what Swift's StarEncryptedFiles keeps on disk. */
    private class MemoryEntries(var refuse: Boolean = false) : EncryptedEntries {
        val kept = mutableMapOf<String, String>()
        var clears = 0
        override fun read(entry: String): String? = kept[entry]
        override fun put(entry: String, words: String): Boolean {
            if (refuse) return false
            kept[entry] = words
            return true
        }
        override fun clear() { kept.clear(); clears++ }
    }

    private fun session(id: String, school: String = "river") =
        SchoolSession(ApiHost.production, "token-$id", Long.MAX_VALUE, Me(id, "Demo Person", Role.GUARDIAN, "River School", null, school))

    @Test
    fun aCopyIsReadAndWrittenForItsAccountAndMarkedWhenWritten() {
        val files = MemoryEntries()
        val copy = assertNotNull(claimOfflineCopy(files, session("a"), live = { true }, nowMillis = { 42L }))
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
        claimOfflineCopy(files, session("a"), live = { true }, nowMillis = { 1L })!!.write("homework", "a's copy")
        val clearsBefore = files.clears
        val b = assertNotNull(claimOfflineCopy(files, session("b"), live = { true }, nowMillis = { 2L }))
        assertEquals(clearsBefore + 1, files.clears)
        assertNull(b.read("homework"))
        assertNull(files.kept["copy:homework"])
        // the same account again keeps its copy
        b.write("homework", "b's copy")
        val again = assertNotNull(claimOfflineCopy(files, session("b"), live = { true }, nowMillis = { 3L }))
        assertEquals("b's copy", again.read("homework"))
    }

    @Test
    fun nothingIsReadOrWrittenOnceTheSessionIsNotLive() {
        val files = MemoryEntries()
        var live = true
        val copy = assertNotNull(claimOfflineCopy(files, session("a"), live = { live }, nowMillis = { 1L }))
        copy.write("homework", "kept")
        live = false
        assertNull(copy.read("homework"))
        copy.write("grades", "late answer")
        assertNull(files.kept["copy:grades"])
        copy.clear()
        assertEquals("kept", files.kept["copy:homework"])  // a copy that is not its own is not cleared by it
        assertNull(claimOfflineCopy(files, session("a"), live = { false }, nowMillis = { 1L }))
    }

    @Test
    fun aCopyClaimedByAnotherAccountMeanwhileIsNotTouched() {
        val files = MemoryEntries()
        val a = assertNotNull(claimOfflineCopy(files, session("a"), live = { true }, nowMillis = { 1L }))
        claimOfflineCopy(files, session("b"), live = { true }, nowMillis = { 2L })!!.write("homework", "b's copy")
        assertNull(a.read("homework"))
        a.write("homework", "a's late answer")
        assertEquals("b's copy", files.kept["copy:homework"])
    }

    @Test
    fun filesThatWriteNothingKeepNoCopy() {
        assertNull(claimOfflineCopy(MemoryEntries(refuse = true), session("a"), live = { true }, nowMillis = { 1L }))
    }

    @Test
    fun theGraphUsesItsFilesAndOtherwiseKeepsNothing() {
        val files = MemoryEntries()
        val graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", offlineFiles = files)
        graph.offlineStore(session("a")).write("homework", "demo text")
        assertEquals("demo text", files.kept["copy:homework"])
        val none = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0").offlineStore(session("a"))
        none.write("homework", "demo text")
        assertNull(none.read("homework"))
        val ended = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", offlineFiles = MemoryEntries(), sessionLive = { false })
        ended.offlineStore(session("a")).write("homework", "demo text")
        assertNull(ended.offlineStore(session("a")).read("homework"))
    }
}
