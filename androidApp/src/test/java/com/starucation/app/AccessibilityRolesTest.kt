package com.starucation.app

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.screens.ApprovalsScreen
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.KillSwitches
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertTrue
import androidx.compose.ui.semantics.Role as SemanticsRole

/** A11Y-3 and A11Y-7: what screen readers hear for a request card and for a button that is not available. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class AccessibilityRolesTest {
    @get:Rule val compose = createComposeRule()

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun aButtonThatIsNotAvailableIsHeardAsNotAvailable() {
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { QuietButton("Remove", {}, enabled = false) }
        }
        compose.onNodeWithText("Remove").assertIsNotEnabled()
    }

    @Test
    fun anOpenRequestIsOneButtonNotTwo() {
        val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        val memory = object : DemoProgressStore {
            override fun load(): String? = null
            override fun save(json: String) = Unit
            override fun clear() = Unit
        }
        val source = DemoSource(data, DemoProgress(memory), "river-principal", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {})
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { ApprovalsScreen(PaddingValues(), model) }
        }
        compose.waitForIdle()
        val review = text(R.string.approvals_review)
        // The card carries the action, with the button role; the inner "Review" is not a second stop.
        val cards = compose.onAllNodes(
            hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, SemanticsRole.Button),
        ).fetchSemanticsNodes()
        assertTrue(cards.isNotEmpty(), "an open request in the demo")
        // The inner "Review" still works by touch, but screen readers skip it.
        val inner = compose.onAllNodes(hasText(review) and hasClickAction()).fetchSemanticsNodes()
        assertTrue(inner.isNotEmpty())
        assertTrue(inner.all { SemanticsProperties.HideFromAccessibility in it.config })
    }
}
