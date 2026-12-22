package com.starucation.app.screenshots

import android.app.Application
import com.starucation.app.ui.screens.NEW_CLAIM
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.WelcomeContent
import com.starucation.core.capability.Module
import com.starucation.core.model.Role
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app on a tablet (600 dp and wider, D-148): from Android 16 an app always fills a large screen, whatever it asks
 * for, so every screen must lay out sensibly at tablet width. A home, a list and a form, light and dark, in English and
 * Arabic, at a common 10-inch tablet size in portrait; and Welcome, the first screen anyone sees.
 */
abstract class TabletScreenshots(lang: String) : ShotBase(lang) {
    private val home = Tab.Feature(Module.TODAY)
    private val list = Tab.Feature(Module.MESSAGES)
    private val form = Tab.Feature(Module.EXPENSES)

    @Test fun welcome() = shot("tablet_welcome") { WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {}) }
    @Test fun welcomeDark() = shot("tablet_welcome_dark", dark = true) {
        WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {})
    }
    @Test fun home() = demo(Role.GUARDIAN, home, "tablet_today")
    @Test fun homeDark() = demo(Role.GUARDIAN, home, "tablet_today_dark", dark = true)
    @Test fun list() = demo(Role.GUARDIAN, list, "tablet_inbox")
    @Test fun listDark() = demo(Role.GUARDIAN, list, "tablet_inbox_dark", dark = true)
    @Test fun homeText200() = demo(Role.GUARDIAN, home, "tablet_today_text200", fontScale = 2f)
    @Test fun formText200() = demo(Role.TEACHER, form, "tablet_new_claim_text200", fontScale = 2f, focus = NEW_CLAIM)
    @Test fun form() = demo(Role.TEACHER, form, "tablet_new_claim", focus = NEW_CLAIM)
    @Test fun formDark() = demo(Role.TEACHER, form, "tablet_new_claim_dark", dark = true, focus = NEW_CLAIM)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-sw600dp-w800dp-h1280dp-240dpi")
class EnglishTabletScreenshots : TabletScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-sw600dp-w800dp-h1280dp-240dpi")
class ArabicTabletScreenshots : TabletScreenshots("ar")

/** A phone on its side (915 x 412 dp): wider than `ReadableWidth`, so screens are centred there too (D-159). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-420dpi")
class EnglishLandscapeScreenshots : ShotBase("en") {
    @Test fun home() = demo(Role.GUARDIAN, Tab.Feature(Module.TODAY), "landscape_today")
    @Test fun form() = demo(Role.TEACHER, Tab.Feature(Module.EXPENSES), "landscape_new_claim", focus = NEW_CLAIM)
    @Test fun welcome() = shot("landscape_welcome") { WelcomeContent(demoEnabled = true, webOrigin = origin, onSignIn = {}, onDemo = {}) }
}
