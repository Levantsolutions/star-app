package com.starucation.core.api

import com.starucation.core.data.Envelope
import com.starucation.core.data.EnvelopeStatus
import com.starucation.core.data.PageSize
import com.starucation.core.data.SignField
import com.starucation.core.data.SignFieldType
import com.starucation.core.data.SignValue
import com.starucation.core.data.Signer
import com.starucation.core.data.SignerRole
import com.starucation.core.data.SignerStatus
import com.starucation.core.data.SigningApiCodes
import com.starucation.core.data.SigningItem
import com.starucation.core.data.SigningList
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import com.starucation.core.data.WaitingSigner
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToLong

/**
 * Signing documents (contract step 1.3 part 2b, feature `signing`), wiring step 8c. Exactly the listed fields are read;
 * no email, school name or certificate is in any answer. The document is read as bytes, in memory only, from the app's
 * own route by id (never from a URL in an answer). The signature is one POST with the listed fields only, after a fresh
 * step-up `consent.sign`, never repeated on its own and with no Idempotency-Key (the contract offers none).
 */
class SigningApi(private val api: MobileApi) {

    /** `GET signing`: the account's envelopes, newest first, at most 100. */
    suspend fun list(token: String): ApiResult<SigningList> = api.call(ContractV1.SIGNING, token) { parseList(it) }

