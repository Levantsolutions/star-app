package com.starucation.app

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.starucation.app.ui.components.LocalTextFitWatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.starucation.app.ui.screens.AppearanceChoice
import com.starucation.app.ui.screens.AppearanceContent
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * No label is cut off, in any of the four languages (owner decision of 2026-12-09; German's long words especially):
 * on the main screens and the Appearance sheet at Default and Extra large, and on every home and the bottom bar at 200% text, no text
 * on screen is cut with "…" or breaks a word in the middle (a label too long for its place shrinks within limits, then wraps between
 * words, and only a word too long for any line is hyphenated between syllables). Measured with the real fonts (native graphics), like the screenshots.
 */
abstract class NoClippedLabelsTest(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val school = if (lang == "ar") "arabic" else "river"
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun check(role: Role, tab: Tab, size: DisplaySize = DisplaySize.DEFAULT) {
        val persona = data.personasOf(school).first { it.role == role }
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" },
        )
        check("${persona.role}, $tab", size, role.usesFamilyFace) {
            val model = remember {
                ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = CLOCK)
            }
            Shell(
                model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                initialTab = tab, displaySize = size, language = LanguageChoice(null) {},
            )
        }
    }

    /** At 200% text, the largest a phone offers, in all four languages (owner, 2026-12-10: "Hausaufgaben" was cut). */
    private fun checkLargestText(role: Role, tab: Tab, size: DisplaySize) = check(role, tab, size)

    /** The Appearance sheet's content, with [size] chosen (its segments are four in a row). */
    private fun checkAppearance(size: DisplaySize) = check("Appearance", size, familyFace = true) {
        AppearanceContent(AppearanceChoice(StarThemeName.CLASSIC, {}, size, {}))
    }

    private fun check(what: String, size: DisplaySize, familyFace: Boolean, content: @Composable () -> Unit) {
        // Tile labels are read by TalkBack as part of their tile, so their layouts come from the test hook instead.
        val unread = LinkedHashMap<String, TextLayoutResult>()
        compose.setContent {
            AsTheApp {
                CompositionLocalProvider(LocalTextFitWatcher provides { unread[it.layoutInput.text.text] = it }) {
                    StarTheme(StarThemeName.CLASSIC, familyFace = familyFace, arabic = lang == "ar", displaySize = size, dark = false) { content() }
                }
            }
        }
        compose.waitForIdle()
        val problems = mutableListOf<String>()
        for ((text, layout) in unread) {
            for (line in 0 until layout.lineCount) {
                if (layout.isLineEllipsized(line)) problems += "cut off with an ellipsis: \"$text\""
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) problems += "word broken across lines: \"$text\""
            }
        }
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
        for (node in texts) {
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val layout = results.firstOrNull() ?: continue
            val text = layout.layoutInput.text.text
            val shown = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: text
            for (line in 0 until layout.lineCount) {
                if (layout.isLineEllipsized(line)) problems += "cut off with an ellipsis: \"$shown\""
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) {
                    problems += "word broken across lines: \"$shown\""
                }
            }
        }
        assertTrue("$lang, $what, $size:\n" + problems.distinct().joinToString("\n"), problems.isEmpty())
    }

    /** Arabic with Western digits, as MainActivity sets it. */
    @Composable
    private fun AsTheApp(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config) { content() }
    }

    private val xl = DisplaySize.EXTRA_LARGE
    private val today = Tab.Feature(Module.TODAY)

    @Test fun guardianToday() = check(Role.GUARDIAN, today)
    @Test fun guardianTodayXl() = check(Role.GUARDIAN, today, xl)
    @Test fun guardianMore() = check(Role.GUARDIAN, Tab.More)
    @Test fun guardianMoreXl() = check(Role.GUARDIAN, Tab.More, xl)
    @Test fun guardianLanguageXl() = check(Role.GUARDIAN, Tab.Language, xl)
    @Test fun guardianSignatures() = check(Role.GUARDIAN, Tab.Feature(Module.SIGNATURES))
    @Test fun guardianFeesXl() = check(Role.GUARDIAN, Tab.Feature(Module.FEES), xl)
    @Test fun studentTodayXl() = check(Role.STUDENT, today, xl)
    @Test fun studentHomework() = check(Role.STUDENT, Tab.Feature(Module.HOMEWORK))
    @Test fun teacherToday() = check(Role.TEACHER, today)
    @Test fun teacherAttendanceXl() = check(Role.TEACHER, Tab.Feature(Module.ATTENDANCE), xl)
    @Test fun teacherClassesXl() = check(Role.TEACHER, Tab.Feature(Module.CLASSES), xl)
    @Test fun teacherExpenses() = check(Role.TEACHER, Tab.Feature(Module.EXPENSES))
    @Test fun principalToday() = check(Role.PRINCIPAL, today)
    @Test fun principalTodayXl() = check(Role.PRINCIPAL, today, xl)
    @Test fun principalApprovalsXl() = check(Role.PRINCIPAL, Tab.Feature(Module.APPROVALS), xl)
    @Test fun staffToday() = check(Role.STAFF, today)
    // Student and principal homes have two columns of tiles; "Documents to sign" was cut to one line on the owner's
    // phone (2026-12-10). Every display size, on a common phone density and at the largest text size a phone offers.
    @Test @Config(qualifiers = PHONE) fun studentTodaySmallOnPhone() = check(Role.STUDENT, today, DisplaySize.SMALL)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun studentTodaySmallLargestText() = checkLargestText(Role.STUDENT, today, DisplaySize.SMALL)
    @Test @Config(qualifiers = PHONE) fun studentTodayDefaultOnPhone() = check(Role.STUDENT, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun studentTodayDefaultLargestText() = checkLargestText(Role.STUDENT, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE) fun studentTodayLargeOnPhone() = check(Role.STUDENT, today, DisplaySize.LARGE)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun studentTodayLargeLargestText() = checkLargestText(Role.STUDENT, today, DisplaySize.LARGE)
    @Test @Config(qualifiers = PHONE) fun studentTodayXlOnPhone() = check(Role.STUDENT, today, DisplaySize.EXTRA_LARGE)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun studentTodayXlLargestText() = checkLargestText(Role.STUDENT, today, DisplaySize.EXTRA_LARGE)
    @Test @Config(qualifiers = PHONE) fun principalTodaySmallOnPhone() = check(Role.PRINCIPAL, today, DisplaySize.SMALL)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun principalTodaySmallLargestText() = checkLargestText(Role.PRINCIPAL, today, DisplaySize.SMALL)
    @Test @Config(qualifiers = PHONE) fun principalTodayDefaultOnPhone() = check(Role.PRINCIPAL, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun principalTodayDefaultLargestText() = checkLargestText(Role.PRINCIPAL, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE) fun principalTodayLargeOnPhone() = check(Role.PRINCIPAL, today, DisplaySize.LARGE)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun principalTodayLargeLargestText() = checkLargestText(Role.PRINCIPAL, today, DisplaySize.LARGE)
    @Test @Config(qualifiers = PHONE) fun principalTodayXlOnPhone() = check(Role.PRINCIPAL, today, DisplaySize.EXTRA_LARGE)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun principalTodayXlLargestText() = checkLargestText(Role.PRINCIPAL, today, DisplaySize.EXTRA_LARGE)
    @Test fun appearance() = checkAppearance(DisplaySize.DEFAULT)
    @Test fun appearanceXl() = checkAppearance(xl)
    // Every role's home and bottom bar at 200% text, at Default and Extra large; the Appearance sheet too.
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun guardianTodayLargestText() = checkLargestText(Role.GUARDIAN, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun guardianTodayXlLargestText() = checkLargestText(Role.GUARDIAN, today, xl)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun teacherTodayLargestText() = checkLargestText(Role.TEACHER, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun teacherTodayXlLargestText() = checkLargestText(Role.TEACHER, today, xl)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun vicePrincipalTodayLargestText() = checkLargestText(Role.VICE_PRINCIPAL, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun vicePrincipalTodayXlLargestText() = checkLargestText(Role.VICE_PRINCIPAL, today, xl)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun boardTodayLargestText() = checkLargestText(Role.BOARD, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun boardTodayXlLargestText() = checkLargestText(Role.BOARD, today, xl)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun staffTodayLargestText() = checkLargestText(Role.STAFF, today, DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun staffTodayXlLargestText() = checkLargestText(Role.STAFF, today, xl)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun appearanceLargestText() = checkAppearance(DisplaySize.DEFAULT)
    @Test @Config(qualifiers = PHONE, fontScale = LARGEST_TEXT) fun appearanceXlLargestText() = checkAppearance(xl)
}

/** A common phone density (420 dpi), which does not divide into whole pixels, on top of the class's language and size. */
private const val PHONE = "+420dpi"

/** The largest text size Android offers (200%). */
private const val LARGEST_TEXT = 2f

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishNoClippedLabelsTest : NoClippedLabelsTest("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicNoClippedLabelsTest : NoClippedLabelsTest("ar")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-w412dp-h915dp-xhdpi")
class FrenchNoClippedLabelsTest : NoClippedLabelsTest("fr")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "de-w412dp-h915dp-xhdpi")
class GermanNoClippedLabelsTest : NoClippedLabelsTest("de")
