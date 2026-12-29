package com.starucation.app.ui.screens

import com.starucation.core.state.ShellModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.NeedItem
import com.starucation.app.ui.components.NeedsYouCard
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.OfflineNote
import com.starucation.app.ui.components.PersonChip
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StarTile
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.sharedTile
import com.starucation.app.ui.components.tileKey
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.LocalFamilyFace
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation
import kotlinx.coroutines.launch

/*
 * Home (replaces the Today list, D-055). Top tasks and taps from opening the app:
 *  Family: sign a form 1 (the amber button), pay a fee 1 (its line in "Needs you today"), read messages 1 (tile).
 *  Student: today's homework 1 (tile), timetable 1 (tile), messages 1 (tile). Never fees.
 *  Staff: review approvals 1 (amber button), take attendance 1 (tile), messages 1 (tile).
 * Every line that was on Today is still here: what needs action in the card, the rest under "Coming up".
 */

/** The order of tiles on home: the family brief's order, then the staff modules. Only what the role can open. */
private val tileOrder = listOf(
    // Related tiles share a colour family, so this order keeps them from touching on every role's home, in two
    // columns or one (owner, Step B2; checked by HomeColourTest).
    Module.HOMEWORK, Module.TIMETABLE, Module.SIGNATURES, Module.MESSAGES, Module.FEES, Module.ATTENDANCE,
    Module.CALENDAR, Module.FORMS, Module.GRADES, Module.DOCUMENTS, Module.CLASSES, Module.APPROVALS,
    Module.ANNOUNCEMENTS, Module.EXPENSES, Module.LEAVE, Module.EXPENSE_APPROVALS, Module.POLICIES,
)

/** What is waiting for action now: these items go in "Needs you today", with the single amber button. */
private val needsKinds = setOf(TodayItem.Kind.TO_SIGN, TodayItem.Kind.TO_PAY, TodayItem.Kind.FORM_TO_FILL, TodayItem.Kind.APPROVALS_WAITING)
private const val NEEDS_SHOWN = 3
private const val COMING_UP_SHOWN = 3
private val TWO_COLUMN_MIN = 240.dp
private val TILE_GAP = StarSpace.md

/** Marks the home tiles for the grid and colour tests ("home-tile:homework"). */
const val HOME_TILE_TAG = "home-tile"
private val nameTitles = setOf("mr", "mrs", "ms", "miss", "dr", "prof", "mme", "mlle", "frau", "herr")

internal fun homeTiles(role: Role, engine: CapabilityEngine): List<Module> {
    val reachable = RoleNavigation.bottomBar(role, engine).filterIsInstance<BottomItem.Feature>().map { it.module } +
        RoleNavigation.moreList(role, engine)
    return tileOrder.filter { it in reachable && engine.isVisibleFor(role, it) && !(role == Role.STUDENT && it == Module.FEES) }
}

/** The waiting count a tile shows, from the same items that were on Today. */
internal fun tileCount(module: Module, items: List<TodayItem>): Int {
    fun sum(kind: TodayItem.Kind) = items.filter { it.kind == kind }.sumOf { it.count }
    return when (module) {
        Module.HOMEWORK -> sum(TodayItem.Kind.HOMEWORK_DUE)
        Module.MESSAGES -> sum(TodayItem.Kind.UNREAD_MESSAGES)
        Module.SIGNATURES -> sum(TodayItem.Kind.TO_SIGN)
        Module.FEES -> sum(TodayItem.Kind.TO_PAY)
        Module.APPROVALS -> sum(TodayItem.Kind.APPROVALS_WAITING)
        Module.FORMS -> sum(TodayItem.Kind.FORM_TO_FILL)
        else -> 0
    }
}

/**
 * Today's scroll position, kept by the shell while another screen is open, so coming back lands where the person
 * left: the tile they opened is on screen for the screen to shrink back into (owner device test of dev.10, where a
 * Today rebuilt at the top made the opened tile fly in from the screen's bounds when scrolled into view).
 */
val LocalTodayList = staticCompositionLocalOf<LazyListState?> { null }

