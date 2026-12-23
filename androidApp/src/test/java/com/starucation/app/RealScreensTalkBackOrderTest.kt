package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.screenshots.NoNotices
import com.starucation.app.screenshots.ShotChats
import com.starucation.app.screenshots.ShotExpenses
import com.starucation.app.screenshots.ShotFees
import com.starucation.app.screenshots.ShotLeave
import com.starucation.app.screenshots.ShotNotices
import com.starucation.app.ui.screens.ChatContent
import com.starucation.app.ui.screens.ChatModel
import com.starucation.app.ui.screens.ChatView
import com.starucation.app.ui.screens.ExpenseAccess
import com.starucation.app.ui.screens.ExpensesContent
import com.starucation.app.ui.screens.ExpensesModel
import com.starucation.app.ui.screens.FeeAccess
import com.starucation.app.ui.screens.FeeReviewsModel
import com.starucation.app.ui.screens.LeaveAccess
import com.starucation.app.ui.screens.LeaveContent
import com.starucation.app.ui.screens.LeaveModel
import com.starucation.app.ui.screens.LeaveTab
import com.starucation.app.ui.screens.OfficeAccess
import com.starucation.app.ui.screens.OfficeNoticesContent
import com.starucation.app.ui.screens.RealApprovalsContent
import com.starucation.app.ui.screens.RealApprovalsView
import com.starucation.app.ui.screens.StaffNoticesModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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

    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun chatList() = pages("chat list") { ChatContent(PaddingValues(0.dp), chat(), CHAT_VIEW) }

    @Test fun chatContacts() = pages("chat contacts") { ChatContent(PaddingValues(0.dp), chat { it.composer.pick() }, CHAT_VIEW) }

    @Test fun expenses() = pages("expenses") {
        val model = remember { ExpensesModel(ShotExpenses(), scope, { 0L }) { } }
        ExpensesContent(PaddingValues(0.dp), model, ExpenseAccess(Role.TEACHER, canWrite = true, camera = false), EXPENSES_DAY, null)
    }

    @Test fun myLeave() = pages("my leave") { leave(Role.TEACHER) { } }

    @Test fun teamLeave() = pages("team leave") { leave(Role.PRINCIPAL) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.TEAM) } }

    @Test fun leaveCalendar() = pages("leave calendar") { leave(Role.PRINCIPAL) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.CALENDAR) } }

    @Test fun officeNotices() = pages("office notices") {
        val model = remember { StaffNoticesModel(ShotNotices(), { StepUpAnswer.WrongCode }, scope, { 0L }) { } }
        OfficeNoticesContent(PaddingValues(0.dp), model, OfficeAccess(Role.STAFF, listed = true, canWrite = true), DAY)
    }

    @Test fun feeReviews() = pages("fee reviews") { fees { } }

    @Test fun feeReview() = pages("fee review") { fees { it.open(TRIP) } }

    @Composable
    private fun chat(prepare: (ChatModel) -> Unit = {}) = remember {
        ChatModel(ShotChats(null), scope, { 0L }) { }.also { runBlocking { it.refreshList() }; prepare(it) }
    }

    @Composable
    private fun leave(role: Role, prepare: (LeaveModel) -> Unit) {
        val model = remember { LeaveModel(ShotLeave(), scope, { 0L }, { DAY }) { }.also(prepare) }
        LeaveContent(PaddingValues(0.dp), model, LeaveAccess(role, canWrite = true), DAY, null)
    }

    @Composable
    private fun fees(prepare: (FeeReviewsModel) -> Unit) {
        val notices = remember { StaffNoticesModel(NoNotices, { StepUpAnswer.WrongCode }, scope, { 0L }) { } }
        val fees = remember { FeeReviewsModel(ShotFees(), { StepUpAnswer.WrongCode }, scope, { 0L }) { }.also { runBlocking { it.refresh() }; prepare(it) } }
        val view = RealApprovalsView(
            notices = OfficeAccess(Role.PRINCIPAL, listed = false, canWrite = false), fees = FeeAccess(Role.PRINCIPAL, listed = true, canWrite = true),
            today = DAY, zone = ZONE,
        )
        RealApprovalsContent(PaddingValues(0.dp), notices, fees, view)
    }

    private val offTreeWithWords = mutableListOf<String>()

    /** Draws [screen] and checks its title and every page of its main list, down to the end and back up. */
    private fun pages(where: String, screen: @Composable () -> Unit) {
        talkBackOn()
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = rtl) {
                    // Under a top bar, as the Shell's Scaffold draws every screen: the screen first, then the bar over its
                    // top, a surface (D-189), so what scrolls up past the list's top is covered as in the app.
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                        Box(Modifier.padding(top = if (underABar) TOP_BAR else 0.dp)) { screen() }
                        if (underABar) Surface(color = StarColors.surface) { Box(Modifier.fillMaxWidth().height(TOP_BAR)) }
                    }
                }
            }
        }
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

    private companion object {
        val TOP_BAR = 64.dp
        const val MAX_PAGES = 40
        const val PAGE = 0.8f

        /** An amount as the app writes one (Western digits, two decimals), or a currency code. */
        val AMOUNT = Regex("""\d[\d,]*\.\d{2}|\b(CAD|QAR|USD)\b""")

        /** The made-up children of the screenshot fixtures. */
        val CHILD = Regex("""Child (One|Two|Three)""")
        const val TRIP = "fee-1"
        const val ZONE = "America/Toronto"
        val DAY = CalendarDate(2026, 12, 14)
        val EXPENSES_DAY = CalendarDate(2026, 12, 7)
        val CHAT_VIEW = ChatView(reads = true, canWrite = true, zone = ZONE, polling = false)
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
