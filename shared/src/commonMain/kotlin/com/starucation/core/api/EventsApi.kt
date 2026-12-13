package com.starucation.core.api

import com.starucation.core.data.EventCharge
import com.starucation.core.data.EventChild
import com.starucation.core.data.EventCounts
import com.starucation.core.data.EventFee
import com.starucation.core.data.EventList
import com.starucation.core.data.EventReplyResult
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.ReleasedCharge
import com.starucation.core.data.SchoolEvent
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.isPresent
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The event routes of contract v1 step 1.2 (feature `events`; wiring step 3d-1): the list, one event and a reply for
 * one child. Guardian tokens only: another role gets 403. An event the family does not see is 404. Only the fields of
 * contract 21e0ab03 are read; others are ignored.
 */
class EventsApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/events?when=`: at most 200; `truncated` says more exist. */
    suspend fun events(token: String, window: EventWindow): ApiResult<EventList> =
        api.call(ContractV1.EVENTS, token, query = "when=${window.wire}") { json ->
            EventList(json.arr("events").objects().map(::parseEvent), json.bool("truncated"))
        }

    /** `GET /api/v1/mobile/events/{id}`. An id outside the contract's pattern is never sent: it reads as missing. */
    suspend fun event(token: String, id: String): ApiResult<SchoolEvent> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.EVENT, token, pathId = id) { parseEvent(it.obj("event")) }
    }

    /**
     * `POST /api/v1/mobile/events/{id}/reply` `{ response, studentId }` for one linked child. A priced event creates or
     * releases the child's charge on the platform. An id or child id outside the contract's bounds is never sent.
     */
    suspend fun reply(token: String, id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult> {
        if (!MobileApi.isPathId(id) || studentId.isEmpty() || studentId.length > STUDENT_ID_MAX) return ApiResult.Failed(ApiError.NotFound)
        val body = buildJsonObject { put("response", response.wire); put("studentId", studentId) }.toString()
        return api.call(ContractV1.EVENT_REPLY, token, body = body, pathId = id, parse = ::parseReply)
    }

    companion object {
        private const val STUDENT_ID_MAX = 40

        fun parseEvent(o: JsonObject) = SchoolEvent(
            id = o.str("id"), title = o.str("title"), description = o.str("description"), place = o.str("place"),
            startsAt = o.str("startsAt"), endsAt = o.str("endsAt"), audience = o.str("audience"),
            className = o.strOrNull("className"), groupName = o.strOrNull("groupName"), capacity = o.intOrNull("capacity"),
            cancelledAt = o.strOrNull("cancelledAt"), counts = parseCounts(o.obj("counts")),
            myResponse = response(o.strOrNull("myResponse")),
            children = o.arr("children").objects().map(::parseChild),
            fee = o.objOrNull("fee")?.let(::parseFee),
        )

        private fun parseCounts(o: JsonObject) = EventCounts(o.int("going"), o.int("maybe"), o.int("notGoing"))

        private fun parseChild(o: JsonObject) = EventChild(
            studentId = o.str("studentId"), name = o.str("name"), response = response(o.strOrNull("response")),
            charge = o.objOrNull("charge")?.let(::parseCharge),
        )

        private fun parseCharge(o: JsonObject) = EventCharge(o.str("invoiceNumber"), o.str("status"))

        private fun parseFee(o: JsonObject): EventFee {
            val minor = if (o["amountMinor"].isPresent()) o.long("amountMinor") else null
            val currency = o.strOrNull("currency")
            return EventFee(
                amount = if (minor != null && currency != null) Money(minor, currency) else null,
                dueOn = o.strOrNull("dueOn"), awaitingApproval = o.bool("awaitingApproval"),
            )
        }

        fun parseReply(o: JsonObject) = EventReplyResult(
            response = response(o.str("response")) ?: throw JsonShapeException("unknown response"),
            counts = parseCounts(o.obj("counts")),
            studentId = o.strOrNull("studentId"),
            charge = o.objOrNull("charge")?.let(::parseCharge),
            released = o.arr("released").objects().map { ReleasedCharge(it.str("invoiceNumber"), it.str("kind")) },
        )

        /** A reply value the contract does not list is a shape error: it would be shown wrongly otherwise. */
        private fun response(wire: String?): EventResponse? =
            wire?.let { EventResponse.of(it) ?: throw JsonShapeException("unknown response '$it'") }
    }
}
