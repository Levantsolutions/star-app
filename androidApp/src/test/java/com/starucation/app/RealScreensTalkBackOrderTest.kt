package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/**
 * TalkBack's order on the real-mode screens the demo never draws (D-192): chat's list and contacts, expenses, leave
 * (mine, the team's, the calendar), the office's notices, and fee reviews (the list and one review). Each is drawn from
 * the screenshot tests' made-up data and paged down to its end and back up; on every page the checks of D-169, D-181
 * and D-189 hold (nothing read off screen, no silent stop, the order follows the page), and the screen has a heading
 * that nothing below it is read before. Upright at 100% and 200% text and on a phone on its side, in English and Arabic.
 */
abstract class RealScreensTalkBackOrderTest(private val rtl: Boolean, private val fontScale: Float = 1f) {
    /** Off only to show what the bar does (D-192). */
    protected open val underABar = true

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun chatList() = pages("chat list", RealScreens.chatList)

    @Test fun chatContacts() = pages("chat contacts", RealScreens.chatContacts)

    @Test fun expenses() = pages("expenses", RealScreens.expenses)

    @Test fun myLeave() = pages("my leave", RealScreens.myLeave)

    @Test fun teamLeave() = pages("team leave", RealScreens.teamLeave)

    @Test fun leaveCalendar() = pages("leave calendar", RealScreens.leaveCalendar)

    @Test fun officeNotices() = pages("office notices", RealScreens.officeNotices)

    @Test fun feeReviews() = pages("fee reviews", RealScreens.feeReviews)

    @Test fun feeReview() = pages("fee review", RealScreens.feeReview)

    @Test fun signingList() = pages("signing list", RealScreens.signingList)

    @Test fun signingPage() = pages("signing page", RealScreens.signingPage)

    @Test fun signingFill() = pages("signing fill", RealScreens.signingFill)

    @Test fun inboxList() = pages("inbox list", RealScreens.inboxList)

    @Test fun inboxThread() = pages("inbox thread", RealScreens.inboxThread)

    @Test fun inboxCompose() = pages("inbox compose", RealScreens.inboxCompose)

    private val offTreeWithWords = mutableListOf<String>()

    /** Draws [screen] and checks its title and every page of its main list, down to the end and back up. */
    private fun pages(where: String, screen: @Composable () -> Unit) {
        talkBackOn()
        compose.setContent { RealScreenFrame(rtl, fontScale, underABar, screen) }
        compose.waitForIdle()
        val first = spoken()
        val problems = (titleProblems(where, first) + contextProblems(where, first) + orderProblems(where, first, rtl)).toMutableList()
        var down = 0
        while (down < MAX_PAGES && scroll(down = true)) problems += orderProblems("$where (page ${++down + 1})", spoken(), rtl)
        var up = 0
        while (up < MAX_PAGES && scroll(down = false)) problems += orderProblems("$where (back up ${++up})", spoken(), rtl)
        problems += offTreeWithWords.map { "$where: TalkBack is led to words outside the screen's tree: $it" }
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    private fun spoken(): List<Spoken> {
        val path = compose.talkBackPath(compose.activity.window.decorView)
        path.headingsOffTheWay.forEach { offTreeWithWords += "a heading TalkBack cannot land on ($it)" }
        offTreeWithWords += path.offTree.filter { it.words.isNotBlank() }.map { "\"${it.words}\" at ${it.bounds.toShortString()}" }
        return path.order
    }

    /** The screen's title: a heading with words, and nothing below it read before it. */
    private fun titleProblems(where: String, order: List<Spoken>): List<String> {
        val title = order.firstOrNull { it.heading } ?: return listOf("$where: no heading")
        val early = order.takeWhile { it !== title }.filter { it.bounds.top >= title.bounds.bottom }
            .map { "$where: \"${it.words}\" (below the title) is read before the title \"${title.words}\"" }
        return early + listOfNotNull("$where: the title has no words".takeIf { title.words.isBlank() })
    }

    /**
     * Money and children in context (the liaison, D-192): before the screen's title, TalkBack reads no amount and no
     * child's name, so neither is heard before the person knows which screen, and which item, it belongs to.
     */
    private fun contextProblems(where: String, order: List<Spoken>): List<String> =
        order.takeWhile { !it.heading }.filter { AMOUNT.containsMatchIn(it.words) || CHILD.containsMatchIn(it.words) }
            .map { "$where: \"${it.words}\" (an amount or a child's name) is read before the screen's title" }

    /** Scrolls the screen's main list (the tallest that scrolls up and down) one page; false at that end. */
    private fun scroll(down: Boolean): Boolean {
        val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && !it.boundsInRoot.isEmpty }
            .maxByOrNull { it.boundsInRoot.height } ?: return false
        val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
        if (if (down) range.value() >= range.maxValue() - 1f else range.value() <= 1f) return false
        compose.runOnIdle { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, list.boundsInRoot.height * PAGE * if (down) 1 else -1) }
        compose.waitForIdle()
        return true
    }

    internal companion object {
        const val MAX_PAGES = 40
        const val PAGE = 0.8f

        /**
         * An amount as the app's money formatter writes one (`formatMoney`): an ISO 4217 code before or after a number, in
         * Latin or Arabic-Indic digits, with any grouping and decimal mark. Built from the formatter's shape, not from a
         * list of currencies, so a new fixture currency cannot slip past (the liaison, review of PR 165); RealScreensAmountTest checks it.
         */
        val AMOUNT = Regex("""\b[A-Z]{3}\s-?[0-9٠-٩][0-9٠-٩.,٫٬]*|-?[0-9٠-٩][0-9٠-٩.,٫٬]*\s[A-Z]{3}\b""")

        /** The made-up children of the screenshot fixtures. */
        val CHILD = Regex("""Child (One|Two|Three)""")
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = true, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishSideOnRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicSideOnRealScreensTalkBackOrderTest : RealScreensTalkBackOrderTest(rtl = true)
