@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalSharedTransitionApi::class)

package com.starucation.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.ripple
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starucation.app.R
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.CountBadge
import com.starucation.app.ui.components.LocalScreenAnimation
import com.starucation.app.ui.components.LocalSharedTransition
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.OfflineNote
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.ScreenTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StarMark
import com.starucation.app.ui.components.WordSafeText
import com.starucation.app.ui.components.sharedTile
import com.starucation.app.ui.components.tileKey
import com.starucation.app.ui.theme.DarkMode
import com.starucation.app.ui.theme.DisplaySize
import com.starucation.app.ui.theme.LocalReduceMotion
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.format.stripBidiControls
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.NotificationTarget
import com.starucation.core.nav.NotificationTargets
import com.starucation.core.nav.RoleNavigation
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/** Where the shell is. Settings and Notifications open from the top bar; modules from the bars or More. */
sealed interface Tab {
    data class Feature(val module: Module) : Tab
    data object More : Tab
    data object Settings : Tab
    /** More > Language. */
    data object Language : Tab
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
    displaySize: DisplaySize = DisplaySize.DEFAULT,
    onDisplaySize: (DisplaySize) -> Unit = {},
    darkMode: DarkMode = DarkMode.SYSTEM,
    onDarkMode: (DarkMode) -> Unit = {},
    haptics: Boolean = true,
    onHaptics: (Boolean) -> Unit = {},
    /** The item the first screen opens on, as when it is opened from home; screenshot tests only. */
    initialFocus: String? = null,
    /** More > Language; null hides the row (screenshot tests of other screens). */
    language: LanguageChoice? = null,
) {
    // Only what the shell itself draws: who is signed in, what they may see, and the unread count. Each screen collects
    // what it needs, so a change elsewhere in the state (a list loading) does not redraw the shell (PERF-11, D-136).
    val me by model.state.select { it.me }
    val engine by model.state.select { it.engine }
    val unread by model.state.select { it.unread }
    // Where Back goes: a tile or a More row returns to the screen it was opened from, a bottom-bar tab returns to
    // Today, and only Today lets the system Back leave the app. A screen's own Back (a form, an event) comes first.
    var nav by rememberSaveable(stateSaver = ShellNavSaver) { mutableStateOf(ShellNav.startingAt(initialTab)) }
    val tab = nav.current
    // So a sign-in again can come back here (D-131).
    SideEffect { model.currentModule = (tab as? Tab.Feature)?.module }
    // The item a Today line opened, so its screen can put it first (two taps from Today to done). An item id (a form,
    // an event, an invoice of a pupil) stays in memory only, never in saved screen state (D-139); the tab is a module
    // name, which may be kept.
    var focus by remember { mutableStateOf(initialFocus) }
    // Back clears it: a screen Back returns to was already seen, so the item it opened once does not open again.
    BackHandler(enabled = nav.canGoBack) {
        nav = nav.back()
        focus = null
    }
    // The Appearance sheet sits outside the top bar, so it follows the phone's full text size.
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    if (appearanceOpen) {
        AppearanceSheet(
            AppearanceChoice(theme, onTheme, displaySize, onDisplaySize, darkMode, onDarkMode, haptics, onHaptics),
            onDismiss = { appearanceOpen = false },
        )
    }
    LaunchedEffect(model) { model.start() }
    val role = me?.role ?: Role.GUARDIAN
    // Worked out once per role and capability answer, not on every pass and not twice (PERF-11).
    val barItems = remember(role, engine) { RoleNavigation.bottomBar(role, engine) }
    // A window wider than tall (a phone on its side, a tablet held across) gets the same items as a rail at the side,
    // which gives the screen its height back; held upright, the bottom bar (D-164).
    val config = LocalConfiguration.current
    val rail = config.screenWidthDp > config.screenHeightDp
    // One list for both: the bar and the rail can never show different destinations or order (D-164).
    val navEntries = barItems.map { item ->
        NavEntry(
            label = when (item) {
                is BottomItem.Feature -> tabName(item.module)
                BottomItem.More -> stringResource(R.string.nav_more)
            },
            icon = if (item is BottomItem.Feature) StarIcons.module(item.module) else StarIcons.more,
            selected = when (item) {
                is BottomItem.Feature -> tab == Tab.Feature(item.module)
                BottomItem.More -> tab == Tab.More || tab == Tab.Language
            },
            onClick = { nav = nav.open(if (item is BottomItem.Feature) Tab.Feature(item.module) else Tab.More, fromBottomBar = true) },
        )
    }

    // The top bar slides away while the person scrolls down and comes back as soon as they scroll up.
    val reduceMotion = LocalReduceMotion.current
    val topScroll = TopAppBarDefaults.enterAlwaysScrollBehavior(snapAnimationSpec = if (reduceMotion) null else spring(stiffness = Spring.StiffnessMediumLow))
    Scaffold(
        modifier = Modifier.nestedScroll(topScroll.nestedScrollConnection),
        containerColor = StarColors.canvas,
        topBar = {
            // A surface, so its whole area counts as covering the screen: a row scrolled under it is left off TalkBack's
            // path, not read first (D-189, as the register's save bar in D-187).
            Surface(color = StarColors.surface) { Column {
                // The status bar area (and a camera cutout taller than it) stays; only the bar below it slides.
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.safeDrawing))
                CollapsingTop(topScroll) {
                    // One compact bar: the school row, and in the demo the demo controls, one hairline underneath.
                    Column(
                        Modifier.drawBehind {
                            val y = size.height - 0.5.dp.toPx()
                            drawLine(StarColors.line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        },
                    ) {
                        // Like the bottom bar, the top bar's text follows the phone's text size up to 130%, so at the
                        // largest sizes it never takes the screen from the content; the display size still scales it.
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(NAV_LABEL_MAX_SCALE))) {
                            TopBar(
                                schoolName = me?.schoolName.orEmpty(), unread = unread,
                                onAppearance = { appearanceOpen = true },
                                // The messages button only when Messages is not already in the bottom bar.
                                showMessages = engine.isVisibleFor(role, Module.MESSAGES) &&
                                    barItems.none { it is BottomItem.Feature && it.module == Module.MESSAGES },
                                onMessages = { nav = nav.open(Tab.Feature(Module.MESSAGES)) },
                                onNotifications = { nav = nav.open(Tab.Feature(Module.NOTIFICATIONS)) },
                                onProfile = if (settings != null) ({ nav = nav.open(Tab.Settings) }) else null,
                            )
                            demoBar?.invoke()
                        }
                    }
                }
            } }
        },
        bottomBar = { if (!rail) NavBottomBar(navEntries) },
    ) { scaffoldPadding ->
        Row(Modifier.fillMaxSize()) {
            if (rail) NavRail(navEntries, top = scaffoldPadding.calculateTopPadding())
            // Beside the rail, the screen keeps no start inset of its own: the rail already keeps clear of that edge.
            val layoutDir = LocalLayoutDirection.current
            val padding = if (!rail) scaffoldPadding else PaddingValues(
                top = scaffoldPadding.calculateTopPadding(), bottom = scaffoldPadding.calculateBottomPadding(),
                end = scaffoldPadding.calculateEndPadding(layoutDir),
            )
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // Screens fade through; a screen opened from its home tile grows out of the tile (shared bounds). The way home
                // is a plain fade (D-108). Both are off when the phone asks for less motion.
                val todayList = rememberLazyListState()
                SharedTransitionLayout {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            if (reduceMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                (fadeIn(tween(SCREEN_IN_MS, delayMillis = SCREEN_OUT_MS)) + scaleIn(tween(SCREEN_IN_MS), initialScale = 0.97f)) togetherWith
                                    fadeOut(tween(SCREEN_OUT_MS))
                            }
                        },
                    ) { t ->
                        CompositionLocalProvider(
                            LocalSharedTransition provides this@SharedTransitionLayout, LocalScreenAnimation provides this, LocalTodayList provides todayList,
                        ) {
                            val shared = t is Tab.Feature && t.module != Module.TODAY
                            val tile = if (shared) Modifier.sharedTile(tileKey((t as Tab.Feature).module), growOnly = true) else Modifier
                            Box(Modifier.fillMaxSize().then(tile)) {
                                // On a wide screen (a tablet, a phone on its side) the screen is centred at a readable width (D-159).
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                    Box(Modifier.widthIn(max = com.starucation.app.ui.components.ReadableWidth).fillMaxHeight()) {
                                        ShellScreen(
                                            t, padding, model, role, settings, language, focus,
                                            onTab = { nav = nav.open(it) }, onFocus = { focus = it },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val TEACHING_ROLES = setOf(Role.TEACHER, Role.PRINCIPAL, Role.VICE_PRINCIPAL)

/**
 * Registers and classes are a teacher's (wiring step 6a); a principal or vice principal reaches them from More when the
 * school lists them. Other roles never open a register. "Take the register" shows only where Attendance is listed.
 */
@Composable
private fun TeachingRoute(module: Module, padding: PaddingValues, model: ShellModel, role: Role, openAttendance: () -> Unit) {
    val engine = model.state.collectAsState().value.engine
    when {
        role !in TEACHING_ROLES -> ModulePendingScreen(padding, module)
        // A register is chosen from the classes, so Attendance needs both listed.
        module == Module.ATTENDANCE && !engine.isVisibleFor(role, Module.CLASSES) -> ModulePendingScreen(padding, module)
        module == Module.ATTENDANCE ->
            AttendanceScreen(padding, model, canMark = model.isDemo || engine.canWriteFeature(PlatformFeatures.TEACHER_ATTENDANCE))
        else -> ClassesScreen(padding, model, onTakeRegister = openAttendance.takeIf { engine.isVisibleFor(role, Module.ATTENDANCE) })
    }
}

/**
 * A teacher's assessments (Homework) and grading queue (Grades), read only (wiring step 6b). Like the register, they
 * open only where the classes are listed too, so a principal who teaches no class meets no empty teacher screen.
 */
@Composable
private fun TeacherWorkRoute(module: Module, padding: PaddingValues, model: ShellModel, role: Role) {
    val engine = model.state.collectAsState().value.engine
    when {
        !engine.isVisibleFor(role, Module.CLASSES) -> ModulePendingScreen(padding, module)
        module == Module.HOMEWORK -> AssignmentsScreen(padding, model)
        else -> GradingQueueScreen(padding, model)
    }
}

/** Homework for everyone else, as before; marks are a pupil's own (wiring step 5). */
@Composable
private fun PupilWork(module: Module, padding: PaddingValues, model: ShellModel, role: Role, focus: String?) = when {
    module == Module.HOMEWORK -> HomeworkScreen(padding, model, focus)
    role == Role.STUDENT -> GradesScreen(padding, model)
    else -> ModulePendingScreen(padding, module)
}

private const val SCREEN_IN_MS = 220
private const val SCREEN_OUT_MS = 90

@Composable
private fun ShellScreen(
    t: Tab, padding: PaddingValues, model: ShellModel, role: Role, settings: (@Composable (PaddingValues) -> Unit)?,
    language: LanguageChoice?, focus: String?, onTab: (Tab) -> Unit, onFocus: (String?) -> Unit,
) {
    when (t) {
        Tab.Settings -> settings?.invoke(padding) ?: ModulePendingScreen(padding, Module.TODAY)
        Tab.More -> MoreScreen(padding, role, model, language, onLanguage = { onTab(Tab.Language) }) { onTab(Tab.Feature(it)) }
        Tab.Language ->
            if (language != null) LanguageScreen(padding, language, onBack = { onTab(Tab.More) })
            else MoreScreen(padding, role, model) { onTab(Tab.Feature(it)) }
        is Tab.Feature -> when (t.module) {
            Module.TODAY -> HomeScreen(padding, model, role, onOpen = { module, id -> onFocus(id); onTab(Tab.Feature(module)) })
            Module.NOTIFICATIONS -> NotificationsScreen(padding, model, role) { module, id -> onFocus(id); onTab(Tab.Feature(module)) }
            // Signing is real mode's (step 8c-2); the demo keeps its own documents to sign.
            Module.SIGNATURES -> if (model.isDemo) SignaturesScreen(padding, model, focus) else SigningScreen(padding, model, focus)
            Module.FEES -> FeesScreen(padding, model, focus)
            Module.APPROVALS -> ApprovalsScreen(padding, model)
            Module.ATTENDANCE, Module.CLASSES -> TeachingRoute(t.module, padding, model, role) { onTab(Tab.Feature(Module.ATTENDANCE)) }
            Module.HOMEWORK, Module.GRADES ->
                if (role in TEACHING_ROLES) TeacherWorkRoute(t.module, padding, model, role) else PupilWork(t.module, padding, model, role, focus)
            Module.EXPENSES -> ExpensesScreen(padding, model, focus)
            // Leave is real mode's (step 7b); the demo keeps its pending tile.
            Module.LEAVE -> if (model.isDemo) ModulePendingScreen(padding, t.module) else LeaveScreen(padding, model)
            Module.ANNOUNCEMENTS -> AnnouncementsScreen(padding, model)
            Module.TIMETABLE -> TimetableScreen(padding, model)
            // The calendar route is a guardian's (step 1.2); other roles' calendars come with their own steps.
            Module.CALENDAR -> if (role == Role.GUARDIAN) {
                // An event card opens that event, but only where the school serves events to this person.
                val engine = model.state.collectAsState().value.engine
                val openEvent: (String) -> Unit = { id -> onFocus(id); onTab(Tab.Feature(Module.EVENTS)) }
                CalendarScreen(padding, model, onOpenEvent = openEvent.takeIf { engine.isVisibleFor(role, Module.EVENTS) })
            } else {
                ModulePendingScreen(padding, t.module)
            }
            // Events are a guardian's (step 1.2); a calendar card or the More list opens them.
            Module.EVENTS -> if (role == Role.GUARDIAN) EventsScreen(padding, model, focus) else ModulePendingScreen(padding, t.module)
            // Forms and permission slips are a guardian's (step 1.2).
            Module.FORMS -> if (role == Role.GUARDIAN) FormsScreen(padding, model, focus) else ModulePendingScreen(padding, t.module)
            Module.MESSAGES -> InboxScreen(padding, model)
            // Chat is a guardian's in real mode (step 8a); the demo keeps its pending tile.
            Module.CHAT -> if (role == Role.GUARDIAN && !model.isDemo) ChatScreen(padding, model) else ModulePendingScreen(padding, t.module)
            Module.SAFEGUARDING_RAISE -> RaiseConcernScreen(padding, model, onLeave = { onTab(Tab.Feature(Module.TODAY)) })
            else -> ModulePendingScreen(padding, t.module)
        }
    }
}

@Composable
private fun TopBar(
    schoolName: String, unread: Int, onAppearance: () -> Unit,
    showMessages: Boolean, onMessages: () -> Unit, onNotifications: () -> Unit, onProfile: (() -> Unit)?,
) {
    // White, the star mark and the school, then round tool buttons; the theme menu is one of them.
    // A plain row rather than a fixed-height app bar, so the school name can take two lines at large text sizes.
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).heightIn(min = 56.dp)
            .padding(start = StarSpace.lg, end = StarSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).padding(vertical = StarSpace.sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
        ) {
            StarMark(32.dp)
            // The whole school name, on two lines if it needs them, never cut short.
            // Wraps only between words and shrinks rather than ever splitting one ("Starucation" stays whole).
            WordSafeText(
                schoolName, MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 20.sp), StarColors.ink,
                // Merged, so the heading is the node that holds the name: TalkBack's "next heading" can land on it (D-169).
                modifier = Modifier.semantics(mergeDescendants = true) { heading() }, maxLines = 2, minScale = SCHOOL_NAME_MIN_SCALE,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showMessages) ToolButton(onMessages) {
                Icon(StarIcons.module(Module.MESSAGES), contentDescription = stringResource(R.string.cd_messages))
            }
            val badge = if (unread > 0) pluralStringResource(R.plurals.cd_unread_badge, unread, unread) else null
            val notificationsLabel = stringResource(R.string.cd_notifications) + (badge?.let { ", $it" } ?: "")
            ToolButton(
                onNotifications, Modifier.semantics { contentDescription = notificationsLabel },
                badge = unread,
            ) {
                Icon(StarIcons.notifications, contentDescription = null)
            }
            // Appearance: colour theme and display size, in one sheet.
            ToolButton(onAppearance) { Icon(StarIcons.theme, contentDescription = stringResource(R.string.appearance)) }
            if (onProfile != null) ToolButton(onProfile) {
                Icon(StarIcons.profile, contentDescription = stringResource(R.string.cd_profile))
            }
        }
    }
}

/** A header tool: a 40dp soft circle inside a 48dp touch target, with an optional count on its corner. */
@Composable
private fun ToolButton(onClick: () -> Unit, modifier: Modifier = Modifier, badge: Int = 0, icon: @Composable () -> Unit) {
    Box(
        modifier.size(MinTouchTarget)
            .clickable(
                remember { MutableInteractionSource() }, ripple(bounded = false, radius = 24.dp),
                role = androidx.compose.ui.semantics.Role.Button, onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(StarColors.surfaceMuted, CircleShape), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides StarColors.ink) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { icon() }
            }
        }
        // The app's one badge, with a ring in the bar's colour so it stands clear of the button.
        if (badge > 0) CountBadge(badge, Modifier.align(Alignment.TopEnd), ring = StarColors.surface)
    }
}

/**
 * Notifications. A tap marks the row read and follows its route (contract step 1.1): the app screen it names, when this
 * person has that screen; else its web path on the school's own address in the browser tab; else nothing more.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationsScreen(padding: PaddingValues, model: ShellModel, role: Role, onOpen: (Module, String?) -> Unit = { _, _ -> }) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    // Null in the demo, which opens no web page.
    val origin = model.webOrigin
    LaunchedEffect(Unit) { model.refreshNotifications() }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item {
            // Mark all read moves under the title when both do not fit (200% text), so the title never breaks mid-word.
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
            ) {
                ScreenTitle(stringResource(R.string.module_notifications), Modifier.align(Alignment.CenterVertically))
                if (state.unread > 0) {
                    QuietButton(stringResource(R.string.notifications_mark_all), { model.markAllRead() }, Modifier.align(Alignment.CenterVertically))
                }
            }
        }
        state.notificationsSavedAt?.let { at -> item { OfflineNote(at) } }
        state.readProblem?.let { e -> item { Notice(stringResource(R.string.notifications_read_failed, problemText(e)), NoticeTone.ERROR) } }
        keptNote(state.notifications) { model.refreshNotifications() }
        when (val n = state.notifications) {
            Load.Loading -> item { Skeleton(4) }
            is Load.Failed -> item { LoadProblem(n.error) { model.refreshNotifications() } }
            is Load.Ready -> {
                if (n.value.isEmpty()) item { CenteredMessage(stringResource(R.string.notifications_empty)) }
                items(n.value, key = { it.id }) { item ->
                    // User-written text: plain text, bidi controls stripped, direction from its first strong character.
                    // Contract v1 sends one plain-text `body`, user text: no HTML, bidi controls stripped, automatic direction.
                    // Only the text takes the message's direction; the row keeps the app's, so its chevron and spacing match the screen.
                    val title = stripBidiControls(item.body)
                    val target = NotificationTargets.target(item, role, state.engine, webAvailable = origin != null)
                    val follow: (() -> Unit)? = when (target) {
                        is NotificationTarget.Screen -> ({ onOpen(target.module, target.focus) })
                        is NotificationTarget.Web -> origin?.let { o -> { openInBrowser(context, o + target.path) } }
                        NotificationTarget.None -> null
                    }
                    ActionRow(title, if (target is NotificationTarget.Web) stringResource(R.string.notifications_on_web) else null,
                        if (!item.read) stringResource(R.string.notifications_unread) else null,
                        // A read notification with nowhere to go has nothing left to do: no action, no chevron.
                        onClick = if (item.read && follow == null) null else ({
                            if (!item.read) model.markRead(listOf(item.id))
                            follow?.invoke()
                        }))
                }
                state.moreProblem?.let { e -> item { Notice(loadProblemText(e), NoticeTone.ERROR) } }
                if (state.nextCursor != null) item { QuietButton(stringResource(R.string.load_more), model::loadMoreNotifications) }
            }
        }
    }
}

@Composable
fun MoreScreen(
    padding: PaddingValues, role: Role, model: ShellModel, language: LanguageChoice? = null, onLanguage: () -> Unit = {},
    onOpen: (Module) -> Unit,
) {
    val state by model.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val modules = RoleNavigation.moreList(role, state.engine)
    val named = modules.map { it to moduleName(it) }.filter { query.isBlank() || it.second.contains(query, ignoreCase = true) }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { ScreenTitle(stringResource(R.string.nav_more)) }
        // More > Language first, above the search and never filtered by it, so it can be found whatever language shows.
        if (language != null) {
            item { ActionRow(stringResource(R.string.settings_language), languageSummary(language), null, onClick = onLanguage) }
        }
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
        ScreenTitle(moduleName(module))
        Notice(stringResource(R.string.module_screen_pending), NoticeTone.INFO)
    }
}

/**
 * A bottom-bar tab's label: the module's name, or a shorter one where the full name would have to shrink below the
 * other tabs at large text (the Arabic "الجدول الدراسي" becomes "الجدول"). Screen titles keep the full name.
 */
@Composable
fun tabName(m: Module): String = when (m) {
    Module.TIMETABLE -> stringResource(R.string.tab_timetable)
    else -> moduleName(m)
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
        Module.EVENTS -> R.string.module_events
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


@Composable
fun themeName(t: StarThemeName): String = stringResource(
    when (t) {
        StarThemeName.CLASSIC -> R.string.theme_classic
        StarThemeName.OCEAN -> R.string.theme_ocean
        StarThemeName.PLUM -> R.string.theme_plum
        StarThemeName.GRAPHITE -> R.string.theme_graphite
    }
)

private const val NAV_LABEL_MAX_SCALE = 1.3f

/** One way to the screens, drawn in the bottom bar or the rail (D-164). */
private class NavEntry(val label: String, val icon: ImageVector, val selected: Boolean, val onClick: () -> Unit)

@Composable
private fun navItemColors() = Triple(LocalStarPalette.current.accent.brand, LocalStarPalette.current.accent.brandSoft, StarColors.textMuted)

/** The bottom bar, for a window held upright. */
@Composable
private fun NavBottomBar(entries: List<NavEntry>) = NavLabelScale {
    val (brand, soft, muted) = navItemColors()
    NavigationBar(
        containerColor = StarColors.surface, tonalElevation = 0.dp,
        modifier = Modifier.drawBehind { drawLine(StarColors.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) },
    ) {
        entries.forEach { e ->
            NavigationBarItem(
                selected = e.selected, onClick = e.onClick,
                icon = { Icon(e.icon, contentDescription = null) },
                label = { WordSafeText(e.label, MaterialTheme.typography.labelSmall, LocalContentColor.current, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = brand, selectedTextColor = brand, indicatorColor = soft,
                    unselectedIconColor = muted, unselectedTextColor = muted,
                ),
            )
        }
    }
}

/**
 * The rail, for a window wider than tall (D-164): at the start edge (the right in Arabic), below the top bar
 * ([top]), so TalkBack reads it before the screen.
 */
@Composable
private fun NavRail(entries: List<NavEntry>, top: Dp) = NavLabelScale {
    val (brand, soft, muted) = navItemColors()
    NavigationRail(
        containerColor = StarColors.surface,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Bottom),
        modifier = Modifier.padding(top = top).fillMaxHeight().drawBehind {
            val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 0.5.dp.toPx() else 0.5.dp.toPx()
            drawLine(StarColors.line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        },
    ) {
        // A phone on its side may be too short for every item: the items scroll, so none is ever cut off.
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            entries.forEach { e ->
                NavigationRailItem(
                    selected = e.selected, onClick = e.onClick,
                    icon = { Icon(e.icon, contentDescription = null) },
                    label = { WordSafeText(e.label, MaterialTheme.typography.labelSmall, LocalContentColor.current, maxLines = 1) },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = brand, selectedTextColor = brand, indicatorColor = soft,
                        unselectedIconColor = muted, unselectedTextColor = muted,
                    ),
                )
            }
        }
    }
}

/** Navigation labels follow the phone's text size up to 130%, then stay even; the D-160 floor applies inside. */
@Composable
private fun NavLabelScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(NAV_LABEL_MAX_SCALE)), content = content)
}
private const val SCHOOL_NAME_MIN_SCALE = 0.35f

