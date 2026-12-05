package com.starucation.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The path the profile records: start the app to Welcome, then the demo as a guardian of the River school, scroll
 * home and open a tile. Demo data only: no account, no network data, nothing personal. If a step's words are not on
 * screen (another language, a changed screen), the path stops there and the start-up part is still recorded.
 */
@RunWith(AndroidJUnit4::class)
class StartupProfile {
    @get:Rule
    val rule = BaselineProfileRule()

    private val app = InstrumentationRegistry.getArguments().getString("targetAppId") ?: "com.starucation.app"

    @Test
    fun generate() = rule.collect(packageName = app, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        familyPath(device)
    }

    private fun familyPath(device: UiDevice) {
        for (words in listOf("Explore a demo school", "Starucation River School", "Guardian")) {
            if (!device.wait(Until.hasObject(By.text(words)), WAIT_MS)) return
            device.findObject(By.text(words))?.click()
        }
        device.waitForIdle()
        device.findObject(By.scrollable(true))?.let { list ->
            list.setGestureMargin(device.displayWidth / GESTURE_MARGIN_PARTS)
            list.fling(Direction.DOWN)
            device.waitForIdle()
            list.fling(Direction.UP)
            device.waitForIdle()
        }
        if (device.wait(Until.hasObject(By.text("Homework")), WAIT_MS)) {
            device.findObject(By.text("Homework"))?.click()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
    }

    private companion object {
        const val WAIT_MS = 5_000L
        const val GESTURE_MARGIN_PARTS = 5
    }
}
