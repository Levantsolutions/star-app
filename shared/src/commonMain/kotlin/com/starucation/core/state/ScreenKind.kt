package com.starucation.core.state

/**
 * Which [Screen] the app is on, as a plain enum for Swift (docs/IOS.md 2.2, I8a, D-345): a sealed interface reaches
 * Swift as a class tree that Swift checks with `as?` and no compiler check that every case is handled, so this `when`
 * is the one exhaustive mapping, tested here. It carries no state of the screen, nothing of a session or a person.
 */
enum class ScreenKind {
    STARTING, WELCOME, SIGN_IN, TWO_STEP, CHALLENGE_ENDED, SET_UP_TWO_STEP, RECOVERY_CODES, NEW_PASSWORD, REFUSED,
    SIGNED, DEMO_PICKER, DEMO, LOCKED, UPDATE_REQUIRED,
}

fun Screen.kind(): ScreenKind = when (this) {
    Screen.Starting -> ScreenKind.STARTING
    Screen.Welcome -> ScreenKind.WELCOME
    is Screen.SignIn -> ScreenKind.SIGN_IN
    is Screen.TwoStep -> ScreenKind.TWO_STEP
    Screen.ChallengeEnded -> ScreenKind.CHALLENGE_ENDED
    is Screen.SetUpTwoStep -> ScreenKind.SET_UP_TWO_STEP
    is Screen.RecoveryCodes -> ScreenKind.RECOVERY_CODES
    is Screen.NewPassword -> ScreenKind.NEW_PASSWORD
    is Screen.Refused -> ScreenKind.REFUSED
    is Screen.Signed -> ScreenKind.SIGNED
    is Screen.DemoPicker -> ScreenKind.DEMO_PICKER
    is Screen.Demo -> ScreenKind.DEMO
    is Screen.Locked -> ScreenKind.LOCKED
    Screen.UpdateRequired -> ScreenKind.UPDATE_REQUIRED
}