/** Lays out the top bar at its full height minus how far it has slid away (TopAppBarScrollBehavior). */
@Composable
private fun CollapsingTop(behavior: TopAppBarScrollBehavior, content: @Composable () -> Unit) {
    Layout(content, Modifier.clipToBounds()) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val full = placeable.height.toFloat()
        if (behavior.state.heightOffsetLimit != -full) behavior.state.heightOffsetLimit = -full
        val shown = (full + behavior.state.heightOffset).roundToInt().coerceIn(0, placeable.height)
        layout(placeable.width, shown) { placeable.place(0, shown - placeable.height) }
    }
}

private fun saveTab(tab: Tab): String = when (tab) {
    Tab.More -> "more"
    Tab.Settings -> "settings"
    Tab.Language -> "language"
    is Tab.Feature -> tab.module.key
}

private fun restoreTab(key: String): Tab = when (key) {
    "more" -> Tab.More
    "settings" -> Tab.Settings
    "language" -> Tab.Language
    else -> Tab.Feature(Module.fromKey(key) ?: Module.TODAY)
}

private val ShellNavSaver = androidx.compose.runtime.saveable.Saver<ShellNav, String>(
    save = { nav -> nav.restorable().stack.joinToString(",", transform = ::saveTab) },
    restore = { saved -> ShellNav.of(saved.split(",").map(::restoreTab)) },
)

/** One value of the shell's state, followed only when it changes (PERF-11, D-136). */
@Composable
internal fun <T> StateFlow<ShellState>.select(pick: (ShellState) -> T): State<T> {
    val all = collectAsState()
    // Read only inside derivedStateOf: the caller redraws when the picked value changes, not on every state change.
    return remember(all) { derivedStateOf { pick(all.value) } }
}
