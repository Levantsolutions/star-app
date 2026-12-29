package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.MailList
import com.starucation.core.state.InboxState
import com.starucation.core.state.ReplyDraft
import com.starucation.core.state.InboxModel
import com.starucation.core.state.ComposeGates
import com.starucation.core.state.Load
import com.starucation.app.ui.components.PrivateTextInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Confirmation
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.format.formatCalendarDate

/** At most this many lines of a preview on a card; the whole message opens on the school's website. */
private const val PREVIEW_LINES = 3

/** The reply's count shows from this many characters before the contract's limit. */
private const val REPLY_COUNT_FROM = 500

/**
 * The school inbox (step 1.2, feature `inbox`; wiring steps 3d-4a and 3d-4b): a folder at a time, each message as
 * its sender, subject, preview and day, and a reply to a received message where the answer allows writing. The
 * contract serves no message page and no mark-read, so the screen says the whole message opens on the school's
 * website. A new message (D-119) is written on its own page (InboxCompose.kt) for the roles the contract allows. When
 * the school's safeguarding review flags a reply or a new message, its notice shows exactly as returned. Subjects,
 * previews, names and replies are shown as plain text and never logged or notified.
 */
@Composable
fun InboxScreen(padding: PaddingValues, model: ShellModel, list: LazyListState = rememberLazyListState()) {
    val state by model.inbox.state.collectAsState()
    val compose by model.inbox.compose.state.collectAsState()
    LaunchedEffect(Unit) { model.inbox.refresh() }
    val shell = model.state.collectAsState().value
    val zone = shell.schoolTimeZone
    val canReply = model.isDemo || shell.engine.canWriteFeature(PlatformFeatures.INBOX)
    if (compose.open) {
        NewMessagePage(padding, compose, model.inbox.compose)
        return
    }
    val mayCompose = ComposeGates.mayCompose(shell.me?.role, canReply) && state.reply == null && !state.sending
    val scroll = list
    // After a reply, the confirmation or the school's safeguarding notice sits just under the heading and folders: go
    // back to the top so it is in view with the heading that names the screen.
    LaunchedEffect(state.sent) { if (state.sent != null) scroll.animateScrollToItem(0) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_messages), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { FolderChips(state.folder) { model.inbox.open(it) } }
        newMessageEntry(compose, mayCompose, model.inbox.compose)
        // The note stays whatever the list does (loading, failed, another folder), so a school's notice never vanishes.
        state.sent?.let { sent -> item(key = "reply:sent") { SentNote(sent, state.sentNew) } }
        // A draft whose message is not in the list (a later page, or gone) is shown on its own, so it can still be
        // sent or discarded.
        val listed = (state.list as? Load.Ready)?.value?.items.orEmpty()
        state.reply?.takeIf { d -> state.folder == MailFolder.INBOX && listed.none { it.id == d.to.id } }?.let { d ->
            item(key = "reply:draft") {
                Column {
                    MailCard(d.to, sent = false, zone, onReply = null)
                    ReplyForm(d, state, model.inbox)
                }
            }
        }
        keptNote(state.list) { model.inbox.refresh() }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(l.error, familyProblem(l.error)) { model.inbox.refresh() } }
            is Load.Ready -> mailList(l.value, state, zone, canReply, model.inbox)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderChips(folder: MailFolder, onFolder: (MailFolder) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        MailFolder.entries.forEach { f -> StarChip(stringResource(folderName(f)), selected = f == folder, onClick = { onFolder(f) }) }
    }
}

private fun folderName(f: MailFolder) = when (f) {
    MailFolder.INBOX -> R.string.inbox_folder_inbox
    MailFolder.SENT -> R.string.inbox_folder_sent
    MailFolder.STARRED -> R.string.inbox_folder_starred
    MailFolder.ARCHIVED -> R.string.inbox_folder_archived
}

