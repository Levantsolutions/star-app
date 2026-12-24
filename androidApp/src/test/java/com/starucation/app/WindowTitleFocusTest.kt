package com.starucation.app

import android.app.Application
import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

    /** TalkBack's order in the window [window] shows (the test's second root), read with the shared reader (D-195). */
    private fun spokenOrder(window: View): List<Stop> {
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        check(roots.size == 2) { "expected the screen and one window, found ${roots.size} roots" }
        val path = compose.talkBackPath(window, root = 1)
        check(path.offTree.none { it.words.isNotBlank() }) { "TalkBack is led to words outside the window's tree: ${path.offTree.map { it.words }}" }
        return path.order.map { Stop(it.words, it.heading, it.closes) }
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
