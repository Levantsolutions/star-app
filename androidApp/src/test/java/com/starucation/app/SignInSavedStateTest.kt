package com.starucation.app

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import com.starucation.app.ui.Screen
import com.starucation.app.ui.screens.SignInContent
import com.starucation.app.ui.screens.TwoStepContent
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Saved screen state can be written to disk when the phone stops the app, so the typed password and the two-step
 * code must never reach it. A recording registry stands in for the activity's: whatever the screens would save is
 * read back as text and searched for the secret.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SignInSavedStateTest {
    @get:Rule val compose = createComposeRule()

    private val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })

    private fun savedText(): String = compose.runOnIdle { registry.performSave().toString() }

    @Test
    fun thePasswordNeverReachesSavedState() {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    SignInContent(Screen.SignIn(), "https://example.invalid", onBack = {}, onSignIn = { _, _ -> })
                }
            }
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(EMAIL)
        fields[1].performTextInput(SECRET)
        val saved = savedText()
        // The registry works: the email, which may be kept, is in it.
        assertTrue(EMAIL in saved, "the email should be saved")
        assertFalse(SECRET in saved, "the password must not be saved")
    }

    @Test
    fun theTwoStepCodeNeverReachesSavedState() {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    TwoStepContent(Screen.TwoStep(attemptsLeft = 5, wrong = false), onBack = {}, onSubmit = {})
                }
            }
        }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(CODE)
        assertFalse(CODE in savedText(), "the code must not be saved")
    }

    private companion object {
        const val EMAIL = "parent.one@example.invalid"
        const val SECRET = "Secret-Pass-7319"
        const val CODE = "481920"
    }
}
