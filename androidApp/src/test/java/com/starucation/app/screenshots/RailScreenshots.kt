package com.starucation.app.screenshots

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.starucation.app.R
import com.starucation.app.ui.screens.NEW_CLAIM
import com.starucation.app.ui.screens.Tab
import com.starucation.core.capability.Module
import com.starucation.core.model.Role
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A window wider than tall gets the navigation rail at the side instead of the bottom bar (D-164): a phone on its side
 * and a tablet held across, light and dark, English and Arabic (the rail on the right), and 200% text on the phone.
 */
abstract class RailScreenshots(lang: String, private val device: String) : ShotBase(lang) {
    private val home = Tab.Feature(Module.TODAY)

    @Test fun today() = demo(Role.GUARDIAN, home, "rail_${device}_today")
    @Test fun todayDark() = demo(Role.GUARDIAN, home, "rail_${device}_today_dark", dark = true)
    @Test fun form() = demo(Role.TEACHER, Tab.Feature(Module.EXPENSES), "rail_${device}_new_claim", focus = NEW_CLAIM)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-420dpi")
class EnglishPhoneRailScreenshots : RailScreenshots("en", "phone") {
    @Test fun todayText200() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "rail_phone_today_text200", fontScale = 2f)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-420dpi")
class ArabicPhoneRailScreenshots : RailScreenshots("ar", "phone") {
    /** The shortest case: the rail's last item sits below the edge, and scrolling the rail reaches it and opens More. */
    @Test fun moreIsReachable() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "rail_phone_more_reached") {
        val more = context().getString(R.string.nav_more)
        compose.onNode(hasText(more) and hasClickAction()).performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNode(hasText(more) and hasClickAction()).assertIsSelected()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w1280dp-h800dp-land-240dpi")
class EnglishTabletRailScreenshots : RailScreenshots("en", "tablet")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w1280dp-h800dp-land-240dpi")
class ArabicTabletRailScreenshots : RailScreenshots("ar", "tablet")
