package com.starucation.core.api

import com.starucation.core.data.FamilyWeek
import com.starucation.core.data.WeekChild
import com.starucation.core.data.WeekHomework
import com.starucation.core.data.WeekPayment
import com.starucation.core.data.WorkState
import com.starucation.core.data.WorkType
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonObject

/**
 * `GET /api/v1/mobile/family/week` (contract v1 step 1.2, feature `family`; wiring step 3c-3): the school's week for
 * each linked child. Guardian tokens only: another role gets 403. Only the fields of contract 21e0ab03 are read;
 * others are ignored.
 */
class WeekApi(private val api: MobileApi) {

    suspend fun week(token: String): ApiResult<FamilyWeek> = api.call(ContractV1.FAMILY_WEEK, token, parse = ::parseWeek)

    companion object {
        /**
         * `{ window: { from, to }, children: [{ id, homework[], payments[] }], generatedAt }`. A homework state the
         * contract does not list leaves that row out; a type it does not list reads as other.
         */
        fun parseWeek(json: JsonObject): FamilyWeek {
            val window = json.obj("window")
            return FamilyWeek(
                from = window.str("from"),
                to = window.str("to"),
                children = json.arr("children").objects().map(::parseChild),
                generatedAt = json.str("generatedAt"),
            )
        }

        private fun parseChild(o: JsonObject) = WeekChild(
            id = o.str("id"),
            homework = o.arr("homework").objects().mapNotNull(::parseHomework),
            payments = o.arr("payments").objects().map(::parsePayment),
        )

        private fun parseHomework(o: JsonObject): WeekHomework? {
            val state = WorkState.of(o.str("state")) ?: return null
            return WeekHomework(
                id = o.str("id"), title = o.str("title"), type = WorkType.fromWire(o.str("type")), classId = o.str("classId"),
                className = o.str("className"), subjectName = o.strOrNull("subjectName"), dueAt = o.str("dueAt"),
                state = state, late = o.bool("late"),
            )
        }

        private fun parsePayment(o: JsonObject) = WeekPayment(
            id = o.str("id"), invoiceNumber = o.str("invoiceNumber"), description = o.str("description"),
            open = Money(o.long("openMinor"), o.str("currency")), status = o.str("status"), dueDate = o.str("dueDate"),
            daysOverdue = o.int("daysOverdue"), canPay = o.bool("canPay"),
        )
    }
}
