package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.api.ProblemKind
import com.starucation.core.api.problemKind
import com.starucation.core.capability.Module
import com.starucation.core.data.Lesson
import com.starucation.core.data.TodayItem
import com.starucation.core.format.MonthNames
import com.starucation.core.format.NumberSymbols
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.formatMoney
import com.starucation.core.format.stripBidiControls
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation
import com.starucation.core.platform.isoUtcMillisText
import com.starucation.core.platform.schoolClockAt

/**
 * A catalogue string and what fills it (I9b2b, D-348): [stringName] is the Android string's name, [args] fill `%1$s`, `%2$s`
 * in order, and [count] makes it a count (a plural, or a string with one `%d`), shown by the platform's one count helper.
 * The platform shows it in the shown language. An empty [stringName] is text given as it is, `args[0]` alone: a school's or a
 * person's words (a title, a subject), an amount or a date the core formatted.
 */
class Words(val stringName: String, val args: List<String> = emptyList(), val count: Int? = null)

/**
 * One line on Today (Android's Home.kt `todayText` and `Needs`): its words, its detail parts joined by " · ", its label
 * above, and whether it opens its module, which it does only when the app has that module's screen (D-348).
 */
class TodayLine(
    val lineWords: Words,
    val lineDetail: List<Words>,
    val lineLabel: Words?,
    val target: Module,
    val itemId: String,
    val opens: Boolean,
)

/** Which part of Today's list shows: still loading, a problem, or the day's snapshot. */
enum class TodayPhase { LOADING, FAILED, READY }

/**
 * Today as the platform draws it (Android's HomeScreen, Home.kt:157-270), from the shell's state: the greeting, the
 * saved copy's time, the children, "Needs you today" with its one action, "Coming up", and the lessons. Parts whose
 * module the app has not built are absent (the tiles, the child card, the family notices, raise concern), and a line
 * whose module is not built does not open (the liaison's decision, D-348).
 */
class TodayFrame(
    val greeting: Words,
    val savedAt: Long?,
    val children: List<ChildChip>,
    val todayPhase: TodayPhase,
    /** "Needs you today" with its one action (D-350: grouped, so the frame takes detekt's few inputs). */
    private val waiting: TodayNeeds,
    val comingUp: List<TodayLine>,
    val lessons: List<TodayLine>,
    /** Why the day did not load, with [todayPhase] FAILED; null otherwise. */
    private val trouble: LoadTrouble?,
) {
    val needs: List<TodayLine> get() = waiting.lines
    val needsMore: Words? get() = waiting.more

    /** The amber button's words and the line it opens; null when nothing waits or its module is not built. */
    val amberWords: Words? get() = waiting.amberWords
    val actionLine: TodayLine? get() = waiting.actionLine
    val allClear: Boolean get() = waiting.allClear

    /** Why the day did not load: its words, whether it is a refusal, and whether to offer a retry. */
    val problem: Words? get() = trouble?.words
    val problemIsRefusal: Boolean get() = trouble?.isRefusal ?: false
    val problemRetries: Boolean get() = trouble?.retries ?: false

    /** The amber button shows: it has words and the line it opens is built (D-348). */
    val showsAmber: Boolean get() = amberWords != null && actionLine != null

    /** The amber button's words, empty when it does not show. */
    val amberShown: Words get() = amberWords ?: Words("")

    /** The module the amber button opens; Today when it does not show, which it then cannot open anyway. */
    val amberTarget: Module get() = actionLine?.target ?: Module.TODAY
}

/**
 * The catalogue's month names and date pattern as [MonthNames]; a pattern without {d}, {m} and {y} once each (a
 * catalogue that lacks it) falls back to the default order, and a list that is not twelve to no words, so a missing
 * string never ends the screen (D-348).
 */
fun monthNamesOf(short: List<String>, datePattern: String): MonthNames {
    val twelve = if (short.size == 12) short else List(12) { "" }
    return runCatching { MonthNames(twelve, datePattern) }.getOrElse { MonthNames(twelve) }
}