/** Runs one config update (pull to refresh, D-114). Null in previews and screenshots, so nothing is fetched there. */
val LocalConfigSync = staticCompositionLocalOf<(suspend () -> Unit)?> { null }

/**
 * Material's refresh indicator. TalkBack does not stop on it unless it is refreshing (D-169): pulled, it has nothing to
 * say, and a list scrolled back up past its top (TalkBack's own scroll included) leaves it pulled (D-189).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuietRefreshIndicator(pull: PullToRefreshState, refreshing: Boolean, modifier: Modifier) {
    val quiet = !refreshing
    PullToRefreshDefaults.Indicator(
        state = pull, isRefreshing = refreshing, modifier = modifier.then(if (quiet) Modifier.clearAndSetSemantics { } else Modifier),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(padding: PaddingValues, model: ShellModel, role: Role, onOpen: (Module, String?) -> Unit) {
    val state by model.state.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val list = LocalTodayList.current ?: rememberLazyListState()
    val friendly = LocalFamilyFace.current
    val tiles = homeTiles(role, state.engine)
    val notices by model.notices.state.collectAsState()
    val months = monthNames()
    LaunchedEffect(role) { if (role == Role.GUARDIAN) model.notices.refresh() }
    // The child page opens over home; back returns here. The child's id stays in memory only, never in saved screen
    // state (D-139): the activity handles rotation itself, and the page closes if the system stops the app.
    var openChild by remember { mutableStateOf<String?>(null) }
    val pageFor = openChild
    if (pageFor != null) {
        // A page swapped in place: screen readers are told it changed (A11Y-2).
        val pane = stringResource(R.string.pane_child_page)
        Box(Modifier.semantics { paneTitle = pane }) { ChildPageScreen(padding, model, pageFor, onBack = { openChild = null }) }
        return
    }
    val syncConfig = LocalConfigSync.current
    val pull = rememberPullToRefreshState()
    PullToRefreshBox(
        state = pull,
        indicator = { QuietRefreshIndicator(pull, refreshing, Modifier.align(Alignment.TopCenter)) },
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                // The config syncs alongside the school's data (D-114); its kill switches apply when it lands.
                val config = syncConfig?.let { sync -> launch { sync() } }
                model.refreshToday(); model.refreshNotifications()
                if (role == Role.GUARDIAN) model.notices.refresh()
                config?.join()
                if (config != null) model.applyKillSwitches()
                refreshing = false
            }
        },
        modifier = Modifier.padding(padding).fillMaxSize(),
    ) {
        // Two columns while each tile has room for its words; one column at the largest sizes (display size plus
        // the phone's text size), so labels stay whole and tiles stay balanced.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = if (friendly) 20.dp else StarSpace.lg
            val columns = if ((maxWidth - side * 2) / LocalDensity.current.fontScale.coerceAtLeast(1f) >= TWO_COLUMN_MIN) 2 else 1
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(horizontal = side, vertical = StarSpace.lg),
                verticalArrangement = Arrangement.spacedBy(if (friendly) StarSpace.lg else StarSpace.md),
                modifier = Modifier.fillMaxSize(),
            ) {
                item { Greeting(state.me?.name, role, model.hourOfDay()) }
            state.todaySavedAt?.let { at -> item { OfflineNote(at) } }
                if (role == Role.GUARDIAN && state.children.size > 1) item {
                    // The children's chips wrap onto a second line rather than run off the screen at large text.
                    FlowRow(
                        Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
                        verticalArrangement = Arrangement.spacedBy(StarSpace.sm),
                    ) {
                        state.children.forEachIndexed { i, child ->
                            PersonChip(child.name, TileAccents.child(i), child.id == state.selectedChild, onClick = { model.selectChild(child.id) })
                        }
                    }
                }
                val chosen = state.children.firstOrNull { it.id == state.selectedChild }
                if (role == Role.GUARDIAN && chosen != null && chosen.summary != null) item { ChildCard(chosen) { openChild = chosen.id } }
                // The chosen child's notices to the school, when there are any (wiring step 3d-3a).
                if (role == Role.GUARDIAN && chosen != null) {
                    familyNotices(notices, chosen.id, canWriteNotices(model.isDemo, state.engine), showEmpty = false, months, model.notices)
                }
                val items = (state.today as? Load.Ready)?.value?.items.orEmpty()
                keptNote(state.today) { model.refreshToday() }
                when (val t = state.today) {
                    Load.Loading -> item { Skeleton(1) }
                    is Load.Failed -> item { LoadProblem(t.error) { model.refreshToday() } }
                    is Load.Ready -> item { Needs(t.value, onOpen) }
                }
                // One grid: every tile the same size, the same gap across and down, in every role and language. Keyed, so
                // Today's kept place follows the tiles if a note above them comes or goes while a screen is open.
                item(key = "tiles") {
                    Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                        tiles.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                                row.forEach { m ->
                                    val count = tileCount(m, items)
                                    StarTile(
                                        moduleName(m), StarIcons.module(m), TileAccents.of(m), onClick = { onOpen(m, null) },
                                        modifier = Modifier.weight(1f).sharedTile(tileKey(m)).testTag("$HOME_TILE_TAG:${m.key}"), count = count,
                                        countDescription = if (count > 0) stringResource(R.string.home_tile_waiting, count) else null,
                                        calm = !friendly,
                                    )
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                (state.today as? Load.Ready)?.value?.let { snap -> comingUp(snap, showAll, { showAll = it }, onOpen) }
                if (RoleNavigation.showsRaiseConcern(role, state.engine)) item {
                    QuietButton(stringResource(R.string.raise_concern), { onOpen(Module.SAFEGUARDING_RAISE, null) })
                }
            }
        }
    }
}

@Composable
private fun Greeting(name: String?, role: Role, hour: Int) {
    val first = greetingName(name)
    val staff = role != Role.GUARDIAN && role != Role.STUDENT
    val text = when {
        first.isEmpty() -> stringResource(R.string.today_title)
        hour < 12 -> stringResource(R.string.home_greeting_morning, isolate(first))
        hour < 18 -> stringResource(R.string.home_greeting_afternoon, isolate(first))
        else -> stringResource(R.string.home_greeting_evening, isolate(first))
    }
    Text(
        text, style = if (staff) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
        modifier = Modifier.padding(top = StarSpace.xs).semantics { heading() },
    )
}

/**
 * The name the greeting uses: the first name, or a title such as "Ms" or "أ." with the name after it ("Mr Leo",
 * "أ. هالة"). The greeting isolates it, so an Arabic name in an English greeting (or the reverse) never reorders.
 */
