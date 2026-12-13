package com.starucation.core.api

import com.starucation.core.data.AttendanceCounts
import com.starucation.core.data.AttendanceMark
import com.starucation.core.data.ChildAttendance
import com.starucation.core.data.ChildDecision
import com.starucation.core.data.GradedWork
import com.starucation.core.data.Horizon
import com.starucation.core.data.MarkStatus
import com.starucation.core.data.PortfolioEntry
import com.starucation.core.data.UnitProgress
import com.starucation.core.data.WorkType
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt

/**
 * The five lists of `ChildDetail` that MOBILE-CONTRACT-2 (platform 21e0ab03) states field by field: progress, graded
 * work, attendance, decisions and portfolio. Only the listed fields are read; the subject colour is ignored, as the
 * app's colours come from its own tokens. An item with an unknown decision is left out rather than guessed.
 */
object ChildParts {

    /** CHILD_PROGRESS_FIELDS, in the server's order. */
    fun progress(json: JsonObject): List<UnitProgress> = json.arr("progress").objects().map { u ->
        val started = u.bool("started")
        UnitProgress(
            unitId = u.str("unitId"),
            title = u.str("title"),
            subject = u.objOrNull("subject")?.str("name"),
            pct = if (started) u.int("pct").coerceIn(0, PERCENT) else 0,
            started = started,
        )
    }

    /** CHILD_GRADED_FIELDS: the most recent graded or returned work. */
    fun gradedWork(json: JsonObject): List<GradedWork> = json.arr("gradedWork").objects().map { w ->
        GradedWork(
            id = w.str("id"),
            title = w.str("title"),
            type = WorkType.fromWire(w.str("type")),
            className = w.str("className"),
            grade = w.intOrNull("grade"),
            points = w.int("points"),
            pct = w.percentOrNull("pct"),
            feedback = w.strOrNull("feedback"),
            gradedAt = w.strOrNull("gradedAt"),
            returned = w.str("status") == "RETURNED",
        )
    }

    /** CHILD_ATTENDANCE_ROW_FIELDS and CHILD_COUNT_FIELDS (counts may be null). The day-by-day calendar is not read. */
    fun attendance(json: JsonObject): ChildAttendance {
        val a = json.obj("attendance")
        val counts = a.objOrNull("counts")?.let { c ->
            AttendanceCounts(
                present = c.int("present"),
                absent = c.int("absent"),
                late = c.int("late"),
                excused = c.int("excused"),
                total = c.int("total"),
                pct = c.percentOrNull("pct"),
            )
        }
        val marks = a.arr("rows").objects().map { r ->
            AttendanceMark(
                date = date(r.str("date")),
                status = MarkStatus.fromWire(r.str("status")),
                note = r.strOrNull("note"),
                className = r.str("className"),
            )
        }
        return ChildAttendance(counts, marks)
    }

    /** CHILD_DECISION_FIELDS. A decision other than PASS or FAIL is left out. */
    fun decisions(json: JsonObject): List<ChildDecision> = json.arr("decisions").objects().mapNotNull { d ->
        val passed = when (d.str("decision")) {
            "PASS" -> true
            "FAIL" -> false
            else -> return@mapNotNull null
        }
        ChildDecision(
            id = d.str("id"),
            horizon = Horizon.fromWire(d.str("horizon")),
            passed = passed,
            note = d.strOrNull("note"),
            decidedAt = d.str("decidedAt"),
            decidedBy = d.strOrNull("decidedBy"),
            className = d.strOrNull("className"),
        )
    }

    /** CHILD_PORTFOLIO_FIELDS: what the child shared with guardians, newest first. */
    fun portfolio(json: JsonObject): List<PortfolioEntry> = json.arr("portfolio").objects().map { e ->
        PortfolioEntry(e.str("id"), e.str("title"), e.str("body"), e.strOrNull("className"), e.strOrNull("sharedAt"))
    }

    private const val PERCENT = 100

    private fun date(value: String): CalendarDate =
        try {
            CalendarDate.parse(value)
        } catch (ignored: IllegalArgumentException) {
            throw JsonShapeException("not a calendar date")
        }

    /** A percentage sent as a number, rounded and kept within 0 to 100; null when absent or null. */
    private fun JsonObject.percentOrNull(name: String): Int? {
        val v = this[name]
        if (v == null || v is JsonNull) return null
        val n = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: throw JsonShapeException("$name is not a number")
        return n.roundToInt().coerceIn(0, PERCENT)
    }
}
