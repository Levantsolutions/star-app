package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.ChatScreenState
import com.starucation.core.state.ChatModel
import com.starucation.core.state.Load
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SecureWindow
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarAlertDialog
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.ChatChild
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatGates
import com.starucation.core.data.ChatMessage
import com.starucation.core.data.ChatPerson
import com.starucation.core.data.ChatThread
import com.starucation.core.format.formatCalendarDate

/**
 * What the chat screens may do: read while the answer lists `chat` for a guardian, block where it is writable. [polling]
 * is off only where nothing should be asked again on a timer (the screenshots, which read once before they draw).
 */
data class ChatView(val reads: Boolean, val canWrite: Boolean, val zone: String?, val polling: Boolean = true)

/** The chat area in real mode, for a guardian (wiring steps 8a and 8b). Built from the shell's capability answer. */
@Composable
fun ChatScreen(padding: PaddingValues, model: ShellModel) {
    val shell by model.state.collectAsState()
    val engine = shell.engine
    val view = ChatView(
        reads = ChatGates.mayUse(shell.me?.role, engine.hasFeature(PlatformFeatures.CHAT, Module.CHAT)),
        canWrite = engine.canWriteFeature(PlatformFeatures.CHAT),
        zone = shell.schoolTimeZone,
    )
    ChatContent(padding, model.chat, view)
}

/**
 * The conversations, one conversation, the contact picker and the page that writes to a contact (D-094, D-095). The
 * monitoring line is always shown, on each. Messages are plain text: no links, no formatting. The window blocks
 * screenshots, and everything read or written goes when the screens close.
 */
@Composable
fun ChatContent(padding: PaddingValues, chat: ChatModel, view: ChatView) {
    SecureWindow()
    val state by chat.state.collectAsState()
    DisposableEffect(chat) { onDispose { chat.leave() } }
    ChatPollingEffect(chat, state.openId, state.pollRun, view.reads && view.polling && !state.hidden)
    val writeTo = state.composeTo
    // Each page is swapped in place, so screen readers are told which one is now showing (A11Y-2).
    val pane = stringResource(
        when {
            !view.reads || state.hidden -> R.string.module_chat
            state.openId != null -> R.string.pane_conversation
            writeTo != null && view.canWrite -> R.string.chat_new
            state.picking && view.canWrite -> R.string.chat_pick
            else -> R.string.module_chat
        },
    )
    Box(Modifier.semantics { paneTitle = pane }) {
        when {
            !view.reads || state.hidden -> ChatUnavailable(padding)
            state.openId != null -> ChatThreadPage(padding, chat, state, view)
            writeTo != null && view.canWrite -> ChatComposePage(padding, chat, state, writeTo)
            state.picking && view.canWrite -> ChatPickerPage(padding, chat, state)
            else -> ChatListPage(padding, chat, state, view)
        }
    }
}

/** Polls the screen in front only while the app is started; leaving, going to the background or a key change stops it. */
@Composable
private fun ChatPollingEffect(chat: ChatModel, openId: String?, run: Int, enabled: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> started = event.targetState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(enabled, started, openId, run) {
        if (!enabled || !started) return@LaunchedEffect
        if (openId == null) chat.pollList() else chat.pollThread(openId)
    }
}

@Composable
private fun ChatUnavailable(padding: PaddingValues) {
    Column(Modifier.padding(padding).fillMaxSize().padding(StarSpace.lg), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Text(stringResource(R.string.module_chat), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        EmptyState(stringResource(R.string.chat_unavailable))
    }
}

@Composable
private fun ChatListPage(padding: PaddingValues, chat: ChatModel, state: ChatScreenState, view: ChatView) {
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Text(stringResource(R.string.module_chat), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        if (state.listStale) item { StaleLine(chat::refreshNow) }
        // A new conversation starts only from the contacts the platform lists; there is no typed recipient.
        if (view.canWrite && state.list is Load.Ready) item { PrimaryButton(stringResource(R.string.chat_new), chat.composer::pick) }
        keptNote(state.list) { chat.refreshList() }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(l.error) { chat.refreshList() } }
            is Load.Ready -> {
                // The monitoring line, always shown and never hidden.
                item { Notice(monitoring(state.notice), NoticeTone.INFO) }
                if (l.value.threads.isEmpty()) item { EmptyState(stringResource(R.string.chat_none)) }
                items(l.value.threads, key = { "chat-${it.id}" }) { t -> ChatRow(t, view.zone) { chat.open(t.id) } }
            }
        }
    }
}

