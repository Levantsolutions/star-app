package com.starucation.app

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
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

    private val anyTextField = Regex("""\b\w*TextField\(""")

    private fun lines(name: String) = screens.resolve("$name.kt").readLines()

    private fun privateOrMasked(name: String, needsPrivate: Boolean) {
        val src = lines(name)
        val fields = src.indices.filter { anyTextField.containsMatchIn(src[it]) && !src[it].trimStart().startsWith("//") }
        assertTrue(fields.isNotEmpty(), "$name has no text field")
        for ((k, i) in fields.withIndex()) {
            // Each field's own lines only: up to the next text field, so a neighbour's modifier never counts for it
            // (D-248 review: InboxCompose's subject and body fields are 11 lines apart).
            val end = minOf(src.size, i + 18, fields.getOrElse(k + 1) { src.size })
            val before = src.subList(maxOf(0, i - 4, fields.getOrElse(k - 1) { 0 } + 1), i).joinToString("\n")
            val after = src.subList(i, minOf(end, i + 8)).joinToString("\n")
            // Private: wrapped in PrivateTextInput, the field's own change goes through the guard it is given, and it
            // carries the private modifier it is given (D-248: no text to autofill).
            val field = src.subList(i, end).joinToString("\n")
            val isPrivate = before.contains("PrivateTextInput(") && after.contains("onValueChange = guarded") &&
                field.contains("modifier = privateField then ")
            val isMaskedStepUp = after.contains("step_up_code_label") && after.contains("PasswordVisualTransformation()")
            if (!isPrivate && !isMaskedStepUp) fail("$name.kt:${i + 1} is a text field that is neither private nor a masked step-up code")
            if (needsPrivate) assertTrue(isPrivate, "$name.kt:${i + 1} must be a private input")
        }
    }

    @Test fun slipAnswersAreAlwaysPrivate() = privateOrMasked("SlipQuestions", needsPrivate = true)

    @Test fun inboxFieldsAreAlwaysPrivate() {
        privateOrMasked("Inbox", needsPrivate = true)
        privateOrMasked("InboxCompose", needsPrivate = true)
    }

    @Test fun chatComposerIsAlwaysPrivate() = privateOrMasked("ChatCompose", needsPrivate = true)

    @Test fun noticeNoteIsAlwaysPrivate() = privateOrMasked("NoticeForm", needsPrivate = true)

    /** `LabelledField` (claims, leave reasons, comments, notes, the collector's name) lives here. */
    @Test fun labelledFieldIsAlwaysPrivate() = privateOrMasked("Expenses", needsPrivate = true)

    @Test fun signerNameIsPrivateAndTheFormsStepUpIsMasked() = privateOrMasked("Forms", needsPrivate = false)

    @Test fun stepUpCodesOnFeesClaimsAndLeaveAreMasked() {
        listOf("Fees", "ExpenseClaimPage", "LeavePage").forEach { privateOrMasked(it, needsPrivate = false) }
    }

    /**
     * D-248: every PrivateTextInput on every screen takes the private modifier and its field carries it (a parameter
     * named `_` would still compile). The ten screen sites are counted, so a new one is checked or this fails.
     */
    @Test fun everyPrivateInputsFieldCarriesThePrivateModifier() {
        val sites = screens.listFiles()!!.filter { it.extension == "kt" }.sortedBy { it.name }.flatMap { file ->
            val src = file.readLines()
            val starts = src.indices.filter { "PrivateTextInput(" in src[it] && !src[it].trimStart().startsWith("//") }
            starts.mapIndexed { k, i ->
                // Up to the next private input only, so a neighbour's modifier never counts for this one.
                val block = src.subList(i, minOf(src.size, i + 25, starts.getOrElse(k + 1) { src.size })).joinToString("\n")
                assertTrue(src[i].trimEnd().endsWith("privateField ->"), "${file.name}:${i + 1} takes the private modifier")
                assertTrue("modifier = privateField then " in block, "${file.name}:${i + 1}'s field carries it")
                "${file.name}:${i + 1}"
            }
        }
        assertEquals(10, sites.size, "the screens' private inputs: $sites")
    }
}
