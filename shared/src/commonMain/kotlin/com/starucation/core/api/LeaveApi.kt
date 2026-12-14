package com.starucation.core.api

import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveDay
import com.starucation.core.data.LeaveEntry
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewLeave
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.numberOrNull
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Step 1.3 part 1 (leave), wiring step 7b, contract 21e0ab03. Only the listed fields the screens use are read; people
 * come by name only. No status or type filter is sent, and never `scope=all` (HR's list stays on the web). No call here
 * is repeated on its own: a POST or PATCH that may have reached the platform is never sent twice (the routes offer no
 * `Idempotency-Key`), and the step-up code goes only to step-up.
 */
class LeaveApi(private val api: MobileApi) {

    enum class Scope(val wire: String) { MINE("mine"), TEAM("team") }

    /** `GET leave?scope=`. [day] turns a platform instant into the school's day. */
    suspend fun list(token: String, scope: Scope, day: (String) -> CalendarDate?): ApiResult<List<LeaveRequest>> =
        api.call(ContractV1.LEAVE, token, query = "scope=${scope.wire}") { parseList(it, day) }

    /** `POST leave`: `{ type, startDate, endDate, reason? }`, for the caller only. */
    suspend fun create(token: String, request: NewLeave, day: (String) -> CalendarDate?): ApiResult<LeaveRequest> {
        require(request.problem() == null) { "request does not fit the contract" }
        val body = buildJsonObject {
            put("type", request.type.wire)
            put("startDate", request.start.iso())
            put("endDate", request.end.iso())
            request.reasonToSend?.let { put("reason", it) }
        }.toString()
        return api.call(ContractV1.LEAVE_CREATE, token, body = body) { parseRequest(it.obj("item"), day) }
    }

    /** `PATCH leave` (step-up `approval.decide` for every action): a 403 `step_up_required` comes back as is. */
    suspend fun act(token: String, id: String, action: LeaveAction, comment: String?, day: (String) -> CalendarDate?): ApiResult<LeaveRequest> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        require(LeaveAction.commentFits(comment)) { "comment does not fit the contract" }
        val body = buildJsonObject {
            put("id", id)
            put("action", action.wire)
            LeaveAction.commentOf(comment)?.let { put("comment", it) }
        }.toString()
        return api.call(ContractV1.LEAVE_ACTION, token, body = body) { parseRequest(it.obj("item"), day) }
    }

    /** `GET leave/calendar?month=YYYY-MM`. */
    suspend fun calendar(token: String, year: Int, month: Int): ApiResult<LeaveCalendar> {
        require(year in 1..9999 && month in 1..12) { "month out of range" }
        val wire = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}"
        return api.call(ContractV1.LEAVE_CALENDAR, token, query = "month=$wire") { parseCalendar(it) }
    }

    companion object {
        /** A bound of the app's own: the contract pages nothing, so at most this many requests are kept. */
        const val MAX_REQUESTS = 500
        const val MAX_ENTRIES = 1000
        private const val MAX_DAYS = 400.0
        private const val TENTHS = 10

        fun parseList(json: JsonObject, day: (String) -> CalendarDate?): List<LeaveRequest> =
            json.arr("items").objects().map { parseRequest(it, day) }.distinctBy { it.id }.take(MAX_REQUESTS)

        fun parseRequest(o: JsonObject, day: (String) -> CalendarDate?): LeaveRequest {
            val employee = o.obj("employee")
            return LeaveRequest(
                id = o.str("id"),
                type = LeaveType.of(o.str("type")) ?: throw JsonShapeException("type"),
                start = date(o, "startDate"),
                end = date(o, "endDate"),
                daysTenths = tenths(o),
                reason = o.strOrNull("reason")?.takeIf { it.isNotBlank() },
                status = LeaveStatus.of(o.str("status")) ?: throw JsonShapeException("status"),
                decided = o.strOrNull("decidedAt")?.let(day),
                comment = o.strOrNull("comment")?.takeIf { it.isNotBlank() },
                created = day(o.str("createdAt")),
                canDecide = o.bool("canDecide"),
                canCancel = o.bool("canCancel"),
                employee = employee.str("name"),
                department = employee.strOrNull("department")?.takeIf { it.isNotBlank() },
                decidedBy = o.objOrNull("decidedBy")?.str("name")?.takeIf { it.isNotBlank() },
            ).also { if (it.start > it.end) throw JsonShapeException("range") }
        }

        fun parseCalendar(o: JsonObject): LeaveCalendar {
            val month = o.str("month")
            val m = MONTH.matchEntire(month) ?: throw JsonShapeException("month")
            val scope = o.str("scope")
            if (scope != "all" && scope != "team") throw JsonShapeException("scope")
            return LeaveCalendar(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt().also { if (it !in 1..12) throw JsonShapeException("month") },
                from = date(o, "from"),
                to = date(o, "to"),
                wholeSchool = scope == "all",
                days = o.arr("days").objects().map { LeaveDay(date(it, "date"), it.bool("weekend")) },
                entries = o.arr("entries").objects().map { e ->
                    LeaveEntry(
                        id = e.str("id"),
                        name = e.str("name"),
                        department = e.strOrNull("department")?.takeIf { it.isNotBlank() },
                        type = LeaveType.of(e.str("type")),
                        status = LeaveStatus.of(e.str("status")),
                        start = date(e, "startDate"),
                        end = date(e, "endDate"),
                        daysTenths = tenths(e),
                    )
                }.distinctBy { it.id }.take(MAX_ENTRIES),
            )
        }

        /** Working days as tenths; a negative, absurd or missing count fails the parse. */
        private fun tenths(o: JsonObject): Int {
            val days = o.numberOrNull("days") ?: throw JsonShapeException("days")
            if (days < 0.0 || days > MAX_DAYS) throw JsonShapeException("days")
            return (days * TENTHS).roundToInt()
        }

        internal fun date(o: JsonObject, name: String): CalendarDate =
            try { CalendarDate.parse(o.str(name)) } catch (ignored: IllegalArgumentException) { throw JsonShapeException(name) }

        private val MONTH = Regex("^([0-9]{4})-([0-9]{2})$")
    }
}
