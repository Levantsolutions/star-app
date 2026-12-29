package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.EventsState
import com.starucation.core.state.Load
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.chipGroup
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.capability.Module
import com.starucation.core.data.EventChild
import com.starucation.core.data.EventFee
import com.starucation.core.data.EventList
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.SchoolEvent
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.model.CalendarDate
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Events (step 1.2, feature `events`; wiring step 3d-1): the upcoming or past list and one event's page, where a
 * guardian replies for each child on their own. [focusId] opens that event first (from a calendar card). A priced
 * reply shows the invoice the platform made as text only: paying comes with the fees step (wiring step 4).
 */
@Composable
fun EventsScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    LaunchedEffect(focusId) { if (focusId != null) model.events.open(focusId) }
    val state by model.events.state.collectAsState()
    val openId = state.openId
    if (openId != null) {
        EventPage(padding, model, state)
        return
    }
    LaunchedEffect(Unit) { model.events.refreshList() }
    val zone = model.state.collectAsState().value.schoolTimeZone
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_events), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { WindowChips(state.window) { model.events.showWindow(it) } }
        keptNote(state.list) { model.events.refreshList() }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(l.error, familyProblem(l.error)) { model.events.refreshList() } }
            is Load.Ready -> eventList(l.value, state.window, zone) { model.events.open(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WindowChips(window: EventWindow, onWindow: (EventWindow) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        StarChip(stringResource(R.string.events_upcoming), selected = window == EventWindow.UPCOMING, onClick = { onWindow(EventWindow.UPCOMING) })
        StarChip(stringResource(R.string.events_past), selected = window == EventWindow.PAST, onClick = { onWindow(EventWindow.PAST) })
    }
}

private fun LazyListScope.eventList(list: EventList, window: EventWindow, zone: String?, onOpen: (String) -> Unit) {
    if (list.truncated) item { Notice(stringResource(R.string.events_truncated), NoticeTone.INFO) }
    if (list.events.isEmpty()) {
        item { CenteredMessage(stringResource(if (window == EventWindow.UPCOMING) R.string.events_none_upcoming else R.string.events_none_past)) }
        return
    }
    items(list.events, key = { it.id }) { e ->
        FamilyCard {
            EventHeader(e, zone)
            e.fee?.let { FeeLine(it, zone) }
            if (!e.cancelled) replies(e.children)?.let { FamilyMuted(it) }
            QuietButton(stringResource(R.string.events_open), { onOpen(e.id) })
        }
    }
}

/** The kind line, the title, and when and where. */
@Composable
private fun EventHeader(e: SchoolEvent, zone: String?) {
    FamilyMuted(stringResource(if (e.cancelled) R.string.calendar_event_cancelled else R.string.calendar_event))
    Text(standalone(e.title), style = MaterialTheme.typography.titleMedium.ownDirection(), color = if (e.cancelled) StarColors.textMuted else StarColors.ink)
    val line = listOfNotNull(eventTimes(e.startsAt, e.endsAt, zone, withDay = true), e.place.takeIf { it.isNotBlank() }?.let { isolate(it) })
    if (line.isNotEmpty()) Text(line.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
}

/** "Child One: Going · Child Two: no reply yet", for the list. Null when the event has no children (it always should). */
@Composable
private fun replies(children: List<EventChild>): String? =
    children.map { stringResource(R.string.calendar_child_state, isolate(it.name), responseText(it.response)) }.ifEmpty { null }?.joinToString(" · ")

@Composable
private fun responseText(r: EventResponse?): String = stringResource(
    when (r) {
        EventResponse.GOING -> R.string.events_going
        EventResponse.MAYBE -> R.string.events_maybe
        EventResponse.NOT_GOING -> R.string.events_not_going
        null -> R.string.events_no_reply
    }
)

/** The price, its due day, and whether the school has still to approve it. Without an amount, only that it has a fee. */
@Composable
private fun FeeLine(fee: EventFee, zone: String?) {
    val amount = fee.amount?.let { stringResource(R.string.events_fee, leftToRight(formatMoney(it))) } ?: stringResource(R.string.events_fee_unknown)
    val due = fee.dueOn?.let { feeDay(it, zone) }?.let { stringResource(R.string.family_fee_due, formatCalendarDate(it, monthNames())) }
    Text(listOfNotNull(amount, due).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    if (fee.awaitingApproval) FamilyMuted(stringResource(R.string.events_fee_awaiting))
}

/** A fee's due day: a plain `YYYY-MM-DD`, or an instant read in the school's zone. Null when it is neither. */
private fun feeDay(value: String, zone: String?): CalendarDate? =
    runCatching { CalendarDate.parse(value) }.getOrNull() ?: schoolDate(value, zone)

/** One event's page: everything the platform lists for it, then a reply for each child. Back returns to the list. */
@Composable
private fun EventPage(padding: PaddingValues, model: ShellModel, state: EventsState) {
    val close = { model.events.close() }
    BackHandler(onBack = close)
    val shell = model.state.collectAsState().value
    val canReply = shell.engine.canWrite(Module.EVENTS)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), close) }
        keptNote(state.detail) { state.openId?.let { model.events.refreshDetail(it) } }
        when (val d = state.detail) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { LoadProblem(d.error, familyProblem(d.error)) { state.openId?.let { model.events.refreshDetail(it) } } }
            is Load.Ready -> eventPage(d.value, state, EventPageView(shell.schoolTimeZone, canReply && open(d.value, model.nowMillis)) { c, r ->
                model.events.reply(c, r)
            })
        }
    }
}

