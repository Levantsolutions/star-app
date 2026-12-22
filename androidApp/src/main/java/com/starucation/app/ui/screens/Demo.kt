@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.starucation.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as SemanticsRole
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.LocalDisplaySize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.StarDropdownMenu
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.demo.DemoDataset
import com.starucation.core.model.Role

/**
 * "Explore a demo school": choose one of the three made-up schools, then a role.
 * No email, password, profile or account screen (owner decision).
 */
@Composable
fun DemoPickerScreen(vm: AppViewModel, schoolId: String?) =
    DemoPickerContent(vm.demoDataset(), schoolId, vm::endDemo, vm::startDemo, vm::resetDemoProgress, onSchool = vm::openDemo)

/**
 * The picker without the view model: the school list, or the role step of [schoolId]. The role step shows in that
 * school's language (the caller wraps it, as for the demo itself).
 */
@Composable
fun DemoPickerContent(
    data: DemoDataset, schoolId: String?, onEnd: () -> Unit, onStart: (String) -> Unit, onReset: (() -> Unit)? = null,
    onSchool: (String?) -> Unit = {},
) {
    var wasReset by rememberSaveable(schoolId) { mutableStateOf(false) }
    val chosen = schoolId
    FormScreen(
        title = stringResource(if (chosen == null) R.string.demo_choose_school else R.string.demo_choose_role),
        onBack = { if (chosen == null) onEnd() else onSchool(null) },
    ) {
        Notice(stringResource(R.string.demo_intro), NoticeTone.INFO)
        if (chosen == null) {
            data.schools.forEach { s -> ActionRow(s.name, null, stringResource(R.string.demo_badge), onClick = { onSchool(s.id) }) }
        } else {
            SectionTitle(data.school(chosen).name)
            Role.entries.forEach { role ->
                val persona = data.personasOf(chosen).first { it.role == role }
                ActionRow(roleName(role), persona.name, null, onClick = { onStart(persona.id) })
            }
            if (onReset != null) {
                if (wasReset) Notice(stringResource(R.string.demo_reset_done), NoticeTone.SUCCESS)
                QuietButton(stringResource(R.string.demo_reset), onClick = { onReset(); wasReset = true })
            }
        }
    }
}

/**
 * The demo line under the school row of the top bar (D-054, D-057). At the default sizes: a "Demo" tag, who you are,
 * "Switch role" and "End demo" as quiet text buttons. At large sizes it collapses into one "Demo" chip that opens
 * the same two actions, so the top stays compact. "Reset demo" is on the role picker.
 */
@Composable
fun DemoBar(label: String, onSwitch: () -> Unit, onEnd: () -> Unit) {
    val compact = LocalDisplaySize.current >= DisplaySize.LARGE || LocalDensity.current.fontScale >= COMPACT_FONT_SCALE
    if (compact) {
        CompactDemoChip(label, onSwitch, onEnd)
        return
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(start = StarSpace.lg, end = StarSpace.sm, bottom = StarSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(StarSpace.xs),
        verticalArrangement = Arrangement.Center,
    ) {
        // The tag and the role keep their natural width; if the line is full, the buttons move to the next line.
        Row(Modifier.heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
            DemoTag()
            Text(
                label, style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted,
                modifier = Modifier.padding(start = StarSpace.sm), softWrap = false,
            )
        }
        QuietButton(stringResource(R.string.demo_switch_role), onSwitch)
        QuietButton(stringResource(R.string.demo_end), onEnd)
    }
}

private const val COMPACT_FONT_SCALE = 1.3f

@Composable
private fun DemoTag(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.demo_badge),
        color = StarColors.warning, style = MaterialTheme.typography.labelSmall,
        modifier = modifier.background(StarColors.sunSurface, RoundedCornerShape(StarRadius.pill))
            .border(1.dp, StarColors.sunBorder, RoundedCornerShape(StarRadius.pill))
            .padding(horizontal = StarSpace.sm, vertical = StarSpace.xxs),
    )
}

/** One chip, "Demo · Guardian", that opens "Switch role" and "End demo". */
@Composable
private fun CompactDemoChip(label: String, onSwitch: () -> Unit, onEnd: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = StarSpace.md, bottom = StarSpace.xs)) {
        Row(
            Modifier.heightIn(min = MinTouchTarget).clip(RoundedCornerShape(StarRadius.pill))
                .clickable(onClickLabel = stringResource(R.string.demo_controls), role = SemanticsRole.DropdownList) { open = true }
                .padding(horizontal = StarSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
        ) {
            DemoTag()
            Text(label, style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted, softWrap = false)
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = StarColors.textMuted, modifier = Modifier.size(20.dp))
        }
        StarDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.demo_switch_role)) }, onClick = { open = false; onSwitch() })
            DropdownMenuItem(text = { Text(stringResource(R.string.demo_end)) }, onClick = { open = false; onEnd() })
        }
    }
}

@Composable
fun roleName(role: Role): String = stringResource(
    when (role) {
        Role.PRINCIPAL -> R.string.role_principal
        Role.VICE_PRINCIPAL -> R.string.role_vice_principal
        Role.BOARD -> R.string.role_board
        Role.STAFF -> R.string.role_staff
        Role.TEACHER -> R.string.role_teacher
        Role.GUARDIAN -> R.string.role_guardian
        Role.STUDENT -> R.string.role_student
    }
)
