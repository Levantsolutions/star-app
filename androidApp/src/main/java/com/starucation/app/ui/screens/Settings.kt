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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import com.starucation.app.BuildConfig
import com.starucation.app.R
import com.starucation.app.ui.components.BrandLockup
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.RecoveryHint
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.UpdateOutcome
import com.starucation.core.update.UpdateSummary
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Settings for a signed-in person. The language is chosen under More > Language, also in the demo. */
data class SettingsActions(
    val theme: StarThemeName,
    val onTheme: (StarThemeName) -> Unit,
    val appLock: Boolean,
    val onAppLock: (Boolean) -> Unit,
    /** False when the phone has no screen lock: the app lock cannot ask for anything, so it is off and says why (D-142). */
    val appLockAvailable: Boolean = true,
    val schoolOrigin: String,
    val onSignOut: () -> Unit,
    /** Shown only when the capability answer lists `account.password` / `account.recovery` with write access. */
    val canChangePassword: Boolean = false,
    val canRenewCodes: Boolean = false,
    val onAccount: (AccountFlow.Task) -> Unit = {},
    /** The password was just changed here: other sessions were signed out. */
    val passwordChanged: Boolean = false,
    /** A recovery code was used or few are left: a notice above "Get new recovery codes" until new ones are issued (D-115). */
    val recoveryHint: RecoveryHint.Reason? = null,
    /** The config in use is past its expiry: still used, marked stale, and the update keeps retrying (D-114). */
    val configStale: Boolean = false,
    /** A newer config was applied by "Check now": its kill switches take effect at once, as on pull to refresh. */
    val onConfigUpdated: () -> Unit = {},
)

@Composable
fun SettingsScreen(padding: PaddingValues, a: SettingsActions, updater: ConfigUpdater?, bundles: ConfigStore, metered: () -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<UpdateSummary?>(null) }
    var checking by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var lastSuccess by remember { mutableStateOf(bundles.state.lastSuccessMillis) }

    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.settings_title)) }

        item { SectionTitle(stringResource(R.string.settings_theme)) }
        item {
            // Wraps at large text sizes instead of clipping (200% font scale).
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                StarThemeName.entries.forEach { t ->
                    StarChip(themeName(t), selected = t == a.theme, onClick = { a.onTheme(t) })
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
            // The whole row is the switch, so TalkBack reads the label with its state.
            Row(
                Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
                    .toggleable(value = a.appLock, enabled = a.appLockAvailable, role = Role.Switch, onValueChange = a.onAppLock),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.settings_app_lock_body), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = a.appLock, onCheckedChange = null, enabled = a.appLockAvailable,
                    colors = SwitchDefaults.colors(checkedTrackColor = StarColors.emerald, checkedThumbColor = StarColors.surface))
            }
        }
        if (!a.appLockAvailable) {
            item { Text(stringResource(R.string.settings_app_lock_needs_screen_lock), style = MaterialTheme.typography.bodyMedium) }
        }

        accountSection(a)

        item { SectionTitle(stringResource(R.string.settings_privacy)) }
        item { QuietButton(stringResource(R.string.privacy_notice), { openInBrowser(context, a.schoolOrigin + "/privacy") }) }

        item { SectionTitle(stringResource(R.string.settings_about)) }
        item { BrandLockup(onBlue = false) }
        item {
            val versions = stringResource(R.string.settings_versions, leftToRight(BuildConfig.VERSION_NAME), leftToRight(BuildConfig.CONTRACT_VERSION))
            Text(versions, style = MaterialTheme.typography.bodyMedium)
        }
        item {
            // A memory read: the store keeps the bundle after start-up has read it for the kill switches (PERF-8).
            val version = bundles.current()?.version?.toString() ?: stringResource(R.string.settings_config_builtin)
            val bundleLine = stringResource(R.string.settings_config_version, version)
            Text(bundleLine, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
        if (a.configStale && summary?.outcome != UpdateOutcome.UPDATED) {
            item { Notice(stringResource(R.string.settings_config_stale), NoticeTone.WARNING) }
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
                        // Off the main thread: the run writes the bundle and may check a large demo file.
                        summary = updater?.let { u ->
                            withContext(Dispatchers.IO) {
                                try {
                                    com.starucation.app.update.UpdateScheduling.lock.withLock { u.run(metered = metered()) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (ignored: Exception) {
                                    null
                                }
                            }
                        } ?: UpdateSummary(UpdateOutcome.FAILED)
                        if (summary?.outcome == UpdateOutcome.UPDATED) a.onConfigUpdated()
                        lastSuccess = bundles.state.lastSuccessMillis
                        checking = false
                    }
                }
            })
        }
        summary?.let { s ->
            item {
                when (s.outcome) {
                    UpdateOutcome.UP_TO_DATE -> Notice(stringResource(R.string.settings_up_to_date), NoticeTone.SUCCESS)
                    UpdateOutcome.UPDATED -> Notice(stringResource(R.string.settings_updated), NoticeTone.SUCCESS)
                    UpdateOutcome.REJECTED, UpdateOutcome.FAILED -> Notice(stringResource(R.string.settings_update_failed), NoticeTone.WARNING)
                }
            }
        }

        item { PrimaryButton(stringResource(R.string.settings_sign_out), { confirmSignOut = true }) }
    }

    if (confirmSignOut) {
        StarAlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = stringResource(R.string.sign_out_confirm_title),
            text = stringResource(R.string.sign_out_confirm_body),
            confirmButton = { QuietButton(stringResource(R.string.settings_sign_out), { confirmSignOut = false; a.onSignOut() }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { confirmSignOut = false }) },
        )
    }
}

