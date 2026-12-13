package com.starucation.core.api

import com.starucation.core.data.Announcement
import com.starucation.core.data.Child
import com.starucation.core.data.ChildFee
import com.starucation.core.data.ChildPage
import com.starucation.core.data.ChildSummary
import com.starucation.core.data.Credential
import com.starucation.core.data.Enrollment
import com.starucation.core.data.FeeStatus
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.bool
import com.starucation.core.json.boolOrFalse
import com.starucation.core.json.int
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt

/**
 * The guardian routes of wiring step 3a (contract v1 step 1.2): the overview, one child's page and the announcements.
 * Each answer is an explicit field list (platform 21e0ab03); fields the app does not know are ignored. Another role's
 * token gets 403 `forbidden`; a child or school the guardian may not see is 404, the same as a child that does not
 * exist.
 */
class FamilyApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/family/overview`: the guardian's linked children, each with its summary for home. */
    suspend fun children(token: String): ApiResult<List<Child>> =
        api.call(ContractV1.FAMILY_OVERVIEW, token) { json -> json.arr("children").objects().map(::parseChildCard) }

    /** `GET /api/v1/mobile/family/children/{id}`. An id outside the contract's pattern is never sent: it reads as missing. */
    suspend fun child(token: String, id: String): ApiResult<ChildPage> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.FAMILY_CHILD, token, pathId = id, parse = ::parseChildPage)
    }

    /** `GET /api/v1/mobile/announcements?limit=`: newest first as the server sends them, then pinned ones first. */
    suspend fun announcements(token: String, limit: Int = ContractV1.ANNOUNCEMENT_LIMIT.last): ApiResult<List<Announcement>> {
        require(limit in ContractV1.ANNOUNCEMENT_LIMIT) { "1 to 200 announcements per call" }
        return api.call(ContractV1.ANNOUNCEMENTS, token, query = "limit=$limit") { json ->
            json.arr("items").objects().map(::parseAnnouncement).sortedByDescending { it.pinned }
        }
    }

    companion object {
        /** `ChildCard`: id, name and the summary home shows. Classes come from its enrolments, in the server's order. */
        fun parseChildCard(card: JsonObject): Child {
            val classes = card.arrOrEmpty("enrollments").objects().mapNotNull { it.strOrNull("className") }.distinct()
            val summary = ChildSummary(
                attendancePct = card.objOrNull("attendance30")?.percentOrNull("pct"),
                progressPct = card.int("progressPct").coerceIn(0, PERCENT),
                classNames = classes,
            )
            return Child(card.str("id"), card.str("name"), classes.firstOrNull(), summary)
        }

        /** `ChildDetail`: the child, enrolments, credentials, fees and the five lists of MOBILE-CONTRACT-2 ([ChildParts]). */
        fun parseChildPage(json: JsonObject): ChildPage {
            val child = json.obj("child")
            return ChildPage(
                id = child.str("id"),
                name = child.str("name"),
                enrollments = json.arr("enrollments").objects().mapNotNull(::parseEnrollment),
                credentials = json.arr("credentials").objects().map { c ->
                    Credential(c.str("id"), c.str("title"), c.str("issuedAt"), revoked = c.strOrNull("revokedAt") != null)
                },
                fees = json.arr("fees").objects().map(::parseFee),
                progress = ChildParts.progress(json),
                gradedWork = ChildParts.gradedWork(json),
                attendance = ChildParts.attendance(json),
                decisions = ChildParts.decisions(json),
                portfolio = ChildParts.portfolio(json),
            )
        }

        /** One enrolment (CHILD_ENROLLMENT_FIELDS as ChildCard describes them). One without a class name is skipped. */
        private fun parseEnrollment(e: JsonObject): Enrollment? {
            val className = e.strOrNull("className") ?: return null
            val teachers = e.arrOrEmpty("teachers").objects()
                .sortedByDescending { it.boolOrFalse("isLead") }
                .mapNotNull { it.strOrNull("name") }
            return Enrollment(
                className = className,
                subject = e.objOrNull("subject")?.strOrNull("name"),
                teachers = teachers,
                progressPct = e.percentOrNull("progressPct"),
                attendancePct = e.percentOrNull("attendancePct"),
            )
        }

        /** `Payment`: the open amount in the invoice's own currency and the due instant (the screen dates it in the school's zone). */
        private fun parseFee(p: JsonObject): ChildFee = ChildFee(
            id = p.str("id"),
            description = p.str("description"),
            open = Money(p.long("openMinor"), p.str("currency")),
            status = FeeStatus.fromWire(p.str("status")),
            dueAt = p.str("dueDate"),
        )

        /** `Announcement`. The author is shown by name only. */
        fun parseAnnouncement(a: JsonObject): Announcement = Announcement(
            id = a.str("id"),
            title = a.str("title"),
            body = a.str("body"),
            className = a.strOrNull("className"),
            pinned = a.bool("pinned"),
            publishedAt = a.strOrNull("publishedAt"),
            author = a.objOrNull("author")?.strOrNull("name"),
        )

        private const val PERCENT = 100

        /** A percentage sent as a number (integer or not), rounded and kept within 0 to 100; null when absent or null. */
        private fun JsonObject.percentOrNull(name: String): Int? {
            val v = this[name]
            if (v == null || v is JsonNull) return null
            val n = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: throw JsonShapeException("$name is not a number")
            return n.roundToInt().coerceIn(0, PERCENT)
        }

    }
}
