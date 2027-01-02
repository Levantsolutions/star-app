package com.starucation.core.state

import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.auth.SignInFlow

/**
 * The onboarding page a platform draws: the pages that send nothing (I8b2a, D-354), Sign in (D-355), the two-step page
 * (D-356), and set-up, recovery codes and the new password (D-357).
 */
enum class OnboardingPage {
    WELCOME, CHALLENGE_ENDED, REFUSED, UPDATE_REQUIRED, SIGN_IN, TWO_STEP, SET_UP_TWO_STEP, RECOVERY_CODES, NEW_PASSWORD,
}

/**
 * Sign in's notices, in Android's order (SignInContent, Onboarding.kt): "sign in again" above the fields, then each
 * error below them (the wrong details, the platform's refusal to check them, a problem's kind); and whether a request
 * runs, so the button waits.
 */
class SignInParts(val againNotice: Words?, val errors: List<Words>, val busy: Boolean)

/**
 * The two-step page's parts (D-356; Android's TwoStepContent, Onboarding.kt): the wrong code's notice with the attempts
 * left (a count, shown by the platform's one count helper), a problem's kind, and whether a request runs.
 */
class TwoStepParts(val wrongCode: Words?, val problem: Words?, val busy: Boolean)

/**
 * Turning on two-step sign-in (D-357; Android's SetUpTwoStepContent, AccountSetup.kt): the set-up key once shown, in
 * groups of four for typing into an authenticator app (Android's groupKey), the wrong code's count, a problem's kind,
 * and whether a request runs. The key is a secret: never logged, so this prints no key.
 */
class SetupParts(val groupedKey: String?, val wrongCode: Words?, val problem: Words?, val busy: Boolean) {
    override fun toString(): String = "SetupParts(key=${if (groupedKey == null) "none" else "<redacted>"})"
}

/**
 * The recovery codes, shown once (D-357; RecoveryCodesContent): the codes, and whether sign-in starts again after.
 * Secrets: never logged, so this prints only their number.
 */
class CodesParts(val codes: List<String>, val signInAgain: Boolean) {
    override fun toString(): String = "CodesParts(${codes.size})"
}

/** A new password for a temporary one (D-357; NewPasswordContent): the rule it broke, a problem's kind, and busy. */
class PasswordParts(val rejected: Words?, val problem: Words?, val busy: Boolean)

/**
 * The page's way back (detekt's LongParameterList, D-356): whether it offers "Back to sign in" and Back to Welcome.
 * The frame reads them as [OnboardingFrame.backToSignIn] and [OnboardingFrame.backToWelcome], as before.
 */
class OnboardingBack(val toSignIn: Boolean, val toWelcome: Boolean)

/**
 * Each page's own parts, each on its page alone (detekt's LongParameterList, D-357): Sign in's (D-355), the two-step
 * page's (D-356), and set-up's, the codes' and the new password's (D-357). The frame reads them as
 * [OnboardingFrame.signInParts] and the rest, as before.
 */
class OnboardingParts(
    val signIn: SignInParts? = null,
    val twoStep: TwoStepParts? = null,
    val setup: SetupParts? = null,
    val codes: CodesParts? = null,
    val password: PasswordParts? = null,
)

/**
 * What one onboarding page shows, in Android's words and order (Onboarding.kt): its title, its body (a notice on the
 * challenge-ended page), whether the demo is offered (Welcome), the app's version (Welcome), and whether it offers
 * "Back to sign in" (the challenge-ended page, and the two refusals a person can act on) and Back to Welcome. Each
 * action only changes the screen; none sends anything.
 */