/** One conversation in the list: who with, which child, the last message, when, and how many are unread. */
@Composable
private fun ChatRow(thread: ChatThread, zone: String?, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onOpen).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        PersonLine(thread.with, thread.child)
        thread.lastMessage?.let { last ->
            val text = if (last.mine) stringResource(R.string.chat_you_said, isolate(last.body)) else standalone(last.body)
            Text(text, style = MaterialTheme.typography.bodyMedium.ownDirection(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(
                chatTime(thread.lastMessageAt, zone).orEmpty(), style = MaterialTheme.typography.bodySmall,
                color = StarColors.textMuted, modifier = Modifier.weight(1f),
            )
            if (thread.unread > 0) {
                StatusBadge(pluralStringResource(R.plurals.today_unread_messages, thread.unread, thread.unread), NoticeTone.INFO)
            }
        }
    }
}

/** The member of staff, their role, and the child the conversation is about (none for the office about no child). */
@Composable
internal fun PersonLine(with: ChatPerson, child: ChatChild?) {
    Text(standalone(with.name), style = MaterialTheme.typography.titleMedium.ownDirection())
    val about = child?.let { stringResource(R.string.chat_about, isolate(it.name)) }
    Text(
        listOfNotNull(isolate(with.role).takeIf { with.role.isNotBlank() }, about).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
    )
}

@Composable
private fun ChatThreadPage(padding: PaddingValues, chat: ChatModel, state: ChatScreenState, view: ChatView) {
    BackHandler { chat.close() }
    val notice = monitoring(state.notice)
    Column(Modifier.padding(padding).fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            item { QuietButton(stringResource(R.string.cd_back), { chat.close() }) }
            // The monitoring line, as the list gave it, on the conversation too.
            item { Notice(notice, NoticeTone.INFO) }
            if (state.threadStale) item { StaleLine(chat::refreshNow) }
            state.problem?.let { item { Notice(problemText(it), NoticeTone.ERROR) } }
            if (state.gone) {
                item { Notice(stringResource(R.string.staff_gone), NoticeTone.WARNING) }
                return@LazyColumn
            }
            keptNote(state.thread) { chat.refreshThread() }
            when (val t = state.thread) {
                Load.Loading -> item { Skeleton(3) }
                is Load.Failed -> item { LoadProblem(t.error) { chat.refreshThread() } }
                is Load.Ready -> threadItems(chat, state, t.value, view)
            }
        }
        // The composer sits under the messages (wiring step 8b), with the monitoring line again right above it.
        val c = (state.thread as? Load.Ready)?.value
        if (c != null && !state.gone) ReplyArea(chat.composer, state, c, view.canWrite, notice)
    }
    if (state.asking) BlockQuestion(chat, blocked = !state.askedBlock)
}

private fun LazyListScope.threadItems(
    chat: ChatModel, state: ChatScreenState, c: ChatConversation, view: ChatView,
) {
    item { Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) { PersonLine(c.with, c.child) } }
    item { StateLine(c, state.sending, view.canWrite, chat::askBlock) }
    if (c.more && c.earliest != null) {
        item { SecondaryButton(stringResource(R.string.chat_older), { if (!state.loadingOlder) chat.loadOlder() }) }
    }
    items(c.messages, key = { "msg-${it.id}" }) { m -> MessageBubble(m, c.with.name, view.zone) }
}

