package com.starucation.app

/**
 * Reading Kotlin source for the source tests (D-248 review, T2 and T1): comments are not code, so they are taken out
 * before any match; and a call's own arguments are told apart from text nested deeper inside it.
 */
internal object KotlinSource {
    /**
     * [src] with every comment (line, block and KDoc, nested block comments included) replaced by spaces; newlines are
     * kept, so line numbers stay. String and character literals, raw strings included, are left as they are, so a `//`
     * inside a string is no comment.
     */
    fun withoutComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        while (i < src.length) i = copyOrBlank(src, i, out)
        return out.toString()
    }

    /** Copies the token at [at] to [out], a comment as spaces (its newlines kept); gives where the next one starts. */
    private fun copyOrBlank(src: String, at: Int, out: StringBuilder): Int {
        val comment = src.startsWith("//", at) || src.startsWith("/*", at)
        val end = when {
            src.startsWith("//", at) -> src.indexOf('\n', at).let { if (it < 0) src.length else it }
            src.startsWith("/*", at) -> blockCommentEnd(src, at)
            src[at] == '"' -> skipString(src, at).coerceAtMost(src.length)
            src[at] == '\'' -> skipChar(src, at).coerceAtMost(src.length)
            else -> at + 1
        }
        if (comment) for (k in at until end) out.append(if (src[k] == '\n') '\n' else ' ') else out.append(src, at, end)
        return end
    }

    /** Where the block comment opened at [at] ends (nested ones counted), or the source's end if it never does. */
    private fun blockCommentEnd(src: String, at: Int): Int {
        var depth = 0
        var i = at
        while (i < src.length) {
            when {
                src.startsWith("/*", i) -> { depth++; i += 2 }
                src.startsWith("*/", i) -> { depth--; i += 2; if (depth == 0) return i }
                else -> i++
            }
        }
        return src.length
    }

    /**
     * The top-level arguments of the call whose opening parenthesis is at [open] in [code] (comments already taken
     * out), each trimmed: an argument's lambdas and nested calls stay inside it, so text in a label, a placeholder or a
     * wrapping call is never one of the call's own arguments.
     */
    fun arguments(code: String, open: Int): List<String> {
        require(code[open] == '(') { "no call at $open" }
        val args = mutableListOf<String>()
        var start = open + 1
        walk(code, open) { i, depth ->
            if (code[i] == ',' && depth == 1) { args += code.substring(start, i).trim(); start = i + 1 }
        }.also { args += code.substring(start, it).trim() }
        return args.filter { it.isNotEmpty() }
    }

    /** Where the bracket opened at [open] in [code] closes (strings and character literals skipped). */
    fun closing(code: String, open: Int): Int = walk(code, open) { _, _ -> }

    private fun walk(code: String, open: Int, each: (Int, Int) -> Unit): Int {
        require(code[open] in "({[") { "no bracket at $open" }
        var depth = 0
        var i = open
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> { i = skipString(code, i); continue }
                c == '\'' -> { i = skipChar(code, i); continue }
                c == '(' || c == '{' || c == '[' -> depth++
                c == ')' || c == '}' || c == ']' -> { depth--; if (depth == 0) return i }
                else -> each(i, depth)
            }
            i++
        }
        error("the bracket at $open is not closed")
    }

    /** Where the string opened at [at] ends; a template's code (`${...}`, strings in it included) is read through. */
    private fun skipString(code: String, at: Int): Int {
        val raw = code.startsWith("\"\"\"", at)
        var i = at + if (raw) 3 else 1
        while (i < code.length) {
            when {
                raw && code.startsWith("\"\"\"", i) -> return i + 3
                !raw && code[i] == '"' -> return i + 1
                code.startsWith("\${", i) -> i = templateEnd(code, i + 1)
                !raw && code[i] == '\\' -> i += 2
                else -> i++
            }
        }
        return code.length
    }

    /** Past the template code whose brace is at [open]: braces counted, strings and characters in it skipped. */
    private fun templateEnd(code: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < code.length) {
            when (code[i]) {
                '"' -> { i = skipString(code, i); continue }
                '\'' -> { i = skipChar(code, i); continue }
                '{' -> depth++
                '}' -> if (--depth == 0) return i + 1
            }
            i++
        }
        return code.length
    }

    private fun skipChar(code: String, at: Int): Int {
        var i = at + 1
        while (i < code.length && code[i] != '\'') i += if (code[i] == '\\') 2 else 1
        return i + 1
    }
}
