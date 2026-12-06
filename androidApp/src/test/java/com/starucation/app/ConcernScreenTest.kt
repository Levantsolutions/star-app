package com.starucation.app

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.starucation.app.ui.screens.RaiseConcernScreen
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The demo never claims a concern was sent, and the words are gone once "Send" has gone through. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class ConcernScreenTest {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun theDemoSaysNothingWasSentAndKeepsNothing() {
        val store = Memory()
        val source = DemoSource(data, DemoProgress(store), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {})
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { RaiseConcernScreen(PaddingValues(), model) }
        }
        val field = text(R.string.concern_label)
        // Too short: refused, with the reason, and nothing changes.
        compose.onNodeWithContentDescription(field).performTextInput("hello")
        compose.onNode(hasText(text(R.string.concern_send)) and hasClickAction()).performScrollTo().performClick()
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_too_short), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // A real-looking concern: the demo result, never a claim that it was sent.
        compose.onNodeWithContentDescription(field).performTextInput(" there was something at the gate that worried me")
        compose.onNode(hasText(text(R.string.concern_send)) and hasClickAction()).performScrollTo().performClick()
        assertTrue(compose.onAllNodesWithText(text(R.string.concern_demo_result), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodesWithText("has been sent", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("worried me", substring = true).fetchSemanticsNodes().size)
        // Starting again gives an empty field; nothing was written to the demo's saved progress.
        compose.onNode(hasText(text(R.string.concern_another)) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription(field).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertEquals(null, store.saved)
    }
}
