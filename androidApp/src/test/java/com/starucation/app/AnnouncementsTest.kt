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
import androidx.compose.ui.test.junit4.createComposeRule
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

    /** The names of the demo's children and pupils, and the given name of each (at least three letters). */
    private val names: List<String> = (data.children.map { it.name } + data.pupils.map { it.name } + FIXTURE_CHILDREN)
        .flatMap { listOf(it) + listOfNotNull(it.split(' ').first().takeIf { g -> g.length >= 3 }) }.distinct()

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
        for (id in toastIds) for (file in strings) {
            val value = Regex("""<string name="$id"[^>]*>(.*?)</string>""").find(file.readText())?.groupValues?.get(1) ?: continue
            val where = "${file.parentFile.name}/$id"
            if (PLACEHOLDER.containsMatchIn(value)) problems += "$where: a toast takes a value: \"$value\""
            names.firstOrNull { value.contains(it) }?.let { problems += "$where: a toast names a child ($it)" }
            if (RealScreensTalkBackOrderTest.AMOUNT.containsMatchIn(value)) problems += "$where: a toast holds an amount"
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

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
            val child = names.firstOrNull { Regex("""(?<!\p{L})${Regex.escape(it)}(?!\p{L})""").containsMatchIn(words) }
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
