@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.starucation.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.starucation.app.ui.components.StarMark
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarRadius
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import com.starucation.app.R
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module
import com.starucation.core.data.TodayItem
import com.starucation.core.format.MonthNames
import com.starucation.core.format.firstStrongDirection
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.stripBidiControls
import com.starucation.core.format.TextDir
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation

/** Where the shell is. Settings and Notifications open from the top bar; modules from the bars or More. */
sealed interface Tab {
    data class Feature(val module: Module) : Tab
    data object More : Tab
    data object Settings : Tab
}

@Composable
fun Shell(
    model: ShellModel,
    theme: StarThemeName,
    onTheme: (StarThemeName) -> Unit,
    demoBar: (@Composable () -> Unit)?,
    /** Null in demo mode: no profile or account screen inside the demo (owner decision). */
    settings: (@Composable (PaddingValues) -> Unit)?,
    /** Where the shell opens; Today unless a screenshot test asks for another tab. */
    initialTab: Tab = Tab.Feature(Module.TODAY),
) {
    val state by model.state.collectAsState()
    var tab by rememberSaveable(stateSaver = TabSaver) { mutableStateOf(initialTab) }
    // The item a Today line opened, so its screen can put it first (two taps from Today to done).
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(model) { model.start() }
    val me = state.me
    val role = me?.role ?: Role.GUARDIAN

    Scaffold(
        containerColor = StarColors.canvas,
        topBar = {
            Column {
                demoBar?.invoke()
                TopBar(
                    schoolName = me?.schoolName.orEmpty(), unread = state.unread, theme = theme, onTheme = onTheme,
                    showMessages = state.engine.isVisibleFor(role, Module.MESSAGES),
                    onMessages = { tab = Tab.Feature(Module.MESSAGES) },
                    onNotifications = { tab = Tab.Feature(Module.NOTIFICATIONS) },
                    onProfile = if (settings != null) ({ tab = Tab.Settings }) else null,
                )
            }
        },
        bottomBar = {
            val items = RoleNavigation.bottomBar(role, state.engine)
            NavigationBar(
                containerColor = StarColors.surface, tonalElevation = 0.dp,
                modifier = Modifier.drawBehind { drawLine(StarColors.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) },
            ) {
                items.forEach { item ->
                    val selected = when (item) {
                        is BottomItem.Feature -> tab == Tab.Feature(item.module)
                        BottomItem.More -> tab == Tab.More
                    }
                    val label = when (item) {
                        is BottomItem.Feature -> moduleName(item.module)
                        BottomItem.More -> stringResource(R.string.nav_more)
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = { tab = if (item is BottomItem.Feature) Tab.Feature(item.module) else Tab.More },
                        icon = { Icon(if (item is BottomItem.Feature) moduleIcon(item.module) else Icons.Filled.MoreHoriz, contentDescription = null) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = LocalStarPalette.current.accent.brand,
                            selectedTextColor = LocalStarPalette.current.accent.brand,
                            indicatorColor = LocalStarPalette.current.accent.brandSoft,
                            unselectedIconColor = StarColors.textMuted,
                            unselectedTextColor = StarColors.textMuted,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        when (val t = tab) {
            Tab.Settings -> settings?.invoke(padding) ?: ModulePendingScreen(padding, Module.TODAY)
            Tab.More -> MoreScreen(padding, role, model) { tab = Tab.Feature(it) }
            is Tab.Feature -> when (t.module) {
                Module.TODAY -> TodayScreen(padding, model, role, onOpen = { module, id -> focus = id; tab = Tab.Feature(module) })
                Module.NOTIFICATIONS -> NotificationsScreen(padding, model)
                Module.SIGNATURES -> SignaturesScreen(padding, model, focus)
                Module.FEES -> FeesScreen(padding, model, focus)
                Module.APPROVALS -> ApprovalsScreen(padding, model)
                Module.ATTENDANCE -> AttendanceScreen(padding, model)
                else -> ModulePendingScreen(padding, t.module)
            }
        }
    }
}

@Composable
private fun TopBar(
    schoolName: String, unread: Int, theme: StarThemeName, onTheme: (StarThemeName) -> Unit,
    showMessages: Boolean, onMessages: () -> Unit, onNotifications: () -> Unit, onProfile: (() -> Unit)?,
) {
    var themeMenu by remember { mutableStateOf(false) }
    // The web kit's header: white, a hairline underneath, the mark and the school, bordered tool buttons.
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                StarMark(32.dp)
                Text(schoolName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = StarColors.surface, titleContentColor = StarColors.ink),
        modifier = Modifier.drawBehind {
            val y = size.height - 0.5.dp.toPx()
            drawLine(StarColors.line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        },
        actions = {
            if (showMessages) ToolButton(onMessages) {
                Icon(Icons.AutoMirrored.Outlined.Message, contentDescription = stringResource(R.string.cd_messages))
            }
            val badge = if (unread > 0) pluralStringResource(R.plurals.cd_unread_badge, unread, unread) else null
            val notificationsLabel = stringResource(R.string.cd_notifications) + (badge?.let { ", $it" } ?: "")
            ToolButton(onNotifications, Modifier.semantics { contentDescription = notificationsLabel }) {
                BadgedBox(badge = {
                    if (unread > 0) Badge(containerColor = LocalStarPalette.current.accent.brand, contentColor = StarColors.onDark) {
                        Text(if (unread > 99) stringResource(R.string.badge_overflow) else unread.toString())
                    }
                }) {
                    Icon(Icons.Outlined.Notifications, contentDescription = null)
                }
            }
            Box {
                ToolButton({ themeMenu = true }) { Icon(Icons.Outlined.Palette, contentDescription = stringResource(R.string.cd_theme)) }
                DropdownMenu(
                    expanded = themeMenu, onDismissRequest = { themeMenu = false },
                    containerColor = StarColors.surface, shape = RoundedCornerShape(StarRadius.lg),
                    border = BorderStroke(1.dp, StarColors.line),
                ) {
                    StarThemeName.entries.forEach { t ->
                        DropdownMenuItem(
                            text = { Text(themeName(t), style = MaterialTheme.typography.bodyMedium) },
                            leadingIcon = { if (t == theme) Icon(Icons.Filled.Check, contentDescription = null, tint = LocalStarPalette.current.accent.brand) },
                            onClick = { onTheme(t); themeMenu = false },
                            modifier = Modifier.semantics { selected = t == theme },
                        )
                    }
                }
            }
            if (onProfile != null) ToolButton(onProfile) {
                Icon(Icons.Outlined.AccountCircle, contentDescription = stringResource(R.string.cd_profile))
            }
            Spacer(Modifier.width(StarSpace.xs))
        },
    )
}

/** A header tool: a 40dp bordered square inside a 48dp touch target, grey icon (web kit header buttons). */
@Composable
private fun ToolButton(onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.size(MinTouchTarget)) {
        Box(
            Modifier.size(40.dp).border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.md)),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides StarColors.textMuted) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon() }
            }
        }
    }
}

