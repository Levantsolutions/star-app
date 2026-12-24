package com.starucation.app.ui.components

import android.content.Context
import android.content.res.Configuration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import kotlinx.coroutines.launch
import java.time.LocalDate

/*
 * Dialogs, sheets and menus. Each opens in a window of its own, and a new window takes the phone's density again, so
 * on its own it would ignore the display size chosen in Appearance (owner report on 0.1.0-dev.8). Every one in the app
 * goes through this file, which hands the app's density (display size included) to what the window shows.
 * WindowsFollowDisplaySizeTest fails if a screen opens a dialog, sheet, menu or popup any other way.
 */

/**
 * What a new window keeps from the screen that opened it. A window takes the phone's density, context and
 * configuration again, so without these it would lose the app's display size, and inside a demo the school's language
 * (D-107: its strings, month names and Material's own words would fall back to the app language).
 */
private class AppLocals(val density: Density, val context: Context, val configuration: Configuration)

@Composable
private fun appLocals() = AppLocals(LocalDensity.current, LocalContext.current, LocalConfiguration.current)

/** Draws [content] as the screen that opened the window: its density, context and configuration. */
@Composable
private fun AsTheApp(app: AppLocals, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalDensity provides app.density, LocalContext provides app.context, LocalConfiguration provides app.configuration,
    content = content,
)

