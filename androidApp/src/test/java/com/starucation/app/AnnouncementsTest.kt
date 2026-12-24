package com.starucation.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.screenshots.ShotMemory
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
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertTrue

/**
 * What TalkBack says by itself carries no child's name and no amount (child safety, D-197). A polite live region (a
 * notice, a confirmation) is read out when it appears or changes, and a pane title when its page opens, whatever the
 * person was listening to, so neither has the screen around it as context. On every page of every screen of every demo
 * role (both schools), and of the nine real-mode screens (D-192), each node with a live region or a pane title is
 * checked: no pupil or child's name from the data (full name or given name) and no amount as the app writes one.
 */
abstract class AnnouncementsTest(private val school: String) {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    /** The demo's children and pupils, and the fixtures' made-up children (D-198: built from the bundled data). */
    private val names = childNamePattern(data, FIXTURE_CHILDREN)

    private var seen = 0

    @Test
    fun demoScreensAnnounceNoChildAndNoAmount() {
        val screens = data.personasOf(school).flatMap { p -> (listOf(Tab.More) + Module.entries.map { Tab.Feature(it) }).map { p to it } }
        var at by mutableStateOf(screens.first())
        compose.setContent {
            AsTheAppDoes(1f) {
                key(at) {
                    val (persona, tab) = at
                    StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = school == "arabic") {
                        val model = remember {
                            val source = DemoSource(data, DemoProgress(ShotMemory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                            ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                        }
                        Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = tab, language = LanguageChoice(null) {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (s in screens) {
            at = s
            compose.waitForIdle()
            problems += everyPage("${s.first.role}/${(s.second as? Tab.Feature)?.module ?: s.second}")
        }
        finish(problems)
    }

    @Test
    fun realScreensAnnounceNoChildAndNoAmount() {
        val screens = listOf(
            "chat list" to RealScreens.chatList, "chat contacts" to RealScreens.chatContacts, "expenses" to RealScreens.expenses,
            "my leave" to RealScreens.myLeave, "team leave" to RealScreens.teamLeave, "leave calendar" to RealScreens.leaveCalendar,
            "office notices" to RealScreens.officeNotices, "fee reviews" to RealScreens.feeReviews, "fee review" to RealScreens.feeReview,
            "signing list" to RealScreens.signingList, "signing page" to RealScreens.signingPage, "signing fill" to RealScreens.signingFill,
            "inbox list" to RealScreens.inboxList, "inbox thread" to RealScreens.inboxThread, "inbox compose" to RealScreens.inboxCompose,
        )
        var at by mutableStateOf(screens.first())
        compose.setContent { key(at) { RealScreenFrame(rtl = school == "arabic", fontScale = 1f, screen = at.second) } }
        val problems = mutableListOf<String>()
        for (s in screens) {
            at = s
            compose.waitForIdle()
            problems += everyPage(s.first)
        }
        finish(problems)
    }

    /**
     * A toast or a snackbar is read out by itself too (the liaison, review of PR 169). Every toast in the app shows a
     * fixed string resource, with no value put into it, whose words in every language hold no name and no amount; and
     * the app has no snackbar (one added fails here until this check reads its words too).
     */
    @Test
    fun toastsAreFixedWordsAndThereIsNoSnackbar() {
        val root = listOf("src/main", "androidApp/src/main").map(::File).first { it.isDirectory }
        val code = root.resolve("java").walk().filter { it.isFile && it.extension == "kt" }.toList()
        val problems = mutableListOf<String>()
        val toastIds = mutableListOf<String>()
        for (file in code) {
            file.readLines().forEachIndexed { i, line ->
                val at = "${file.name}:${i + 1}"
                val text = line.substringBefore("//")
                if (SNACKBAR.containsMatchIn(text)) problems += "$at: a snackbar; read its words in AnnouncementsTest first"
                // Every call on the line, each with one fixed string resource as its words (a call split over lines fails: safe side).
                val calls = Regex("""Toast\.makeText\(""").findAll(text).count()
                val fixed = TOAST.findAll(text).map { it.groupValues[1] }.toList()
                if (fixed.size != calls) problems += "$at: a toast whose words are not one fixed string resource: ${line.trim()}"
                toastIds += fixed
            }
        }
        assertTrue(toastIds.isNotEmpty(), "the app's toast was found (no_browser)")
        val strings = root.resolve("res").listFiles().orEmpty().filter { it.name.startsWith("values") }.map { it.resolve("strings.xml") }.filter { it.exists() }
        for (id in toastIds) for (file in strings) problems += stringProblems(file, id)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /** The fail-closed reading of a toast's string works on a value written over several lines (D-198). */
    @Test
    fun aToastStringOverSeveralLinesIsReadWhole() {
        val xml = "<resources>\n    <string name=\"probe\">No web browser\n        is installed, %1${'$'}s.</string>\n</resources>"
        val value = checkNotNull(toastValue(xml, "probe")) { "a value over several lines is found" }
        assertTrue(toastProblems("probe", value).any { "takes a value" in it }, "the placeholder on its second line is seen: $value")
        assertTrue(toastValue(xml, "missing") == null, "a missing id reads as missing")
    }

    /**
     * Fail closed (the liaison, review of PR 170): a value over several lines is read whole, and the default strings must
     * hold every toast's id; a translation without it falls back to the default, which is checked.
     */
    private fun stringProblems(file: File, id: String): List<String> {
        val where = "${file.parentFile.name}/$id"
        val value = toastValue(file.readText(), id)
            ?: return listOfNotNull("$where: the toast's string is missing from the default strings".takeIf { file.parentFile.name == "values" })
        return toastProblems(where, value)
    }

    private fun toastValue(xml: String, id: String): String? =
        Regex("""<string name="${Regex.escape(id)}"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)

    private fun toastProblems(where: String, value: String): List<String> = listOfNotNull(
        "$where: a toast takes a value: \"$value\"".takeIf { PLACEHOLDER.containsMatchIn(value) },
        names.find(value)?.let { "$where: a toast names a child (${it.value})" },
        "$where: a toast holds an amount".takeIf { RealScreensTalkBackOrderTest.AMOUNT.containsMatchIn(value) },
    )

    private fun finish(problems: List<String>) {
        // The check looked at something: the screens hold notices, and chat sets a pane title; and it knows the demo's names.
        assertTrue(seen > 0, "no live region or pane title was found to check")
        assertTrue(data.children.isNotEmpty() && data.pupils.isNotEmpty(), "the demo's children and pupils are known to the check")
        println("${this::class.simpleName}: $seen announcements checked")
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    private fun everyPage(where: String): List<String> {
        val problems = pageProblems(where).toMutableList()
        var page = 1
        while (page < MAX_PAGES && scrollDownOnePage()) problems += pageProblems("$where (page ${++page})")
        return problems
    }

    private fun pageProblems(where: String): List<String> {
        val announced = compose.onAllNodes(SemanticsMatcher("announces") { n ->
            n.config.getOrNull(SemanticsProperties.LiveRegion) != null || n.config.getOrNull(SemanticsProperties.PaneTitle) != null
        }).fetchSemanticsNodes()
        seen += announced.size
        return announced.mapNotNull { n ->
            val words = listOfNotNull(n.config.getOrNull(SemanticsProperties.PaneTitle), spokenWords(n)).joinToString(" ")
            val child = names.find(words)?.value
            val amount = RealScreensTalkBackOrderTest.AMOUNT.find(words)?.value
            when {
                child != null -> "$where: announced by itself, with a child's name ($child): \"$words\""
                amount != null -> "$where: announced by itself, with an amount ($amount): \"$words\""
                else -> null
            }
        }
    }

    private fun scrollDownOnePage(): Boolean {
        val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && !it.boundsInRoot.isEmpty }
            .maxByOrNull { it.boundsInRoot.height } ?: return false
        val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
        if (range.value() >= range.maxValue() - 1f) return false
        compose.runOnIdle { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, list.boundsInRoot.height * PAGE) }
        compose.waitForIdle()
        return true
    }

    private companion object {
        const val MAX_PAGES = 40
        const val PAGE = 0.8f

        val SNACKBAR = Regex("""\b(Snackbar|SnackbarHost|showSnackbar)\b""")
        val TOAST = Regex("""Toast\.makeText\([^,]+,\s*R\.string\.(\w+)\s*,""")
        val PLACEHOLDER = Regex("""%(\d+\$)?[sdf]""")

        /** The screenshot fixtures' made-up children, used by the real-mode screens. */
        val FIXTURE_CHILDREN = listOf("Child One", "Child Two", "Child Three")
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishAnnouncementsTest : AnnouncementsTest("river")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicAnnouncementsTest : AnnouncementsTest("arabic")
