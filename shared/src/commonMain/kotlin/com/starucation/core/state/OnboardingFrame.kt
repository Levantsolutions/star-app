package com.starucation.core.state

import com.starucation.core.api.Refusal

/**
 * The onboarding page a platform draws (I8b2a, D-354): the pages that send nothing. Sign-in, two-step, set-up,
 * recovery codes and the new password come with I8b2b, after the sign-in switch (I8b1a).
 */
enum class OnboardingPage { WELCOME, CHALLENGE_ENDED, REFUSED, UPDATE_REQUIRED }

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
    val backToSignIn: Boolean,
    val backToWelcome: Boolean,
)

/**
 * The frame of [screen], or null when it is not one of [OnboardingPage]'s pages. [demoEnabled] and [appVersion] are the
 * model's and the app's own.
 */
fun onboardingFrame(screen: Screen, demoEnabled: Boolean, appVersion: String): OnboardingFrame? = when (screen) {
    Screen.Welcome -> OnboardingFrame(
        OnboardingPage.WELCOME, Words("welcome_title"), Words("welcome_body"), offersDemo = demoEnabled,
        version = Words("app_version", listOf(leftToRight(appVersion))), backToSignIn = false, backToWelcome = false,
    )
    Screen.ChallengeEnded -> OnboardingFrame(
        OnboardingPage.CHALLENGE_ENDED, Words("two_step_title"), Words("two_step_ended"), offersDemo = false,
        version = null, backToSignIn = true, backToWelcome = true,
    )
    is Screen.Refused -> {
        val (title, body) = refusalWords(screen.refusal)
        OnboardingFrame(
            OnboardingPage.REFUSED, Words(title), Words(body), offersDemo = false, version = null,
            backToSignIn = screen.refusal == Refusal.TWO_STEP_SETUP_REQUIRED || screen.refusal == Refusal.PASSWORD_CHANGE_REQUIRED,
            backToWelcome = true,
        )
    }
    Screen.UpdateRequired -> OnboardingFrame(
        OnboardingPage.UPDATE_REQUIRED, Words("update_required_title"), Words("update_required_body"), offersDemo = false,
        version = null, backToSignIn = false, backToWelcome = false,
    )
    else -> null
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
