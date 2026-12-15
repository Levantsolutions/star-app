package com.starucation.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.isolate
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace

/**
 * The app's language (More > Language). [chosen] is null when the app follows the phone's language, which is the
 * default; a choice is kept on this phone (Android's per-app language from Android 13, the app's own setting before).
 * [shown] is the row marked as in use: the choice, or inside a demo the school's language the demo shows (D-107).
 */
data class LanguageChoice(val chosen: AppLanguage?, val shown: AppLanguage? = chosen, val onChoose: (AppLanguage?) -> Unit)

/** What the More screen's Language row says: the chosen language in its own name, or "Same as phone". */
@Composable
fun languageSummary(choice: LanguageChoice): String =
    choice.shown?.let { isolate(stringResource(it.label)) } ?: stringResource(R.string.language_system)

@Composable
fun LanguageScreen(padding: PaddingValues, choice: LanguageChoice, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    // Each language is named in itself ("Deutsch", "العربية"), so it can be found whatever the app is showing.
    val options: List<Pair<AppLanguage?, String>> =
        listOf<Pair<AppLanguage?, String>>(null to stringResource(R.string.language_system)) +
            AppLanguage.entries.map { it to stringResource(it.label) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        item {
            Text(
                stringResource(R.string.settings_language), style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }
        item { Text(stringResource(R.string.language_note), style = MaterialTheme.typography.bodyMedium, color = StarColors.textMuted) }
        item {
            androidx.compose.foundation.layout.Column(Modifier.selectableGroup()) {
                options.forEach { (language, name) -> LanguageRow(name, language == choice.shown) { choice.onChoose(language) } }
            }
        }
    }
}

@Composable
private fun LanguageRow(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = StarSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        // The row is the control; the radio only shows the state, so TalkBack reads one item per language.
        RadioButton(
            selected = selected, onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = LocalStarPalette.current.accent.brand, unselectedColor = StarColors.textMuted),
        )
        Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
    }
}