class OnboardingFrame(
    val page: OnboardingPage,
    val pageTitle: Words,
    val pageBody: Words,
    val offersDemo: Boolean,
    /** "Version %1$s", the version set left to right; null on every page but Welcome. */
    val version: Words?,
    /** "Back to sign in" and Back to Welcome, read through [backToSignIn] and [backToWelcome]. */
    val back: OnboardingBack,
    /** The page's own parts, each on its page alone, read through [signInParts] and the rest. */
    val parts: OnboardingParts = OnboardingParts(),
    /** Back starts again at Sign in (the two-step, set-up and new password pages, as Android's `startAgain`). */
    val backStartsAgain: Boolean = false,
    /**
     * Whether Welcome offers Sign in (D-356): only while the platform may send requests, so a button that can only
     * fail is never shown.
     */
    val offersSignIn: Boolean = false,
) {
    val backToSignIn: Boolean get() = back.toSignIn
    val backToWelcome: Boolean get() = back.toWelcome

    /** Sign in's own parts (D-355), on that page alone. */
    val signInParts: SignInParts? get() = parts.signIn

    /** The two-step page's own parts (D-356), on that page alone. */
    val twoStepParts: TwoStepParts? get() = parts.twoStep

    /** D-357's pages' own parts, each on its page alone. */
    val setupParts: SetupParts? get() = parts.setup
    val codesParts: CodesParts? get() = parts.codes
    val passwordParts: PasswordParts? get() = parts.password
}

/**
 * The frame of [screen], or null when it is not one of [OnboardingPage]'s pages. [demoEnabled] and [appVersion] are the
 * model's and the app's own.
 */
fun onboardingFrame(
    screen: Screen, demoEnabled: Boolean, appVersion: String, signInOffered: Boolean = false,
): OnboardingFrame? = when (screen) {
    Screen.Welcome -> OnboardingFrame(
        OnboardingPage.WELCOME, Words("welcome_title"), Words("welcome_body"), offersDemo = demoEnabled,
        version = Words("app_version", listOf(leftToRight(appVersion))), back = OnboardingBack(toSignIn = false, toWelcome = false),
        offersSignIn = signInOffered,
    )
    Screen.ChallengeEnded -> OnboardingFrame(
        OnboardingPage.CHALLENGE_ENDED, Words("two_step_title"), Words("two_step_ended"), offersDemo = false,
        version = null, back = OnboardingBack(toSignIn = true, toWelcome = true),
    )
    is Screen.Refused -> {
        val (title, body) = refusalWords(screen.refusal)
        OnboardingFrame(
            OnboardingPage.REFUSED, Words(title), Words(body), offersDemo = false, version = null,
            back = OnboardingBack(
                toSignIn = screen.refusal == Refusal.TWO_STEP_SETUP_REQUIRED || screen.refusal == Refusal.PASSWORD_CHANGE_REQUIRED,
                toWelcome = true,
            ),
        )
    }
    is Screen.SignIn -> OnboardingFrame(
        OnboardingPage.SIGN_IN, Words(if (screen.again) "sign_in_again_title" else "sign_in_title"), Words(""),
        offersDemo = false, version = null, back = OnboardingBack(toSignIn = false, toWelcome = true),
        parts = OnboardingParts(
            signIn = SignInParts(
                againNotice = if (screen.again) Words("sign_in_again_body") else null,
                errors = listOfNotNull(
                    if (screen.wrong) Words("sign_in_wrong") else null,
                    if (screen.checkDetails) Words("sign_in_check_details") else null,
                    screen.problem?.let { problemWords(it) },
                ),
                busy = screen.busy,
            ),
        ),
    )
    is Screen.TwoStep -> OnboardingFrame(
        // Back starts again at Sign in (Android's TwoStepContent onBack = startAgain), drawn by the page's own Back
        OnboardingPage.TWO_STEP, Words("two_step_title"), Words("two_step_body"), offersDemo = false, version = null,
        back = OnboardingBack(toSignIn = false, toWelcome = false), backStartsAgain = true,
        parts = OnboardingParts(
            twoStep = TwoStepParts(
                wrongCode = if (screen.wrong) Words("two_step_wrong", count = screen.attemptsLeft) else null,
                problem = screen.problem?.let { problemWords(it) },
                busy = screen.busy,
            ),
        ),
    )
    is Screen.SetUpTwoStep -> OnboardingFrame(
        OnboardingPage.SET_UP_TWO_STEP, Words("setup_two_step_title"), Words("setup_two_step_body"), offersDemo = false,
        version = null, back = OnboardingBack(toSignIn = false, toWelcome = false), backStartsAgain = true,
        parts = OnboardingParts(
            setup = SetupParts(
                groupedKey = screen.key?.let { groupedKey(it.manualKey) },
                wrongCode = if (screen.wrong) Words("two_step_wrong", count = screen.attemptsLeft) else null,
                problem = screen.problem?.let { problemWords(it) },
                busy = screen.busy,
            ),
        ),
    )
    is Screen.RecoveryCodes -> OnboardingFrame(
        OnboardingPage.RECOVERY_CODES, Words("recovery_codes_title"), Words("recovery_codes_body"), offersDemo = false,
        version = null, back = OnboardingBack(toSignIn = false, toWelcome = false),
        parts = OnboardingParts(
            codes = CodesParts(screen.codes, signInAgain = screen.then == SignInFlow.AfterCodes.SIGN_IN_AGAIN),
        ),
    )
    is Screen.NewPassword -> OnboardingFrame(
        OnboardingPage.NEW_PASSWORD, Words("new_password_title"), Words("new_password_body"), offersDemo = false,
        version = null, back = OnboardingBack(toSignIn = false, toWelcome = false), backStartsAgain = true,
        parts = OnboardingParts(
            password = PasswordParts(
                rejected = screen.rejected?.let { Words(passwordRuleKey(it)) },
                problem = screen.problem?.let { problemWords(it) },
                busy = screen.busy,
            ),
        ),
    )
    Screen.UpdateRequired -> OnboardingFrame(
        OnboardingPage.UPDATE_REQUIRED, Words("update_required_title"), Words("update_required_body"), offersDemo = false,
        version = null, back = OnboardingBack(toSignIn = false, toWelcome = false),
    )
    else -> null
}

