package com.starucation.core.api

import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.FormSummary
import com.starucation.core.data.SlipChild
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipMine
import com.starucation.core.data.SlipResult
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipView
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The form routes of contract v1 step 1.2 (feature `forms`; wiring step 3d-2): the list, one form, and signing a
 * permission slip. Guardian tokens only: another role gets 403. A form not addressed to the guardian is 404. Only the
 * fields of contract 21e0ab03 are read; others are ignored.
 */
class FormsApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/forms`. */
    suspend fun forms(token: String): ApiResult<List<FormSummary>> =
        api.call(ContractV1.FORMS, token) { json -> json.arr("items").objects().map(::parseSummary) }

    /** `GET /api/v1/mobile/forms/{id}`. An id outside the contract's pattern is never sent: it reads as missing. */
    suspend fun form(token: String, id: String): ApiResult<FormDetail> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.FORM, token, pathId = id, parse = ::parseDetail)
    }

    /**
     * `POST /api/v1/mobile/forms/{id}/slip` with exactly `{ answers?, decisions, signature: { kind: "typed", typed },
     * consent: true, formChecksum }`. `answers` (field id to text, D-120) is sent only when the person answered a
     * question; no drawn signature. 403 `step_up_required` without a fresh step-up; 422 for a missing required answer.
     */
    suspend fun signSlip(token: String, id: String, s: SlipSignature): ApiResult<SlipResult> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.FORM_SLIP, token, body = body(s), pathId = id) { o ->
            SlipResult(o.int("signed"), o.int("granted"), o.int("declined"), o.str("signedAt"))
        }
    }

    companion object {
        fun body(s: SlipSignature): String = buildJsonObject {
            if (s.answers.isNotEmpty()) put("answers", buildJsonObject { s.answers.forEach { (id, text) -> put(id, text) } })
            put(
                "decisions",
                JsonArray(s.decisions.map { (id, d) -> buildJsonObject { put("studentId", id); put("decision", d.wire) } }),
            )
            put("signature", buildJsonObject { put("kind", "typed"); put("typed", s.typedName) })
            put("consent", true)
            put("formChecksum", s.formChecksum)
        }.toString()

        fun parseSummary(o: JsonObject) = FormSummary(
            id = o.str("id"), title = o.str("title"), description = o.strOrNull("description"), audience = o.str("audience"),
            className = o.strOrNull("className"), status = o.str("status"), dueAt = o.strOrNull("dueAt"),
            permissionSlip = o.bool("permissionSlip"), fieldCount = o.int("fieldCount"), answered = o.bool("answered"),
            answeredAt = o.strOrNull("answeredAt"),
        )

        fun parseDetail(json: JsonObject): FormDetail {
            val f = json.obj("form")
            val mine = json.objOrNull("myResponse")
            val permissionSlip = f.bool("permissionSlip")
            val slip = json.objOrNull("slip")?.let(::parseSlip)
            if (slip != null && !permissionSlip) throw JsonShapeException("slip on a form that is not a slip")
            return FormDetail(
                id = f.str("id"), title = f.str("title"), description = f.strOrNull("description"),
                className = f.strOrNull("className"), status = f.str("status"), dueAt = f.strOrNull("dueAt"),
                permissionSlip = permissionSlip, fields = f.arr("fields").objects().map(::parseField),
                answeredAt = mine?.strOrNull("submittedAt"), answered = mine != null,
                canRespond = json.bool("canRespond"), slip = slip,
            )
        }

        private fun parseField(o: JsonObject) = FormField(
            id = o.str("id"), label = o.str("label"), helpText = o.strOrNull("helpText"), type = o.str("type"),
            required = o.bool("required"), options = o.arr("options").strings(),
        )

        private fun parseSlip(o: JsonObject) = SlipView(
            consentText = o.str("consentText"), formChecksum = o.str("formChecksum"), status = o.str("status"),
            children = o.arr("children").objects().map { c ->
                SlipChild(c.str("id"), c.str("name"), c.objOrNull("mine")?.let { m -> SlipMine(decision(m.str("decision")), m.str("signedAt")) })
            },
            canSign = o.bool("canSign"), withdrawOnly = o.bool("withdrawOnly"),
        )

        /** A decision the contract does not list is a shape error: it would be shown wrongly otherwise. */
        private fun decision(wire: String) = SlipDecision.of(wire) ?: throw JsonShapeException("unknown decision '$wire'")
    }
}