/**
 * Android's `OfflineNote` parts (Components.kt:368-375): the saved copy's date as every date reads, and its time as
 * "08:15", both in [zone] (null: the phone's), for `offline_date_time`. An instant's reading (D-371): a zone that is
 * not a region name gives no parts, never the phone's zone; the app passes none today, so it reads the phone's.
 */
fun savedAtParts(savedAt: Long, months: MonthNames, zone: String? = null): List<String> {
    val moment = schoolClockAt { savedAt }.momentOf(isoUtcMillisText(savedAt), zone) ?: return emptyList()
    return listOf(formatCalendarDate(moment.day, months), moment.clock)
}

private val slotPattern = Regex("^%([1-9])\\$@")

/**
 * [catalogued]'s slots `%1$@`, `%2$@` ... (iOS's form of Android's `%1$s`) filled with [args] in order, and `%%` shown as
 * `%`: the platform reads no format string, so a school's words in an arg are never read as a format (D-348).
 */
fun fillSlots(catalogued: String, args: List<String>): String {
    val out = StringBuilder()
    var i = 0
    while (i < catalogued.length) {
        val slot = slotPattern.find(catalogued.substring(i))
        when {
            slot != null -> {
                out.append(args.getOrNull(slot.groupValues[1].toInt() - 1).orEmpty())
                i += slot.value.length
            }
            catalogued.startsWith("%%", i) -> { out.append('%'); i += 2 }
            else -> { out.append(catalogued[i]); i += 1 }
        }
    }
    return out.toString()
}

/** "Needs you today": its lines, the count past them, the amber button's words and line, and whether all is clear. */
class TodayNeeds(
    val lines: List<TodayLine>,
    val more: Words?,
    val amberWords: Words?,
    val actionLine: TodayLine?,
    val allClear: Boolean,
)

/** Why a list did not load (Android's LoadProblem): its words, whether it is a refusal, and whether a retry can help. */
class LoadTrouble(val words: Words, val isRefusal: Boolean, val retries: Boolean)

/** [error] as a load's trouble, in loadProblemText's words, or none without one. */
fun loadTroubleOf(error: ApiError?): LoadTrouble? =
    error?.let { LoadTrouble(loadProblemWords(it), isRefusal(it), isRetryable(it)) }

class ChildChip(val id: String, val name: String, val isChosen: Boolean)

/** What waits for action now (Android's needsKinds): these go in "Needs you today". */
private val needsKinds = setOf(TodayItem.Kind.TO_SIGN, TodayItem.Kind.TO_PAY, TodayItem.Kind.FORM_TO_FILL, TodayItem.Kind.APPROVALS_WAITING)
const val NEEDS_SHOWN = 3
const val COMING_UP_SHOWN = 3
private val nameTitles = setOf("mr", "mrs", "ms", "miss", "dr", "prof", "mme", "mlle", "frau", "herr")

/** Android's `greetingName` (Home.kt): the first name, or a title and the name after it ("Mr Leo", "أ. هالة"). */
fun greetingName(name: String?): String {
    val parts = name?.trim()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
    val titled = parts.size > 1 && (parts[0].endsWith('.') || parts[0].lowercase() in nameTitles)
    return if (titled) parts.take(2).joinToString(" ") else parts.firstOrNull().orEmpty()
}

/**
 * First-strong isolation, as Android's `isolate`: a name or title in the other direction never reorders the line. The
 * text's own bidi controls are taken out first (R1's L1 on #298, D-372), so a name holding a closing isolate and an
 * override cannot end the isolate early and reverse the rest of the line.
 */
fun isolate(text: String): String = "\u2068" + stripBidiControls(text) + "\u2069"

/** Left to right whatever the line's direction, as Android's `leftToRight`: an amount's digits and code stay in order. */
fun leftToRight(text: String): String = "\u2066" + text + "\u2069"

