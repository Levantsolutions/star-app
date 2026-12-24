package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/**
 * The accessibility sweep (D-180, D-188) on the real-mode screens the demo never draws (D-193): every control on every
 * page of each of RealScreens' nine screens has a name and is at least 48 x 48 dp to touch, paged down to the end and
 * back up. Upright at 100% and 200% text and on a phone on its side, in English and Arabic.
 */
abstract class RealScreensA11ySweepTest(private val rtl: Boolean, private val fontScale: Float = 1f) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun chatList() = sweep("chat list", RealScreens.chatList)

    @Test fun chatContacts() = sweep("chat contacts", RealScreens.chatContacts)

    @Test fun expenses() = sweep("expenses", RealScreens.expenses)

    @Test fun myLeave() = sweep("my leave", RealScreens.myLeave)

    @Test fun teamLeave() = sweep("team leave", RealScreens.teamLeave)

    @Test fun leaveCalendar() = sweep("leave calendar", RealScreens.leaveCalendar)

    @Test fun officeNotices() = sweep("office notices", RealScreens.officeNotices)

    @Test fun feeReviews() = sweep("fee reviews", RealScreens.feeReviews)

    @Test fun feeReview() = sweep("fee review", RealScreens.feeReview)

    @Test fun signingList() = sweep("signing list", RealScreens.signingList)

    @Test fun signingPage() = sweep("signing page", RealScreens.signingPage)

    @Test fun signingFill() = sweep("signing fill", RealScreens.signingFill)

    @Test fun inboxList() = sweep("inbox list", RealScreens.inboxList)

    @Test fun inboxThread() = sweep("inbox thread", RealScreens.inboxThread)

    @Test fun inboxCompose() = sweep("inbox compose", RealScreens.inboxCompose)

    private fun sweep(where: String, screen: @Composable () -> Unit) {
        compose.setContent { RealScreenFrame(rtl, fontScale, screen = screen) }
        compose.waitForIdle()
        val controls = mutableSetOf<String>()
        val problems = pageProblems(where, controls).toMutableList()
        var down = 0
        while (down < MAX_PAGES && scroll(down = true)) problems += pageProblems("$where (page ${++down + 1})", controls)
        var up = 0
        while (up < MAX_PAGES && scroll(down = false)) problems += pageProblems("$where (back up ${++up})", controls)
        // The sweep looked at something: each of these screens offers at least one control.
        assertTrue(controls.isNotEmpty(), "$where: no control was found to check")
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    private fun named(n: SemanticsNode): Boolean {
        val c = n.config
        // Words, not just a list of them: an empty text or description reads as nothing (D-180).
        return c.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.isNotBlank() } ||
            c.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.isNotBlank() } ||
            c.getOrNull(SemanticsProperties.EditableText) != null
    }

    /** Every control on screen now: named, and at least 48 x 48 dp to touch (as A11ySweepTest). */
    private fun pageProblems(where: String, controls: MutableSet<String>): List<String> {
        val problems = mutableListOf<String>()
        val density = compose.density
        for (n in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            if (n.config.getOrNull(SemanticsActions.OnClick) == null) continue
            // Off screen (a list not scrolled to it): nothing to press yet. Cut by the screen edge: its own size counts.
            val r = n.touchBoundsInRoot
            if (r.width <= 0f || r.height <= 0f) continue
            val w = with(density) { maxOf(r.width, n.size.width.toFloat()).toDp().value }
            val h = with(density) { maxOf(r.height, n.size.height.toFloat()).toDp().value }
            val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "(no name)"
            controls += label
            if (w < MIN - TOLERANCE || h < MIN - TOLERANCE) problems += "$where: \"$label\" ${w.toInt()}x${h.toInt()} dp"
            if (!named(n)) problems += "$where: a control with no name"
        }
        return problems
    }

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
        const val MAX_PAGES = 40
        const val PAGE = 0.8f
        const val MIN = 48f
        const val TOLERANCE = 0.5f
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = true, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishSideOnRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicSideOnRealScreensA11ySweepTest : RealScreensA11ySweepTest(rtl = true)
