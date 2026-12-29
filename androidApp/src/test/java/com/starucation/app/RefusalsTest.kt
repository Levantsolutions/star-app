package com.starucation.app

import com.starucation.core.session.Refusals
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** D-208, D-215: a refusal's token is matched to the account noted for it; the token is kept only as its hash. */
class RefusalsTest {
    private fun session(token: String, id: String) =
        SchoolSession(ApiHost.production, token, 4_102_444_800_000L, Me(id, "Person", Role.GUARDIAN, "River School", null))

    @Test
    fun aNotedTokenIsMatchedToItsAccountAndNothingElse() {
        val r = Refusals()
        r.note(session("T1", "u1"))
        r.note(session("T2", "u2"))
        assertEquals(AccountKeys.account(AccountScope.person(session("T1", "u1"))), r.accountOf("T1"))
        assertEquals(AccountKeys.account(AccountScope.person(session("T2", "u2"))), r.accountOf("T2"))
        assertNull(r.accountOf("T3"))
        assertEquals(AccountKeys.account("u2"), r.newest())
        r.clear()
        assertNull(r.accountOf("T1"))
    }

    @Test
    fun aReplacedTokenIsMatchedToTheNewSessionsAccountOnlyWhenItWasNoted() {
        // D-220: a password change's old token takes the new session's account; a token never noted gains none.
        val r = Refusals()
        r.note(session("T1", "u1"))
        val scoped = session("T2", "u1").let { it.copy(me = it.me.copy(schoolId = "school-1")) }
        r.alias("T1", scoped)
        r.note(scoped)
        assertEquals(AccountKeys.account(AccountScope.person(scoped)), r.accountOf("T1"))
        assertEquals(AccountKeys.account(AccountScope.person(scoped)), r.newest())
        r.alias("T9", scoped)
        assertNull(r.accountOf("T9"))
    }

    @Test
    fun aTokensAccountKeepsItsKeyFromBeforeItsSchool() {
        // D-226: for a mark of both keys when no account is in.
        val r = Refusals()
        val scoped = session("T1", "u1").let { it.copy(me = it.me.copy(schoolId = "school-1")) }
        r.note(scoped)
        r.note(session("T2", "u2"))
        assertEquals(AccountKeys.account(AccountScope.earlierPerson(scoped)), r.earlierOf("T1"))
        assertNull(r.earlierOf("T2"), "no school: one key")
        assertNull(r.earlierOf("T9"))
        r.alias("T2", scoped)
        assertEquals(AccountKeys.account(AccountScope.earlierPerson(scoped)), r.earlierOf("T2"), "an alias takes both keys")
        assertEquals(AccountKeys.account(AccountScope.person(scoped)), r.accountOf("T2"), "with its own key")
        assertEquals<Pair<String, String?>?>(r.accountOf("T2")!! to r.earlierOf("T2"), r.entryOf("T2"), "one read gives both")
        assertNull(r.entryOf("T9"))
    }

    @Test
    fun theTokenIsKeptAsItsSha256InLowerCaseHex() {
        // The one-pass hex (D-215) gives the same text as the formatted one it replaced.
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest("T1".encodeToByteArray())
        val expected = digest.joinToString("") { "%02x".format(it) }
        val field = Refusals::class.java.getDeclaredField("accounts").apply { isAccessible = true }
        val r = Refusals()
        r.note(session("T1", "u1"))
        @Suppress("UNCHECKED_CAST")
        assertEquals(setOf(expected), (field.get(r) as Map<String, String>).keys)
    }

    @Test
    fun onlyTheNewestSixteenAreKept() {
        val r = Refusals()
        for (k in 1..17) r.note(session("T$k", "u$k"))
        assertNull(r.accountOf("T1"))
        assertEquals(AccountKeys.account("u17"), r.accountOf("T17"))
    }
}
