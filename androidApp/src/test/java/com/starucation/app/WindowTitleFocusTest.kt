package com.starucation.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.screens.AppearanceChoice
import com.starucation.app.ui.screens.AppearanceSheet
import com.starucation.app.ui.screens.ApprovalReviewContent
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.model.Money
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each kind of window the app opens (a dialog, a sheet, a calendar) has a title that is a heading, and TalkBack's
 * first stop in the window is that title (D-182), so the person hears what opened before anything in it, and "next
 * heading" finds it. Read from the order Compose gives TalkBack (as TalkBackOrderTest does), in English and Arabic.
 * The sheets are the app's two (Appearance, an approval to review); the calendar is the one each date field opens.
 */
abstract class WindowTitleFocusTest(private val arabic: Boolean, private val fontScale: Float = 1f) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class Stop(val words: String, val heading: Boolean, val closes: Boolean)

    @Test
    fun aDialogStartsOnItsTitle() = opens("Sign out?") {
        StarAlertDialog({}, title = "Sign out?", text = "You can sign in again at any time.", confirmButton = { QuietButton("Sign out", {}) }, dismissButton = { QuietButton("Cancel", {}) })
    }

    @Test
    fun theAppearanceSheetStartsOnItsTitle() = opens(string(R.string.appearance), sheet = true) {
        AppearanceSheet(AppearanceChoice(StarThemeName.CLASSIC, {}, DisplaySize.DEFAULT, {})) {}
    }

    @Test
    fun theReviewSheetStartsOnItsTitle() = opens(string(R.string.approvals_review), sheet = true) {
        StarBottomSheet({}) {
            ApprovalReviewContent(ApprovalRequest("x", ApprovalKind.EXPENSE, "Science club supplies", "Ms Laila Hassan", Money(35750, "QAR"), null), {}, {})
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun aCalendarStartsOnItsTitle() = opens(null) {
        StarDatePickerDialog({}, confirmButton = { QuietButton("Pick this day", {}) }, dismissButton = { QuietButton("Cancel", {}) }) {
            StarDatePicker(rememberDatePickerState(initialSelectedDateMillis = 1_765_065_600_000L))
        }
    }

    /** Opens [window] and checks TalkBack's first stop in it is a heading reading [title] (any words, when null). A
     * [sheet]'s handle stays on the path after the title, and can still close the sheet. */
    private fun opens(title: String?, sheet: Boolean = false, window: @Composable () -> Unit) {
        talkBackOn()
        compose.setContent { AsTheAppDoes(fontScale) { StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = arabic) { window() } } }
        compose.waitForIdle()
        val order = spokenOrder(checkNotNull(ShadowDialog.getLatestDialog()).window!!.decorView)
        val first = order.firstOrNull()
        assertTrue(first != null && first.heading, "TalkBack's first stop is the window's title, as a heading: ${order.map { (if (it.heading) "# " else "") + it.words }}")
        if (title != null) assertEquals(title, first.words, "the first stop reads the title")
        assertTrue(first.words.isNotBlank(), "the title has words")
        if (sheet) assertTrue(order.drop(1).any { it.closes && it.words.isNotBlank() }, "the sheet's handle is read after the title and can close it")
    }

    private fun string(id: Int) = ApplicationProvider.getApplicationContext<Context>().resources.getString(id)

    private fun talkBackOn() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
    }

    /** TalkBack's order in the window [window] shows (the test's second root), with each stop's words. */
    private fun spokenOrder(window: View): List<Stop> {
        fun find(v: View): View? = if (v.javaClass.simpleName == "AndroidComposeView") v
        else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val provider = checkNotNull(checkNotNull(find(window)).accessibilityNodeProvider)
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        check(roots.size == 2) { "expected the screen and one window, found ${roots.size} roots" }
        val ids = mutableListOf<Int>()
        fun walk(n: SemanticsNode) { ids += n.id; n.children.forEach(::walk) }
        walk(roots[1])
        val merged = mutableMapOf<Int, SemanticsNode>()
        fun walkMerged(n: SemanticsNode) { merged[n.id] = n; n.children.forEach(::walkMerged) }
        walkMerged(compose.onAllNodes(isRoot()).fetchSemanticsNodes()[1])
        val result = mutableListOf<Stop>()
        compose.runOnIdle {
            val next = mutableMapOf<Int, Int>()
            val infos = mutableMapOf<Int, AccessibilityNodeInfo>()
            for (id in ids) {
                val info = provider.createAccessibilityNodeInfo(id) ?: continue
                provider.addExtraDataToAccessibilityNodeInfo(id, info, BEFORE, null)
                infos[id] = info
                info.extras.getInt(BEFORE, -1).takeIf { it != -1 }?.let { next[id] = it }
            }
            val firsts = next.keys - next.values.toSet()
            check(firsts.size == 1) { "TalkBack's order is not one chain: starts at $firsts" }
            var cur: Int? = firsts.single()
            val seen = mutableSetOf<Int>()
            while (cur != null && seen.add(cur)) {
                val info = infos.getValue(cur)
                result += Stop(spokenWords(merged[cur]), info.isHeading, info.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS })
                cur = next[cur]
            }
        }
        return result
    }

    private fun spokenWords(n: SemanticsNode?): String {
        val c = n?.config ?: return ""
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.StateDescription),
        ).joinToString(" ").trim()
    }

    private companion object {
        const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishWindowTitleFocusTest : WindowTitleFocusTest(arabic = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicWindowTitleFocusTest : WindowTitleFocusTest(arabic = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextWindowTitleFocusTest : WindowTitleFocusTest(arabic = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextWindowTitleFocusTest : WindowTitleFocusTest(arabic = true, fontScale = 2f)
