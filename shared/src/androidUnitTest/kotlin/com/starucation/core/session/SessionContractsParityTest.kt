package com.starucation.core.session

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * D-313 on the JVM: the shared account keys and refusal matching give exactly what Android's code gave before I3h. The
 * earlier code is copied here as it was (MessageDigest, `toByteArray`, `"%02x".format`, and a `LinkedHashMap` that
 * drops its eldest entry past 16), and both are fed the same inputs.
 */
class SessionContractsParityTest {
    private fun beforeDisplaySizeKey(who: String): String =
        "displaySize." + MessageDigest.getInstance("SHA-256").digest(who.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun beforeOwnerHash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private fun beforeAccount(person: String) = beforeDisplaySizeKey("user:$person")

    private fun beforeEarlierKeyOf(s: SchoolSession): String? =
        beforeAccount(AccountScope.earlierPerson(s)).takeIf { it != beforeAccount(AccountScope.person(s)) }

    /** Android's Refusals before I3h, as it was. */
    private class BeforeRefusals(private val keysOf: (SchoolSession) -> Pair<String, String?>) {
        // The same JVM map as before, named and read through MutableMap (an anonymous subclass trips the multiplatform
        // compiler in a test source set).
        private class Eldest : java.util.LinkedHashMap<String, Pair<String, String?>>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, String?>>?) = size > 16
        }
        private val accounts: MutableMap<String, Pair<String, String?>> = Eldest()
        @Synchronized fun note(s: SchoolSession) { val k = Refusals.tokenKey(s.token); accounts.remove(k); accounts[k] = keysOf(s) }
        @Synchronized fun alias(old: String, s: SchoolSession) { val k = Refusals.tokenKey(old); if (k in accounts) accounts[k] = keysOf(s) }
        @Synchronized fun clear() = accounts.clear()
        @Synchronized fun entryOf(token: String) = accounts[Refusals.tokenKey(token)]
        @Synchronized fun newest() = accounts.values.lastOrNull()?.first
    }

    private fun text(random: Random): String = buildString {
        repeat(random.nextInt(0, 24)) {
            append(
                when (random.nextInt(6)) {
                    0 -> '\uD83D' // a lone high surrogate: malformed UTF-16
                    1 -> ('\u0600' + random.nextInt(0x100))
                    2 -> ('\u4E00' + random.nextInt(0x100))
                    else -> (' ' + random.nextInt(0x5F))
                },
            )
        }
    }

    private fun session(token: String, id: String, school: String?, schoolName: String) =
        SchoolSession(ApiHost.production, token, 4_102_444_800_000L, Me(id, "Demo person", Role.GUARDIAN, schoolName, null, school))

    @Test
    fun theAccountKeysAreTheSame() {
        val random = Random(313)
        repeat(20_000) {
            val who = text(random)
            assertEquals(beforeDisplaySizeKey(who), AccountKeyHashes.displaySizeKey(who), who)
            assertEquals(beforeAccount(who), AccountKeyHashes.account(who))
            val s = session("t", text(random), if (random.nextBoolean()) text(random) else null, text(random))
            assertEquals(beforeOwnerHash("lock:" + AccountScope.owner(s)), AccountKeyHashes.lockOwner(s))
            assertEquals(beforeOwnerHash("lock:" + AccountScope.earlierOwner(s)), AccountKeyHashes.earlierLockOwner(s))
            assertEquals(beforeEarlierKeyOf(s), AccountKeyHashes.earlierKeyOf(s))
            assertEquals(beforeEarlierKeyOf(s), earlierKeyOf(s))
        }
    }

    @Test
    fun refusalsMatchTheSameAccounts() {
        val random = Random(208)
        repeat(40) { round ->
            val before = BeforeRefusals { AccountKeyHashes.account(AccountScope.person(it)) to AccountKeyHashes.earlierKeyOf(it) }
            val after = Refusals()
            val tokens = List(40) { "token-$round-$it" }
            repeat(3_000) {
                val token = tokens.random(random)
                val s = session(token, "p" + random.nextInt(12), listOf(null, "s1", "s2").random(random), "School " + random.nextInt(3))
                when (random.nextInt(20)) {
                    0 -> { before.clear(); after.clear() }
                    in 1..4 -> { val old = tokens.random(random); before.alias(old, s); after.alias(old, s) }
                    else -> { before.note(s); after.note(s) }
                }
                assertEquals(before.newest(), after.newest())
                for (t in tokens) {
                    assertEquals(before.entryOf(t), after.entryOf(t), t)
                    assertEquals(before.entryOf(t)?.first, after.accountOf(t))
                    assertEquals(before.entryOf(t)?.second, after.earlierOf(t))
                }
            }
        }
    }
}