    /** `GET signing/{id}`: one session. An id the app would not put in a path reads as missing and is never sent. */
    suspend fun session(token: String, id: String): ApiResult<SigningSession> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.SIGNING_SESSION, token, pathId = id) { o ->
            parseSession(o.obj("session")).also { require(it.envelope.id == id) { "another envelope" } }
        }
    }

    /**
     * `GET signing/{id}/document`: the PDF, as bytes, never repeated by the client. 410 reads as a conflict with
     * [SigningApiCodes.GONE] (declined, voided or expired), except the contract's `host_moved`, which keeps its usual
     * reading; an answer that is not a PDF, or over the size limit, is refused with [SigningApiCodes.NOT_PDF] and never
     * shown (the screens read it as "couldn't load").
     */
    suspend fun document(token: String, id: String): ApiResult<ByteArray> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return when (val sent = api.sendBinary(ContractV1.SIGNING_DOCUMENT, token, id)) {
            is MobileApi.Sent.Error -> ApiResult.Failed(sent.error)
            is MobileApi.Sent.Response -> {
                val r = sent.response
                when {
                    r.status == HTTP_GONE && api.codeOrNull(r) != HOST_MOVED -> ApiResult.Failed(ApiError.Conflict(SigningApiCodes.GONE))
                    r.status !in 200..299 -> ApiResult.Failed(api.errorFor(r))
                    else -> pdf(r.header("Content-Type"), r.bytes)
                }
            }
        }
    }

    /**
     * `POST signing/{id}/sign` `{ fields, consent: true }`: 200 `{ session }`. Refused here, and never sent, unless
     * [SigningRules.missing] is empty and every value is valid for one of the session's own unanswered fields. A
     * success whose answer cannot be read stands as signed, so the same signature is never offered again. After an
     * answer that may or may not have landed (offline, a timeout, a server error), the caller reads the session again
     * with [session] before Sign is offered again, and never resends.
     */
    suspend fun sign(token: String, id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession> {
        if (!MobileApi.isPathId(id) || session.envelope.id != id) return ApiResult.Failed(ApiError.NotFound)
        if (!SigningRules.open(session)) return ApiResult.Failed(ApiError.Conflict(null))
        val byId = session.fields.associateBy { it.id }
        val ok = SigningRules.missing(session, values).isEmpty() &&
            values.all { (fid, v) -> byId[fid]?.let { !it.answered && SigningRules.valid(it, v) } == true }
        if (!ok) return ApiResult.Failed(ApiError.Invalid(null))
        val signed = session.copy(state = SigningState.SIGNED, turn = false)
        return api.call(ContractV1.SIGNING_SIGN, token, body = signBody(session, values), pathId = id, unreadable = signed) {
            parseSession(it.obj("session"))
        }
    }

    companion object {
        private const val HTTP_GONE = 410
        private const val HOST_MOVED = "host_moved"
        private val PDF_MAGIC = "%PDF-".encodeToByteArray()
        private const val HUNDREDTHS = 100.0

        internal fun pdf(contentType: String?, bytes: ByteArray?): ApiResult<ByteArray> {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase()
            val isPdf = type == "application/pdf" && bytes != null && bytes.size >= PDF_MAGIC.size &&
                PDF_MAGIC.indices.all { bytes[it] == PDF_MAGIC[it] }
            return if (isPdf && bytes != null) ApiResult.Ok(bytes) else ApiResult.Failed(ApiError.Invalid(SigningApiCodes.NOT_PDF))
        }

        /**
         * The body: `consent: true` and, under `fields`, each of the person's unanswered fields that has a valid value,
         * plus the school's date for an unanswered DATE field. Nothing else.
         */
        fun signBody(session: SigningSession, values: Map<String, SignValue>): String = buildJsonObject {
            putJsonObject("fields") {
                for (f in session.fields) {
                    if (f.answered) continue
                    if (f.type == SignFieldType.DATE) {
                        put(f.id, session.today)
                        continue
                    }
                    val v = values[f.id]?.takeIf { SigningRules.valid(f, it) } ?: continue
                    when (v) {
                        is SignValue.Typed -> putJsonObject(f.id) { put("kind", "typed"); put("typed", v.text.trim()) }
                        is SignValue.Drawn -> putJsonObject(f.id) {
                            put("kind", "drawn")
                            put("width", round(v.width))
                            put("height", round(v.height))
                            putJsonArray("strokes") {
                                for (stroke in v.strokes.filter { it.isNotEmpty() }) addJsonArray {
                                    for (p in stroke) addJsonArray { add(JsonPrimitive(round(p.x))); add(JsonPrimitive(round(p.y))); add(JsonPrimitive(p.ms)) }
                                }
                            }
                        }
                        is SignValue.Text -> put(f.id, v.text.trim())
                        SignValue.Checked -> put(f.id, true)
                    }
                }
            }
            put("consent", true)
        }.toString()

        private fun round(v: Double): Double = (v * HUNDREDTHS).roundToLong() / HUNDREDTHS

        fun parseList(o: JsonObject): SigningList = SigningList(
            items = o.arr("items").objects().map(::parseItem).distinctBy { it.id },
            truncated = o.bool("truncated"),
        )

        fun parseItem(o: JsonObject): SigningItem = SigningItem(
            id = o.str("id"),
            title = o.str("title"),
            status = EnvelopeStatus.of(o.str("status")),
            state = SigningState.of(o.str("state")),
            turn = o.bool("turn"),
            senderName = o.str("senderName"),
            documentTitle = o.str("documentTitle"),
            sentAt = o.strOrNull("sentAt"),
            expiresAt = o.strOrNull("expiresAt"),
            completedAt = o.strOrNull("completedAt"),
        )

        fun parseSession(o: JsonObject): SigningSession = SigningSession(
            state = SigningState.of(o.str("state")),
            turn = o.bool("turn"),
            today = o.str("today"),
            documentAvailable = o.strOrNull("documentUrl") != null,
            envelope = parseEnvelope(o.obj("envelope")),
            signer = parseSigner(o.obj("signer")),
            fields = o.arr("fields").objects().map(::parseField).distinctBy { it.id },
            waitingFor = o.arr("waitingFor").objects().map {
                WaitingSigner(it.str("name"), SignerRole.of(it.str("role")), SignerStatus.of(it.str("status")))
            },
        )

        private fun parseEnvelope(o: JsonObject): Envelope = Envelope(
            id = o.str("id"),
            title = o.str("title"),
            message = o.strOrNull("message"),
            status = EnvelopeStatus.of(o.str("status")),
            pageCount = o.int("pageCount"),
            pages = o.arr("pages").objects().map { PageSize(number(it, "width"), number(it, "height")) },
            sentAt = o.strOrNull("sentAt"),
            expiresAt = o.strOrNull("expiresAt"),
            completedAt = o.strOrNull("completedAt"),
            senderName = o.str("senderName"),
            documentTitle = o.str("documentTitle"),
            fileName = o.str("fileName"),
            voidReason = o.strOrNull("voidReason"),
        )

        private fun parseSigner(o: JsonObject): Signer = Signer(
            id = o.str("id"),
            name = o.str("name"),
            role = SignerRole.of(o.str("role")),
            orderIndex = o.int("orderIndex"),
            status = SignerStatus.of(o.str("status")),
            viewedAt = o.strOrNull("viewedAt"),
            signedAt = o.strOrNull("signedAt"),
            declinedAt = o.strOrNull("declinedAt"),
            declineReason = o.strOrNull("declineReason"),
        )

        private fun parseField(o: JsonObject): SignField {
            val value = o["value"]
            val type = SignFieldType.of(o.str("type"))
            val shown = (value as? JsonPrimitive)?.takeIf { it.isString && (type == SignFieldType.TEXT || type == SignFieldType.DATE) }?.content
            val page = o.int("page")
            require(page >= 1) { "page" }
            return SignField(
                id = o.str("id"),
                type = type,
                page = page,
                x = number(o, "x"),
                y = number(o, "y"),
                width = number(o, "width"),
                height = number(o, "height"),
                required = o.bool("required"),
                label = o.strOrNull("label"),
                answered = value != null && value !is JsonNull,
                shown = shown,
                completedAt = o.strOrNull("completedAt"),
            )
        }

        private fun number(o: JsonObject, name: String): Double {
            val p = o[name] as? JsonPrimitive
            require(p != null && !p.isString) { name }
            return p.double
        }
    }
}