private fun emptyText(f: MailFolder) = when (f) {
    MailFolder.INBOX -> R.string.inbox_none_inbox
    MailFolder.SENT -> R.string.inbox_none_sent
    MailFolder.STARRED -> R.string.inbox_none_starred
    MailFolder.ARCHIVED -> R.string.inbox_none_archived
}

private fun LazyListScope.mailList(list: MailList, state: InboxState, zone: String?, canReply: Boolean, model: InboxModel) {
    if (list.items.isEmpty()) {
        item { CenteredMessage(stringResource(emptyText(state.folder))) }
        return
    }
    if (state.folder == MailFolder.INBOX && list.unread > 0) {
        item { FamilyMuted(pluralStringResource(R.plurals.today_unread_messages, list.unread, list.unread)) }
    }
    items(list.items, key = { it.id }) { m ->
        val offer = canReply && state.reply == null && !state.sending && m.canReply(state.folder)
        Column {
            MailCard(m, sent = state.folder == MailFolder.SENT, zone, onReply = if (offer) ({ model.startReply(m) }) else null)
            state.reply?.takeIf { it.to.id == m.id && state.folder == MailFolder.INBOX }?.let { ReplyForm(it, state, model) }
        }
    }
    state.moreProblem?.let { item { Notice(familyProblem(it), NoticeTone.ERROR) } }
    if (list.more) {
        item {
            if (state.loadingMore) FamilyMuted(stringResource(R.string.inbox_loading_more)) else QuietButton(stringResource(R.string.inbox_more), model::more)
        }
    }
    item { FamilyMuted(stringResource(R.string.inbox_web_note)) }
}

/** One message: who it is from (or, in Sent, who it went to), the subject, the preview, the day and its marks. */
@Composable
private fun MailCard(m: MailItem, sent: Boolean, zone: String?, onReply: (() -> Unit)?) {
    val months = monthNames()
    FamilyCard {
        val marks = listOfNotNull(
            stringResource(R.string.inbox_unread).takeIf { m.unread && !sent },
            stringResource(R.string.inbox_starred).takeIf { m.starred },
            schoolDate(m.createdAt, zone)?.let { formatCalendarDate(it, months) },
        )
        if (marks.isNotEmpty()) FamilyMuted(marks.joinToString(" · "))
        // Each line stands alone, so it keeps its own direction (A11Y-4).
        Text(if (sent) recipients(m) else standalone(m.sender.name), style = MaterialTheme.typography.bodyMedium.ownDirection())
        Text(
            standalone(m.subject.ifBlank { stringResource(R.string.inbox_no_subject) }),
            style = MaterialTheme.typography.titleMedium.ownDirection(),
            fontWeight = if (m.unread && !sent) FontWeight.Bold else null,
            color = StarColors.ink,
        )
        if (m.preview.isNotBlank()) {
            Text(standalone(m.preview), style = MaterialTheme.typography.bodyMedium.ownDirection(), maxLines = PREVIEW_LINES, overflow = TextOverflow.Ellipsis)
        }
        if (m.replyCount > 0) FamilyMuted(pluralStringResource(R.plurals.inbox_replies, m.replyCount, m.replyCount))
        onReply?.let { QuietButton(stringResource(R.string.inbox_reply), it) }
    }
}

/**
 * A reply to one message: the text, up to the contract's attachments (step 10a: PDF or photo, from the document
 * picker only, one row each by place, never a file name), then Send and Discard. Without attachments the reply goes as
 * JSON; with them as multipart. The text and the files are held in memory and go nowhere but the request.
 */
