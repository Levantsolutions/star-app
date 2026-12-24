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

    private val anyTextField = TextFieldKinds.anyTextField

    /** A screen's code with its comments taken out (D-248 review T2: a comment is no code). */
    private fun code(name: String) = KotlinSource.withoutComments(screens.resolve("$name.kt").readText())

    private fun privateCalls(code: String) = TextFieldKinds.privateCalls(code)

    private fun privateOrMasked(name: String, needsPrivate: Boolean) {
        val code = code(name)
        val calls = privateCalls(code)
        val fields = anyTextField.findAll(code).toList()
        assertTrue(fields.isNotEmpty(), "$name has no text field")
        for (m in fields) {
            val open = m.range.last
            val where = "$name.kt:${TextFieldKinds.line(code, open)}"
            val kind = TextFieldKinds.kind(code, open, calls)
            if (kind == TextFieldKinds.Kind.OTHER) fail("$where is a text field that is neither private nor a masked step-up code")
            if (needsPrivate) assertTrue(kind == TextFieldKinds.Kind.PRIVATE, "$where must be a private input")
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