internal fun greetingName(name: String?): String {
    val parts = name?.trim()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
    val titled = parts.size > 1 && (parts[0].endsWith('.') || parts[0].lowercase() in nameTitles)
    return if (titled) parts.take(2).joinToString(" ") else parts.firstOrNull().orEmpty()
}

/** "Needs you today": signing, paying, forms and approvals, each one tap away; the amber button does the first. */
@Composable
private fun Needs(snap: TodaySnapshot, onOpen: (Module, String?) -> Unit) {
    val months = monthNames()
    val waiting = snap.items.filter { it.kind in needsKinds }
    if (waiting.isEmpty()) {
        Notice(stringResource(R.string.today_all_clear), NoticeTone.SUCCESS)
        return
    }
    val lines = waiting.take(NEEDS_SHOWN).map { item ->
        val due = item.due?.let { stringResource(R.string.today_due, formatCalendarDate(it, months)) }
        val text = when (item.kind) {
            TodayItem.Kind.TO_SIGN -> stringResource(R.string.home_need_sign, isolate(item.title))
            TodayItem.Kind.FORM_TO_FILL -> stringResource(R.string.home_need_fill, isolate(item.title))
            TodayItem.Kind.TO_PAY -> stringResource(R.string.home_need_pay, isolate(item.title))
            else -> pluralStringResource(R.plurals.today_approvals, item.count, item.count)
        }
        val detail = listOfNotNull(item.amount?.let { leftToRight(formatMoney(it)) }, due).joinToString(" · ").ifEmpty { null }
        NeedItem(StarIcons.module(item.target), text, detail) { onOpen(item.target, item.id) }
    }
    val first = waiting.first()
    val action = when (first.kind) {
        TodayItem.Kind.TO_SIGN -> stringResource(R.string.home_action_sign)
        TodayItem.Kind.TO_PAY -> stringResource(R.string.home_action_pay)
        TodayItem.Kind.APPROVALS_WAITING -> stringResource(R.string.home_action_review)
        else -> stringResource(R.string.home_action_open)
    }
    val more = waiting.size - NEEDS_SHOWN
    NeedsYouCard(
        stringResource(R.string.home_needs_you), lines, action, onAction = { onOpen(first.target, first.id) },
        footer = if (more > 0) stringResource(R.string.home_need_more, more) else null,
    )
}