/** Android's `Greeting` (Home.kt): by the hour, the name isolated; "Today" with no name. */
fun greeting(name: String?, hour: Int): Words {
    val first = greetingName(name)
    return when {
        first.isEmpty() -> Words("today_title")
        hour < 12 -> Words("home_greeting_morning", listOf(isolate(first)))
        hour < 18 -> Words("home_greeting_afternoon", listOf(isolate(first)))
        else -> Words("home_greeting_evening", listOf(isolate(first)))
    }
}

/**
 * Builds Today from the shell's [state] for [role], with [months] from the catalogue in the shown language and [built]
 * the modules whose screens the app has. The same lines, order and counts as Android's Home.kt.
 */
fun todayFrame(state: ShellState, role: Role, hour: Int, months: MonthNames, built: Set<Module>): TodayFrame {
    fun dueOf(item: TodayItem) = item.due?.let { Words("today_due", listOf(formatCalendarDate(it, months))) }
    fun money(item: TodayItem) = item.amount?.let { Words("", listOf(leftToRight(formatMoney(it, NumberSymbols())))) }
    fun line(item: TodayItem, text: Words, detail: List<Words?>, label: Words?) =
        TodayLine(text, detail.filterNotNull(), label, item.target, item.id, item.target in built)
    val snap = (state.today as? Load.Ready)?.value
    val phase = when (state.today) {
        is Load.Ready -> TodayPhase.READY
        is Load.Failed -> TodayPhase.FAILED
        else -> TodayPhase.LOADING
    }
    val waiting = snap?.items.orEmpty().filter { it.kind in needsKinds }
    val needs = waiting.take(NEEDS_SHOWN).map { item ->
        val text = when (item.kind) {
            TodayItem.Kind.TO_SIGN -> Words("home_need_sign", listOf(isolate(item.title)))
            TodayItem.Kind.FORM_TO_FILL -> Words("home_need_fill", listOf(isolate(item.title)))
            TodayItem.Kind.TO_PAY -> Words("home_need_pay", listOf(isolate(item.title)))
            else -> Words("today_approvals", count = item.count)
        }
        line(item, text, listOf(money(item), dueOf(item)), null)
    }
    val first = waiting.firstOrNull()
    val actionFor = first?.let {
        when (it.kind) {
            TodayItem.Kind.TO_SIGN -> Words("home_action_sign")
            TodayItem.Kind.TO_PAY -> Words("home_action_pay")
            TodayItem.Kind.APPROVALS_WAITING -> Words("home_action_review")
            else -> Words("home_action_open")
        }
    }
    val actionLine = needs.firstOrNull()?.takeIf { it.opens }
    val more = waiting.size - NEEDS_SHOWN
    val rest = snap?.items.orEmpty().filter { it.kind !in needsKinds }.map { item -> restLine(item, ::dueOf, ::money, ::line) }
    val lessons = snap?.lessons.orEmpty().mapIndexed { i, l -> lessonLine(l, i, built) }
    return TodayFrame(
        greeting = greeting(state.me?.name, hour),
        savedAt = state.todaySavedAt,
        children = if (role == Role.GUARDIAN && state.children.size > 1) {
            state.children.map { ChildChip(it.id, it.name, it.id == state.selectedChild) }
        } else emptyList(),
        todayPhase = phase,
        waiting = TodayNeeds(
            lines = needs,
            more = if (more > 0) Words("home_need_more", count = more) else null,
            amberWords = if (actionLine != null) actionFor else null,
            actionLine = actionLine,
            allClear = snap != null && waiting.isEmpty(),
        ),
        comingUp = rest,
        lessons = lessons,
        trouble = loadTroubleOf((state.today as? Load.Failed)?.error),
    )
}

/** Android's `loadProblemText` and `problemText` (LoadProblem.kt:50-55, Onboarding.kt:205-214). */
fun loadProblemWords(error: ApiError): Words = when (error) {
    ApiError.NotFound, ApiError.NotOpenToApp -> Words("problem_screen_unavailable")
    is ApiError.Forbidden -> Words("problem_not_open")
    is ApiError.TooManyRequests -> Words("problem_screen_busy")
    else -> problemWords(error)
}

