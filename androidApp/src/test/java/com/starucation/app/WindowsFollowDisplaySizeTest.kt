package com.starucation.app

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.StarDropdownMenu
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every dialog, sheet, menu and popup follows the display size chosen in Appearance (owner, 2026-12-10). A window
 * takes the phone's density again unless it is opened through the kit (ui/components/Windows.kt), so: no screen opens
 * one any other way, and each of the kit's grows with the display size exactly as the screen behind it does. Checked
 * upright at 100% text, at 200% text and on a phone on its side (where the navigation rail is, D-164), in English and
 * Arabic (D-190), as TalkBackOrderTest (D-187) and A11ySweepTest (D-188) are.
 */
abstract class WindowsFollowDisplaySizeTest(
    private val arabic: Boolean, private val fontScale: Float = 1f, private val sideways: Boolean = false,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun screensOpenWindowsOnlyThroughTheKit() {
        val root = listOf("src/main/java", "androidApp/src/main/java").map(::File).first { it.isDirectory }
        val found = root.walk().filter { it.isFile && it.extension == "kt" && it.name != "Windows.kt" }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//")
                if (RAW_WINDOW.containsMatchIn(code) || RAW_IMPORT.containsMatchIn(code)) "${file.name}:${i + 1}: ${line.trim()}" else null
            }
        }.toList()
        assertTrue(
            "Open dialogs, sheets, menus and popups with the kit's StarAlertDialog, StarBottomSheet, StarDatePickerDialog or " +
                "StarDropdownMenu (ui/components/Windows.kt), which keep the chosen display size:\n" + found.joinToString("\n"),
            found.isEmpty(),
        )
    }

    @Test fun alertDialog() = grows { StarAlertDialog({}, title = PROBE, confirmButton = { QuietButton("OK", {}); Seen(inWindow) }) }

    @Test fun bottomSheet() = grows { StarBottomSheet({}) { Text(PROBE); Seen(inWindow) } }

    @Test fun datePickerDialog() = grows {
        StarDatePickerDialog({}, confirmButton = { QuietButton("OK", {}) }, dismissButton = {}) { Text(PROBE); Seen(inWindow) }
    }

    @Test fun dropdownMenu() = grows { Box { StarDropdownMenu(expanded = true, onDismissRequest = {}) { Text(PROBE); Seen(inWindow) } } }

    /** What a place in the composition was drawn with: its density (display size and text size) and its screen. */
    private class Drawn {
        var density = 0f
        var fontScale = 0f
        var widthDp = 0
        var heightDp = 0
    }

    private val onScreen = Drawn()
    private val inWindow = Drawn()

    @Composable
    private fun Seen(into: Drawn) {
        val density = LocalDensity.current
        val configuration = LocalConfiguration.current
        into.density = density.density
        into.fontScale = density.fontScale
        into.widthDp = configuration.screenWidthDp
        into.heightDp = configuration.screenHeightDp
    }

    /**
     * The window's text grows from Default to Extra large by as much as the same text on the screen behind it, and at
     * each size the window is drawn with the screen's density, text size and screen (at 200% text the growth alone
     * would not show a window that lost the text size: both sizes would lose it alike).
     */
    private fun grows(window: @Composable () -> Unit) {
        var size by mutableStateOf(DisplaySize.DEFAULT)
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = arabic, displaySize = size) {
                    Text(SCREEN)
                    Seen(onScreen)
                    window()
                }
            }
        }
        compose.waitForIdle()
        val screenDefault = height(SCREEN)
        val windowDefault = height(PROBE)
        drawnAsTheScreen("Default")
        size = DisplaySize.EXTRA_LARGE
        compose.waitForIdle()
        val screenXl = height(SCREEN)
        val windowXl = height(PROBE)
        drawnAsTheScreen("Extra large")
        val screenGrowth = screenXl.toFloat() / screenDefault
        val windowGrowth = windowXl.toFloat() / windowDefault
        assertTrue("the screen's text grows at Extra large ($screenDefault -> $screenXl px)", screenGrowth > 1.2f)
        assertTrue(
            "the window's text grows like the screen's at Extra large (window $windowDefault -> $windowXl px, screen x$screenGrowth)",
            windowGrowth > screenGrowth - 0.05f,
        )
    }

    /** The window is drawn with the screen's density and text size, and the run really is the one it is named for. */
    private fun drawnAsTheScreen(at: String) {
        assertEquals("the screen is drawn at the chosen text size ($at)", fontScale, onScreen.fontScale, 0.001f)
        assertEquals("the window keeps the screen's text size ($at)", onScreen.fontScale, inWindow.fontScale, 0.001f)
        assertEquals("the window keeps the screen's density, display size included ($at)", onScreen.density, inWindow.density, 0.001f)
        assertEquals("the window keeps the screen's width ($at)", onScreen.widthDp, inWindow.widthDp)
        assertEquals("the window keeps the screen's height ($at)", onScreen.heightDp, inWindow.heightDp)
        // The Shell shows the rail exactly when the screen is wider than tall (Shell.kt).
        assertEquals("the phone is on its side (the rail shown) or upright, as the run is named ($at)", sideways, onScreen.widthDp > onScreen.heightDp)
    }

    /** Height in pixels, the same whatever density a test node reports. */
    private fun height(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().size.height

    private companion object {
        const val SCREEN = "Behind"
        const val PROBE = "In the window"

        /** Compose's and Material's windows, called directly. */
        val RAW_WINDOW = Regex(
            """(?<!\w)(AlertDialog|BasicAlertDialog|Dialog|DatePickerDialog|TimePickerDialog|ModalBottomSheet|BottomSheetScaffold|""" +
                """DropdownMenu|ExposedDropdownMenu|ExposedDropdownMenuBox|Popup|TooltipBox|PlainTooltip|RichTooltip)\s*\(""",
        )

        /** Or imported under another name. */
        val RAW_IMPORT = Regex("""^import androidx\.compose\.\S+\.(AlertDialog|Dialog|DatePickerDialog|ModalBottomSheet|DropdownMenu|Popup)\s+as\s""")
    }
}

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = true, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishRailWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = false, sideways = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicRailWindowsFollowDisplaySizeTest : WindowsFollowDisplaySizeTest(arabic = true, sideways = true)