/** Everything else that was on Today: homework due, statuses, unread notifications, and today's lessons. */
private fun LazyListScope.comingUp(
    snap: TodaySnapshot, showAll: Boolean, onShowAll: (Boolean) -> Unit, onOpen: (Module, String?) -> Unit,
) {
    val rest = snap.items.filter { it.kind !in needsKinds }
    if (rest.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.home_coming_up)) }
        // At most three under the tiles; "See all" shows the rest in place.
        items(if (showAll) rest else rest.take(COMING_UP_SHOWN), key = { it.kind.name + it.id }) { item ->
            val months = monthNames()
            val (title, detail, label) = todayText(item, months)
            ActionRow(
                title, detail, label, onClick = { onOpen(item.target, item.id) },
                icon = StarIcons.module(item.target), accent = TileAccents.of(item.target),
            )
        }
        if (rest.size > COMING_UP_SHOWN) item {
            QuietButton(
                if (showAll) stringResource(R.string.home_show_fewer) else stringResource(R.string.home_see_all, rest.size),
                { onShowAll(!showAll) },
            )
        }
    }
    if (snap.lessons.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.today_lessons)) }
        // No id from the platform: position plus content, so a key is never repeated (PERF-10).
        itemsIndexed(snap.lessons, key = { i, l -> "lesson:$i:${l.start}:${l.subject}" }) { _, l ->
            ActionRow(
                l.subject, listOfNotNull(l.room?.let(::isolate), l.teacher?.let(::isolate)).joinToString(" · ").ifEmpty { null },
                stringResource(R.string.today_lesson_time, l.start, l.end), onClick = { onOpen(Module.TIMETABLE, null) },
                icon = StarIcons.module(Module.TIMETABLE), accent = TileAccents.of(Module.TIMETABLE),
            )
        }
    }
}

@Composable
private fun todayText(item: TodayItem, months: MonthNames): Triple<String, String?, String?> {
    val due = item.due?.let { stringResource(R.string.today_due, formatCalendarDate(it, months)) }
    return when (item.kind) {
        TodayItem.Kind.HOMEWORK_DUE -> Triple(item.title, item.detail, due)
        TodayItem.Kind.UNREAD_MESSAGES -> Triple(pluralStringResource(R.plurals.today_unread_messages, item.count, item.count), null, null)
        TodayItem.Kind.UNREAD_NOTIFICATIONS -> Triple(pluralStringResource(R.plurals.today_unread_notifications, item.count, item.count), null, null)
        TodayItem.Kind.APPROVALS_WAITING -> Triple(pluralStringResource(R.plurals.today_approvals, item.count, item.count), null, null)
        TodayItem.Kind.TO_SIGN -> Triple(item.title, due, stringResource(R.string.today_to_sign))
        TodayItem.Kind.FORM_TO_FILL -> Triple(item.title, due, stringResource(R.string.today_to_fill))
        TodayItem.Kind.TO_PAY -> {
            val detail = listOfNotNull(item.amount?.let { leftToRight(formatMoney(it)) }, due).joinToString(" · ")
            Triple(item.title, detail, stringResource(R.string.today_to_pay))
        }
        TodayItem.Kind.LEAVE_STATUS, TodayItem.Kind.EXPENSE_STATUS -> Triple(item.title, item.detail, null)
    }
}
