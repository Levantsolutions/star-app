package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.host.ApiHost
import com.starucation.core.ok
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.Json
import kotlin.test.fail

/**
 * Hostile answers for every contract response parser (F2). From one valid answer it makes: malformed JSON, the wrong
 * root, every field missing, null, of the wrong type, or (for strings) very long, right-to-left and emoji text; every
 * list empty, one element of the wrong type, or very long; unknown fields; deep nesting. Each variant goes through the
 * real client, and the call must end in an answer ([ApiResult.Ok] or [ApiResult.Failed]), never a thrown exception: a
 * screen shows its safe error state for a failed answer.
 */
object ParserFuzz {
    private const val LONG = 20_000
    private const val MANY = 2_000
    private val hostileText = "\u202Eمرحبا عائلة 👨‍👩‍👧 \u200F" + "x".repeat(LONG)

    /** Answers that are not JSON objects at all. */
    val malformed: List<String> = listOf(
        "", " ", "{", "}", "{\"a\":", "[]", "null", "true", "42", "\"text\"", "<html>Log in</html>",
        "{\"a\":1,}", "{'a':1}", "\u0000", "[".repeat(5_000) + "]".repeat(5_000),
        "{\"a\":" .repeat(3_000) + "1" + "}".repeat(3_000),
    )

    /** Every variant of [valid]: the malformed answers, then one change at a time anywhere in the tree. */
    fun variants(valid: String): List<String> {
        val root = Json.parseToJsonElement(valid)
        val out = mutableListOf<String>()
        out += malformed
        out += (root as? JsonObject)?.let { JsonObject(it + ("zzUnknown" to JsonPrimitive("x"))).toString() } ?: valid
        mutate(root) { out += it.toString() }
        return out
    }

    /** Calls [emit] with [root] changed at exactly one place, for every place and every hostile change. */
    private fun mutate(root: JsonElement, emit: (JsonElement) -> Unit) {
        fun walk(node: JsonElement, rebuild: (JsonElement) -> JsonElement) {
            hostile(node).forEach { emit(rebuild(it)) }
            when (node) {
                is JsonObject -> {
                    node.keys.forEach { key ->
                        emit(rebuild(JsonObject(node - key))) // the field missing
                        walk(node.getValue(key)) { changed -> rebuild(JsonObject(node + (key to changed))) }
                    }
                }
                is JsonArray -> {
                    if (node.isNotEmpty()) {
                        emit(rebuild(JsonArray(emptyList())))
                        emit(rebuild(JsonArray(List(MANY) { node[0] })))
                        emit(rebuild(JsonArray(node + JsonPrimitive("stray"))))
                        emit(rebuild(JsonArray(node + JsonNull)))
                        // The first element changed (the others are the same shape in a contract answer).
                        walk(node[0]) { changed -> rebuild(JsonArray(listOf(changed) + node.drop(1))) }
                    }
                }
                else -> Unit
            }
        }
        walk(root) { it }
    }

    /** What a value is replaced with: null, and every other JSON type, plus hostile values of its own type. */
    private fun hostile(node: JsonElement): List<JsonElement> {
        val others = listOf(JsonNull, JsonPrimitive(-1), JsonPrimitive(1.5e308), JsonPrimitive(true), JsonPrimitive("x"),
            JsonObject(emptyMap()), JsonArray(emptyList()))
        val own = when {
            node is JsonPrimitive && node.isString -> listOf(JsonPrimitive(""), JsonPrimitive(hostileText), JsonPrimitive("-1"))
            node is JsonPrimitive && node.booleanOrNull != null -> listOf(JsonPrimitive("true"))
            node is JsonPrimitive && node.doubleOrNull != null ->
                listOf(JsonPrimitive(Long.MAX_VALUE), JsonPrimitive(Long.MIN_VALUE), JsonPrimitive(-0.0), JsonPrimitive("12"))
            else -> emptyList()
        }
        return others + own
    }

    /**
     * Sends every variant of [valid] through [call] (the real client, with a fake transport answering 200 with the
     * variant). Fails, naming the variant, if any call throws instead of answering.
     */
    fun check(name: String, valid: String, call: suspend (MobileApi) -> ApiResult<*>) {
        val all = variants(valid)
        for ((i, body) in all.withIndex()) {
            val api = MobileApi(FakeTransport(ok(body)), ApiHost.production, "0.1.0", delay = {})
            try {
                com.starucation.core.runSuspend { call(api); Unit }
            } catch (e: Throwable) {
                if (e is AssertionError) throw e
                fail("$name: variant $i of ${all.size} threw ${e::class.simpleName}: ${body.take(200)}")
            }
        }
    }
}
