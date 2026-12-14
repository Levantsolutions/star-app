package com.starucation.core.api

import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.format.plusDays
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.isPresent
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Step 1.3 part 2 (family notices to the school office), wiring step 7b, contract 21e0ab03. Exactly the listed fields
 * are read, and the pupil by id and name only. The acknowledge or cancel PATCH is never repeated on its own, and the
 * step-up code goes only to step-up.
 */
class StaffNoticesApi(private val api: MobileApi) {

    /** `GET school/family-notices?from=&to=`: a range of at most 31 days, never sent otherwise. */
    suspend fun list(token: String, from: CalendarDate, to: CalendarDate, day: (String) -> CalendarDate?): ApiResult<StaffNotices> {
        require(fits(from, to)) { "range does not fit the contract" }
        return api.call(ContractV1.STAFF_NOTICES, token, query = "from=${from.iso()}&to=${to.iso()}") { parseList(it, day) }
    }

    /** `PATCH school/family-notices` (step-up `approval.decide`): 200 `{ ok: true }`. */
    suspend fun act(token: String, kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> {
        if (!sendableId(id)) return ApiResult.Failed(ApiError.NotFound)
        val body = buildJsonObject {
            put("kind", kind.wire)
            put("id", id)
            put("action", action.wire)
        }.toString()
        return api.call(ContractV1.STAFF_NOTICE_ACTION, token, body = body) { if (!it.bool("ok")) throw JsonShapeException("ok") }
    }

    companion object {
        /** A bound of the app's own: the contract pages nothing. */
        const val MAX_NOTICES = 500

        /** The id the contract takes: at most 40 characters, and one the app would send in a path. */
        fun sendableId(id: String): Boolean = id.length <= StaffNoticeAction.MAX_ID && MobileApi.isPathId(id)

        /** True for a range the contract takes: from on or before to, at most 31 days in all. */
        fun fits(from: CalendarDate, to: CalendarDate): Boolean =
            from <= to && to <= from.plusDays(StaffNoticeAction.MAX_RANGE_DAYS - 1)

        fun parseList(o: JsonObject, day: (String) -> CalendarDate?): StaffNotices = StaffNotices(
            today = LeaveApi.date(o, "today"),
            from = LeaveApi.date(o, "from"),
            to = LeaveApi.date(o, "to"),
            notices = o.arr("notices").objects().map { parseNotice(it, day) }.distinctBy { it.id }.take(MAX_NOTICES),
        )

        fun parseNotice(o: JsonObject, day: (String) -> CalendarDate?): StaffNotice {
            val student = o.obj("student")
            val reportedBy = o.obj("reportedBy")
            val reason = o.strOrNull("reason")
            return StaffNotice(
                id = o.str("id"),
                kind = NoticeKind.of(o.str("kind")) ?: throw JsonShapeException("kind"),
                status = NoticeStatus.of(o.str("status")) ?: throw JsonShapeException("status"),
                firstDay = LeaveApi.date(o, "firstDay"),
                lastDay = LeaveApi.date(o, "lastDay"),
                reason = reason?.let { AbsenceReason.of(it) ?: throw JsonShapeException("reason") },
                collectorName = o.strOrNull("collectorName")?.takeIf { it.isNotBlank() },
                collectorRelation = o.strOrNull("collectorRelation")?.takeIf { it.isNotBlank() },
                note = o.strOrNull("note")?.takeIf { it.isNotBlank() },
                acknowledged = o.strOrNull("acknowledgedAt")?.let(day),
                cancelled = o.strOrNull("cancelledAt")?.let(day),
                created = day(o.str("createdAt")),
                authorGrants = o.bool("authorGrants"),
                studentId = student.str("id"),
                studentName = student.str("name"),
                reportedBy = reportedBy.str("name"),
                reportedByRelation = if (reportedBy["relation"].isPresent()) reportedBy.str("relation").takeIf { it.isNotBlank() } else null,
                acknowledgedBy = o.objOrNull("acknowledgedBy")?.str("name")?.takeIf { it.isNotBlank() },
            ).also { if (it.firstDay > it.lastDay) throw JsonShapeException("range") }
        }
    }
}