@Composable
fun TodayScreen(padding: PaddingValues, model: ShellModel, role: Role, onOpen: (Module, String?) -> Unit) {
    val state by model.state.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val months = MonthNames(stringArrayResource(R.array.months_short).toList())
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { model.refreshToday(); model.refreshNotifications(); refreshing = false }
        },
        modifier = Modifier.padding(padding).fillMaxSize(),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(StarSpace.lg),
            verticalArrangement = Arrangement.spacedBy(StarSpace.md),
            modifier = Modifier.fillMaxSize(),
        ) {
            item { Text(stringResource(R.string.today_title), style = MaterialTheme.typography.headlineSmall) }
            if (role == Role.GUARDIAN && state.children.size > 1) item {
                ChildSwitcher(state.children.map { it.id to it.name }, state.selectedChild, model::selectChild)
            }
            when (val t = state.today) {
                Load.Loading -> item { Skeleton(3) }
                is Load.Failed -> item { Notice(problemText(t.error), NoticeTone.ERROR) }
                is Load.Ready -> {
                    val snap = t.value
                    if (snap.items.isEmpty()) item { CenteredMessage(stringResource(R.string.today_all_clear)) }
                    items(snap.items, key = { it.kind.name + it.id }) { item ->
                        val (title, detail, label) = todayText(item, months)
                        ActionRow(title, detail, label, onClick = { onOpen(item.target, item.id) })
                    }
                    if (snap.lessons.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.today_lessons)) }
                        items(snap.lessons) { l ->
                            ActionRow(l.subject, listOfNotNull(l.room, l.teacher).joinToString(" · ").ifEmpty { null },
                                stringResource(R.string.today_lesson_time, l.start, l.end), onClick = { onOpen(Module.TIMETABLE, null) })
                        }
                    }
                }
            }
            if (RoleNavigation.showsRaiseConcern(role, state.engine)) item {
                QuietButton(stringResource(R.string.raise_concern), { onOpen(Module.SAFEGUARDING_RAISE, null) })
            }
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
            val detail = listOfNotNull(item.amount?.let { formatMoney(it) }, due).joinToString(" · ")
            Triple(item.title, detail, stringResource(R.string.today_to_pay))
        }
        TodayItem.Kind.LEAVE_STATUS, TodayItem.Kind.EXPENSE_STATUS -> Triple(item.title, item.detail, null)
    }
}

