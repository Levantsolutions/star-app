package com.starucation.app.ui.screens

import com.starucation.core.state.ChatScreenState
import com.starucation.core.state.SendNote
import com.starucation.core.state.ChatModel
import com.starucation.core.state.ChatComposer
import com.starucation.core.state.Load
import com.starucation.app.ui.components.PrivateTextInput
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.cardClick
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatPerson
import com.starucation.core.data.ChatText

/*
 * Writing in chat (wiring step 8b, D-095): the composer under a conversation, the contact picker and the page that
 * writes to one contact. All of it is drawn inside ChatContent, so the window that blocks screenshots covers it.
 */

/**
 * Under an open conversation: the composer, or nothing where the guardian cannot write (their own block, which shows
 * Unblock above, or a closed conversation, which shows the neutral line above), or the neutral line after a 404.
 */
@Composable
internal fun ReplyArea(composer: ChatComposer, state: ChatScreenState, c: ChatConversation, canWrite: Boolean, notice: String) {
    when {
        !canWrite || c.blockedByMe || c.closedToMe -> Unit
        state.note == SendNote.CANT_SEND -> CantSend()
        else -> Composer(composer, state, notice)
    }
}

/** The neutral line in place of the composer: the same words for every reason, so none is told apart. */
@Composable
private fun CantSend() {
    Column(Modifier.fillMaxWidth().background(StarColors.canvas).padding(horizontal = StarSpace.lg, vertical = StarSpace.sm)) {
        Notice(stringResource(R.string.chat_cant_send), NoticeTone.INFO)
    }
}

/**
 * The field, the monitoring line directly above it, a "n/4000" count and Send. Send is off while a message is on its
 * way and while the trimmed text is empty or too long; the field is read only meanwhile. Plain text only.
 */
@Composable
internal fun Composer(composer: ChatComposer, state: ChatScreenState, notice: String) {
    val fits = ChatText.prepare(state.draft) != null
    // At large text sizes the composer scrolls within at most 60% of the screen, so the messages above stay in view.
    val most = LocalConfiguration.current.screenHeightDp.dp * COMPOSER_SHARE
    Column(
        Modifier.fillMaxWidth().heightIn(max = most).background(StarColors.canvas).verticalScroll(rememberScrollState())
            .padding(horizontal = StarSpace.lg, vertical = StarSpace.sm),
        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        when (state.note) {
            SendNote.NOT_SENT -> Notice(stringResource(R.string.chat_not_sent), NoticeTone.ERROR)
            SendNote.UNCONFIRMED -> Notice(stringResource(R.string.chat_unconfirmed), NoticeTone.WARNING)
            SendNote.LIMIT -> Notice(stringResource(R.string.chat_limit), NoticeTone.WARNING)
            else -> Unit
        }
        // The monitoring line, always shown, right above where the message is written.
        Notice(notice, NoticeTone.INFO)
        // It can hold a child's health or personal details: no copy, no keyboard learning, no autocorrect (MASVS-GAP-3).
        PrivateTextInput(state.draft, composer::edit) { guarded, privateField ->
            OutlinedTextField(
                value = state.draft, onValueChange = guarded, readOnly = state.sending,
                label = { Text(stringResource(R.string.chat_message)) }, minLines = 2, maxLines = COMPOSER_LINES,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                // The text's own direction, so English typed in Arabic (or the reverse) keeps its punctuation in place.
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = privateField then Modifier.fillMaxWidth(),
            )
        }
        // The count on its own line at the end, above Send (the button takes the full width).
        Text(
            leftToRight(stringResource(R.string.chat_count, ChatText.length(state.draft).toString(), ChatText.MAX.toString())),
            style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
        )
        PrimaryButton(stringResource(R.string.chat_send), { if (!state.sending && fits) composer.send() }, enabled = !state.sending && fits)
    }
}

/** "New message": the staff the platform lists for this guardian, each with their role and the child, or the office. */
@Composable
internal fun ChatPickerPage(padding: PaddingValues, chat: ChatModel, state: ChatScreenState) {
    BackHandler { chat.composer.back() }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), { chat.composer.back() }) }
        item {
            Text(stringResource(R.string.chat_pick), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        item { Notice(monitoring(state.notice), NoticeTone.INFO) }
        keptNote(state.contacts, null)
        when (val l = state.contacts) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(l.error, onRetry = null) }
            is Load.Ready -> {
                val contacts = l.value.distinctBy { it.id to it.child?.id }
                if (contacts.isEmpty()) item { EmptyState(stringResource(R.string.chat_no_contacts)) }
                items(contacts, key = { "contact-${it.id}-${it.child?.id}" }) { c -> ContactRow(c) { chat.composer.choose(c) } }
            }
        }
    }
}

@Composable
private fun ContactRow(contact: ChatContact, onChoose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().starCard().cardClick(onChoose).padding(cardPadding()),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        PersonLine(ChatPerson(contact.id, contact.name, contact.role), contact.child)
    }
}

/** The page that writes to one contact: who to, the monitoring line, and the same composer. A sent message opens its conversation. */
@Composable
internal fun ChatComposePage(padding: PaddingValues, chat: ChatModel, state: ChatScreenState, contact: ChatContact) {
    BackHandler { chat.composer.back() }
    val notice = monitoring(state.notice)
    Column(Modifier.padding(padding).fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            item { QuietButton(stringResource(R.string.cd_back), { chat.composer.back() }) }
            item {
                Text(stringResource(R.string.chat_new), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
                    PersonLine(ChatPerson(contact.id, contact.name, contact.role), contact.child)
                }
            }
        }
        if (state.note == SendNote.CANT_SEND) CantSend() else Composer(chat.composer, state, notice)
    }
}

private const val COMPOSER_LINES = 6
private const val COMPOSER_SHARE = 0.6f
