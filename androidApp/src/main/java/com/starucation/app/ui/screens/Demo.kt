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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
fun DemoPickerScreen(vm: AppViewModel) = DemoPickerContent(vm.demoDataset(), null, vm::endDemo, vm::startDemo)

/** The picker without the view model; [initialSchool] opens it at the role step (screenshot tests). */
@Composable
fun DemoPickerContent(data: DemoDataset, initialSchool: String?, onEnd: () -> Unit, onStart: (String) -> Unit) {
    var schoolId by rememberSaveable { mutableStateOf(initialSchool) }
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
        }
    }
}

/** The demo bar: always visible, "Switch role" and "End demo" in the amber CTA colour; "Reset demo" secondary. */
@Composable
fun DemoBar(label: String, onSwitch: () -> Unit, onReset: () -> Unit, onEnd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(StarColors.ink).padding(horizontal = StarSpace.md, vertical = StarSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.demo_badge),
            color = StarColors.ink, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.background(StarColors.sun, RoundedCornerShape(StarRadius.sm)).padding(horizontal = StarSpace.sm, vertical = StarSpace.xxs),
        )
        Text(
            label, color = StarColors.onDark, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = StarSpace.sm).weight(1f), maxLines = 1,
        )
    }
    FlowRow(
        Modifier.fillMaxWidth().background(StarColors.ink).padding(start = StarSpace.md, end = StarSpace.md, bottom = StarSpace.sm),
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        DemoBarButton(stringResource(R.string.demo_switch_role), amber = true, onSwitch)
        DemoBarButton(stringResource(R.string.demo_reset), amber = false, onReset)
        DemoBarButton(stringResource(R.string.demo_end), amber = true, onEnd)
    }
}

@Composable
private fun DemoBarButton(text: String, amber: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = MinTouchTarget).border(2.dp, StarColors.onDark, RoundedCornerShape(StarRadius.md)),
        shape = RoundedCornerShape(StarRadius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (amber) StarColors.amberCta else StarColors.onDark,
            contentColor = if (amber) StarColors.onDark else StarColors.ink,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelMedium) }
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
