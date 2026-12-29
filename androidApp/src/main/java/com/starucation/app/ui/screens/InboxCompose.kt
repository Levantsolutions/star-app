package com.starucation.app.ui.screens

import com.starucation.core.state.ComposeGates
import com.starucation.core.state.ComposeModel
import com.starucation.core.state.ComposeOffer
import com.starucation.core.state.ComposeState
import com.starucation.core.state.Load
import com.starucation.core.state.NewDraft
import com.starucation.app.ui.components.PrivateTextInput
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import com.starucation.app.R
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.isolate
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.data.MailDirectory

/*
 * A new inbox message (NATIVE-INBOX-RECIPIENTS-1, D-119): whom to, from the school's own list, filtered on the phone;
 * a subject; the text; up to the contract's attachments. The school's safeguarding lines show as its website shows
 * them. Names and labels are the school's text, shown with automatic direction and never logged or notified.
 */

/** Under the folders: the way to a new message, or why there is none, or nothing where the account may not write. */
internal fun LazyListScope.newMessageEntry(state: ComposeState, mayCompose: Boolean, compose: ComposeModel) {
    when {
        !mayCompose -> Unit
        state.offer == ComposeOffer.ON_WEBSITE -> item(key = "new:web") { FamilyMuted(stringResource(R.string.inbox_new_on_web)) }
        state.offer == ComposeOffer.READ_ONLY -> item(key = "new:read") { FamilyMuted(stringResource(R.string.inbox_new_read_only)) }
        else -> item(key = "new:start") {
            QuietButton(stringResource(if (state.draft != null) R.string.inbox_new_continue else R.string.inbox_new), compose::start)
        }
    }
}

/** The new-message page, drawn in place of the folder while it is open. Back keeps what was written. */
@Composable
internal fun NewMessagePage(padding: PaddingValues, state: ComposeState, compose: ComposeModel) {
    BackHandler { compose.close() }
    // Leaving the tab leaves the page too, so the list of people is never held once it is off screen (D-119).
    DisposableEffect(Unit) { onDispose { compose.close() } }
    val d = state.draft ?: return
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), compose::close) }
        item { Text(stringResource(R.string.inbox_new_heading), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        when (val l = state.directory) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item {
                Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                    Notice(problemText(l.error), NoticeTone.ERROR)
                    QuietButton(stringResource(R.string.attendance_try_again), { compose.reload() })
                    QuietButton(stringResource(R.string.notices_discard), compose::discard)
                }
            }
            is Load.Ready -> {
                safeguardingLines(l.value, d)
                chooser(l.value, state, d, compose)
                item(key = "new:form") { NewMessageForm(d, state, compose) }
            }
        }
    }
}

/** The school's own lines: its account monitoring always; its screening of mail to pupils whenever a pupil is addressed. */
private fun LazyListScope.safeguardingLines(dir: MailDirectory, d: NewDraft) {
    if (dir.monitored) item(key = "new:monitored") { Notice(stringResource(R.string.inbox_new_monitored), NoticeTone.INFO) }
    if (dir.staffScreened && d.mail.reachesPupils) item(key = "new:screened") { Notice(stringResource(R.string.inbox_new_screened), NoticeTone.INFO) }
}

/** Who is chosen (tap to take off), the search, then the groups and people that match. */
@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.chooser(dir: MailDirectory, state: ComposeState, d: NewDraft, compose: ComposeModel) {
    item(key = "new:to") {
        Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            Text(stringResource(R.string.inbox_new_to), style = MaterialTheme.typography.titleSmall)
            if (d.to.isEmpty() && d.groups.isEmpty()) FamilyMuted(stringResource(R.string.inbox_new_none_chosen))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                d.groups.forEach { g -> ChosenChip(g.label, !state.sending) { compose.toggle(g) } }
                d.to.forEach { c -> ChosenChip(c.name, !state.sending) { compose.toggle(c) } }
            }
            if (d.noOne) Notice(stringResource(R.string.inbox_new_no_one), NoticeTone.ERROR)
            if (d.unusable) Notice(stringResource(R.string.inbox_new_refused), NoticeTone.ERROR)
            if (d.tooMany) Notice(stringResource(R.string.inbox_new_too_many), NoticeTone.ERROR)
        }
    }
    if (dir.users.isEmpty() && dir.groups.isEmpty()) {
        item(key = "new:nobody") { Notice(stringResource(R.string.inbox_new_nobody), NoticeTone.INFO) }
        return
    }
    item(key = "new:search") {
        // Names of staff and children: the keyboard is asked not to learn them (MASVS-GAP-3).
        PrivateTextInput(state.query, compose::search) { guarded, privateField ->
            OutlinedTextField(
                value = state.query, onValueChange = guarded, singleLine = true, enabled = !state.sending,
                label = { Text(stringResource(R.string.inbox_new_search)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = privateField then Modifier.fillMaxWidth(),
            )
        }
    }
    val (groups, people) = ComposeGates.matching(dir, state.query)
    if (groups.isEmpty() && people.isEmpty()) item(key = "new:nomatch") { FamilyMuted(stringResource(R.string.inbox_new_no_match)) }
    if (groups.isNotEmpty()) item(key = "new:groups") { Text(stringResource(R.string.inbox_new_groups), style = MaterialTheme.typography.titleSmall) }
    items(groups, key = { "g:${it.id}" }) { g ->
        Pick(
            g.label, pluralStringResource(R.plurals.inbox_new_group_count, g.count, g.count),
            d.groups.any { it.id == g.id }, !state.sending,
        ) { compose.toggle(g) }
    }
    if (people.isNotEmpty()) item(key = "new:people") { Text(stringResource(R.string.inbox_new_people), style = MaterialTheme.typography.titleSmall) }
    items(people.take(ComposeGates.SHOWN), key = { "u:${it.id}" }) { c ->
        Pick(c.name, c.roleLabel, d.to.any { it.id == c.id }, !state.sending) { compose.toggle(c) }
    }
    if (people.size > ComposeGates.SHOWN) {
        item(key = "new:more") { FamilyMuted(stringResource(R.string.inbox_new_more, ComposeGates.SHOWN.toString(), people.size.toString())) }
    }
}

/** One person or group: a tick, the name and a quieter second line. The row is the target, read as a checkbox. */
@Composable
private fun Pick(name: String, detail: String, chosen: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).toggleable(chosen, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Checkbox(checked = chosen, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(standalone(name), style = MaterialTheme.typography.bodyLarge.ownDirection())
            if (detail.isNotBlank()) FamilyMuted(standalone(detail), ownDirection = true)
        }
    }
}

