package com.starucation.app

import org.junit.Test
import java.io.File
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
        for (i in fields) {
            val before = src.subList(maxOf(0, i - 4), i).joinToString("\n")
            val after = src.subList(i, minOf(src.size, i + 8)).joinToString("\n")
            // Private: wrapped in PrivateTextInput, the field's own change goes through the guard it is given, and it
            // carries the private modifier it is given (D-248: no text to autofill).
            val field = src.subList(i, minOf(src.size, i + 18)).joinToString("\n")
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
}
