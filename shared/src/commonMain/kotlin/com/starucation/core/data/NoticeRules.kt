package com.starucation.core.data

import com.starucation.core.format.toEpochDay
import com.starucation.core.model.CalendarDate

/** Why a new notice cannot be sent as it stands, checked before anything is sent (wiring step 3d-3b). */
enum class NoticeProblem {
    /** A day is missing or is not a real date. */
    NO_DAY,

    /** The absence ends before it starts. */
    ENDS_BEFORE_START,

    /** The absence is longer than 14 days. */
    TOO_LONG,

    /** The absence ended more than 7 days ago. */
    TOO_FAR_BACK,

    /** The absence starts more than 60 days ahead. */
    TOO_FAR_AHEAD,

    /** A pickup change for a day already past. */
    PICKUP_PAST,

    /** No collector name. */
    NO_NAME,

    /** The collector name is longer than the contract allows. */
    NAME_TOO_LONG,

    /** The note is longer than the contract allows. */
    NOTE_TOO_LONG,
}

/**
 * The contract's rules for a new notice (step 1.2): an absence of at most 14 days, from 7 days back to 60 days
 * ahead; a pickup today or later; a name of 1 to 120 characters; a note of at most 300. These only stop a send that
 * would surely be refused. Where the contract's words leave room, the check is the looser one, and the school still
 * decides: its 422 is shown as it comes.
 */
object NoticeRules {
    const val MAX_ABSENCE_DAYS = 14
    const val DAYS_BACK = 7
    const val DAYS_AHEAD = 60
    const val MAX_NAME = 120
    const val MAX_NOTE = 300

    /** The first problem with [notice] on the school's [today], or null when it may be sent. */
    fun problem(notice: NewNotice, today: CalendarDate): NoticeProblem? {
        if ((notice.note?.trim()?.length ?: 0) > MAX_NOTE) return NoticeProblem.NOTE_TOO_LONG
        return when (notice) {
            is NewNotice.Absence -> absence(notice, today.toEpochDay())
            is NewNotice.Pickup -> pickup(notice, today.toEpochDay())
        }
    }

    private fun absence(n: NewNotice.Absence, today: Long): NoticeProblem? {
        val first = day(n.firstDay) ?: return NoticeProblem.NO_DAY
        val last = day(n.lastDay) ?: return NoticeProblem.NO_DAY
        return when {
            last < first -> NoticeProblem.ENDS_BEFORE_START
            last - first + 1 > MAX_ABSENCE_DAYS -> NoticeProblem.TOO_LONG
            last < today - DAYS_BACK -> NoticeProblem.TOO_FAR_BACK
            first > today + DAYS_AHEAD -> NoticeProblem.TOO_FAR_AHEAD
            else -> null
        }
    }

    private fun pickup(n: NewNotice.Pickup, today: Long): NoticeProblem? {
        val day = day(n.day) ?: return NoticeProblem.NO_DAY
        val name = n.collectorName.trim()
        return when {
            day < today -> NoticeProblem.PICKUP_PAST
            name.isEmpty() -> NoticeProblem.NO_NAME
            name.length > MAX_NAME -> NoticeProblem.NAME_TOO_LONG
            else -> null
        }
    }

    private fun day(iso: String): Long? =
        try {
            CalendarDate.parse(iso).toEpochDay()
        } catch (expected: IllegalArgumentException) {
            null
        }
}
