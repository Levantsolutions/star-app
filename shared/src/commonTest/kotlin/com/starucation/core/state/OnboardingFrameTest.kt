package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.api.PasswordRule
import com.starucation.core.auth.SignInFlow
import com.starucation.core.api.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I8b2a (D-354): the onboarding pages that send nothing, in Android's words. */
class OnboardingFrameTest {
    @Test
    fun welcomeOffersTheDemoOnlyWhenItIsOnAndShowsTheVersion() {
        val shown = assertNotNull(onboardingFrame(Screen.Welcome, demoEnabled = true, appVersion = "1.2.3"))
        assertEquals(OnboardingPage.WELCOME, shown.page)
        assertEquals("welcome_title", shown.pageTitle.stringName)
        assertEquals("welcome_body", shown.pageBody.stringName)
        assertTrue(shown.offersDemo)
        val version = assertNotNull(shown.version)
        assertEquals("app_version", version.stringName)
        assertEquals(listOf("\u20661.2.3\u2069"), version.args)
        assertFalse(shown.backToSignIn)
        assertFalse(shown.backToWelcome)
        assertFalse(assertNotNull(onboardingFrame(Screen.Welcome, demoEnabled = false, appVersion = "1.2.3")).offersDemo)
    }

    @Test
    fun eachRefusalHasItsOwnWordsAndOnlyTwoOfferSignInAgain() {
        val titles = Refusal.entries.map { refusal ->
            val frame = assertNotNull(onboardingFrame(Screen.Refused(refusal), demoEnabled = true, appVersion = "1"))
            assertEquals(OnboardingPage.REFUSED, frame.page)
            assertEquals(refusalWords(refusal).first, frame.pageTitle.stringName)
            assertEquals(refusalWords(refusal).second, frame.pageBody.stringName)
            assertTrue(frame.backToWelcome)
            assertFalse(frame.offersDemo)
            assertNull(frame.version)
            assertEquals(refusal == Refusal.TWO_STEP_SETUP_REQUIRED || refusal == Refusal.PASSWORD_CHANGE_REQUIRED,
                frame.backToSignIn, refusal.name)
            frame.pageTitle.stringName
        }
        assertEquals(Refusal.entries.size, titles.toSet().size)
        assertEquals("refusal_unknown_title" to "refusal_unknown_body", refusalWords(Refusal.UNKNOWN))
    }

    @Test
    fun theChallengeEndedAndUpdatePages() {
        val ended = assertNotNull(onboardingFrame(Screen.ChallengeEnded, demoEnabled = true, appVersion = "1"))
        assertEquals("two_step_title", ended.pageTitle.stringName)
        assertEquals("two_step_ended", ended.pageBody.stringName)
        assertTrue(ended.backToSignIn)
        assertTrue(ended.backToWelcome)
        val update = assertNotNull(onboardingFrame(Screen.UpdateRequired, demoEnabled = true, appVersion = "1"))
        assertEquals("update_required_title", update.pageTitle.stringName)
        assertEquals("update_required_body", update.pageBody.stringName)
        assertFalse(update.backToSignIn)
        assertFalse(update.backToWelcome)
    }

    @Test
    fun theScreensThatSendHaveNoPageYet() {
        for (screen in listOf(Screen.Starting, Screen.DemoPicker())) {
            assertNull(onboardingFrame(screen, demoEnabled = true, appVersion = "1"), screen.toString())
        }
    }

    @Test
    fun signInShowsItsNoticesInAndroidsOrderAndNoBody() {
        val plain = assertNotNull(onboardingFrame(Screen.SignIn(), demoEnabled = true, appVersion = "1"))
        assertEquals(OnboardingPage.SIGN_IN, plain.page)
        assertEquals("sign_in_title", plain.pageTitle.stringName)
        assertEquals("", plain.pageBody.stringName)
        assertTrue(plain.backToWelcome)
        assertFalse(plain.backToSignIn)
        assertFalse(plain.offersDemo)
        val parts = assertNotNull(plain.signInParts)
        assertNull(parts.againNotice)
        assertTrue(parts.errors.isEmpty())
        assertFalse(parts.busy)
        val again = assertNotNull(assertNotNull(onboardingFrame(Screen.SignIn(again = true), true, "1")).signInParts)
        assertEquals("sign_in_again_body", assertNotNull(again.againNotice).stringName)
        assertEquals("sign_in_again_title", assertNotNull(onboardingFrame(Screen.SignIn(again = true), true, "1")).pageTitle.stringName)
        val all = assertNotNull(assertNotNull(onboardingFrame(
            Screen.SignIn(wrong = true, busy = true, problem = ApiError.Offline, checkDetails = true), true, "1")).signInParts)
        assertEquals(listOf("sign_in_wrong", "sign_in_check_details", "problem_offline"), all.errors.map { it.stringName })
        assertTrue(all.busy)
    }

    @Test
    fun noOtherPageHasSignInParts() {
        for (screen in listOf(Screen.Welcome, Screen.ChallengeEnded, Screen.UpdateRequired, Screen.Refused(Refusal.UNKNOWN))) {
            assertNull(assertNotNull(onboardingFrame(screen, true, "1")).signInParts, screen.toString())
        }
    }

    @Test
    fun welcomeOffersSignInOnlyWhenTheCallerSaysSo() {
        assertFalse(assertNotNull(onboardingFrame(Screen.Welcome, true, "1")).offersSignIn)
        assertTrue(assertNotNull(onboardingFrame(Screen.Welcome, true, "1", signInOffered = true)).offersSignIn)
        for (screen in listOf(Screen.SignIn(), Screen.ChallengeEnded, Screen.UpdateRequired, Screen.TwoStep(3, wrong = false))) {
            assertFalse(assertNotNull(onboardingFrame(screen, true, "1", signInOffered = true)).offersSignIn, screen.toString())
        }
    }