/**
 * A question with one or two answers ("Sign out?" Cancel / Sign out). The answers wrap under each other when they do
 * not fit side by side (Extra large, long words), and the whole dialog scrolls when it is taller than the screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StarAlertDialog(
    onDismissRequest: () -> Unit, title: String, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null, text: String? = null,
) {
    val app = appLocals()
    Dialog(onDismissRequest = onDismissRequest) {
        // The window's own limits (in the phone's density), as Material's dialog has them; inside, the app's size.
        Box(Modifier.sizeIn(minWidth = DIALOG_MIN_WIDTH, maxWidth = DIALOG_MAX_WIDTH).semantics { paneTitle = title }) {
            AsTheApp(app) {
                Surface(
                    shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor,
                    tonalElevation = AlertDialogDefaults.TonalElevation,
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(DIALOG_PADDING)) {
                        Text(
                            title, style = MaterialTheme.typography.headlineSmall, color = AlertDialogDefaults.titleContentColor,
                            modifier = Modifier.padding(bottom = StarSpace.lg).semantics { heading() },
                        )
                        if (text != null) {
                            Text(
                                text, style = MaterialTheme.typography.bodyMedium, color = AlertDialogDefaults.textContentColor,
                                modifier = Modifier.padding(bottom = DIALOG_PADDING),
                            )
                        }
                        DialogButtons(Modifier.align(Alignment.End), dismissButton, confirmButton)
                    }
                }
            }
        }
    }
}

/** The answers at the end of a dialog: Cancel, then the action; under each other when they do not fit in a row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DialogButtons(modifier: Modifier, dismissButton: (@Composable () -> Unit)?, confirmButton: @Composable () -> Unit) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        dismissButton?.invoke()
        confirmButton()
    }
}

/**
 * A sheet that rises from the bottom over the screen (Appearance, an approval to review). Its content starts with its
 * title, as a heading: TalkBack's first stop in the sheet (D-182). The handle is drawn where Material draws it, but read
 * after the content (Material's own handle would be the first stop, before the title).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarBottomSheet(onDismissRequest: () -> Unit, containerColor: Color = StarColors.canvas, content: @Composable () -> Unit) {
    val app = appLocals()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = state,
        containerColor = containerColor,
        dragHandle = null,
    ) {
        AsTheApp(app) {
            // As Material's handle: one stop, which can close the sheet (the sheet has no half-open state).
            Box(
                Modifier.align(Alignment.CenterHorizontally).semantics(mergeDescendants = true) {
                    traversalIndex = 1f
                    dismiss {
                        scope.launch { state.hide() }.invokeOnCompletion { if (!state.isVisible) onDismissRequest() }
                        true
                    }
                },
            ) { BottomSheetDefaults.DragHandle() }
            content()
        }
    }
}

/**
 * A calendar in a dialog. Material's own date dialog is a fixed 360dp wide in the phone's density, which would cut a
 * calendar drawn at Large or Extra large; this one is as wide as the screen allows, up to 360dp at the app's size.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun StarDatePickerDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val app = appLocals()
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = DATE_DIALOG_MARGIN), contentAlignment = Alignment.Center) {
            AsTheApp(app) {
                Surface(
                    Modifier.widthIn(max = DATE_DIALOG_MAX_WIDTH),
                    shape = DatePickerDefaults.shape, color = DatePickerDefaults.colors().containerColor,
                    tonalElevation = DatePickerDefaults.TonalElevation,
                ) {
                    Column {
                        // The calendar takes what height is left once the answers have theirs. The app's text styles
                        // carry the ink colour, which would beat the colour Material gives a day that cannot be picked.
                        // Inside the calendar the current style (set outright: ProvideTextStyle merges, which keeps the
                        // ink) and the type scale leave the colour to Material, so those days are drawn muted.
                        Column(Modifier.weight(1f, fill = false)) {
                            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = Color.Unspecified)) {
                                MaterialTheme(typography = MaterialTheme.typography.withoutColour()) { content() }
                            }
                        }
                        DialogButtons(
                            Modifier.align(Alignment.End).padding(start = StarSpace.sm, end = StarSpace.sm, bottom = StarSpace.sm),
                            dismissButton, confirmButton,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The calendar for [StarDatePickerDialog]. Material rings the phone's own today, which can differ from the school's day
 * the rules use, so it is drawn as an ordinary day: no ring, and muted when it cannot be picked (Material's today colour
 * would otherwise beat the muted one).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarDatePicker(state: DatePickerState) {
    val base = DatePickerDefaults.colors()
    val phoneToday = remember { LocalDate.now().toEpochDay() * MILLIS_PER_DAY }
    val todayColour = if (state.selectableDates.isSelectableDate(phoneToday)) base.dayContentColor else base.disabledDayContentColor
    DatePicker(
        state, colors = DatePickerDefaults.colors(todayDateBorderColor = base.containerColor, todayContentColor = todayColour),
        // No typed date: Material's toggle swaps the calendar for an ordinary text field in the dialog's window, whose
        // Autofill request would read a private field's text on the screen below (D-248, S1). The calendar stays.
        showModeToggle = false,
        // Material's title and padding, as a heading: TalkBack's first stop in the calendar (D-182).
        title = { DatePickerDefaults.DatePickerTitle(state.displayMode, Modifier.padding(DATE_TITLE_PADDING).semantics { heading() }) },
    )
}

private const val MILLIS_PER_DAY = 86_400_000L
private val DATE_TITLE_PADDING = PaddingValues(start = 24.dp, end = 12.dp, top = 16.dp)

/** The same type scale with no colour of its own, so each text takes the content colour around it. */
private fun Typography.withoutColour(): Typography {
    fun TextStyle.plain() = copy(color = Color.Unspecified)
    return copy(
        displayLarge = displayLarge.plain(), displayMedium = displayMedium.plain(), displaySmall = displaySmall.plain(),
        headlineLarge = headlineLarge.plain(), headlineMedium = headlineMedium.plain(), headlineSmall = headlineSmall.plain(),
        titleLarge = titleLarge.plain(), titleMedium = titleMedium.plain(), titleSmall = titleSmall.plain(),
        bodyLarge = bodyLarge.plain(), bodyMedium = bodyMedium.plain(), bodySmall = bodySmall.plain(),
        labelLarge = labelLarge.plain(), labelMedium = labelMedium.plain(), labelSmall = labelSmall.plain(),
    )
}

/** A short menu under the control that opened it (the demo's Switch role / End demo). */
@Composable
fun StarDropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val app = appLocals()
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, containerColor = StarColors.surface) {
        AsTheApp(app) { content() }
    }
}

private val DIALOG_MIN_WIDTH = 280.dp
private val DIALOG_MAX_WIDTH = 560.dp
private val DIALOG_PADDING = 24.dp
private val DATE_DIALOG_MAX_WIDTH = 360.dp
private val DATE_DIALOG_MARGIN = 16.dp
