package com.starucation.core.state

import com.starucation.core.capability.Module
import com.starucation.core.format.stripBidiControls
import com.starucation.core.model.Role
import com.starucation.core.nav.NotificationTarget
import com.starucation.core.nav.NotificationTargets
import com.starucation.core.nav.RoleNavigation

/**
 * One notification as the list draws it (Android's NotificationsScreen, Shell.kt:500-520): its body as the sender
 * wrote it, bidi controls taken out; whether it is unread; the module it opens, only when the app has that module's
 * screen (D-349); and whether a tap does anything: it marks an unread row read, and follows the module when there is
 * one. A read row with nowhere to go has no tap and no arrow.
 */
class NotificationLine(
    val itemId: String,
    val bodyText: String,
    val unread: Boolean,
    val opensModule: Module?,
    val focus: String?,
    val tappable: Boolean,
)

/**
 * The notifications list as the platform draws it, from the shell's state: the lines, "Mark all read" while anything
 * is unread, the saved copy's time, why the last mark-as-read failed, why the list did not load, why the next page did
 * not come, and whether there is a next page. No web target in the demo, which opens no web page (I9b3, D-349).
 */
class NotificationsFrame(
    val listPhase: TodayPhase,
    val noticeLines: List<NotificationLine>,
    val isEmpty: Boolean,
    val marksAll: Boolean,
    val savedAt: Long?,
    /** The problem's own words; the platform puts them in `notifications_read_failed`. */
    val readProblem: Words?,
    /** Why the list did not load (D-350: grouped, so the frame takes detekt's few inputs); null otherwise. */
    private val trouble: LoadTrouble?,
    val moreProblem: Words?,
    val hasMore: Boolean,
) {
    val problem: Words? get() = trouble?.words
    val problemIsRefusal: Boolean get() = trouble?.isRefusal ?: false
    val problemRetries: Boolean get() = trouble?.retries ?: false
}

/** Builds the list from [state] for [role], with [built] the modules whose screens the app has. */
fun notificationsFrame(state: ShellState, role: Role, built: Set<Module>): NotificationsFrame {
    val items = (state.notifications as? Load.Ready)?.value
    val failed = (state.notifications as? Load.Failed)?.error
    val lines = items.orEmpty().map { item ->
        val target = NotificationTargets.target(item, role, state.engine, webAvailable = false)
        val screen = (target as? NotificationTarget.Screen)?.takeIf { it.module in built }
        NotificationLine(
            itemId = item.id,
            bodyText = stripBidiControls(item.body),
            unread = !item.read,
            opensModule = screen?.module,
            focus = screen?.focus,
            tappable = !item.read || screen != null,
        )
    }
    return NotificationsFrame(
        listPhase = when (state.notifications) {
            is Load.Ready -> TodayPhase.READY
            is Load.Failed -> TodayPhase.FAILED
            else -> TodayPhase.LOADING
        },
        noticeLines = lines,
        isEmpty = items != null && items.isEmpty(),
        marksAll = state.unread > 0,
        savedAt = state.notificationsSavedAt,
        readProblem = state.readProblem?.let(::problemWords),
        trouble = loadTroubleOf(failed),
        moreProblem = state.moreProblem?.let(::loadProblemWords),
        hasMore = items != null && state.nextCursor != null,
    )
}

/**
 * More's rows (Android's MoreScreen, Shell.kt:531-552): RoleNavigation's More list for [role], only the modules the
 * app has built (D-349), their names matched against [query] as Android does, case ignored. [names] gives a module's
 * name in the shown language.
 */
fun moreModules(role: Role, state: ShellState, built: Set<Module>, query: String, names: (Module) -> String): List<Module> =
    RoleNavigation.moreList(role, state.engine).filter { it in built }
        .filter { query.isBlank() || names(it).contains(query, ignoreCase = true) }

/** The longest query More's search takes, as Android's `take(60)`. */
const val MORE_QUERY_MAX = 60

/** [text] as More's search field keeps it: its first [MORE_QUERY_MAX] characters. */
fun clampQuery(text: String): String = text.take(MORE_QUERY_MAX)
