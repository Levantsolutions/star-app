package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.auth.SignInFlow
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoSource
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionEnd

/**
 * Every place the app can be, outside the signed-in shell's own tabs. There is no school
 * discovery: the host is fixed by the build, and no school name or list shows before sign-in.
 */
sealed interface Screen {
    data object Welcome : Screen
    data class SignIn(
        val wrong: Boolean = false, val busy: Boolean = false, val problem: ApiError? = null, val again: Boolean = false,
        /** The platform refused the request itself: check the email or sign-in ID (never the server's words). */
        val checkDetails: Boolean = false,
    ) : Screen
    data class TwoStep(val attemptsLeft: Int, val wrong: Boolean, val busy: Boolean = false, val problem: ApiError? = null) : Screen
    data object ChallengeEnded : Screen
    /** Step 1.7: turn on two-step sign-in in the app. [key] is a secret: the screen is a secure window. */
    data class SetUpTwoStep(
        val key: SignInFlow.SetupKey?, val wrong: Boolean, val attemptsLeft: Int, val busy: Boolean = false, val problem: ApiError? = null,
    ) : Screen
    /** Recovery codes, shown once in a secure window. */
    data class RecoveryCodes(val codes: List<String>, val then: SignInFlow.AfterCodes) : Screen {
        override fun toString(): String = "RecoveryCodes(${codes.size})"
    }
    /** Step 1.7: replace a temporary password. */
    data class NewPassword(val rejected: PasswordRule?, val busy: Boolean = false, val problem: ApiError? = null) : Screen
    data class Refused(val refusal: Refusal) : Screen
    data class Signed(
        val session: SchoolSession,
        val source: SchoolDataSource,
        /** This account's open card checkouts, kept across the app being closed (D-113). */
        val checkouts: CheckoutMemory = CheckoutMemory.None,
    ) : Screen {
        override fun toString() = "Signed(role=${session.me.role})"
    }
    /** The demo picker: the school list, or the role step for [schoolId], which shows in that school's language. */
    data class DemoPicker(val schoolId: String? = null) : Screen
    data class Demo(val personaId: String, val source: DemoSource) : Screen
    /**
     * The app is locked and its session sealed under the app lock's key (MASVS-GAP-7, D-142): nothing of the session is
     * in memory, only the role for the lock screen's look. The unlock opens the key and the session is read again.
     */
    data class Locked(val role: Role?) : Screen

    /** The platform (426) or the verified app config says this version is too old. */
    data object UpdateRequired : Screen

    /**
     * The first moments of a start, while a saved session is read and decrypted off the main thread (PERF-2). Shows
     * nothing of any account; the app lock is decided before the session it opens is first drawn.
     */
    data object Starting : Screen
}

/** The demo school this screen belongs to: the picker's chosen school, or the school of the demo role in use. */
fun Screen.demoSchool(data: DemoDataset): String? = when (this) {
    is Screen.DemoPicker -> schoolId
    is Screen.Demo -> data.personas.firstOrNull { it.id == personaId }?.schoolId
    else -> null
}

/** Where a window goes whose session ended so (D-230): sign in again, Welcome, or the refusal's screen. */
fun SessionEnd.nextScreen(): Screen = when (cause) {
    SessionEnd.Cause.ENDED -> Screen.SignIn(again = true)
    SessionEnd.Cause.SIGNED_OUT -> Screen.Welcome
    SessionEnd.Cause.REFUSED -> refusal?.let { Screen.Refused(it) } ?: Screen.SignIn(again = true)
}