@Composable
private fun ChildSwitcher(children: List<Pair<String, String>>, selected: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = children.firstOrNull { it.first == selected }?.second.orEmpty()
    Box {
        QuietButton(stringResource(R.string.child_switcher, name), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            children.forEach { (id, childName) -> DropdownMenuItem(text = { Text(childName) }, onClick = { onSelect(id); open = false }) }
        }
    }
}

@Composable
fun NotificationsScreen(padding: PaddingValues, model: ShellModel) {
    val state by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshNotifications() }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.module_notifications), style = MaterialTheme.typography.headlineSmall)
                if (state.unread > 0) QuietButton(stringResource(R.string.notifications_mark_all), { model.markAllRead() })
            }
        }
        when (val n = state.notifications) {
            Load.Loading -> item { Skeleton(4) }
            is Load.Failed -> item { Notice(problemText(n.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                if (n.value.isEmpty()) item { CenteredMessage(stringResource(R.string.notifications_empty)) }
                items(n.value, key = { it.id }) { item ->
                    // User-written text: plain text, bidi controls stripped, direction from its first strong character.
                    // Contract v1 sends one plain-text `body`, user text: no HTML, bidi controls stripped, automatic direction.
                    val title = stripBidiControls(item.body)
                    val dir = firstStrongDirection(title, TextDir.LTR)
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalLayoutDirection provides
                            if (dir == TextDir.RTL) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                    ) {
                        ActionRow(title, null,
                            if (!item.read) stringResource(R.string.notifications_unread) else null,
                            onClick = { if (!item.read) model.markRead(listOf(item.id)) })
                    }
                }
                if (state.nextCursor != null) item { QuietButton(stringResource(R.string.load_more), model::loadMoreNotifications) }
            }
        }
    }
}

@Composable
fun MoreScreen(padding: PaddingValues, role: Role, model: ShellModel, onOpen: (Module) -> Unit) {
    val state by model.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val modules = RoleNavigation.moreList(role, state.engine)
    val named = modules.map { it to moduleName(it) }.filter { query.isBlank() || it.second.contains(query, ignoreCase = true) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.nav_more), style = MaterialTheme.typography.headlineSmall) }
        item {
            OutlinedTextField(value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                label = { Text(stringResource(R.string.more_search)) }, modifier = Modifier.fillMaxWidth())
        }
        items(named, key = { it.first.key }) { (module, name) -> ActionRow(name, null, null, onClick = { onOpen(module) }) }
        item { Text(stringResource(R.string.more_web_only), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted) }
    }
}

