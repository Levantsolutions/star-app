package com.starucation.core.api

import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeRules
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The family notice routes of contract v1 step 1.2 (feature `notices`; wiring step 3d-3a): the guardian's own notices
 * that have not ended, and cancelling one before its first day. A notice that is not the guardian's is 404. Only the
 * fields of contract 21e0ab03 are read; others are ignored.
 */
class NoticesApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/family/notices`. */
    suspend fun notices(token: String): ApiResult<FamilyNotices> =
        api.call(ContractV1.FAMILY_NOTICES, token) { json ->
            FamilyNotices(json.str("today"), json.arr("notices").objects().map(::parseNotice))
        }

    /**
     * `PATCH /api/v1/mobile/family/notices/{id}` with exactly `{ kind, action: "cancel" }`. 409 when the notice has
     * started or is no longer open. An id outside the contract's pattern is never sent: it reads as missing.
     */
    suspend fun cancel(token: String, id: String, kind: NoticeKind): ApiResult<FamilyNotice> {
        if (!ID.matches(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.FAMILY_NOTICE_CANCEL, token, body = cancelBody(kind), pathId = id) { o -> parseNotice(o.obj("notice")) }
    }

    /**
     * `POST /api/v1/mobile/family/notices` (201 `{ notice }`). The body has only the contract's fields for the kind;
     * the note is trimmed and left out when empty. A body outside the contract's lengths is never sent: it reads as
     * invalid. Never retried.
     */
    suspend fun create(token: String, notice: NewNotice): ApiResult<FamilyNotice> {
        val body = createBody(notice) ?: return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.FAMILY_NOTICE_CREATE, token, body = body) { o -> parseNotice(o.obj("notice")) }
    }

    companion object {
        private const val MAX_STUDENT_ID = 40

        /** The request body, or null when a field is outside the contract's lengths. */
        fun createBody(n: NewNotice): String? {
            val note = n.note?.trim()?.ifEmpty { null }
            if (n.studentId.isEmpty() || n.studentId.length > MAX_STUDENT_ID || (note?.length ?: 0) > NoticeRules.MAX_NOTE) return null
            return when (n) {
                is NewNotice.Absence -> buildJsonObject {
                    put("kind", NoticeKind.ABSENCE.wire)
                    put("studentId", n.studentId)
                    put("firstDay", n.firstDay)
                    put("lastDay", n.lastDay)
                    put("reason", n.reason.wire)
                    if (note != null) put("note", note)
                }
                is NewNotice.Pickup -> {
                    val name = n.collectorName.trim()
                    if (name.isEmpty() || name.length > NoticeRules.MAX_NAME) return null
                    buildJsonObject {
                        put("kind", NoticeKind.PICKUP.wire)
                        put("studentId", n.studentId)
                        put("day", n.day)
                        put("collectorName", name)
                        put("collectorRelation", n.collectorRelation.wire)
                        if (note != null) put("note", note)
                    }
                }
            }.toString()
        }

        /** The contract's pattern for a notice id. */
        private val ID = Regex("^[A-Za-z0-9_-]{1,40}$")

        fun cancelBody(kind: NoticeKind): String = buildJsonObject {
            put("kind", kind.wire)
            put("action", "cancel")
        }.toString()

        /** A kind, status, reason or relation the contract does not list is a shape error: it would be shown wrongly otherwise. */
        fun parseNotice(o: JsonObject) = FamilyNotice(
            id = o.str("id"),
            kind = NoticeKind.of(o.str("kind")) ?: throw JsonShapeException("unknown notice kind"),
            studentId = o.str("studentId"),
            status = NoticeStatus.of(o.str("status")) ?: throw JsonShapeException("unknown notice status"),
            firstDay = o.str("firstDay"),
            lastDay = o.str("lastDay"),
            reason = o.strOrNull("reason")?.let { AbsenceReason.of(it) ?: throw JsonShapeException("unknown absence reason") },
            collectorName = o.strOrNull("collectorName"),
            collectorRelation = o.strOrNull("collectorRelation")?.let {
                CollectorRelation.of(it) ?: throw JsonShapeException("unknown collector relation")
            },
            note = o.strOrNull("note"),
            acknowledgedAt = o.strOrNull("acknowledgedAt"),
            createdAt = o.str("createdAt"),
            cancellable = o.bool("cancellable"),
        )
    }
}