/** What the event's page needs besides the event: the school's zone, whether replies are open, and the reply action. */
private class EventPageView(val zone: String?, val canReply: Boolean, val onReply: (String, EventResponse) -> Unit)

/** Replies are open until the event ends, and never on a cancelled one. */
private fun open(e: SchoolEvent, nowMillis: Long): Boolean {
    if (e.cancelled) return false
    val end = runCatching { OffsetDateTime.parse(e.endsAt).toInstant() }.getOrNull() ?: return true
    return end.isAfter(Instant.ofEpochMilli(nowMillis))
}

private fun LazyListScope.eventPage(e: SchoolEvent, state: EventsState, view: EventPageView) {
    item {
        Text(standalone(e.title), style = MaterialTheme.typography.headlineSmall.ownDirection(), modifier = Modifier.semantics { heading() })
    }
    if (e.cancelled) item { Notice(stringResource(R.string.events_cancelled_notice), NoticeTone.WARNING) }
    item {
        FamilyCard {
            eventTimes(e.startsAt, e.endsAt, view.zone, withDay = true)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            e.place.takeIf { it.isNotBlank() }?.let { Text(standalone(it), style = MaterialTheme.typography.bodyMedium.ownDirection()) }
            listOfNotNull(e.className, e.groupName).ifEmpty { null }?.let { FamilyMuted(it.joinToString(" · ") { n -> isolate(n) }) }
            e.capacity?.let { FamilyMuted(stringResource(R.string.events_capacity, it.toString())) }
            FamilyMuted(
                stringResource(R.string.events_counts, e.counts.going.toString(), e.counts.maybe.toString(), e.counts.notGoing.toString())
            )
        }
    }
    // The description is the school's text: plain text, never markup.
    if (e.description.isNotBlank()) item { Text(standalone(e.description), style = MaterialTheme.typography.bodyLarge.ownDirection()) }
    e.fee?.let { fee -> item { FamilyCard { FeeLine(fee, view.zone) } } }
    item { SectionTitle(stringResource(R.string.events_replies)) }
    if (!view.canReply && !e.cancelled) item { FamilyMuted(stringResource(R.string.events_replies_closed)) }
    state.replyProblem?.let { p -> item { Notice(replyProblem(p), NoticeTone.ERROR) } }
    state.released.forEach { n -> item { Notice(stringResource(R.string.events_released, leftToRight(n)), NoticeTone.INFO) } }
    items(e.children, key = { it.studentId }) { c -> ChildReply(c, state.sending, view) }
}

@Composable
private fun replyProblem(error: ApiError): String =
    if (error is ApiError.Conflict) stringResource(R.string.events_reply_conflict) else familyProblem(error)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildReply(c: EventChild, sending: String?, view: EventPageView) = FamilyCard {
    Text(standalone(c.name), style = MaterialTheme.typography.titleMedium.ownDirection())
    FamilyMuted(responseText(c.response))
    if (view.canReply) {
        FlowRow(Modifier.chipGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            for (r in EventResponse.entries) {
                StarChip(
                    responseText(r), selected = c.response == r, enabled = sending == null,
                    onClick = { if (c.response != r) view.onReply(c.studentId, r) },
                )
            }
        }
    }
    if (sending == c.studentId) FamilyMuted(stringResource(R.string.events_sending))
    c.charge?.let { Text(stringResource(R.string.events_charge, leftToRight(it.invoiceNumber)), style = MaterialTheme.typography.bodyMedium) }
}
