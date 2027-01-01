package com.starucation.core.session

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.platform.platformLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I8s1 (D-337): the session code moved from androidApp into the shared core, run on both targets. Android's own tests
 * (SessionSavesTest and the rest) are unchanged and still run against it; these are the single-threaded cases again,
 * so the iOS simulator runs them too. Android's threaded cases stay on the JVM.
 */
class MovedSessionTest {
    private val saves = SessionSaves(platformLock())
    private val disk = mutableListOf<String>()

    private fun save(token: String) = saves.save(token) { disk += token }

    @Test
    fun aSaveAfterTheWipeOfItsSessionWritesNothing() {
        assertTrue(save("token-a"))
        saves.wipe { disk.clear() }
        assertFalse(save("token-a"))
        assertEquals(emptyList(), disk)
    }

    @Test
    fun aSessionReadAtTheStartIsCountedSoItsWipeStopsLaterSaves() {
        assertTrue(saves.note("token-a"))
        saves.wipe { }
        assertFalse(save("token-a"))
        assertFalse(saves.note("token-a"), "it stays ended")
    }

    @Test
    fun aNewSignInAfterTheWipeSavesAndASecondWipeEndsItToo() {
        save("token-a")
        saves.wipe { disk.clear() }
        assertTrue(save("token-b"))
        saves.wipe { disk.clear() }
        assertFalse(save("token-b"))
        assertFalse(save("token-a"))
    }

    @Test
    fun aTokensOwnWipeEndsItAloneAndLiveSaysSo() {
        save("token-old")
        save("token-new")
        saves.wipeToken("token-old") { }
        assertFalse(saves.live("token-old"))
        assertTrue(saves.live("token-new"))
        assertTrue(save("token-new"))
        assertFalse(save("token-old"))
    }

    @Test
    fun aReadThatSpansAWholeStoreWipeIsNotCountedLive() {
        val wipesAt = saves.wipes
        saves.wipe { }
        assertFalse(saves.noteRead("token-a", wipesAt), "read across a wipe, never counted in this generation")
        assertFalse(saves.live("token-a"))
        assertTrue(saves.noteRead("token-b", saves.wipes))
    }

    @Test
    fun anEndedKeyEndsItsToken() {
        save("token-a")
        saves.endKey(Refusals.tokenKey("token-a"))
        assertFalse(saves.live("token-a"))
        assertFalse(save("token-a"))
    }

    @Test
    fun aSavedSessionReadsBackInTheShapeAndroidWritesIt() {
        val text = """{"token":"t-1","expiresAtMillis":1800000000000,"me":{"id":"p-1","name":"Demo Parent",""" +
            """"role":"GUARDIAN","schoolName":"Starucation River School","expiresAt":"2027-01-15T08:00:00Z","schoolId":"s-1"}}"""
        val s = parseSavedSession(text, ApiHost.production)
        assertEquals("t-1", s?.token)
        assertEquals(1_800_000_000_000L, s?.expiresAtMillis)
        assertEquals(Role.GUARDIAN, s?.me?.role)
        assertEquals("s-1", s?.me?.schoolId)
        assertNull(parseSavedSession("{}", ApiHost.production))
        assertNull(parseSavedSession(text.replace("GUARDIAN", "NOBODY"), ApiHost.production))
        assertNull(parseSavedSession(text.replace(""","schoolId":"s-1"""", ""","schoolId":"""""), ApiHost.production)?.me?.schoolId)
    }

    @Test
    fun theProcessTellsKeepAFewEndsNewestLast() {
        val tells = ProcessWindowTells()
        tells.noteWindowLock()
        assertEquals(1, tells.windowLocks.value)
        repeat(10) { tells.noteSessionEnd("k$it", SessionEnd.Cause.ENDED) }
        assertEquals(8, tells.sessionEnds.value.size)
        assertEquals("k9", tells.sessionEnds.value.last().tokenKey)
        tells.noteSessionEnd("k9", SessionEnd.Cause.SIGNED_OUT)
        tells.noteSessionEnd("k9", SessionEnd.Cause.ENDED)
        assertEquals(SessionEnd.Cause.SIGNED_OUT, tells.sessionEnds.value.last().cause, "a later 401 never weakens a sign-out")
    }
}