    @Test
    fun theTwoStepPageCountsTheAttemptsLeftAndNamesAProblem() {
        val plain = assertNotNull(onboardingFrame(Screen.TwoStep(3, wrong = false), true, "1"))
        assertEquals(OnboardingPage.TWO_STEP, plain.page)
        assertEquals("two_step_title", plain.pageTitle.stringName)
        assertEquals("two_step_body", plain.pageBody.stringName)
        assertFalse(plain.backToWelcome)
        assertFalse(plain.backToSignIn)
        val parts = assertNotNull(plain.twoStepParts)
        assertNull(parts.wrongCode)
        assertNull(parts.problem)
        assertFalse(parts.busy)
        val wrong = assertNotNull(assertNotNull(onboardingFrame(
            Screen.TwoStep(2, wrong = true, busy = true, problem = ApiError.Offline), true, "1")).twoStepParts)
        assertEquals("two_step_wrong", assertNotNull(wrong.wrongCode).stringName)
        assertEquals(2, wrong.wrongCode?.count)
        assertEquals("problem_offline", assertNotNull(wrong.problem).stringName)
        assertTrue(wrong.busy)
        assertNull(assertNotNull(onboardingFrame(Screen.SignIn(), true, "1")).twoStepParts)
    }

    @Test
    fun eachCapHoldsAtItsLengthAndRefusesOneMore() {
        for (most in listOf(254, 256, 64)) {
            assertTrue(withinCap("a".repeat(most), most), "at $most")
            assertFalse(withinCap("a".repeat(most + 1), most), "over $most")
            assertEquals(most, typedUpTo("a".repeat(most + 5), most).length)
            assertEquals("abc", typedUpTo("abc", most))
        }
        assertTrue(withinCap("", 64))
        // counted as Android counts: a character outside the basic plane is two
        assertFalse(withinCap("\uD83D\uDE00", 1))
    }

    @Test
    fun setUpShowsTheKeyInFoursAndNeverPrintsIt() {
        val before = assertNotNull(onboardingFrame(Screen.SetUpTwoStep(null, wrong = false, attemptsLeft = 3), true, "1"))
        assertEquals(OnboardingPage.SET_UP_TWO_STEP, before.page)
        assertEquals("setup_two_step_title", before.pageTitle.stringName)
        assertTrue(before.backStartsAgain)
        assertNull(assertNotNull(before.setupParts).groupedKey)
        val key = SignInFlow.SetupKey("abcd efghijklmnop", "otpauth://totp/x")
        val shown = assertNotNull(assertNotNull(onboardingFrame(
            Screen.SetUpTwoStep(key, wrong = true, attemptsLeft = 2, busy = true, problem = ApiError.Offline), true, "1")).setupParts)
        assertEquals("abcd efgh ijkl mnop", shown.groupedKey)
        assertEquals(2, shown.wrongCode?.count)
        assertEquals("problem_offline", shown.problem?.stringName)
        assertTrue(shown.busy)
        assertFalse(shown.toString().contains("abcd"))
        assertEquals("ABCD EFGH IJ", groupedKey(" ABCDEF GHIJ "))
    }

    @Test
    fun theCodesShowOnceWithNoBackAndPrintOnlyTheirNumber() {
        val frame = assertNotNull(onboardingFrame(
            Screen.RecoveryCodes(listOf("1111-2222", "3333-4444"), SignInFlow.AfterCodes.SIGN_IN_AGAIN), true, "1"))
        assertEquals(OnboardingPage.RECOVERY_CODES, frame.page)
        assertFalse(frame.backStartsAgain)
        assertFalse(frame.backToWelcome)
        val parts = assertNotNull(frame.codesParts)
        assertEquals(listOf("1111-2222", "3333-4444"), parts.codes)
        assertTrue(parts.signInAgain)
        assertEquals("CodesParts(2)", parts.toString())
        assertFalse(assertNotNull(assertNotNull(onboardingFrame(
            Screen.RecoveryCodes(listOf("x"), SignInFlow.AfterCodes.SIGNED_IN), true, "1")).codesParts).signInAgain)
    }

    @Test
    fun theNewPasswordNamesTheRuleItBroke() {
        val plain = assertNotNull(assertNotNull(onboardingFrame(Screen.NewPassword(rejected = null), true, "1")).passwordParts)
        assertNull(plain.rejected)
        assertEquals("password_rejected_weak", passwordRuleKey(PasswordRule.WEAK))
        val weak = assertNotNull(assertNotNull(onboardingFrame(
            Screen.NewPassword(rejected = PasswordRule.PERSONAL, busy = true), true, "1")).passwordParts)
        assertEquals("password_rejected_personal", weak.rejected?.stringName)
        assertTrue(weak.busy)
        assertTrue(assertNotNull(onboardingFrame(Screen.NewPassword(rejected = null), true, "1")).backStartsAgain)
    }

    @Test
    fun aSetUpCodeIsSixToEightDigits() {
        assertFalse(setupCodeReady("12345"))
        assertTrue(setupCodeReady("123456"))
        assertTrue(setupCodeReady("12345678"))
        assertFalse(setupCodeReady("123456789"))
        assertFalse(setupCodeReady("12345a"))
        assertFalse(setupCodeReady(""))
    }

    @Test
    fun aFieldOfBlanksIsNotFilledIn() {
        for (blank in listOf("", " ", "\n", "\t", " \n\t ", "\u00A0", "\u2003")) {
            assertFalse(filledIn(blank), blank)
        }
        assertTrue(filledIn(" a "))
        assertTrue(filledIn("\na"))
    }
}