/** The subject, the text, the attachments, then Send and Discard, as a reply has them. */
@Composable
private fun NewMessageForm(d: NewDraft, state: ComposeState, compose: ComposeModel) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        // The subject and the text can hold a child's health or personal details: no copy, no keyboard learning, no
        // autocorrect (MASVS-GAP-3).
        PrivateTextInput(d.subject, compose::editSubject) { guarded, privateField ->
            OutlinedTextField(
                value = d.subject, onValueChange = guarded, singleLine = true, enabled = !state.sending,
                isError = d.noSubject || d.subjectTooLong, label = { Text(stringResource(R.string.inbox_new_subject)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = privateField then Modifier.fillMaxWidth(),
            )
        }
        if (d.noSubject) Notice(stringResource(R.string.inbox_new_subject_empty), NoticeTone.ERROR)
        if (d.subjectTooLong) Notice(stringResource(R.string.inbox_new_subject_too_long), NoticeTone.ERROR)
        PrivateTextInput(d.text, compose::editText) { guarded, privateField ->
            OutlinedTextField(
                value = d.text, onValueChange = guarded, minLines = 5, enabled = !state.sending,
                isError = d.empty || d.tooLong, label = { Text(stringResource(R.string.inbox_new_body)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = privateField then Modifier.fillMaxWidth(),
            )
        }
        if (d.empty) Notice(stringResource(R.string.inbox_new_empty), NoticeTone.ERROR)
        if (d.tooLong) Notice(stringResource(R.string.inbox_new_too_long), NoticeTone.ERROR)
        ReceiptsField(
            d.files, compose::attach, compose.attachmentLimits, camera = false, enabled = !state.sending, use = FileUse.ATTACHMENTS,
            onReading = compose::readingFile,
        )
        state.sendProblem?.let { Notice(newProblemText(it, hadFiles = d.files.isNotEmpty()), NoticeTone.ERROR) }
        when {
            state.sending -> FamilyMuted(stringResource(R.string.notices_sending))
            d.reading -> FamilyMuted(stringResource(R.string.inbox_reading_file))
            else -> {
                PrimaryButton(stringResource(R.string.inbox_new_send), compose::send)
                QuietButton(stringResource(R.string.notices_discard), compose::discard)
            }
        }
    }
}

/** A fixed message for each refusal; the school's own error text is never shown. A send that may have gone says so. */
@Composable
private fun newProblemText(e: ApiError, hadFiles: Boolean): String = when (e) {
    is ApiError.Invalid -> stringResource(if (hadFiles) R.string.inbox_new_files_refused else R.string.inbox_new_refused)
    is ApiError.Conflict, ApiError.NotFound -> stringResource(R.string.inbox_new_refused)
    ApiError.Offline, ApiError.ServiceUnreachable, is ApiError.Server -> stringResource(R.string.inbox_new_unsure)
    else -> problemText(e)
}

/** One chosen person or group: tapping takes it off, and TalkBack says so. */
@Composable
private fun ChosenChip(name: String, enabled: Boolean, onRemove: () -> Unit) {
    val label = stringResource(R.string.inbox_new_remove, name)
    StarChip(
        isolate(name), selected = true, onClick = onRemove, enabled = enabled,
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick(label) { onRemove(); true }
            if (!enabled) disabled()
        },
    )
}
