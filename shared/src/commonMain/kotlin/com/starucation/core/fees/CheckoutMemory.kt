package com.starucation.core.fees

import com.starucation.core.api.FeesApi
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.parseObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Where the open card checkouts are kept across process death (D-113): the app's protected storage, one entry per
 * account. For each checkout it holds only its `ref`, the invoice it pays (the status route checks the answer against it)
 * and when it started: no amount, name, child, idempotency key or page URL. A failing store is treated as empty.
 */
interface CheckoutMemory {
    fun load(): String?
    fun save(text: String)
    fun clear()

    /** Nothing is kept (the demo, and tests that do not need it). */
    object None : CheckoutMemory {
        override fun load(): String? = null
        override fun save(text: String) = Unit
        override fun clear() = Unit
    }
}

/** One open checkout as kept: its ref, the invoice it pays, and when it started (milliseconds since the epoch). */
class HeldCheckout(val ref: String, val invoiceId: String, val startedAtMillis: Long) {
    override fun toString(): String = "HeldCheckout(<redacted>)"
    override fun equals(other: Any?): Boolean =
        other is HeldCheckout && other.ref == ref && other.invoiceId == invoiceId && other.startedAtMillis == startedAtMillis
    override fun hashCode(): Int = (ref.hashCode() * PRIME + invoiceId.hashCode()) * PRIME + startedAtMillis.hashCode()

    /** True once the checkout is 24 hours old, or dated ahead of [nowMillis] (the clock moved back): it is dropped. */
    fun expired(nowMillis: Long): Boolean = nowMillis - startedAtMillis !in 0 until MAX_AGE_MILLIS

    companion object {
        /** A checkout is kept for 24 hours at most; after that its result is seen in the fee list (D-113). */
        const val MAX_AGE_MILLIS = 24L * 60 * 60 * 1000

        /** At most this many are kept; the newest win. */
        const val MAX_HELD = 10

        private const val PRIME = 31
        private const val VERSION = 1L
        private const val ID_MAX = 128

        fun encode(held: List<HeldCheckout>): String = buildJsonObject {
            put("v", VERSION)
            put("held", buildJsonArray {
                held.takeLast(MAX_HELD).forEach { h ->
                    add(buildJsonObject { put("ref", h.ref); put("invoice", h.invoiceId); put("at", h.startedAtMillis) })
                }
            })
        }.toString()

        /**
         * The checkouts kept, without the expired ones. Anything not exactly as [encode] writes it (another version, a ref
         * that is not the contract's, a missing or odd field) gives an empty list, so nothing odd is ever sent.
         */
        fun decode(text: String?, nowMillis: Long): List<HeldCheckout> {
            if (text.isNullOrEmpty()) return emptyList()
            // Through the guarded reader (D-146): text nested too deep is refused before parsing, so it cannot overflow the
            // stack at every start (D-184).
            val root = try { parseObject(text) } catch (ignored: JsonShapeException) { return emptyList() }
            if (root.number("v") != VERSION) return emptyList()
            val items = root["held"] as? JsonArray ?: return emptyList()
            val held = items.map { item -> (item as? JsonObject)?.let(::entry) ?: return emptyList() }
            return held.filterNot { it.expired(nowMillis) }.distinctBy { it.invoiceId }.takeLast(MAX_HELD)
        }

        private fun entry(o: JsonObject): HeldCheckout? {
            val ref = o.text("ref")?.takeIf { FeesApi.isRef(it) } ?: return null
            val invoiceId = o.text("invoice")?.takeIf { it.isNotBlank() && it.length <= ID_MAX } ?: return null
            val at = o.number("at") ?: return null
            return HeldCheckout(ref, invoiceId, at)
        }

        private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonObject.number(name: String): Long? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    }
}
