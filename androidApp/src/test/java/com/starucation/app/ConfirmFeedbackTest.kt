package com.starucation.app

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.junit4.createComposeRule
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.theme.LocalReduceMotion
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * The confirming tick and vibration follow the person's settings: the vibration only when the app's own vibration
 * switch is on, and the tick (with every other animation) instant when the phone asks for less motion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConfirmFeedbackTest {
    @get:Rule val compose = createComposeRule()

    private class CountingHaptics : HapticFeedback {
        var count = 0
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { count++ }
    }

    private fun vibrationsWith(haptics: Boolean): Int {
        val fake = CountingHaptics()
        var confirm: () -> Unit = {}
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false, haptics = haptics) {
                CompositionLocalProvider(LocalHapticFeedback provides fake) { confirm = rememberConfirmHaptic() }
            }
        }
        compose.runOnIdle { confirm() }
        return fake.count
    }

    @Test fun vibratesWhenTheSwitchIsOn() = assertEquals(1, vibrationsWith(haptics = true))

    @Test fun neverVibratesWhenTheSwitchIsOff() = assertEquals(0, vibrationsWith(haptics = false))

    @Test fun phoneReduceMotionMakesTheTickInstant() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var reduce: Boolean? = null
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { reduce = LocalReduceMotion.current }
        }
        compose.runOnIdle { assertEquals(true, reduce) }
    }
}