private fun recoveryHintBody(reason: RecoveryHint.Reason) = when (reason) {
    RecoveryHint.Reason.USED_ONE -> R.string.recovery_hint_used_body
    RecoveryHint.Reason.FEW_LEFT -> R.string.recovery_hint_few_body
}

/**
 * Shown once after a step-up by recovery code, or a sign-in with few codes left (D-115). Says where new codes come
 * from: Settings > Account when the capability answer allows it here ([inApp]), else the school website.
 */
@Composable
fun RecoveryHintDialog(reason: RecoveryHint.Reason, inApp: Boolean, onSeen: () -> Unit) {
    val title = when (reason) {
        RecoveryHint.Reason.USED_ONE -> R.string.recovery_hint_used_title
        RecoveryHint.Reason.FEW_LEFT -> R.string.recovery_hint_few_title
    }
    val where = stringResource(if (inApp) R.string.recovery_hint_in_app else R.string.recovery_hint_on_web)
    StarAlertDialog(
        onDismissRequest = onSeen,
        title = stringResource(title),
        text = stringResource(recoveryHintBody(reason)) + " " + where,
        confirmButton = { QuietButton(stringResource(R.string.recovery_hint_ok), onSeen) },
    )
}

/** Password, recovery codes and the D-115 recovery-code notice. Shown only when one of them applies. */
private fun LazyListScope.accountSection(a: SettingsActions) {
    if (a.canChangePassword || a.canRenewCodes || a.passwordChanged || a.recoveryHint != null) {
        item { SectionTitle(stringResource(R.string.settings_account)) }
        if (a.passwordChanged) item { Notice(stringResource(R.string.account_password_changed), NoticeTone.SUCCESS) }
        if (a.canChangePassword) {
            item { SecondaryButton(stringResource(R.string.account_change_password), { a.onAccount(AccountFlow.Task.PASSWORD) }) }
        }
        // D-115: the notice stays here until new codes are shown; where the app cannot issue them it names the website.
        a.recoveryHint?.let { reason ->
            item {
                val body = stringResource(recoveryHintBody(reason))
                Notice(if (a.canRenewCodes) body else body + " " + stringResource(R.string.recovery_hint_on_web), NoticeTone.WARNING)
            }
        }
        if (a.canRenewCodes) {
            item { SecondaryButton(stringResource(R.string.account_new_codes), { a.onAccount(AccountFlow.Task.RECOVERY_CODES) }) }
        }
    }
}
