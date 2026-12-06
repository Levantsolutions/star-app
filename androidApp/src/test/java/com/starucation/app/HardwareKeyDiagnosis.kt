package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import com.starucation.app.ui.screens.ConcernDraft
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
import kotlin.test.fail

/** TEMPORARY: reports what each hardware-key step does to an ordinary and a protected field. Removed after one run. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class HardwareKeyDiagnosis {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private object NoStore : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private val words = "words that must never be copied anywhere"
    private val steps = listOf<Pair<String, (androidx.compose.ui.test.SemanticsNodeInteraction) -> Unit>>(
        "Ctrl+C" to { it.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } } },
        "Ctrl+X" to { it.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.X) } } },
        "Shift+Delete" to { it.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } } },
    )

    private fun clip() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    @Test
    fun report() {
        val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        val model = ShellModel(
            DemoSource(data, DemoProgress(NoStore), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }),
            CoroutineScope(Dispatchers.Unconfined), { emptySet() }, {}, {},
        )
        var which by mutableStateOf("plain")
        var plain by mutableStateOf("")
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) {
                if (which == "plain") {
                    OutlinedTextField(plain, { plain = it }, modifier = Modifier.semantics { contentDescription = "field" })
                } else {
                    RaiseConcernScreen(PaddingValues(), model)
                }
            }
        }
        val out = StringBuilder()
        for (kind in listOf("plain", "protected")) {
            which = kind
            compose.waitForIdle()
            for ((name, step) in steps) {
                ConcernDraft.clear(); plain = ""
                clip().clearPrimaryClip()
                compose.waitForIdle()
                val label = if (kind == "plain") "field" else RuntimeEnvironment.getApplication().getString(R.string.concern_label)
                val field = compose.onNodeWithContentDescription(label)
                field.performTextInput(words)
                field.performSemanticsAction(SemanticsActions.RequestFocus)
                field.performSemanticsAction(SemanticsActions.SetSelection) { it(0, words.length, false) }
                val focused = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused)
                step(field)
                compose.waitForIdle()
                val after = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
                val shownText = if (after == words) "kept" else "[$after]"
                val clipped = clip().primaryClip?.getItemAt(0)?.text?.toString()
                val shownClip = if (clipped == null) "empty" else if (clipped == words) "WORDS" else "[$clipped]"
                out.append("$kind $name: focused=$focused text=$shownText clipboard=$shownClip; ")
            }
        }
        fail("DIAGNOSIS " + out)
    }
}
