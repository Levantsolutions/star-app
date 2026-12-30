package com.starucation.core.state

import com.starucation.core.api.Refusal
import com.starucation.core.model.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** I8a (D-345): the one mapping Swift reads the screen through, one kind for each screen. */
class ScreenKindTest {
    @Test
    fun eachScreenHasItsOwnKind() {
        val screens = listOf(
            Screen.Starting to ScreenKind.STARTING,
            Screen.Welcome to ScreenKind.WELCOME,
            Screen.SignIn() to ScreenKind.SIGN_IN,
            Screen.TwoStep(attemptsLeft = 3, wrong = false) to ScreenKind.TWO_STEP,
            Screen.ChallengeEnded to ScreenKind.CHALLENGE_ENDED,
            Screen.SetUpTwoStep(key = null, wrong = false, attemptsLeft = 3) to ScreenKind.SET_UP_TWO_STEP,
            Screen.NewPassword(rejected = null) to ScreenKind.NEW_PASSWORD,
            Screen.Refused(Refusal.SCHOOL_CLOSED) to ScreenKind.REFUSED,
            Screen.DemoPicker() to ScreenKind.DEMO_PICKER,
            Screen.Locked(Role.GUARDIAN) to ScreenKind.LOCKED,
            Screen.UpdateRequired to ScreenKind.UPDATE_REQUIRED,
        )
        for ((screen, kind) in screens) assertEquals(kind, screen.kind(), screen.toString())
        // The other three (recovery codes, signed in, the demo): the demo through the model below; all three by the
        // gate test that every Screen maps to its own kind (D345AppModelTest).
        assertEquals(ScreenKind.entries.size, screens.map { it.second }.toSet().size + 3)
    }

    @Test
    fun theDemoPathReadsAsItsKinds() {
        val model = AppModel(FakeServices(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        assertEquals(ScreenKind.WELCOME, model.screen.value.kind())
        model.openDemo()
        assertEquals(ScreenKind.DEMO_PICKER, model.screen.value.kind())
        model.startDemo("river-guardian")
        assertEquals(ScreenKind.DEMO, model.screen.value.kind())
        model.endDemo()
        assertEquals(ScreenKind.WELCOME, model.screen.value.kind())
    }
}
