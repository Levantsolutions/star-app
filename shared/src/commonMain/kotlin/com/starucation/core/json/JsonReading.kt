package com.starucation.core.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Strict JSON reading on the element tree.
 *
 * Unknown fields are ignored (the platform may add fields), but every field the
 * app relies on must be present with the right type, or parsing fails with
 * [JsonShapeException]. No reflection and no compiler plugin, so the same code
 * runs on Android, iOS and the plain-JVM test runner.
 */
class JsonShapeException(message: String) : Exception(message)

val StrictJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = false
    allowSpecialFloatingPointValues = false
}

fun parseObject(text: String): JsonObject {
    // The parser recurses per level: an answer nested deeper than any contract answer is refused before it is parsed,
    // so it cannot overflow the stack (F2).
    if (nestedDeeperThan(text, MAX_DEPTH)) throw JsonShapeException("nested too deep")
    val element = try {
        StrictJson.parseToJsonElement(text)
    } catch (ignored: Exception) {
        throw JsonShapeException("not valid JSON")
    }
    return element as? JsonObject ?: throw JsonShapeException("expected an object")
}

/** The deepest nesting any contract answer needs, with a wide margin. */
const val MAX_DEPTH = 64

/** True when [text] opens more than [limit] objects or lists inside each other (outside strings). */
internal fun nestedDeeperThan(text: String, limit: Int): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    for (c in text) {
        when {
            escaped -> escaped = false
            inString && c == '\\' -> escaped = true
            c == '"' -> inString = !inString
            inString -> Unit
            c == '{' || c == '[' -> if (++depth > limit) return true
            c == '}' || c == ']' -> depth--
        }
    }
    return false
}

fun JsonObject.obj(name: String): JsonObject =
    this[name] as? JsonObject ?: throw JsonShapeException("missing object '$name'")

fun JsonObject.objOrNull(name: String): JsonObject? = when (val v = this[name]) {
    null, is JsonNull -> null
    is JsonObject -> v
    else -> throw JsonShapeException("'$name' is not an object")
}

fun JsonObject.arr(name: String): JsonArray =
    this[name] as? JsonArray ?: throw JsonShapeException("missing array '$name'")

fun JsonObject.arrOrEmpty(name: String): JsonArray = when (val v = this[name]) {
    null, is JsonNull -> JsonArray(emptyList())
    is JsonArray -> v
    else -> throw JsonShapeException("'$name' is not an array")
}

private fun JsonObject.prim(name: String): JsonPrimitive? = when (val v = this[name]) {
    null, is JsonNull -> null
    is JsonPrimitive -> v
    else -> throw JsonShapeException("'$name' is not a value")
}

fun JsonObject.str(name: String): String {
    val p = prim(name) ?: throw JsonShapeException("missing string '$name'")
    if (!p.isString) throw JsonShapeException("'$name' is not a string")
    return p.content
}

fun JsonObject.strOrNull(name: String): String? {
    val p = prim(name) ?: return null
    if (!p.isString) throw JsonShapeException("'$name' is not a string")
    return p.content
}

fun JsonObject.int(name: String): Int {
    val p = prim(name) ?: throw JsonShapeException("missing number '$name'")
    if (p.isString) throw JsonShapeException("'$name' is not a number")
    return p.intOrNull ?: throw JsonShapeException("'$name' is not an integer")
}

fun JsonObject.intOrNull(name: String): Int? {
    val p = prim(name) ?: return null
    if (p.isString) throw JsonShapeException("'$name' is not a number")
    return p.intOrNull ?: throw JsonShapeException("'$name' is not an integer")
}

/** A number that may have a fraction (an average or a grade), or null when absent or null. */
fun JsonObject.numberOrNull(name: String): Double? {
    val p = prim(name) ?: return null
    if (p.isString) throw JsonShapeException("'$name' is not a number")
    return p.doubleOrNull?.takeIf { it.isFinite() } ?: throw JsonShapeException("'$name' is not a number")
}

fun JsonObject.long(name: String): Long {
    val p = prim(name) ?: throw JsonShapeException("missing number '$name'")
    if (p.isString) throw JsonShapeException("'$name' is not a number")
    return p.longOrNull ?: throw JsonShapeException("'$name' is not an integer")
}

fun JsonObject.bool(name: String): Boolean {
    val p = prim(name) ?: throw JsonShapeException("missing boolean '$name'")
    if (p.isString) throw JsonShapeException("'$name' is not a boolean")
    return p.booleanOrNull ?: throw JsonShapeException("'$name' is not a boolean")
}

fun JsonObject.boolOrFalse(name: String): Boolean {
    val p = prim(name) ?: return false
    if (p.isString) throw JsonShapeException("'$name' is not a boolean")
    return p.booleanOrNull ?: throw JsonShapeException("'$name' is not a boolean")
}

fun JsonArray.objects(): List<JsonObject> = map {
    it as? JsonObject ?: throw JsonShapeException("array item is not an object")
}

fun JsonArray.strings(): List<String> = map {
    val p = it as? JsonPrimitive ?: throw JsonShapeException("array item is not a string")
    if (!p.isString) throw JsonShapeException("array item is not a string")
    p.content
}

fun JsonElement?.isPresent(): Boolean = this != null && this !is JsonNull

fun JsonArray.ints(): List<Int> = map {
    val p = it as? JsonPrimitive ?: throw JsonShapeException("array item is not a number")
    if (p.isString) throw JsonShapeException("array item is not a number")
    p.intOrNull ?: throw JsonShapeException("array item is not an integer")
}
