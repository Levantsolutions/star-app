package com.starucation.app

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A source check over the screens D-140 changed (MASVS-GAP-3, GAP-16), so a field that is later unwrapped or unmasked
 * fails here even where no screen test draws it: every text field on these screens (any `TextField(` kind) is either a
 * private input that hands the guarded change on, or a masked step-up code.
 */
class PrivateFieldsSourceTest {
    private val screens = listOf("androidApp/src/main", "src/main").map(::File).first { it.exists() }
        .resolve("java/com/starucation/app/ui/screens")

    private val anyTextField = Regex("""\b\w*TextField\s*\(""")
    private val privateInput = Regex("""\bPrivateTextInput\s*\(""")

    /** A screen's code with its comments taken out (D-248 review T2: a comment is no code). */
    private fun code(name: String) = KotlinSource.withoutComments(screens.resolve("$name.kt").readText())

    /** A PrivateTextInput call: its own arguments, and its trailing lambda's opening and closing braces. */
    private class PrivateCall(val args: List<String>, val lambda: Int, val end: Int, val header: String)

    private fun privateCalls(code: String): List<PrivateCall> = privateInput.findAll(code).map { m ->
        val open = m.range.last
        val close = KotlinSource.closing(code, open)
        val lambda = code.indexOf('{', close)
        assertTrue(code.substring(close + 1, lambda).isBlank(), "PrivateTextInput at $open has its content as a trailing lambda")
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

    private fun privateOrMasked(name: String, needsPrivate: Boolean) {
        val code = code(name)
        val calls = privateCalls(code)
        val fields = anyTextField.findAll(code).toList()
        assertTrue(fields.isNotEmpty(), "$name has no text field")
        for (m in fields) {
            val open = m.range.last
            val where = "$name.kt:${code.substring(0, open).count { it == '\n' } + 1}"
            // The field's own arguments only: a modifier in its label, supporting text, placeholder or a wrapping call
            // is not the field's (D-248 review T1).
            val args = KotlinSource.arguments(code, open)
            val call = code.substring(open, KotlinSource.closing(code, open) + 1)
            // Private: inside a PrivateTextInput's content, the field's own change goes through that input's guard, and
            // the field's own modifier starts with the private modifier it is given (D-248: no text to autofill).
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
            val isPrivate = guarded && args.any { it.startsWith("modifier = privateField then ") }
            val isMaskedStepUp = "visualTransformation = PasswordVisualTransformation()" in args && "step_up_code_label" in call
            if (!isPrivate && !isMaskedStepUp) fail("$where is a text field that is neither private nor a masked step-up code")
            if (needsPrivate) assertTrue(isPrivate, "$where must be a private input")
        }
    }

    @Test fun slipAnswersAreAlwaysPrivate() = privateOrMasked("SlipQuestions", needsPrivate = true)

    @Test fun inboxFieldsAreAlwaysPrivate() {
        privateOrMasked("Inbox", needsPrivate = true)
        privateOrMasked("InboxCompose", needsPrivate = true)
    }

    @Test fun chatComposerIsAlwaysPrivate() = privateOrMasked("ChatCompose", needsPrivate = true)

    @Test fun noticeNoteIsAlwaysPrivate() = privateOrMasked("NoticeForm", needsPrivate = true)

    /** The safeguarding concern (D-248 review T1: pinned here too, not only by the count below). */
    @Test fun concernIsAlwaysPrivate() = privateOrMasked("Concern", needsPrivate = true)

    /** `LabelledField` (claims, leave reasons, comments, notes, the collector's name) lives here. */
    @Test fun labelledFieldIsAlwaysPrivate() = privateOrMasked("Expenses", needsPrivate = true)

    @Test fun signerNameIsPrivateAndTheFormsStepUpIsMasked() = privateOrMasked("Forms", needsPrivate = false)

    @Test fun stepUpCodesOnFeesClaimsAndLeaveAreMasked() {
        listOf("Fees", "ExpenseClaimPage", "LeavePage").forEach { privateOrMasked(it, needsPrivate = false) }
    }

    /**
     * D-248: every PrivateTextInput on every screen takes the private modifier and the text field inside it carries it
     * as its own modifier (a parameter named `_` would still compile). The ten screen sites are counted, so a new one
     * is checked or this fails.
     */
    @Test fun everyPrivateInputsFieldCarriesThePrivateModifier() {
        val sites = screens.listFiles()!!.filter { it.extension == "kt" }.sortedBy { it.name }.flatMap { file ->
            val code = KotlinSource.withoutComments(file.readText())
            privateCalls(code).map { call ->
                val where = "${file.name}:${code.substring(0, call.lambda).count { it == '\n' } + 1}"
                assertTrue(call.header.endsWith("privateField"), "$where takes the private modifier")
                val field = assertNotNull(anyTextField.find(code.substring(0, call.end), call.lambda), "$where holds a text field")
                assertTrue(
                    KotlinSource.arguments(code, field.range.last).any { it.startsWith("modifier = privateField then ") },
                    "$where's field carries it as its own modifier",
                )
                where
            }
        }
        assertEquals(10, sites.size, "the screens' private inputs: $sites")
    }
}