@Composable
private fun ReplyForm(d: ReplyDraft, state: InboxState, model: InboxModel) {
    val label = stringResource(R.string.inbox_reply_label)
    Column(Modifier.fillMaxWidth().padding(top = StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        // The field carries the label for screen readers, so the visible label is not read twice.
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics { })
        // It can hold a child's health or personal details: no copy, no keyboard learning, no autocorrect (MASVS-GAP-3).
        PrivateTextInput(d.text, model::editReply) { guarded, privateField ->
            OutlinedTextField(
                value = d.text, onValueChange = guarded, minLines = 4, isError = d.empty || d.tooLong, enabled = !state.sending,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                // The count is of the text as it is sent (trimmed), the same measure as the limit.
                supportingText = d.text.trim().length.let { n ->
                    if (n < MailRules.MAX_BODY - REPLY_COUNT_FROM) null else {
                        { Text(stringResource(R.string.notices_note_count, n.toString(), MailRules.MAX_BODY.toString())) }
                    }
                },
                modifier = privateField then Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
        }
        if (d.empty) Notice(stringResource(R.string.inbox_reply_empty), NoticeTone.ERROR)
        if (d.tooLong) Notice(stringResource(R.string.inbox_reply_too_long), NoticeTone.ERROR)
        ReceiptsField(
            d.files, model::attach, model.attachmentLimits, camera = false, enabled = !state.sending, use = FileUse.ATTACHMENTS,
            onReading = model::readingFile,
        )
        state.sendProblem?.let { Notice(replyProblemText(it, hadFiles = d.files.isNotEmpty()), NoticeTone.ERROR) }
        if (state.sending) {
            FamilyMuted(stringResource(R.string.notices_sending))
        } else if (d.reading) {
            // A picked file is still being read: Send waits, so the reply never goes without it.
            FamilyMuted(stringResource(R.string.inbox_reading_file))
        } else {
            PrimaryButton(stringResource(R.string.inbox_reply_send), model::sendReply)
            QuietButton(stringResource(R.string.notices_discard), model::discardReply)
        }
    }
}

/**
 * After a reply: a plain confirmation, or, when the school's safeguarding review flagged it, the school's own notice
 * exactly as returned (untrimmed, uncut), with a fixed line only if the school sent none. A success whose answer could
 * not be read says it was sent, and still shows any notice that could be read.
 */
@Composable
private fun SentNote(sent: MailSent, isNew: Boolean) {
    val notice = sent.notice?.takeIf { it.isNotBlank() && (sent.flagged || !sent.readable) }
    when {
        notice != null -> Notice(standalone(notice), NoticeTone.INFO, ownDirection = true)
        sent.flagged -> Notice(stringResource(R.string.inbox_reply_flagged), NoticeTone.INFO)
        !sent.readable -> Notice(stringResource(if (isNew) R.string.inbox_new_sent_unread else R.string.inbox_reply_sent_unread), NoticeTone.INFO)
        else -> Confirmation(stringResource(if (isNew) R.string.inbox_new_sent else R.string.inbox_reply_sent))
    }
}

/** A fixed message for each refusal, chosen by its kind; the school's own error text is never shown. */
@Composable
private fun replyProblemText(e: ApiError, hadFiles: Boolean): String = when (e) {
    // With attachments, a refusal (400, 413, 422) is most likely about a file: say so. A 429 keeps the shared wording.
    is ApiError.Invalid -> stringResource(if (hadFiles) R.string.inbox_reply_files_refused else R.string.inbox_reply_refused)
    is ApiError.Conflict -> stringResource(R.string.inbox_reply_refused)
    ApiError.NotFound -> stringResource(R.string.inbox_reply_gone)
    // The request may have reached the school before the connection dropped or the server failed (a POST is never
    // retried): never invite a blind second send. A gateway error in front of the platform is as unsure.
    ApiError.Offline, ApiError.ServiceUnreachable, is ApiError.Server -> stringResource(R.string.inbox_reply_unsure)
    else -> problemText(e)
}

/** The people a sent message went to, or only how many when the platform withholds the names. */
@Composable
private fun recipients(m: MailItem): String {
    val names = m.recipients.map { it.name }.filter { it.isNotBlank() }
    return if (m.recipientsWithheld || names.isEmpty()) {
        pluralStringResource(R.plurals.inbox_to_count, m.recipientCount, m.recipientCount)
    } else {
        stringResource(R.string.inbox_to, names.joinToString(", ") { isolate(it) })
    }
}
