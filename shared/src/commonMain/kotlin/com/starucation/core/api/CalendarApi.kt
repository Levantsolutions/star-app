package com.starucation.core.api

import com.starucation.core.data.CalendarItem
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.HomeworkState
import com.starucation.core.data.MonthId
import com.starucation.core.data.WorkState
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.long
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonObject

/**
 * `GET /api/v1/mobile/calendar?month=YYYY-MM` (contract v1 step 1.2, feature `calendar`; wiring step 3c-2): one
 * month of the guardian's calendar through their linked children. Guardian tokens only: another role gets 403, a
 * school without the module 404, a malformed month or one more than 12 months from the school's current month 400.
 * Only the fields of contract 21e0ab03 are read; others are ignored.
 */
class CalendarApi(private val api: MobileApi) {

    /** The month [month], or the school's current month when null. */
    suspend fun calendar(token: String, month: MonthId?): ApiResult<CalendarMonth> =
        api.call(ContractV1.CALENDAR, token, query = month?.let { "month=${it.iso()}" }, parse = ::parseCalendar)

    companion object {
        /**
         * `{ month, today, from, to, items[], truncated }`. An item of a kind the contract does not list is left out,
         * as the contract says; so is a homework state it does not list. A second item with the same key is left out.
         */
        fun parseCalendar(json: JsonObject): CalendarMonth = CalendarMonth(
            month = MonthId.parse(json.str("month")),
            today = date(json, "today"),
            from = date(json, "from"),
            to = date(json, "to"),
            items = json.arr("items").objects().mapNotNull(::parseItem).distinctBy { it.key },
            truncated = json.bool("truncated"),
        )

        private fun parseItem(o: JsonObject): CalendarItem? {
            val kind = o.str("kind")
            if (kind !in KINDS) return null
            val key = o.str("key")
            val id = o.str("id")
            val days = o.arr("days").strings().map(CalendarDate::parse).distinct()
            val childIds = o.arr("childIds").strings()
            return when (kind) {
                "event" -> CalendarItem.Event(
                    key, id, days, childIds,
                    title = o.str("title"), place = o.str("place"), startsAt = o.str("startsAt"), endsAt = o.str("endsAt"),
                    cancelled = o.bool("cancelled"), className = o.strOrNull("className"),
                )
                "homework" -> CalendarItem.Homework(
                    key, id, days, childIds,
                    title = o.str("title"), dueAt = o.str("dueAt"), className = o.str("className"),
                    subjectName = o.strOrNull("subjectName"), states = o.arr("states").objects().mapNotNull(::parseState),
                )
                "payment" -> CalendarItem.Payment(
                    key, id, days, childIds,
                    invoiceNumber = o.str("invoiceNumber"), description = o.str("description"), dueDate = o.str("dueDate"),
                    open = Money(o.long("openMinor"), o.str("currency")), canPay = o.bool("canPay"),
                )
                "absence" -> CalendarItem.Absence(
                    key, id, days, childIds,
                    firstDay = date(o, "firstDay"), lastDay = date(o, "lastDay"), reason = o.strOrNull("reason"), status = o.str("status"),
                )
                else -> CalendarItem.Pickup(
                    key, id, days, childIds,
                    day = date(o, "day"), collectorName = o.strOrNull("collectorName"),
                    collectorRelation = o.strOrNull("collectorRelation"), status = o.str("status"),
                )
            }
        }

        private fun parseState(s: JsonObject): HomeworkState? {
            val childId = s.strOrNull("childId")
            val state = WorkState.of(s.str("state")) ?: return null
            return HomeworkState(childId, state)
        }

        private fun date(o: JsonObject, name: String): CalendarDate =
            try {
                CalendarDate.parse(o.str(name))
            } catch (expected: IllegalArgumentException) {
                throw JsonShapeException("'$name' is not a date")
            }

        private val KINDS = setOf("event", "homework", "payment", "absence", "pickup")
    }
}
