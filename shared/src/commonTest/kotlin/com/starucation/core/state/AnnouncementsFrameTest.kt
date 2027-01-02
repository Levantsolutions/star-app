package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.data.Announcement
import com.starucation.core.format.MonthNames
import com.starucation.core.platform.schoolClockAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I10a (D-372): the announcements screen as Android's AnnouncementsScreen has it, dates in the school's zone. */
class AnnouncementsFrameTest {
    private val months = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))
    private val clock = schoolClockAt { 0L }

    /** 2027-01-05T16:30:00Z, the render tests' instant (D-350). */
    private val loadedAt = 1_799_166_600_000L

    private fun note(id: String, pinned: Boolean = false, at: String? = "2026-12-01T05:00:00Z", className: String? = "Year 4",
                     author: String? = "Ms Teacher", title: String = "Title $id", body: String = "Body $id") =
        Announcement(id, title, body, className, pinned, at, author)

    private fun kept(items: List<Announcement>, problem: ApiError?) =
        FamilyState(announcements = Load.Ready(items, loadedAt, problem))

    @Test
    fun aRefusedZoneGivesTheKeptNoteNoLoadedAtTime() {
        // R3's L3 on #293: the first screen that passes a school zone to savedAtParts shows no "loaded at" time for
        // the empty list a refused zone gives, only the problem (D-371, D-372).
        assertEquals(emptyList(), savedAtParts(loadedAt, months, "Not/AZone"), "the premise: a refused zone gives no parts")
        val refused = announcementsFrame(kept(listOf(note("a1")), ApiError.Offline), "Not/AZone", months, clock)
        assertEquals("problem_offline", refused.keptProblem?.stringName, "the kept note still says why the refresh failed")
        assertNull(refused.keptTime, "a refused zone shows no loaded-at time")
        // and its card gives no date, only the class and the author
        assertEquals("\u2068Year 4\u2069 · \u2068Ms Teacher\u2069", refused.cards.single().byLine)
        // A region name gives the time in that zone, as savedAtParts' clock part.
        val named = announcementsFrame(kept(listOf(note("a1")), ApiError.Offline), "Asia/Qatar", months, clock)
        assertEquals("19:30", named.keptTime, "16:30 UTC is 19:30 in Qatar")
        assertEquals(savedAtParts(loadedAt, months, "Asia/Qatar")[1], named.keptTime)
        assertEquals("19:30", keptTimeOf(loadedAt, months, "Asia/Qatar"))
        assertNull(keptTimeOf(loadedAt, months, "asia/qatar"), "a case variant is refused as D-371 reads it")
    }

    @Test
    fun aFreshListHasNoKeptNote() {
        val fresh = announcementsFrame(kept(listOf(note("a1")), null), "UTC", months, clock)
        assertNull(fresh.keptProblem)
        assertNull(fresh.keptTime)
        assertFalse(fresh.keptRetries)
    }

    @Test
    fun theKeptNoteRetriesOnlyWhenTryingAgainCanHelp() {
        val offline = announcementsFrame(kept(listOf(note("a1")), ApiError.Offline), "UTC", months, clock)
        assertTrue(offline.keptRetries)
        assertFalse(offline.keptIsRefusal)
        val closed = announcementsFrame(kept(listOf(note("a1")), ApiError.NotFound), "UTC", months, clock)
        assertFalse(closed.keptRetries)
        assertTrue(closed.keptIsRefusal)
    }

    @Test
    fun cardsKeepTheirOrderAndDrawTheirParts() {
        val items = listOf(
            note("p1", pinned = true, at = "2026-12-01T05:00:00Z"),
            note("a2", at = null, className = null),
            note("a3", at = "not a date", author = null, className = null),
        )
        val frame = announcementsFrame(kept(items, null), "America/Vancouver", months, clock)
        assertEquals(TodayPhase.READY, frame.listPhase)
        assertFalse(frame.isEmpty)
        assertEquals(listOf("p1", "a2", "a3"), frame.cards.map { it.itemId })
        assertEquals(listOf(true, false, false), frame.cards.map { it.pinned })
        // 05:00 UTC on 1 Dec is 30 Nov in Vancouver: the school's day, not the phone's (D-370).
        assertEquals("30 Nov 2026 · \u2068Year 4\u2069 · \u2068Ms Teacher\u2069", frame.cards[0].byLine)
        assertEquals("\u2068Ms Teacher\u2069", frame.cards[1].byLine)
        assertEquals("", frame.cards[2].byLine, "a text that is no instant gives no date, and nothing else is there")
        assertEquals("Title p1", frame.cards[0].titleText)
        assertEquals("Body p1", frame.cards[0].bodyText)
    }

    @Test
    fun theTitleAndBodyAreTheSchoolsPlainTextWithoutBidiControls() {
        val frame = announcementsFrame(
            kept(listOf(note("a1", title = "\u202EReversed", body = "Read **this** <b>now</b>\u2066 https://x.test")), null),
            "UTC", months, clock,
        )
        assertEquals("Reversed", frame.cards.single().titleText)
        // No markup is read and no link made: the text stays as written, only the controls are gone (D-349).
        assertEquals("Read **this** <b>now</b> https://x.test", frame.cards.single().bodyText)
    }

    @Test
    fun aNameCannotBreakOutOfItsIsolate() {
        // R1's L1 on #298: a closing isolate then an override in a class or an author's name would end the isolate
        // early and reverse the rest of the line, the date included. Each name is one isolate with no raw control.
        val frame = announcementsFrame(
            kept(listOf(note("a1", className = "Year\u2069\u202E 4", author = "Ms\u2069\u202E Teacher")), null), "UTC", months, clock,
        )
        val line = frame.cards.single().byLine
        assertEquals("1 Dec 2026 · \u2068Year 4\u2069 · \u2068Ms Teacher\u2069", line)
        assertEquals(2, line.count { it == '\u2068' }, "one isolate opened per name")
        assertEquals(2, line.count { it == '\u2069' }, "one isolate closed per name")
        assertFalse(line.any { it.code in 0x202A..0x202E || it.code in 0x2066..0x2067 }, "no raw control is left")
        assertEquals("\u2068ab\u2069", isolate("a\u2066\u2067\u2068\u2069\u202A\u202B\u202C\u202D\u202Eb"))
        assertEquals("\u2068Ms Teacher\u2069", isolate("Ms Teacher"), "plain text is isolated as before")
    }

    @Test
    fun anEmptyListSaysSo() {
        val frame = announcementsFrame(kept(emptyList(), null), "UTC", months, clock)
        assertTrue(frame.isEmpty)
        assertTrue(frame.cards.isEmpty())
    }

    @Test
    fun loadingHasNoCardsAndNoProblem() {
        val frame = announcementsFrame(FamilyState(), "UTC", months, clock)
        assertEquals(TodayPhase.LOADING, frame.listPhase)
        assertFalse(frame.isEmpty)
        assertNull(frame.problem)
        assertNull(frame.keptProblem)
    }

    @Test
    fun aFailedLoadReadsAsFamilyProblemDoes() {
        fun failed(error: ApiError) = announcementsFrame(FamilyState(announcements = Load.Failed(error)), "UTC", months, clock)
        assertEquals("module_screen_pending", failed(ApiError.NotOpenToApp).problem?.stringName)
        assertTrue(failed(ApiError.NotOpenToApp).problemIsRefusal)
        assertFalse(failed(ApiError.NotOpenToApp).problemRetries)
        assertEquals("family_page_missing", failed(ApiError.NotFound).problem?.stringName)
        assertEquals("problem_not_open", failed(ApiError.Forbidden(null)).problem?.stringName)
        assertEquals(loadProblemWords(ApiError.Offline).stringName, failed(ApiError.Offline).problem?.stringName)
        assertTrue(failed(ApiError.Offline).problemRetries)
        assertEquals(TodayPhase.FAILED, failed(ApiError.Offline).listPhase)
    }
}
