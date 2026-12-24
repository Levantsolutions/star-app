package com.starucation.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey 1 in demo mode (docs/PROMPT.md section 14): a guardian opens the app and sees
 * what needs them today. Runs on the made-up dataset, so it needs no network or account.
 * The Arabic and 200% text runs use the same test with the device set accordingly (docs/RUNBOOK.md).
 */
@RunWith(AndroidJUnit4::class)
class DemoJourneyTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun s(id: Int) = rule.activity.getString(id)

    @Test
    fun guardianSeesTodayInTheDemo() {
        rule.onNodeWithText(s(R.string.welcome_explore_demo)).performScrollTo().performClick()
        rule.onNodeWithText("Starucation River School").performClick()
        rule.onNodeWithText(s(R.string.role_guardian)).performClick()

        rule.onAllNodesWithText(s(R.string.today_title)).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.home_needs_you)).onFirst().assertIsDisplayed()
        rule.onNodeWithText(s(R.string.demo_switch_role)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.demo_end)).assertIsDisplayed()
    }

    @Test
    fun demoHasNoAccountScreen() {
        rule.onNodeWithText(s(R.string.welcome_explore_demo)).performScrollTo().performClick()
        rule.onNodeWithText("Starucation River School").performClick()
        rule.onNodeWithText(s(R.string.role_teacher)).performClick()
        rule.onAllNodesWithText(s(R.string.settings_sign_out)).fetchSemanticsNodes().let { assert(it.isEmpty()) }
        rule.onAllNodesWithText(s(R.string.sign_in_password_label)).fetchSemanticsNodes().let { assert(it.isEmpty()) }
    }
}
