package com.starucation.app

/**
 * How a text field call in the app's code is protected (D-248 review T1, D-251), read from code with its comments taken
 * out (KotlinSource): private (inside a PrivateTextInput's content, its own change through that input's guard, its own
 * modifier the private one), a masked step-up code, or neither. Shared by PrivateFieldsSourceTest and
 * TextFieldsClassifiedTest, so both read a field the same way.
 */
internal object TextFieldKinds {
    enum class Kind { PRIVATE, MASKED_STEP_UP, OTHER }

    /** Any call whose name ends in TextField, a space before its parenthesis allowed. */
    val anyTextField = Regex("""\b(\w*TextField)\s*\(""")
    private val privateInput = Regex("""\bPrivateTextInput\s*\(""")

    /** A PrivateTextInput call: its own arguments, and its trailing lambda's opening and closing braces. */
    class PrivateCall(val args: List<String>, val lambda: Int, val end: Int, val header: String)

    fun privateCalls(code: String): List<PrivateCall> = privateInput.findAll(code).map { m ->
        val open = m.range.last
        val close = KotlinSource.closing(code, open)
        val lambda = code.indexOf('{', close)
        check(code.substring(close + 1, lambda).isBlank()) { "PrivateTextInput at $open has its content as a trailing lambda" }
        PrivateCall(KotlinSource.arguments(code, open), lambda, KotlinSource.closing(code, lambda), code.substring(lambda + 1, code.indexOf("->", lambda)).trim())
    }.toList()

    /**
     * `onValueChange = { guard.pass(value, it) }` (a trailing lambda allowed) and nothing else in the handler, so no change
     * goes around the guard (D-248 review: a prefix let `{ guard.pass(..) {}; update(it) }` through).
     */
    private fun onlyPassesThrough(arg: String, guard: String, value: String): Boolean {
        val handler = arg.removePrefix("onValueChange =").trim()
        if (handler == arg || !handler.startsWith("{") || KotlinSource.closing(handler, 0) != handler.length - 1) return false
        val body = handler.substring(1, handler.length - 1).trim()
        if (!body.startsWith("$guard.pass(")) return false
        val call = KotlinSource.closing(body, guard.length + 5)
        // The guard is given the field's own value and the change itself, as they are (re-verifier: `pass("", it)`
        // or `it.also { update(it) }` would go around it).
        if (KotlinSource.arguments(body, guard.length + 5) != listOf(value, "it")) return false
        val rest = body.substring(call + 1).trim()
        return rest.isEmpty() || (rest.startsWith("{") && KotlinSource.closing(rest, 0) == rest.length - 1)
    }

    /** The kind of the text field call whose parenthesis is at [open] in [code], given the code's [calls]. */
    fun kind(code: String, open: Int, calls: List<PrivateCall>): Kind {
        // The field's own arguments only: a modifier in its label, supporting text, placeholder or a wrapping call is
        // not the field's (D-248 review T1).
        val args = KotlinSource.arguments(code, open)
        val call = code.substring(open, KotlinSource.closing(code, open) + 1)
        val around = calls.lastOrNull { open > it.lambda && open < it.end }
        val guarded = when {
            around == null -> false
            // PrivateTextInput(value, onValueChange) { guarded, privateField -> ... }
            around.header == "guarded, privateField" -> "onValueChange = guarded" in args
            // PrivateTextInput(guard) { privateField -> ... }: the field passes each change through that guard.
            around.header == "privateField" && around.args.size == 1 -> {
                val value = args.firstOrNull { it.startsWith("value = ") }?.removePrefix("value = ")
                value != null && args.any { onlyPassesThrough(it, around.args.single(), value) }
            }
            else -> false
        }
        return when {
            guarded && args.any { it.startsWith("modifier = privateField then ") } -> Kind.PRIVATE
            "visualTransformation = PasswordVisualTransformation()" in args && "step_up_code_label" in call -> Kind.MASKED_STEP_UP
            else -> Kind.OTHER
        }
    }

    /** The line (from 1) of offset [at] in [code]. */
    fun line(code: String, at: Int) = code.substring(0, at).count { it == '\n' } + 1
}