/**
 * Where the conversation stands. A block of the guardian's own says so, with Unblock. A closed conversation, a staff
 * block and a restricted link all show the same neutral line, so none of them is told apart.
 */
@Composable
private fun StateLine(c: ChatConversation, sending: Boolean, canWrite: Boolean, onAsk: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        when {
            c.blockedByMe -> {
                Notice(stringResource(R.string.chat_blocked_by_me), NoticeTone.WARNING)
                if (canWrite) PrimaryButton(stringResource(R.string.chat_unblock), { if (!sending) onAsk() }, enabled = !sending)
            }
            c.closedToMe -> Notice(stringResource(R.string.chat_cant_send), NoticeTone.INFO)
            canWrite -> PrimaryButton(stringResource(R.string.chat_block), { if (!sending) onAsk() }, enabled = !sending)
        }
    }
}

/** One message as plain text: no links, no formatting. Mine sit at the end, theirs at the start. */
@Composable
private fun MessageBubble(m: ChatMessage, theirName: String, zone: String?) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        val shape = RoundedCornerShape(StarRadius.xl)
        Column(
            Modifier.fillMaxWidth(BUBBLE_WIDTH)
                .background(if (m.mine) StarColors.actionSoft else StarColors.surface, shape)
                .border(1.dp, StarColors.line, shape)
                .padding(cardPadding())
                // Sender, message and time read as one TalkBack stop.
                .semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
        ) {
            Text(
                // Standing alone, a name or message keeps its own direction (A11Y-4); controls that could reorder it are removed.
                if (m.mine) stringResource(R.string.chat_you) else standalone(theirName),
                style = MaterialTheme.typography.labelMedium.ownDirection(), color = StarColors.textMuted,
            )
            Text(standalone(m.body), style = MaterialTheme.typography.bodyLarge.ownDirection(), color = StarColors.ink)
            val read = if (m.mine && m.readAt != null) stringResource(R.string.chat_read) else null
            Text(
                listOfNotNull(chatTime(m.createdAt, zone), read).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted,
            )
        }
    }
}

@Composable
private fun BlockQuestion(chat: ChatModel, blocked: Boolean) {
    StarAlertDialog(
        onDismissRequest = chat::dismissAsk,
        title = stringResource(if (blocked) R.string.chat_unblock_ask else R.string.chat_block_ask),
        text = if (blocked) null else stringResource(R.string.chat_block_ask_body),
        confirmButton = {
            QuietButton(stringResource(if (blocked) R.string.chat_unblock else R.string.chat_block), { chat.block(!blocked) })
        },
        dismissButton = { QuietButton(stringResource(R.string.cancel), chat::dismissAsk) },
    )
}

/** The platform's monitoring line in its own direction, or a fixed one when it sent none: never hidden. */
@Composable
internal fun monitoring(notice: String?): String = notice?.takeIf { it.isNotBlank() }?.let { isolate(it) } ?: stringResource(R.string.chat_monitored)

/** Polling stopped after three failed reads in a row: a quiet line and a manual refresh. */
@Composable
private fun StaleLine(onRefresh: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.chat_stale), style = MaterialTheme.typography.bodyMedium, color = StarColors.textMuted, modifier = Modifier.weight(1f))
        QuietButton(stringResource(R.string.chat_refresh), onRefresh)
    }
}

/** The day and clock time of a platform instant in the school's zone, Western digits; null when it is not one. */
@Composable
private fun chatTime(iso: String, zone: String?): String? {
    val months = monthNames()
    val day = schoolDate(iso, zone)?.let { formatCalendarDate(it, months) } ?: return null
    val clock = schoolClock(iso, zone) ?: return day
    return "$day ${leftToRight(clock)}"
}

private const val BUBBLE_WIDTH = 0.85f
