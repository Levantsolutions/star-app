package com.starucation.core.storage

import com.starucation.core.api.FeesApi
import com.starucation.core.api.ParserFuzz
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.HeldCheckout
import com.starucation.core.session.PendingSignOuts
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * What the app reads back from its own storage survives any text (D-184): the D-146 hostile variants (malformed JSON,
 * every field missing, null or of another type, very long text, long lists, deep nesting) of what each store's own
 * encoder writes. Storage is sealed, but a damaged file, an older version or a tampered phone must never crash the app
 * (a decoder that runs at every start would crash it at every start) nor bring back anything the encoder could not
 * have written.
 */
class StoredDataFuzzTest {
    private val now = 1_765_100_000_000L

    /** Runs [decode] on every variant of [valid]; any throw fails, naming the variant. The offline copy's own check is
     * in OfflineSourceTest, through its public reader. */
    private fun survives(name: String, valid: String, decode: (String) -> Unit) {
        val all = ParserFuzz.variants(valid)
        for ((i, text) in all.withIndex()) {
            try {
                decode(text)
            } catch (e: AssertionError) {
                throw e
            } catch (e: Throwable) {
                fail("$name: variant $i of ${all.size} threw ${e::class.simpleName}: ${text.take(200)}")
            }
        }
    }

    @Test
    fun pendingSignOutsNeverThrow() {
        val valid = PendingSignOuts.add(PendingSignOuts.add(null, "token-one"), "token-two")
        survives("pending sign-outs", valid) { text ->
            assertTrue(PendingSignOuts.decode(text).size <= PendingSignOuts.MAX, "never more pending sign-outs than are kept")
        }
    }

    @Test
    fun anOverfullPendingEntryKeepsTheNewestTen() {
        val twelve = """{"tokens":[${(1..12).joinToString(",") { "\"t$it\"" }}]}"""
        kotlin.test.assertEquals((3..12).map { "t$it" }, PendingSignOuts.decode(twelve))
    }

    @Test
    fun heldCheckoutsNeverThrowAndKeepOnlyWellFormedOnes() {
        val ref = "a".repeat(22)
        val valid = HeldCheckout.encode(listOf(HeldCheckout(ref, "inv-1", now), HeldCheckout(ref.replace('a', 'b'), "inv-2", now)))
        survives("held checkouts", valid) { text ->
            HeldCheckout.decode(text, now).forEach { h ->
                assertTrue(FeesApi.isRef(h.ref) && h.invoiceId.isNotBlank() && h.invoiceId.length <= 128, "a held checkout came back that encode could not have written")
            }
        }
    }

    @Test
    fun heldCheckoutsNestedTooDeepAreDropped() {
        val deep = "{\"v\":1,\"held\":" + "[".repeat(200_000) + "]".repeat(200_000) + "}"
        assertTrue(HeldCheckout.decode(deep, now).isEmpty())
    }

    @Test
    fun demoProgressNeverThrows() {
        val saved = object : DemoProgressStore {
            var text: String? = null
            override fun load() = text
            override fun save(json: String) { text = json }
            override fun clear() { text = null }
        }
        DemoProgress(saved).markDone(listOf("h1", "f2"))
        val valid = checkNotNull(saved.text)
        survives("demo progress", valid) { text ->
            DemoProgress(object : DemoProgressStore {
                override fun load() = text
                override fun save(json: String) = Unit
                override fun clear() = Unit
            })
        }
    }
}

