package com.starucation.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.format.formatCalendarDate

/** At most this many lines of a preview on a card; the whole message opens on the school's website. */
private const val PREVIEW_LINES = 3

/**
 * The school inbox (step 1.2, feature `inbox`; wiring step 3d-4a): a folder at a time, each message as its sender,
 * subject, preview and day. Read only: the contract serves no message page and no mark-read, so nothing here
 * changes a message and the screen says the whole message opens on the school's website. Subjects, previews and
 * names are shown as plain text and never logged or notified.
 */
@Composable
fun InboxScreen(padding: PaddingValues, model: ShellModel) {
    val state by model.inbox.state.collectAsState()
    LaunchedEffect(Unit) { model.inbox.refresh() }
    val zone = model.state.collectAsState().value.schoolTimeZone
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_messages), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { FolderChips(state.folder) { model.inbox.open(it) } }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(familyProblem(l.error), NoticeTone.ERROR) }
            is Load.Ready -> mailList(l.value, state, zone, model.inbox::more)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderChips(folder: MailFolder, onFolder: (MailFolder) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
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

private fun LazyListScope.mailList(list: MailList, state: InboxState, zone: String?, onMore: () -> Unit) {
    if (list.items.isEmpty()) {
        item { CenteredMessage(stringResource(emptyText(state.folder))) }
        return
    }
    if (state.folder == MailFolder.INBOX && list.unread > 0) {
        item { FamilyMuted(pluralStringResource(R.plurals.today_unread_messages, list.unread, list.unread)) }
    }
    items(list.items, key = { it.id }) { m -> MailCard(m, sent = state.folder == MailFolder.SENT, zone) }
    state.moreProblem?.let { item { Notice(familyProblem(it), NoticeTone.ERROR) } }
    if (list.more) {
        item {
            if (state.loadingMore) FamilyMuted(stringResource(R.string.inbox_loading_more)) else QuietButton(stringResource(R.string.inbox_more), onMore)
        }
    }
    item { FamilyMuted(stringResource(R.string.inbox_web_note)) }
}

/** One message: who it is from (or, in Sent, who it went to), the subject, the preview, the day and its marks. */
@Composable
private fun MailCard(m: MailItem, sent: Boolean, zone: String?) {
    val months = monthNames()
    FamilyCard {
        val marks = listOfNotNull(
            stringResource(R.string.inbox_unread).takeIf { m.unread && !sent },
            stringResource(R.string.inbox_starred).takeIf { m.starred },
            schoolDate(m.createdAt, zone)?.let { formatCalendarDate(it, months) },
        )
        if (marks.isNotEmpty()) FamilyMuted(marks.joinToString(" · "))
        Text(isolate(if (sent) recipients(m) else m.sender.name), style = MaterialTheme.typography.bodyMedium)
        Text(
            isolate(m.subject.ifBlank { stringResource(R.string.inbox_no_subject) }),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (m.unread && !sent) FontWeight.Bold else null,
            color = StarColors.ink,
        )
        if (m.preview.isNotBlank()) {
            Text(isolate(m.preview), style = MaterialTheme.typography.bodyMedium, maxLines = PREVIEW_LINES, overflow = TextOverflow.Ellipsis)
        }
        if (m.replyCount > 0) FamilyMuted(pluralStringResource(R.plurals.inbox_replies, m.replyCount, m.replyCount))
    }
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
