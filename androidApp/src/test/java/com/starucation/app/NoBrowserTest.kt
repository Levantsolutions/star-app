package com.starucation.app

import android.app.Activity
import android.app.Application
import com.starucation.app.ui.screens.openInBrowser
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import kotlin.test.assertEquals

/** MASVS-GAP-20 (D-141): with no browser on the phone, opening a page tells the person so instead of closing the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NoBrowserTest {
    @Test
    fun noBrowserShowsAMessageInsteadOfCrashing() {
        val context: Application = RuntimeEnvironment.getApplication()
        // Robolectric then throws ActivityNotFoundException for an intent no installed app answers, as a phone does.
        shadowOf(context).checkActivities(true)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        openInBrowser(activity, "https://school.example/privacy")
        assertEquals(context.getString(R.string.no_browser), ShadowToast.getTextOfLatestToast())
    }
}