/** Android's `problemText` (Onboarding.kt:205-214): a problem's words by its kind alone, as everywhere but a load. */
fun problemWords(error: ApiError): Words = Words(
    when (error.problemKind()) {
        ProblemKind.OFFLINE -> "problem_offline"
        ProblemKind.BUSY -> "problem_busy"
        ProblemKind.SERVER -> "problem_server"
        ProblemKind.SERVICE_UNREACHABLE -> "problem_service_unreachable"
        ProblemKind.NOT_AVAILABLE -> "problem_not_available"
        ProblemKind.GENERIC -> "problem_generic"
    },
)

/** Android's `isRefusal` (LoadProblem.kt:57): information, never an error to retry. */
fun isRefusal(error: ApiError): Boolean = error == ApiError.NotFound || error == ApiError.NotOpenToApp || error is ApiError.Forbidden

/** Android's `todayText` (Home.kt): each kind's title, detail and label. */
private fun restLine(
    item: TodayItem,
    dueOf: (TodayItem) -> Words?,
    money: (TodayItem) -> Words?,
    line: (TodayItem, Words, List<Words?>, Words?) -> TodayLine,
): TodayLine {
    val plain = { text: String? -> text?.let { Words("", listOf(it)) } }
    return when (item.kind) {
        TodayItem.Kind.HOMEWORK_DUE -> line(item, Words("", listOf(item.title)), listOf(plain(item.detail)), dueOf(item))
        TodayItem.Kind.UNREAD_MESSAGES -> line(item, Words("today_unread_messages", count = item.count), emptyList(), null)
        TodayItem.Kind.UNREAD_NOTIFICATIONS -> line(item, Words("today_unread_notifications", count = item.count), emptyList(), null)
        TodayItem.Kind.APPROVALS_WAITING -> line(item, Words("today_approvals", count = item.count), emptyList(), null)
        TodayItem.Kind.TO_SIGN -> line(item, Words("", listOf(item.title)), listOf(dueOf(item)), Words("today_to_sign"))
        TodayItem.Kind.FORM_TO_FILL -> line(item, Words("", listOf(item.title)), listOf(dueOf(item)), Words("today_to_fill"))
        TodayItem.Kind.TO_PAY -> line(item, Words("", listOf(item.title)), listOf(money(item), dueOf(item)), Words("today_to_pay"))
        TodayItem.Kind.LEAVE_STATUS, TodayItem.Kind.EXPENSE_STATUS -> line(item, Words("", listOf(item.title)), listOf(plain(item.detail)), null)
    }
}

/** A lesson row (Home.kt's lessons): the subject, the room and teacher isolated, the times as the label. */
private fun lessonLine(l: Lesson, index: Int, built: Set<Module>): TodayLine = TodayLine(
    lineWords = Words("", listOf(l.subject)),
    lineDetail = listOfNotNull(l.room?.let { Words("", listOf(isolate(it))) }, l.teacher?.let { Words("", listOf(isolate(it))) }),
    lineLabel = Words("today_lesson_time", listOf(l.start, l.end)),
    target = Module.TIMETABLE,
    itemId = "lesson:$index:${l.start}:${l.subject}",
    opens = Module.TIMETABLE in built,
)

/** The bottom bar's items the app has built, in RoleNavigation's order; More only once its screen is built (D-346). */
fun builtBottomBar(role: Role, state: ShellState, built: Set<Module>, moreBuilt: Boolean): List<BottomItem> =
    RoleNavigation.bottomBar(role, state.engine).filter { item ->
        when (item) {
            is BottomItem.Feature -> item.module in built
            BottomItem.More -> moreBuilt
        }
    }

/** RoleNavigation's items for [role] that the app hides for now, the bar's and More's, for the decision row (D-348). */
fun hiddenItems(role: Role, state: ShellState, built: Set<Module>): List<Module> =
    (RoleNavigation.bottomBar(role, state.engine).filterIsInstance<BottomItem.Feature>().map { it.module } +
        RoleNavigation.moreList(role, state.engine)).filter { it !in built }