/**
 * A module whose screens are not in this build yet, or whose route is not open to the app.
 * The capability engine normally hides these; this is the safe landing if one is reached.
 */
@Composable
fun ModulePendingScreen(padding: PaddingValues, module: Module) {
    Column(
        Modifier.padding(padding).fillMaxSize().background(StarColors.canvas).padding(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Text(moduleName(module), style = MaterialTheme.typography.headlineSmall)
        Notice(stringResource(R.string.module_screen_pending), NoticeTone.INFO)
    }
}

@Composable
fun moduleName(m: Module): String = stringResource(
    when (m) {
        Module.TODAY -> R.string.module_today
        Module.NOTIFICATIONS -> R.string.module_notifications
        Module.MESSAGES -> R.string.module_messages
        Module.CHAT -> R.string.module_chat
        Module.ANNOUNCEMENTS -> R.string.module_announcements
        Module.CALENDAR -> R.string.module_calendar
        Module.TIMETABLE -> R.string.module_timetable
        Module.HOMEWORK -> R.string.module_homework
        Module.ATTENDANCE -> R.string.module_attendance
        Module.GRADES -> R.string.module_grades
        Module.DOCUMENTS -> R.string.module_documents
        Module.FORMS -> R.string.module_forms
        Module.POLICIES -> R.string.module_policies
        Module.SIGNATURES -> R.string.module_signatures
        Module.SEND_FOR_SIGNATURE -> R.string.module_send_for_signature
        Module.FEES -> R.string.module_fees
        Module.EXPENSES -> R.string.module_expenses
        Module.EXPENSE_APPROVALS -> R.string.module_expense_approvals
        Module.LEAVE -> R.string.module_leave
        Module.HR -> R.string.module_hr
        Module.SAFEGUARDING_RAISE -> R.string.module_safeguarding_raise
        Module.SAFEGUARDING_HANDLE -> R.string.module_safeguarding_handle
        Module.APPROVALS -> R.string.module_approvals
        Module.REPORTS -> R.string.module_reports
        Module.CLASSES -> R.string.module_classes
    }
)

private fun moduleIcon(m: Module): ImageVector = when (m) {
    Module.TODAY -> Icons.Filled.Home
    Module.CALENDAR -> Icons.Filled.CalendarMonth
    Module.MESSAGES -> Icons.AutoMirrored.Filled.Message
    Module.FEES -> Icons.Filled.Payments
    Module.TIMETABLE -> Icons.Filled.Schedule
    Module.HOMEWORK -> Icons.AutoMirrored.Filled.MenuBook
    Module.CLASSES -> Icons.Filled.Groups
    Module.ATTENDANCE -> Icons.Filled.Checklist
    Module.APPROVALS -> Icons.Filled.TaskAlt
    else -> Icons.Filled.MoreHoriz
}

@Composable
fun themeName(t: StarThemeName): String = stringResource(
    when (t) {
        StarThemeName.CLASSIC -> R.string.theme_classic
        StarThemeName.OCEAN -> R.string.theme_ocean
        StarThemeName.PLUM -> R.string.theme_plum
        StarThemeName.GRAPHITE -> R.string.theme_graphite
    }
)

private val TabSaver = androidx.compose.runtime.saveable.Saver<Tab, String>(
    save = { when (it) { Tab.More -> "more"; Tab.Settings -> "settings"; is Tab.Feature -> it.module.key } },
    restore = { when (it) { "more" -> Tab.More; "settings" -> Tab.Settings; else -> Tab.Feature(Module.fromKey(it) ?: Module.TODAY) } },
)
