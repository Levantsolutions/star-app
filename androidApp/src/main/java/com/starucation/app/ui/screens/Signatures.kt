package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.rememberConfirmHaptic
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.SignRequest
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate

/**
 * Documents to sign (journey 14.1). The document a Today line opened comes first, with its Sign
 * button, so a guardian signs a permission slip in two taps. Each document is signed on its own.
 */
@Composable
fun SignaturesScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshSignRequests() }
    val months = monthNames()
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.module_signatures)) }
        item { Text(stringResource(R.string.signatures_sub), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted) }
        if (state.justSigned != null) item { Confirmation(stringResource(R.string.sign_done)) }
        state.actionProblem?.let { e -> item { Notice(stringResource(R.string.action_failed, problemText(e)), NoticeTone.ERROR) } }
        keptNote(state.signRequests) { model.refreshSignRequests() }
        when (val s = state.signRequests) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(s.error) { model.refreshSignRequests() } }
            is Load.Ready -> {
                val list = s.value.sortedByDescending { it.id == focusId && !it.signed }
                if (list.none { !it.signed }) item { CenteredMessage(stringResource(R.string.signatures_empty)) }
                items(list, key = { it.id }) { request -> SignCard(request, months, onSign = { model.sign(request.id) }) }
            }
        }
    }
}

@Composable
private fun SignCard(request: SignRequest, months: MonthNames, onSign: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Text(request.title, style = MaterialTheme.typography.titleMedium)
        val details = listOfNotNull(
            request.childName?.let { stringResource(R.string.sign_for_child, isolate(it)) },
            request.due?.let { stringResource(R.string.today_due, formatCalendarDate(it, months)) },
        )
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        if (request.signed) {
            StatusBadge(stringResource(R.string.sign_signed), NoticeTone.SUCCESS)
        } else {
            val confirm = rememberConfirmHaptic()
            PrimaryButton(stringResource(R.string.sign_button), { confirm(); onSign() })
        }
    }
}
