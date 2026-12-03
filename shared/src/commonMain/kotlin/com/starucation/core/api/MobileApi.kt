package com.starucation.core.api

import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.boolOrFalse
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationPage
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.NetworkUnavailable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Answers of the native sign-in routes (section 5.2). */
sealed interface SignInAnswer {
    /** The password was right; a second step is required. */
    data class NeedsSecondStep(val challenge: String) : SignInAnswer
    data class Refused(val refusal: Refusal) : SignInAnswer
    data object WrongCredentials : SignInAnswer
    data class Failed(val error: ApiError) : SignInAnswer
}

sealed interface SecondStepAnswer {
    data class SignedIn(val session: NewSession) : SecondStepAnswer
    data object WrongCode : SecondStepAnswer
    /** The challenge expired or ran out of attempts: start again from the password. */
    data object ChallengeEnded : SecondStepAnswer
    data class Refused(val refusal: Refusal) : SecondStepAnswer
    data class Failed(val error: ApiError) : SecondStepAnswer
}

data class NewSession(val token: String, val expiresAt: String, val me: Me, val recoveryCodesLeft: Int?) {
    override fun toString(): String = "NewSession(token=<redacted>, expiresAt=$expiresAt, role=${me.role})"
}

/** The 403 codes the contract defines, each with its own friendly screen. */
enum class Refusal(val code: String) {
    PLATFORM_ACCOUNT("platform_account"),
    STUDENT_WEB_ONLY("student_web_only"),
    SCHOOL_CLOSED("school_closed"),
    TWO_STEP_SETUP_REQUIRED("two_step_setup_required"),
    PASSWORD_CHANGE_REQUIRED("password_change_required"),
    UNKNOWN("");

    companion object {
        fun fromCode(code: String?): Refusal = entries.firstOrNull { it.code == code && it != UNKNOWN } ?: UNKNOWN
    }
}

enum class DevicePlatform(val wire: String) { ANDROID("android"), IOS("ios") }

/**
 * Client for the routes open to the app token. Token handling is the caller's:
 * the client receives it per call and never stores or logs it.
 */