/**
 * Whether a sign-in field is within Android's cap (D-356, the liaison's ruling: the email or sign-in ID at 254, the
 * password at 256, a two-step code at 64; Onboarding.kt's `take`), counted as Android counts, so a platform whose
 * fields do not stop the typing holds its button instead, and never sends text the person did not type.
 */
fun withinCap(typed: String, most: Int): Boolean = typed.length <= most

/**
 * Whether a set-up code is ready to confirm (D-357; Android's SetUpTwoStepContent: the field takes digits alone, at most
 * eight, and Turn on waits for six).
 */
fun setupCodeReady(typed: String): Boolean = typed.length in SETUP_CODE_SHORTEST..SETUP_CODE_LONGEST && typed.all(Char::isDigit)

private const val SETUP_CODE_SHORTEST = 6
private const val SETUP_CODE_LONGEST = 8

/**
 * Whether a field holds more than blanks (R2's L1 on #297): Android's `isNotBlank()`, so a line break, a tab or any
 * Unicode space alone leaves a sign-in button not ready, exactly as Android's.
 */
fun filledIn(typed: String): Boolean = typed.isNotBlank()

/** The backstop at send (D-356): never more than the cap, though the button is ready only [withinCap]. */
fun typedUpTo(typed: String, most: Int): String = typed.take(most)

/** Android's groupKey (AccountSetup.kt): the key in groups of four, whitespace dropped, for an authenticator app. */
fun groupedKey(key: String): String = key.filterNot(Char::isWhitespace).chunked(4).joinToString(" ")

/** Android's passwordRuleText (AccountSetup.kt): the rule a new password broke. */
fun passwordRuleKey(rule: PasswordRule): String = when (rule) {
    PasswordRule.WEAK -> "password_rejected_weak"
    PasswordRule.PERSONAL -> "password_rejected_personal"
}

/** Android's RefusalContent (Onboarding.kt): one title and body per refusal code of contract v1. */
fun refusalWords(refusal: Refusal): Pair<String, String> = when (refusal) {
    Refusal.PLATFORM_ACCOUNT -> "refusal_platform_title" to "refusal_platform_body"
    Refusal.STUDENT_WEB_ONLY -> "refusal_student_title" to "refusal_student_body"
    Refusal.SCHOOL_CLOSED -> "refusal_closed_title" to "refusal_closed_body"
    Refusal.TWO_STEP_SETUP_REQUIRED -> "refusal_two_step_title" to "refusal_two_step_body"
    Refusal.PASSWORD_CHANGE_REQUIRED -> "refusal_password_title" to "refusal_password_body"
    Refusal.UNKNOWN -> "refusal_unknown_title" to "refusal_unknown_body"
}
