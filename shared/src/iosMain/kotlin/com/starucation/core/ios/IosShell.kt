package com.starucation.core.ios

import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.nav.BottomItem
import com.starucation.core.state.AnnouncementsFrame
import com.starucation.core.state.CalendarFrame
import com.starucation.core.state.CalendarView
import com.starucation.core.state.calendarFrame
import com.starucation.core.state.calendarMonthStep
import com.starucation.core.state.TimetableFrame
import com.starucation.core.state.TimetablePick
import com.starucation.core.state.timetableFrame
import com.starucation.core.state.timetableToday
import com.starucation.core.data.TimetableDays
import com.starucation.core.platform.schoolWeekStart
import com.starucation.core.state.ScreenKind
import com.starucation.core.state.announcementsFrame
import com.starucation.core.state.ShellModel
import com.starucation.core.state.clampQuery
import com.starucation.core.state.NotificationsFrame
import com.starucation.core.state.TodayFrame
import com.starucation.core.state.moreModules
import com.starucation.core.state.notificationsFrame
import com.starucation.core.state.monthNamesOf
import com.starucation.core.state.savedAtParts
import com.starucation.core.state.builtBottomBar
import com.starucation.core.state.todayFrame
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.platform.SchoolClock
import com.starucation.core.platform.SchoolMoment
import com.starucation.core.platform.schoolClockAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine

/**
 * The demo's shell on iOS (I9b2b, D-348): one [ShellModel] on the Demo screen's source, on the main thread, as
 * Android's DemoShell holds one (MainActivity.kt:556-575). Swift reads Today as a [TodayFrame] and the bar's items,
 * and drives the model (a child chosen, a refresh) through [model]. [close] ends its work when the shell goes.
 */
