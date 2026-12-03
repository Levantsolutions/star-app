@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.starucation.app.ui.screens

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.heightIn
import com.starucation.app.ui.theme.MinTouchTarget
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.starucation.app.BuildConfig
import com.starucation.app.R
import com.starucation.app.ui.components.BrandLockup
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.update.BundleKind
import com.starucation.core.update.BundleStore
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.UpdateSummary
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

data class SettingsActions(
    val language: String,
    val onLanguage: (String) -> Unit,
    val theme: StarThemeName,
    val onTheme: (StarThemeName) -> Unit,
    val appLock: Boolean,
    val onAppLock: (Boolean) -> Unit,
    val schoolOrigin: String,
    val onSignOut: () -> Unit,
)

@Composable
fun SettingsScreen(padding: PaddingValues, a: SettingsActions, updater: ConfigUpdater, bundles: BundleStore, metered: () -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<UpdateSummary?>(null) }
    var checking by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var lastSuccess by remember { mutableStateOf(bundles.state.lastSuccessMillis) }

    LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(StarSpace.lg), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        item { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall) }

        item { SectionTitle(stringResource(R.string.settings_language)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                listOf("en" to R.string.language_en, "ar" to R.string.language_ar).forEach { (tag, label) ->
                    val chosen = a.language == tag
                    val modifier = Modifier.weight(1f).semantics { role = Role.RadioButton; selected = chosen }
                    if (chosen) PrimaryButton(stringResource(label), { }, modifier) else SecondaryButton(stringResource(label), { a.onLanguage(tag) }, modifier)
                }
            }
        }

        item { SectionTitle(stringResource(R.string.settings_theme)) }
        item {
            // Wraps at large text sizes instead of clipping (200% font scale).
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                StarThemeName.entries.forEach { t ->
                    FilterChip(selected = t == a.theme, onClick = { a.onTheme(t) }, label = { Text(themeName(t)) },
                        modifier = Modifier.heightIn(min = MinTouchTarget))
                }
            }
        }

        item { SectionTitle(stringResource(R.string.settings_notifications)) }
        item { Text(stringResource(R.string.settings_notifications_os), style = MaterialTheme.typography.bodyMedium) }
        item {
            SecondaryButton(stringResource(R.string.settings_open_os_settings), {
                context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
            })
        }

        item { SectionTitle(stringResource(R.string.settings_app_lock)) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.settings_app_lock_body), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = a.appLock, onCheckedChange = a.onAppLock,
                    colors = SwitchDefaults.colors(checkedTrackColor = StarColors.emerald, checkedThumbColor = StarColors.onDark))
            }
        }

        item { SectionTitle(stringResource(R.string.settings_privacy)) }
        item { QuietButton(stringResource(R.string.privacy_notice), { openInBrowser(context, a.schoolOrigin + "/privacy") }) }

        item { SectionTitle(stringResource(R.string.settings_about)) }
        item { BrandLockup(onBlue = false) }
        item { Text(stringResource(R.string.settings_versions, BuildConfig.VERSION_NAME, BuildConfig.CONTRACT_VERSION), style = MaterialTheme.typography.bodyMedium) }
        item {
            val bundleLine = BundleKind.entries.joinToString(" · ") { k -> bundleName(k) + " " + (bundles.current(k)?.version?.toString() ?: "0") }
            Text(bundleLine, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
        item {
            val last = lastSuccess
            Text(
                if (last == null) stringResource(R.string.settings_never_updated)
                else stringResource(R.string.settings_last_update, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last))),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            SecondaryButton(stringResource(R.string.settings_check_updates), {
                if (!checking) {
                    checking = true
                    scope.launch {
                        summary = com.starucation.app.update.UpdateScheduling.lock.withLock { updater.run(metered = metered()) }
                        lastSuccess = bundles.state.lastSuccessMillis
                        checking = false
                    }
                }
            })
        }
        summary?.let { s ->
            item {
                when {
                    s.upToDate -> Notice(stringResource(R.string.settings_up_to_date), NoticeTone.SUCCESS)
                    s.applied.isNotEmpty() -> Notice(stringResource(R.string.settings_updated, s.applied.map { bundleNameText(it) }.joinToString()), NoticeTone.SUCCESS)
                    else -> Notice(stringResource(R.string.settings_update_failed), NoticeTone.WARNING)
                }
            }
        }

        item { PrimaryButton(stringResource(R.string.settings_sign_out), { confirmSignOut = true }) }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.sign_out_confirm_title)) },
            text = { Text(stringResource(R.string.sign_out_confirm_body)) },
            confirmButton = { QuietButton(stringResource(R.string.settings_sign_out), { confirmSignOut = false; a.onSignOut() }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { confirmSignOut = false }) },
        )
    }
}

@Composable
private fun bundleName(k: BundleKind) = bundleNameText(k)

@Composable
private fun bundleNameText(k: BundleKind): String = stringResource(
    when (k) {
        BundleKind.APP_CONFIG -> R.string.bundle_app_config
        BundleKind.STRINGS -> R.string.bundle_strings
        BundleKind.BRAND -> R.string.bundle_brand
        BundleKind.DEMO -> R.string.bundle_demo
    }
)
