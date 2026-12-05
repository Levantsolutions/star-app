@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.starucation.app.ui.screens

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.FormScreen
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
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
fun DemoPickerScreen(vm: AppViewModel) = DemoPickerContent(vm.demoDataset(), null, vm::endDemo, vm::startDemo, vm::resetDemoProgress)

/** The picker without the view model; [initialSchool] opens it at the role step (screenshot tests). */
@Composable
fun DemoPickerContent(
    data: DemoDataset, initialSchool: String?, onEnd: () -> Unit, onStart: (String) -> Unit, onReset: (() -> Unit)? = null,
) {
    var schoolId by rememberSaveable { mutableStateOf(initialSchool) }
    var wasReset by rememberSaveable { mutableStateOf(false) }
    val chosen = schoolId
    FormScreen(
        title = stringResource(if (chosen == null) R.string.demo_choose_school else R.string.demo_choose_role),
        onBack = { if (chosen == null) onEnd() else schoolId = null },
    ) {
        Notice(stringResource(R.string.demo_intro), NoticeTone.INFO)
        if (chosen == null) {
            data.schools.forEach { s -> ActionRow(s.name, null, stringResource(R.string.demo_badge), onClick = { schoolId = s.id }) }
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
 * The demo line under the school row of the top bar: a "Demo" tag, who you are, and only "Switch role" and
 * "End demo" (D-054). Reset is on the role picker. Quiet text buttons, so the screen's amber action stays the only one.
 */
@Composable
fun DemoBar(label: String, onSwitch: () -> Unit, onEnd: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = StarSpace.lg, end = StarSpace.sm, bottom = StarSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(StarSpace.xs),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(Modifier.heightIn(min = MinTouchTarget).weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.demo_badge),
                color = StarColors.warning, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.background(StarColors.sunSurface, RoundedCornerShape(StarRadius.pill))
                    .border(1.dp, StarColors.sunBorder, RoundedCornerShape(StarRadius.pill))
                    .padding(horizontal = StarSpace.sm, vertical = StarSpace.xxs),
            )
            Text(
                label, style = MaterialTheme.typography.labelMedium, color = StarColors.textMuted,
                modifier = Modifier.padding(start = StarSpace.sm), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        QuietButton(stringResource(R.string.demo_switch_role), onSwitch)
        QuietButton(stringResource(R.string.demo_end), onEnd)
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
