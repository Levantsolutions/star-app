package com.starucation.app.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import com.starucation.app.ui.theme.MinTouchTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Segment
import com.starucation.app.ui.components.SegmentedChoice
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StarTile
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.theme.DarkMode
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module

/** The person's appearance choices: colour theme and display size, both kept on this phone. */
data class AppearanceChoice(
    val theme: StarThemeName,
    val onTheme: (StarThemeName) -> Unit,
    val size: DisplaySize,
    val onSize: (DisplaySize) -> Unit,
    val mode: DarkMode = DarkMode.SYSTEM,
    val onMode: (DarkMode) -> Unit = {},
    val haptics: Boolean = true,
    val onHaptics: (Boolean) -> Unit = {},
)

@Composable
fun darkModeName(m: DarkMode): String = stringResource(
    when (m) {
        DarkMode.SYSTEM -> R.string.colours_system
        DarkMode.LIGHT -> R.string.colours_light
        DarkMode.DARK -> R.string.colours_dark
    },
)

@Composable
fun displaySizeName(s: DisplaySize): String = stringResource(
    when (s) {
        DisplaySize.SMALL -> R.string.display_small
        DisplaySize.DEFAULT -> R.string.display_default
        DisplaySize.LARGE -> R.string.display_large
        DisplaySize.EXTRA_LARGE -> R.string.display_extra_large
    },
)

/** The live preview in the Appearance sheet, for tests. */
const val APPEARANCE_PREVIEW_TAG = "appearance-preview"

/** The Appearance sheet, opened from the top bar on every screen (home included). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSheet(choice: AppearanceChoice, onDismiss: () -> Unit) {
    // The sheet is a window of its own, which takes the phone's density again; the app's (display size included)
    // is handed in, so the sheet and its preview grow with the choice like the rest of the app.
    val density = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = StarColors.canvas,
    ) {
        CompositionLocalProvider(LocalDensity provides density) { AppearanceContent(choice, Modifier.navigationBarsPadding()) }
    }
}

/**
 * What the sheet holds. A pick applies at once to the whole app, the sheet included, so the preview tile and line
 * of text change as the person chooses.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceContent(choice: AppearanceChoice, modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState()) {
    Column(
        modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp).padding(bottom = StarSpace.xl),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Text(stringResource(R.string.appearance), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        SectionTitle(stringResource(R.string.display_size))
        SegmentedChoice(
            DisplaySize.entries.map { Segment(displaySizeName(it)) },
            selected = choice.size.ordinal,
            onSelect = { choice.onSize(DisplaySize.entries[it]) },
        )
        Text(stringResource(R.string.display_size_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        // Live preview: a tile and a line of text at the chosen size.
        // Hidden from TalkBack: it only shows what the chosen size looks like.
        Column(
            Modifier.fillMaxWidth().testTag(APPEARANCE_PREVIEW_TAG).clearAndSetSemantics { }.starCard().padding(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            Text(stringResource(R.string.appearance_preview), style = MaterialTheme.typography.labelSmall, color = StarColors.textMuted)
            StarTile(
                moduleName(Module.HOMEWORK), StarIcons.module(Module.HOMEWORK), TileAccents.of(Module.HOMEWORK), onClick = {},
                modifier = Modifier.widthIn(max = 200.dp).fillMaxWidth(), count = 2,
            )
            Text(stringResource(R.string.appearance_preview_text), style = MaterialTheme.typography.bodyLarge)
        }
        SectionTitle(stringResource(R.string.colours_mode))
        SegmentedChoice(
            DarkMode.entries.map { Segment(darkModeName(it)) },
            selected = choice.mode.ordinal,
            onSelect = { choice.onMode(DarkMode.entries[it]) },
        )
        // Vibration on confirmations: the app's own switch, on top of the phone's touch-feedback setting.
        Row(
            Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
                .toggleable(value = choice.haptics, role = Role.Switch, onValueChange = choice.onHaptics),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.haptics_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.haptics_note), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
            }
            Switch(
                checked = choice.haptics, onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = StarColors.emerald, checkedThumbColor = StarColors.surface),
            )
        }
        SectionTitle(stringResource(R.string.appearance_theme))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            StarThemeName.entries.forEach { t -> StarChip(themeName(t), selected = t == choice.theme, onClick = { choice.onTheme(t) }) }
        }
    }
}
