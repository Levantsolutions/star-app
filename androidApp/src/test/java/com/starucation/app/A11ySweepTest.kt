package com.starucation.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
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
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertTrue

/**
 * A11Y sweep (D-168): every screen of every demo role, as its tab opens, in English and Arabic. TalkBack has a name to
 * read for each control a person can press, and its touch area is at least 48 x 48 dp. Compose already widens a smaller
 * clickable's touch area to 48 dp, so the size check records that guarantee; the name check is the one that bites.
 */
abstract class A11ySweepTest(private val school: String) {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun named(n: SemanticsNode): Boolean {
        val c = n.config
        return !c.getOrNull(SemanticsProperties.Text).isNullOrEmpty() ||
            !c.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() ||
            c.getOrNull(SemanticsProperties.EditableText) != null
    }

    @Test
    fun everyControlIsLargeEnoughAndNamed() {
        val screens = data.personasOf(school).flatMap { p -> (listOf(Tab.More) + Module.entries.map { Tab.Feature(it) }).map { p to it } }
        var at by mutableStateOf(screens.first())
        compose.setContent {
            AsTheAppDoes(1f) {
                key(at) {
                    val (persona, tab) = at
                    StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = school == "arabic") {
                        val model = remember {
                            val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                            ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                        }
                        Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = tab, language = LanguageChoice(null) {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        val density = compose.density
        for (s in screens) {
            at = s
            compose.waitForIdle()
            for (n in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
                if (n.config.getOrNull(SemanticsActions.OnClick) == null) continue
                // Off screen (a list not scrolled to it): nothing to press yet. Cut by the screen edge: its own size counts.
                val r = n.touchBoundsInRoot
                if (r.width <= 0f || r.height <= 0f) continue
                val w = with(density) { maxOf(r.width, n.size.width.toFloat()).toDp().value }
                val h = with(density) { maxOf(r.height, n.size.height.toFloat()).toDp().value }
                val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                    ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "(no name)"
                val where = "${s.first.role}/${(s.second as? Tab.Feature)?.module ?: s.second}"
                if (w < MIN - TOLERANCE || h < MIN - TOLERANCE) problems += "$where: \"$label\" ${w.toInt()}x${h.toInt()} dp"
                if (!named(n)) problems += "$where: a control with no name"
            }
        }
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    private companion object {
        const val MIN = 48f
        const val TOLERANCE = 0.5f
    }
}

@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishA11ySweepTest : A11ySweepTest("river")

@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicA11ySweepTest : A11ySweepTest("arabic")
