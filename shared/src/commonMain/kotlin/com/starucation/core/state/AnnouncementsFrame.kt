package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.data.Announcement
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.format.stripBidiControls
import com.starucation.core.platform.SchoolClock

/**
 * One announcement as its card draws it (Android's AnnouncementCard, Family.kt:235-243): "Pinned" when pinned, the
 * title, the line of its date in the school's zone, its class and its author joined by " · ", and the body. The title
 * and the body are the school's plain text, bidi controls taken out, drawn in their own direction and never read as
 * markup or a link (D-349, D-372). A date the school's zone cannot give (D-371) is left out of the line.
 */
class AnnouncementLine(
    val itemId: String,
    val pinned: Boolean,
    val titleText: String,
    val byLine: String,
    val bodyText: String,
)

/**
 * The announcements screen as the platform draws it (Android's AnnouncementsScreen, Family.kt:207-232), from the
 * family state: the loading block, why the list did not load (familyProblem's words), the empty message or the
 * cards, and the kept note when a refresh failed with data on screen (Android's keptNote, LoadProblem.kt:63-75).
 */
class AnnouncementsFrame(
    val listPhase: TodayPhase,
    val cards: List<AnnouncementLine>,
    val isEmpty: Boolean,
    /** Why the list did not load (grouped, as NotificationsFrame's); null otherwise. */
    private val trouble: LoadTrouble?,
    /** Why the last refresh failed while the list stays on screen; null while it is fresh. */
    val keptProblem: Words?,
    /**
     * When the list on screen was loaded, "08:15" in the school's zone, for `kept_note`; null when the school's zone is
     * not a region name (D-371): the note then gives the problem alone, with no "loaded at" (R3's L3 on #293).
     */
    val keptTime: String?,
    val keptRetries: Boolean,
    val keptIsRefusal: Boolean,
) {
    val problem: Words? get() = trouble?.words
    val problemIsRefusal: Boolean get() = trouble?.isRefusal ?: false
    val problemRetries: Boolean get() = trouble?.retries ?: false
}

/**
 * Builds the screen from [family], with [zone] the school's zone text (the shell's `schoolTimeZone`), [months] the
 * shown language's month names, and [clock] the app's school clock, which reads each date (D-370, D-371).
 */
fun announcementsFrame(family: FamilyState, zone: String?, months: MonthNames, clock: SchoolClock): AnnouncementsFrame {
    val load = family.announcements
    val items = (load as? Load.Ready)?.value
    val kept = (load as? Load.Ready)?.takeIf { it.problem != null }
    val keptError = kept?.problem
    return AnnouncementsFrame(
        listPhase = when (load) {
            is Load.Ready -> TodayPhase.READY
            is Load.Failed -> TodayPhase.FAILED
            else -> TodayPhase.LOADING
        },
        cards = items.orEmpty().map { announcementLine(it, zone, months, clock) },
        isEmpty = items != null && items.isEmpty(),
        trouble = (load as? Load.Failed)?.error?.let { LoadTrouble(familyProblemWords(it), isRefusal(it), isRetryable(it)) },
        keptProblem = keptError?.let(::problemWords),
        keptTime = kept?.let { keptTimeOf(it.refreshedAtMillis, months, zone) },
        keptRetries = keptError?.let(::isRetryable) ?: false,
        keptIsRefusal = keptError?.let(::isRefusal) ?: false,
    )
}

/** [a] as its card: its date in the school's zone (none when the zone or the text cannot give one), class, author. */
private fun announcementLine(a: Announcement, zone: String?, months: MonthNames, clock: SchoolClock): AnnouncementLine {
    val date = a.publishedAt?.let { clock.momentOf(it, zone) }?.let { formatCalendarDate(it.day, months) }
    return AnnouncementLine(
        itemId = a.id,
        pinned = a.pinned,
        titleText = stripBidiControls(a.title),
        byLine = listOfNotNull(date, a.className?.let(::isolate), a.author?.let(::isolate)).joinToString(" · "),
        bodyText = stripBidiControls(a.body),
    )
}

/**
 * The kept note's time: savedAtParts' clock part in [zone], or none when savedAtParts gives no parts (a zone that is
 * not a region name, D-371), so no "loaded at" line shows a time the school's zone cannot give.
 */
fun keptTimeOf(loadedAt: Long, months: MonthNames, zone: String?): String? =
    savedAtParts(loadedAt, months, zone).takeIf { it.size == 2 }?.get(1)

/**
 * Android's familyProblem (Family.kt:79-84): a page the platform does not serve to the app says so plainly, a missing
 * page says it is missing, and anything else reads as every other load's problem.
 */
fun familyProblemWords(error: ApiError): Words = when (error) {
    ApiError.NotOpenToApp -> Words("module_screen_pending")
    ApiError.NotFound -> Words("family_page_missing")
    else -> loadProblemWords(error)
}