class IosShell internal constructor(source: SchoolDataSource, private val role: Role, private val clock: SchoolClock) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * The kill switches are none until the platform's verified config reaches the shell (I6's config is read at start
     * on iOS, not yet handed to the shell); the demo reads no school's data, so none applies to it (D-348).
     */
    val model: ShellModel = ShellModel(
        source, scope, killSwitches = { KillSwitches.NONE }, onSignInAgain = {}, onUpdateRequired = {},
        // The app's one school clock (D-350): the greeting's hour, the shell's day and its "now" from the demo's own.
        now = clock::nowMillis, hourOfDay = { clock.hourOfDay() }, schoolClock = clock,
    )

    fun start() = model.start()

    /** Guardians and students see the family face (Android's `usesFamilyFace`): bigger rows, friendlier type. */
    val familyFace: Boolean get() = role.usesFamilyFace

    /**
     * Whether the calendar shows the family's months (Android's Shell.kt:379-386): a guardian's alone; every other role
     * sees the screen that says it is still to come (ModulePendingScreen), as Android's does (I10c, D-374).
     */
    val showsFamilyCalendar: Boolean get() = role == Role.GUARDIAN

    /** Today from the shell's state now, with the month names and date pattern of the shown language. */
    fun today(months: List<String>, datePattern: String): TodayFrame =
        todayFrame(model.state.value, role, model.hourOfDay(), monthNamesOf(months, datePattern), BUILT)

    /** The saved copy's date and time for the offline note, or none while Today is live (Android's OfflineNote). */
    fun offlineParts(months: List<String>, datePattern: String): List<String> =
        model.state.value.todaySavedAt?.let { savedAtParts(it, monthNamesOf(months, datePattern)) }.orEmpty()

    /** A child chosen on Today's chips (guardians with more than one child): Today loads for that child. */
    fun selectChild(id: String) = model.selectChild(id)

    /**
     * Today again, after a problem the person may try again: LoadProblem's retry, as Android's Home.kt:232. It returns
     * when the reload has ended, so the caller's one-try guard holds until then (R2's N1 on #276, D-349).
     */
    suspend fun refreshToday() = model.refreshToday()

    /** The bar's modules the app has built, in RoleNavigation's order; More follows them (I9b3, D-349). */
    fun barModules(): List<Module> =
        builtBottomBar(role, model.state.value, BUILT, moreBuilt = true).filterIsInstance<BottomItem.Feature>().map { it.module }

    /** Whether [module] has a screen in the app, so a line, a row or the amber button may open it (D-348, D-349). */
    fun opens(module: Module): Boolean = module in BUILT

    /** The notifications list from the shell's state now (Android's NotificationsScreen, Shell.kt:473-528). */
    fun notifications(): NotificationsFrame = notificationsFrame(model.state.value, role, BUILT)

    /** The saved list's date and time for the offline note, or none while the list is live. */
    fun notificationsOfflineParts(months: List<String>, datePattern: String): List<String> =
        model.state.value.notificationsSavedAt?.let { savedAtParts(it, monthNamesOf(months, datePattern)) }.orEmpty()

    /** The unread count, for the bell's badge and its spoken label. */
    fun unread(): Int = model.state.value.unread

    /** Whether the bell shows: the role can see Notifications and the app has built it. */
    fun showsBell(): Boolean = Module.NOTIFICATIONS in BUILT && model.state.value.engine.isVisibleFor(role, Module.NOTIFICATIONS)

    /** The list again; it returns when the reload has ended, so the retry's one-try guard holds till then (D-349). */
    suspend fun refreshNotifications() = model.refreshNotifications()

    /** A row tapped while unread: it is marked read, in the demo's memory only (D-349). */
    fun markRead(id: String) {
        model.markRead(listOf(id))
    }

    /** Every notification marked read; Today's counts follow, as Android's. */
    fun markAllRead() {
        model.markAllRead()
    }

    /** The next page, when there is one. */
    fun loadMoreNotifications() = model.loadMoreNotifications()

    /**
     * The announcements from the family state now (Android's AnnouncementsScreen, Family.kt:207-232, I10a, D-372): each
     * date in the school's zone on the app's school clock, with the month names and date pattern of the shown language.
     */
    fun announcements(months: List<String>, datePattern: String): AnnouncementsFrame =
        announcementsFrame(model.family.state.value, model.state.value.schoolTimeZone, monthNamesOf(months, datePattern), clock)

    /** The announcements again, as Android's screen does each time it opens; it returns when the reload has ended. */
    suspend fun refreshAnnouncements() = model.family.refreshAnnouncements()

    /**
     * The timetable from the family state now (Android's TimetableScreen, I10b, D-373), for the day and child chosen
     * on screen ([chosenDay] 0 and [chosenChild] null until one is). It opens on the school's day (timetableToday, as
     * ShellModel.today reads it), Today's child first, the days in the school's week (schoolWeekStart of its locale).
     */
    fun timetable(months: List<String>, datePattern: String, chosenDay: Int, chosenChild: String?): TimetableFrame {
        val shown = model.state.value
        val pick = TimetablePick(
            chosenDay = chosenDay.takeIf { it in TimetableDays.RANGE }, chosenChild = chosenChild,
            today = timetableToday(clock, shown.schoolTimeZone), homeChild = shown.selectedChild,
            weekStart = schoolWeekStart(shown.schoolLocale),
        )
        return timetableFrame(model.family.state.value, pick, monthNamesOf(months, datePattern), shown.schoolTimeZone)
    }

    /** The timetable again, as Android's screen reads it each time it opens; it returns when the reload has ended. */
    suspend fun refreshTimetable() = model.family.refreshTimetable()

    /**
     * The calendar from the family state now (Android's CalendarScreen, Calendar.kt:69-132, I10c, D-374): the month
     * moved to, else the one loaded, else the school's current month; every child or the one chosen on screen
     * ([chosenChild] null until one is); each time in the school's zone on the app's school clock. [separator] joins
     * the children's names on a whose line (", " or the Arabic comma, from the strings).
     */
    fun calendar(months: List<String>, datePattern: String, chosenChild: String?, separator: String): CalendarFrame {
        val shown = model.state.value
        val view = CalendarView(shown.children, chosenChild, shown.schoolTimeZone, model.today, clock, monthNamesOf(months, datePattern), separator)
        return calendarFrame(model.family.state.value, view)
    }

    /**
     * The month [step] months from the one shown (-1 back, 1 on), as Android's arrows move it; another month's items
     * never show while it loads. The frame's month bar says whether a step is still within the 12 months served.
     */
    fun showMonthStep(step: Int) {
        calendarMonthStep(model.family.state.value, model.today, step)?.let(model.family::showMonth)
    }

    /** The calendar again, as Android's screen reads it each time it opens; it returns when the reload has ended. */
    suspend fun refreshCalendar() = model.family.refreshCalendar()

    /** More's rows for the [typed] search (its first 60 characters), matched against [names] as Android's More. */
    fun moreRows(typed: String, names: (Module) -> String): List<Module> =
        moreModules(role, model.state.value, BUILT, clampQuery(typed), names)

    /** The school's name for the top bar, once the shell has read the person. */
    fun schoolName(): String = model.state.value.me?.schoolName.orEmpty()

    /** Each change of the shell's state or its family part (D-372), on the main thread, until [Watch] is cancelled. */
    fun watchChanges(onEach: () -> Unit): Watch = watch(combine(model.state, model.family.state) { shell, family -> shell to family }) { onEach() }

    fun close() = scope.cancel()

    companion object {
        /** The modules whose screens the iOS app has (D-346's rule): each step adds its own. */
        val BUILT: Set<Module> = setOf(Module.TODAY, Module.NOTIFICATIONS, Module.ANNOUNCEMENTS, Module.TIMETABLE, Module.CALENDAR)
    }
}

/**
 * Whether this screen is the demo's shell (I9b2b, D-348): Swift reads it as the kind's own property, since the app's
 * Swift may not name `demo` (a member name of the secure store's).
 */
val ScreenKind.isDemoShell: Boolean get() = this == ScreenKind.DEMO

/**
 * A school clock fixed at [atMillis] with the greeting's hour fixed at [hour] (D-350), for the render tests: every
 * "now" is that instant, the greeting takes [hour] whatever the phone's zone, and a day, time, instant or an
 * instant's moment (D-370) asked in the phone's zone is taken in UTC, so what the shell draws is the same on every
 * run, on any simulator. The app never calls it: its clock reads the phone's zone, as before.
 */
fun fixedSchoolClock(atMillis: Long, hour: Int): SchoolClock {
    val base = schoolClockAt { atMillis }
    return object : SchoolClock {
        override fun nowMillis(): Long = atMillis
        override fun today(zone: String?): CalendarDate = base.today(zone ?: FIXED_ZONE)
        override fun timeOfDay(zone: String?): String = base.timeOfDay(zone ?: FIXED_ZONE)
        override fun hourOfDay(): Int = hour
        override fun instantOf(zone: String?, day: CalendarDate, clock: String): String =
            base.instantOf(zone ?: FIXED_ZONE, day, clock)
        override fun momentOf(iso: String, zone: String?): SchoolMoment? = base.momentOf(iso, zone ?: FIXED_ZONE)
    }
}

/** The zone a fixed clock reads in place of the phone's. */
private const val FIXED_ZONE = "UTC"
