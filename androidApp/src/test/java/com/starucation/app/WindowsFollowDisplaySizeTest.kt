package com.starucation.app

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarBottomSheet
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.app.ui.components.StarDropdownMenu
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every dialog, sheet, menu and popup follows the display size chosen in Appearance (owner, 2026-12-10). A window
 * takes the phone's density again unless it is opened through the kit (ui/components/Windows.kt), so: no screen opens
 * one any other way, and each of the kit's grows with the display size exactly as the screen behind it does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class WindowsFollowDisplaySizeTest {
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

    @Test fun alertDialog() = grows { StarAlertDialog({}, title = PROBE, confirmButton = { QuietButton("OK", {}) }) }

    @Test fun bottomSheet() = grows { StarBottomSheet({}) { Text(PROBE) } }

    @Test fun datePickerDialog() = grows { StarDatePickerDialog({}, confirmButton = { QuietButton("OK", {}) }, dismissButton = {}) { Text(PROBE) } }

    @Test fun dropdownMenu() = grows { Box { StarDropdownMenu(expanded = true, onDismissRequest = {}) { Text(PROBE) } } }

    /** The window's text grows from Default to Extra large by as much as the same text on the screen behind it. */
    private fun grows(window: @Composable () -> Unit) {
        var size by mutableStateOf(DisplaySize.DEFAULT)
        compose.setContent {
            StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = false, displaySize = size) {
                Text(SCREEN)
                window()
            }
        }
        compose.waitForIdle()
        val screenDefault = height(SCREEN)
        val windowDefault = height(PROBE)
        size = DisplaySize.EXTRA_LARGE
        compose.waitForIdle()
        val screenXl = height(SCREEN)
        val windowXl = height(PROBE)
        val screenGrowth = screenXl.toFloat() / screenDefault
        val windowGrowth = windowXl.toFloat() / windowDefault
        assertTrue("the screen's text grows at Extra large ($screenDefault -> $screenXl px)", screenGrowth > 1.2f)
        assertTrue(
            "the window's text grows like the screen's at Extra large (window $windowDefault -> $windowXl px, screen x$screenGrowth)",
            windowGrowth > screenGrowth - 0.05f,
        )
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