class MobileApi(
    private val transport: HttpTransport,
    private val school: SchoolAddress,
    private val delay: suspend (millis: Long) -> Unit,
    private val maxRetries: Int = 2,
) {
    // ---- sign-in -------------------------------------------------------

    suspend fun signIn(emailOrSignInId: String, password: String): SignInAnswer {
        val body = buildJsonObject {
            put("email", emailOrSignInId)
            put("password", password)
        }.toString()
        val response = when (val r = send(ContractV1.SIGN_IN, token = null, body = body)) {
            is Sent.Response -> r.response
            is Sent.Error -> return SignInAnswer.Failed(r.error)
        }
        return try {
            when (response.status) {
                401 -> {
                    val json = parseObject(response.body)
                    if (json.boolOrFalse("mfaRequired")) SignInAnswer.NeedsSecondStep(json.str("challenge"))
                    else SignInAnswer.WrongCredentials
                }
                403 -> SignInAnswer.Refused(Refusal.fromCode(codeOf(response)))
                400, 422 -> SignInAnswer.WrongCredentials
                else -> SignInAnswer.Failed(errorFor(response))
            }
        } catch (e: JsonShapeException) {
            SignInAnswer.Failed(ApiError.Unexpected)
        }
    }

    suspend fun secondStep(challenge: String, code: String): SecondStepAnswer {
        val body = buildJsonObject {
            put("challenge", challenge)
            put("code", code.trim())
        }.toString()
        val response = when (val r = send(ContractV1.SECOND_STEP, token = null, body = body)) {
            is Sent.Response -> r.response
            is Sent.Error -> return SecondStepAnswer.Failed(r.error)
        }
        return try {
            when (response.status) {
                200 -> {
                    val json = parseObject(response.body)
                    SecondStepAnswer.SignedIn(
                        NewSession(
                            token = json.str("token"),
                            expiresAt = json.str("expiresAt"),
                            me = parseUser(json.obj("user"), json.str("expiresAt")),
                            recoveryCodesLeft = json.intOrNull("recoveryCodesLeft"),
                        )
                    )
                }
                // The contract summary gives no distinct code for an ended challenge, so the
                // client counts attempts and time itself (SignInFlow). Unverified against
                // openapi.yaml: see docs/HANDOFF.md, "Unverified contract details".
                400, 401, 422 -> SecondStepAnswer.WrongCode
                403 -> SecondStepAnswer.Refused(Refusal.fromCode(codeOf(response)))
                else -> SecondStepAnswer.Failed(errorFor(response))
            }
        } catch (e: JsonShapeException) {
            SecondStepAnswer.Failed(ApiError.Unexpected)
        }
    }

    /** Ends every session of the account and removes this device. */
    suspend fun signOut(token: String): ApiResult<Unit> =
        unitCall(ContractV1.SIGN_OUT, token, body = "{}")

    /**
     * Confirms an address is a STARUCATION school with native sign-in before the
     * password field is shown (section 8). Interim check until the discovery API
     * (APIs needed #5): an unauthenticated call to a contract route must answer
     * 401 with a JSON error body. Sends no credentials and reveals nothing.
     */
    suspend fun confirmSchool(): SchoolCheck = when (val r = send(ContractV1.ME, token = null)) {
        is Sent.Error -> if (r.error == ApiError.Offline) SchoolCheck.OFFLINE else SchoolCheck.NOT_A_SCHOOL
        is Sent.Response -> {
            val looksRight = r.response.status == 401 &&
                try { parseObject(r.response.body); true } catch (e: JsonShapeException) { false }
            if (looksRight) SchoolCheck.CONFIRMED else SchoolCheck.NOT_A_SCHOOL
        }
    }

    enum class SchoolCheck { CONFIRMED, NOT_A_SCHOOL, OFFLINE }

    // ---- data routes ---------------------------------------------------

    suspend fun me(token: String): ApiResult<Me> = call(ContractV1.ME, token) { json ->
        parseUser(json.obj("user"), json.str("expiresAt"))
    }

    suspend fun notifications(
        token: String,
        before: String? = null,
        limit: Int = ContractV1.NOTIFICATION_LIMIT_DEFAULT,
        unreadOnly: Boolean = false,
    ): ApiResult<NotificationPage> {
        require(limit in ContractV1.NOTIFICATION_LIMIT) { "limit out of contract range" }
        val query = buildList {
            if (before != null) add("before=" + encodeQuery(before))
            add("limit=$limit")
            if (unreadOnly) add("unread=1")
        }.joinToString("&")
        return call(ContractV1.NOTIFICATIONS, token, query = query) { json ->
            NotificationPage(
                items = json.arr("items").objects().map(::parseNotification),
                unread = json.int("unread"),
                next = json.strOrNull("next"),
            )
        }
    }

    suspend fun markRead(token: String, ids: List<String>): ApiResult<Unit> {
        require(ids.size in ContractV1.MARK_READ_IDS) { "1 to 100 ids per call" }
        val body = buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) }.toString()
        return unitCall(ContractV1.NOTIFICATIONS_READ, token, body)
    }

    suspend fun markAllRead(token: String): ApiResult<Unit> =
        unitCall(ContractV1.NOTIFICATIONS_READ, token, buildJsonObject { put("all", true) }.toString())

    suspend fun registerDevice(token: String, platform: DevicePlatform, pushToken: String, appVersion: String?): ApiResult<Unit> {
        val body = buildJsonObject {
            put("platform", platform.wire)
            put("token", pushToken)
            if (appVersion != null) put("appVersion", appVersion)
        }.toString()
        return unitCall(ContractV1.DEVICE_PUT, token, body)
    }

    suspend fun unregisterDevice(token: String): ApiResult<Unit> = unitCall(ContractV1.DEVICE_DELETE, token, body = null)

    // ---- plumbing ------------------------------------------------------

    private sealed interface Sent {
        data class Response(val response: HttpResponse) : Sent
        data class Error(val error: ApiError) : Sent
    }

    private suspend fun send(route: Route, token: String?, body: String? = null, query: String? = null): Sent {
        check(route in ContractV1.routes) { "route is not in the app contract" }
        val headers = buildMap {
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json")
            if (token != null) put("Authorization", "Bearer $token")
            put("Cache-Control", "no-store")
        }
        val url = school.origin + route.path + (if (query.isNullOrEmpty()) "" else "?$query")
        val request = HttpRequest(route.method, url, headers, body)

        var attempt = 0
        while (true) {
            val response = try {
                transport.execute(request)
            } catch (e: NetworkUnavailable) {
                if (route.method.idempotent && attempt < maxRetries) {
                    delay(backoffMillis(attempt)); attempt++; continue
                }
                return Sent.Error(ApiError.Offline)
            }
            val retryable = route.method.idempotent && attempt < maxRetries
            when {
                response.status == 429 -> {
                    val wait = retryAfterSeconds(response)
                    if (retryable && wait <= MAX_INLINE_RETRY_AFTER_SECONDS) {
                        delay(wait * 1000); attempt++; continue
                    }
                    return Sent.Error(ApiError.TooManyRequests(wait))
                }
                response.status >= 500 && retryable -> {
                    delay(backoffMillis(attempt)); attempt++; continue
                }
                else -> return Sent.Response(response)
            }
        }
    }

    private suspend fun <T> call(route: Route, token: String, query: String? = null, parse: (JsonObject) -> T): ApiResult<T> =
        when (val r = send(route, token, query = query)) {
            is Sent.Error -> ApiResult.Failed(r.error)
            is Sent.Response -> {
                val response = r.response
                if (response.status in 200..299) {
                    try {
                        ApiResult.Ok(parse(parseObject(response.body)))
                    } catch (e: JsonShapeException) {
                        ApiResult.Failed(ApiError.Unexpected)
                    } catch (e: IllegalArgumentException) {
                        ApiResult.Failed(ApiError.Unexpected)
                    }
                } else ApiResult.Failed(errorFor(response))
            }
        }

    private suspend fun unitCall(route: Route, token: String, body: String?): ApiResult<Unit> =
        when (val r = send(route, token, body = body)) {
            is Sent.Error -> ApiResult.Failed(r.error)
            is Sent.Response ->
                if (r.response.status in 200..299) ApiResult.Ok(Unit) else ApiResult.Failed(errorFor(r.response))
        }

    private fun errorFor(response: HttpResponse): ApiError = when (response.status) {
        401 -> ApiError.SignInAgain
        403 -> ApiError.Forbidden(codeOrNull(response))
        404 -> ApiError.NotFound
        409 -> ApiError.Conflict(codeOrNull(response))
        400, 422 -> ApiError.Invalid(codeOrNull(response))
        429 -> ApiError.TooManyRequests(retryAfterSeconds(response))
        in 500..599 -> ApiError.Server(response.status)
        else -> ApiError.Unexpected
    }

    private fun codeOrNull(response: HttpResponse): String? =
        try { parseObject(response.body).strOrNull("code") } catch (e: JsonShapeException) { null }

    private fun codeOf(response: HttpResponse): String? = codeOrNull(response)

    companion object {
        const val MAX_INLINE_RETRY_AFTER_SECONDS = 10L
        private const val DEFAULT_RETRY_AFTER_SECONDS = 30L

        fun backoffMillis(attempt: Int): Long = 500L shl attempt.coerceAtMost(5)

        fun retryAfterSeconds(response: HttpResponse): Long =
            response.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1, 3600) ?: DEFAULT_RETRY_AFTER_SECONDS

        internal fun parseUser(user: JsonObject, expiresAt: String): Me {
            val role = Role.fromWire(user.str("role")) ?: throw JsonShapeException("unknown role")
            return Me(
                id = user.str("id"),
                name = user.str("name"),
                role = role,
                schoolName = user.str("schoolName"),
                expiresAt = expiresAt,
            )
        }

        // Item field names are provisional: the contract summary names only {items, unread, next}
        // and a `link` field. Confirm against docs/mobile/openapi.yaml before release.
        internal fun parseNotification(item: JsonObject): NotificationItem = NotificationItem(
            id = item.str("id"),
            title = item.str("title"),
            body = item.strOrNull("body"),
            createdAt = item.str("createdAt"),
            read = item.bool("read"),
            link = item.strOrNull("link"),
        )

        private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

        fun encodeQuery(value: String): String = buildString {
            for (byte in value.encodeToByteArray()) {
                val c = (byte.toInt() and 0xFF).toChar()
                if (c in UNRESERVED) append(c)
                else append('%').append(((byte.toInt() and 0xFF) or 0x100).toString(16).substring(1).uppercase())
            }
        }
    }
}
