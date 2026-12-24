package com.starucation.app

import com.starucation.app.TextFieldKinds.Kind
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-251: every text field in the app's code is classified, whichever file it is in. Each one is private (a private
 * input, D-140, D-248), a masked step-up code (D-167), or one of the ordinary fields listed here by file, composable and
 * its own label, each with the reason it takes no child's or guardian's personal data; each listed field is found
 * exactly once, so a second ordinary field beside it fails. No composable of the app is named like a text field (a
 * wrapper could drop the private modifier), no text field is imported under another name or taken as a function
 * reference (either would hide it from the scan), and every field call is one of Compose's own. Comments are taken out
 * first (KotlinSource), so a comment is never code.
 */
class TextFieldsClassifiedTest {
    private val main = listOf("androidApp/src/main", "src/main").map(::File).first { it.exists() }

    /** Every Kotlin file of the app, by its path under src/main, with its code (comments taken out). */
    private val sources: Map<String, String> by lazy {
        main.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }
            .associate { it.relativeTo(main).invariantSeparatorsPath to KotlinSource.withoutComments(it.readText()) }
    }

    /** An ordinary text field: its file's name, its composable, its own `label = ...` argument, and why it is ordinary. */
    private data class Ordinary(val file: String, val composable: String, val label: String, val reason: String)

    private val ordinary = listOf(
        Ordinary(
            "Shell.kt", "MoreScreen", "label = { Text(stringResource(R.string.more_search)) }",
            "a filter of the More menu's own entries; nothing typed leaves the screen",
        ),
        Ordinary(
            "Onboarding.kt", "SignInContent", "label = { Text(stringResource(R.string.sign_in_email_label)) }",
            "the account's sign-in email: password managers must fill it (D-248, the control)",
        ),
        Ordinary(
            "Onboarding.kt", "SignInContent", "label = { Text(stringResource(R.string.sign_in_password_label)) }",
            "the sign-in password: password managers must fill it (D-248, the control)",
        ),
        Ordinary(
            "Onboarding.kt", "TwoStepContent",
            "label = { Text(stringResource(if (recovery) R.string.two_step_recovery_label else R.string.two_step_code_label)) }",
            "a one-time two-step or recovery code: autofill may offer it (D-248, the control)",
        ),
        Ordinary(
            "AccountSetup.kt", "SetUpTwoStepContent", "label = { Text(stringResource(R.string.two_step_code_label)) }",
            "the one-time code that confirms two-step set-up",
        ),
        Ordinary(
            "AccountSetup.kt", "PasswordField", "label = { Text(label) }",
            "a password at set-up or a password change: password managers may offer and save it (D-248)",
        ),
        Ordinary(
            "Account.kt", "CodeField", "label = { Text(label) }",
            "the account page's two-step code and its step-up code, masked (D-140, D-167)",
        ),
    )

    /** Compose's own text fields; any other name ending in TextField is a wrapper or a library's. */
    private val composeFields = setOf("OutlinedTextField", "TextField", "BasicTextField", "OutlinedSecureTextField", "SecureTextField")

    private val function = Regex("""\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(""")

    /** The innermost function of [code] whose body holds offset [at]. */
    private fun enclosing(code: String, at: Int): String? = function.findAll(code).mapNotNull { m ->
        val params = KotlinSource.closing(code, m.range.last)
        val body = code.indexOf('{', params)
        if (body < 0 || code.substring(params + 1, body).contains('=')) return@mapNotNull null
        val end = KotlinSource.closing(code, body)
        if (at in body..end) Triple(m.groupValues[1], body, end) else null
    }.maxByOrNull { it.second }?.first

    @Test
    fun everyTextFieldInTheAppIsClassified() {
        val seen = mutableMapOf<Ordinary, MutableList<String>>()
        val unclassified = mutableListOf<String>()
        var fields = 0
        for ((path, code) in sources) {
            val calls = TextFieldKinds.privateCalls(code)
            for (m in TextFieldKinds.anyTextField.findAll(code)) {
                val open = m.range.last
                fields++
                val where = "$path:${TextFieldKinds.line(code, open)}"
                if (TextFieldKinds.kind(code, open, calls) != Kind.OTHER) continue
                val name = path.substringAfterLast('/')
                val composable = enclosing(code, open)
                val args = KotlinSource.arguments(code, open)
                val entry = ordinary.firstOrNull { it.file == name && it.composable == composable && it.label in args }
                if (entry == null) unclassified += "$where (in $composable)" else seen.getOrPut(entry) { mutableListOf() } += where
            }
        }
        assertEquals(emptyList(), unclassified, "text fields that are neither private, a masked step-up code nor a listed ordinary field")
        for (entry in ordinary) {
            assertEquals(1, seen[entry]?.size ?: 0, "the ordinary field $entry is found exactly once: ${seen[entry]}")
        }
        assertTrue(fields > ordinary.size, "the scan reads the app's fields: $fields")
    }

    @Test
    fun noComposableOfTheAppIsNamedLikeATextField() {
        val named = Regex("""\b(?:fun|val|var|class|object|interface)\s+(?:[\w.]+\.)?(\w*TextField)\b""")
        val found = sources.flatMap { (path, code) -> named.findAll(code).map { "$path:${TextFieldKinds.line(code, it.range.first)} ${it.groupValues[1]}" } }
        assertEquals(emptyList(), found, "a wrapper named like a text field could drop the private modifier")
    }

    @Test
    fun noTextFieldIsImportedUnderAnotherNameOrTakenAsAReference() {
        val alias = Regex("""^\s*import\s+[\w.`]*TextField`?\s+as\s+\w+|^\s*import\s+[\w.`]+\s+as\s+\w*TextField\b""", RegexOption.MULTILINE)
        val reference = Regex("""::\s*\w*TextField\b""")
        val found = sources.flatMap { (path, code) ->
            (alias.findAll(code) + reference.findAll(code)).map { "$path:${TextFieldKinds.line(code, it.range.first)} ${it.value.trim()}" }
        }
        assertEquals(emptyList(), found, "a text field under another name is hidden from the scan")
    }

    @Test
    fun everyTextFieldCallIsOneOfComposesOwn() {
        val found = sources.flatMap { (path, code) ->
            TextFieldKinds.anyTextField.findAll(code).filter { it.groupValues[1] !in composeFields }
                .map { "$path:${TextFieldKinds.line(code, it.range.first)} ${it.groupValues[1]}" }
        }
        assertEquals(emptyList(), found, "a field call that is not Compose's own is a wrapper the scan cannot read")
    }

    /**
     * D-248 round 2, S1 (the liaison's M19): the date dialog offers no typed date, as its toggle is off; a picker state
     * that starts in, or is switched to, Material's input mode would bring the typed-date field back without the toggle
     * (`initialDisplayMode = DisplayMode.Input`), and WindowsInheritSecureTest builds its own default state. So no app
     * code names or sets a display mode: every picker starts, and stays, in the calendar.
     */
    @Test
    fun noDatePickerStartsOrSwitchesToTypedInput() {
        // Naming a mode (DisplayMode, an import of it included) or setting one; reading the state's own mode for the
        // dialog's title (Windows.kt) is no change of it.
        val mode = Regex("""\binitialDisplayMode\b|\bDisplayMode\b|\bdisplayMode\s*=(?!=)""")
        val found = sources.flatMap { (path, code) -> mode.findAll(code).map { "$path:${TextFieldKinds.line(code, it.range.first)} ${it.value}" } }
        assertEquals(emptyList(), found, "a date picker's display mode brings the typed-date field back")
        val pickers = sources.values.sumOf { Regex("""\bremember\w*PickerState\s*\(""").findAll(it).count() }
        assertTrue(pickers >= 4, "the scan reads the app's picker states: $pickers")
    }
}
