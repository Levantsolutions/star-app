package com.starucation.core.api

import com.starucation.core.data.Period
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableChild
import com.starucation.core.data.TimetableDays
import com.starucation.core.data.TimetableEntry
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.ints
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import kotlinx.serialization.json.JsonObject

/**
 * `GET /api/v1/mobile/timetable` (contract v1 step 1.2, feature `timetable`; wiring step 3c-1): each linked child's
 * published timetable of the current term. Guardian tokens only: another role gets 403, a school without the module
 * 404. Only the fields of contract 21e0ab03 are read; others are ignored.
 */
class TimetableApi(private val api: MobileApi) {

    suspend fun timetable(token: String): ApiResult<Timetable> = api.call(ContractV1.TIMETABLE, token, parse = ::parseTimetable)

    companion object {
        /**
         * `{ timetable, periods[], entries[], children[] }`. `timetable` null means none is published. Days are ISO
         * (platform `timetable-rules`): a day outside [TimetableDays.RANGE] is a shape error. An entry whose period
         * is not listed is left out.
         */
        fun parseTimetable(json: JsonObject): Timetable {
            val periods = json.arr("periods").objects().map(::parsePeriod)
            val entries = json.arr("entries").objects().map(::parseEntry)
            val children = json.arr("children").objects().map { c ->
                TimetableChild(c.str("id"), c.str("name"), c.arr("classIds").strings().toSet())
            }
            if (!json.containsKey("timetable")) throw JsonShapeException("missing 'timetable'")
            val head = json.objOrNull("timetable") ?: return Timetable.NONE.copy(children = children)
            val periodIds = periods.map { it.id }.toSet()
            return Timetable(
                published = true,
                name = head.str("name"),
                termName = head.str("termName"),
                days = head.arr("days").ints().onEach(::checkDay).distinct(),
                periods = periods.sortedWith(compareBy({ it.startMin }, { it.endMin })),
                entries = entries.filter { it.periodId in periodIds },
                children = children,
            )
        }

        private fun checkDay(day: Int): Int = day.also { if (it !in TimetableDays.RANGE) throw JsonShapeException("day out of range") }

        private fun parsePeriod(p: JsonObject) = Period(
            id = p.str("id"),
            label = p.str("label"),
            startMin = p.int("startMin"),
            endMin = p.int("endMin"),
            isBreak = p.bool("isBreak"),
        )

        /** `TimetableEntry`. `mine` is always true for a guardian, so it is not kept. */
        private fun parseEntry(e: JsonObject) = TimetableEntry(
            id = e.str("id"),
            periodId = e.str("periodId"),
            day = checkDay(e.int("day")),
            classId = e.str("classId"),
            className = e.str("className"),
            roomName = e.strOrNull("roomName"),
            teacherName = e.strOrNull("teacherName"),
        )
    }
}
