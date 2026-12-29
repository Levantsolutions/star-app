package com.starucation.core.api

import com.starucation.core.host.ApiHost
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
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
import com.starucation.core.model.NotificationRoute
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.MultipartBody
import com.starucation.core.net.NetworkUnavailable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Answers of `POST /api/auth/native/sign-in` (platform contract v1). */
sealed interface SignInAnswer {
    /** 401 with `mfaRequired`: the password was right; the code step follows within 5 minutes. */
    data class NeedsSecondStep(val challenge: String) : SignInAnswer
    /**
     * 401 `two_step_setup` (step 1.7, only when the request accepted "setup"): the password was right and the
     * account must turn on two-step sign-in in the app before the challenge ends (15 minutes).
     */
    data class NeedsTwoStepSetup(val challenge: String) : SignInAnswer {
        override fun toString(): String = "NeedsTwoStepSetup(challenge=<redacted>)"
    }
    data class Refused(val refusal: Refusal) : SignInAnswer
    /** 401 without `mfaRequired`: the one generic message for an unknown account or a wrong password. */
    data object WrongCredentials : SignInAnswer
    data class Failed(val error: ApiError) : SignInAnswer
}

/** Answers of `POST /api/auth/native/second-step`. */
sealed interface SecondStepAnswer {
    data class SignedIn(val session: NewSession) : SecondStepAnswer
    /** 200 with `passwordChangeRequired` (step 1.7, only when the request accepted "password"): no token yet. */
    data class PasswordChangeRequired(val changeTicket: String, val recoveryCodesLeft: Int?) : SecondStepAnswer {
        override fun toString(): String = "PasswordChangeRequired(changeTicket=<redacted>)"
    }
    data object WrongCode : SecondStepAnswer
    /** 401 with `restart: true`: the challenge is gone; start again at sign-in. */
    data object ChallengeEnded : SecondStepAnswer
    data class Refused(val refusal: Refusal) : SecondStepAnswer
    data class Failed(val error: ApiError) : SecondStepAnswer
}

data class NewSession(val token: String, val expiresAt: String, val me: Me, val recoveryCodesLeft: Int?) {
    override fun toString(): String = "NewSession(token=<redacted>, expiresAt=$expiresAt, role=${me.role})"
}

/** The 403 codes of contract v1, each with its own screen. `password_change_required` comes after the code. */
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
 * Client for the routes open to the app token, contract v1. It talks only to the build's
 * fixed [ApiHost]. Token handling is the caller's: the token is passed per call and never
 * stored or logged here. Every request carries `X-App-Version` (v1 servers ignore it, later
 * ones answer 426 when the app is too old). A redirect or refusal from in front of the platform
 * (no contract JSON error), or any answer without the platform marker, becomes [ApiError.ServiceUnreachable].
 */
class MobileApi(
    private val transport: HttpTransport,
    private val host: ApiHost,
    private val appVersion: String,
    private val delay: suspend (millis: Long) -> Unit,
    private val maxRetries: Int = 2,
    /** Which app this is, for the capability answer's minimum version (D-116; iOS from step I3a, D-306). */
    internal val platform: DevicePlatform = DevicePlatform.ANDROID,
) {
    /** This build's version name, for the capability answer's minimum-version check (D-116). */
    internal val clientVersion: String get() = appVersion

    // ---- sign-in -------------------------------------------------------

    /**
     * With [accept] the body opts in to the step 1.7 answers; SignInFlow always sends it (docs/DECISIONS.md D-073).
     * A 400 to the opted-in request is repeated once without it, and then the set-up and temporary-password
     * refusals stay as in step 1.1.
     */
    suspend fun signIn(emailOrSignInId: String, password: String, accept: Boolean = false): SignInAnswer {
        val response = when (val r = sendOptingIn(ContractV1.SIGN_IN, accept) { optIn ->
            buildJsonObject {
                put("email", emailOrSignInId)
                put("password", password)
                if (optIn) put("accept", ACCEPT_STEP_1_7)
            }.toString()
        }) {
            is Sent.Response -> r.response
            is Sent.Error -> return SignInAnswer.Failed(r.error)
        }
        return try {
            when (response.status) {
                401 -> {
                    val json = parseObject(response.body)
                    when {
                        json.boolOrFalse("mfaRequired") -> SignInAnswer.NeedsSecondStep(json.str("challenge"))
                        json.strOrNull("setupRequired") == "two_step" || json.strOrNull("code") == "two_step_setup" ->
                            SignInAnswer.NeedsTwoStepSetup(json.str("challenge"))
                        else -> SignInAnswer.WrongCredentials
                    }
                }
                403 -> SignInAnswer.Refused(Refusal.fromCode(codeOrNull(response)))
                else -> SignInAnswer.Failed(errorFor(response))
            }
        } catch (ignored: JsonShapeException) {
            SignInAnswer.Failed(ApiError.Unexpected)
        }
    }

    /**
     * Sends a sign-in request with the step 1.7 opt-in when [accept] is set (D-073). A server without step 1.7
     * refuses the unknown `accept` field with 400 before it checks anything else, so that one answer is repeated
     * once without the opt-in and the person signs in as before.
     */
    private suspend fun sendOptingIn(route: Route, accept: Boolean, body: (Boolean) -> String): Sent {
        val first = send(route, token = null, body = body(accept))
        val refusedOptIn = accept && first is Sent.Response && first.response.status == HTTP_BAD_REQUEST
        return if (refusedOptIn) send(route, token = null, body = body(false)) else first
    }

    suspend fun secondStep(challenge: String, code: String, accept: Boolean = false): SecondStepAnswer {
        val response = when (val r = sendOptingIn(ContractV1.SECOND_STEP, accept) { optIn ->
            buildJsonObject {
                put("challenge", challenge)
                put("code", code.trim())
                if (optIn) put("accept", ACCEPT_STEP_1_7)
            }.toString()
        }) {
            is Sent.Response -> r.response
            is Sent.Error -> return SecondStepAnswer.Failed(r.error)
        }
        return try {
            when (response.status) {
                200 -> {
                    val json = parseObject(response.body)
                    if (json.boolOrFalse("passwordChangeRequired")) {
                        SecondStepAnswer.PasswordChangeRequired(json.str("changeTicket"), json.intOrNull("recoveryCodesLeft"))
                    } else {
                        SecondStepAnswer.SignedIn(parseNewSession(json, json.intOrNull("recoveryCodesLeft")))
                    }
                }
                401 -> if (parseObject(response.body).boolOrFalse("restart")) SecondStepAnswer.ChallengeEnded
                       else SecondStepAnswer.WrongCode
                400, 422 -> SecondStepAnswer.WrongCode
                403 -> SecondStepAnswer.Refused(Refusal.fromCode(codeOrNull(response)))
                else -> SecondStepAnswer.Failed(errorFor(response))
            }
        } catch (ignored: JsonShapeException) {
            SecondStepAnswer.Failed(ApiError.Unexpected)
        }
    }

    /** Ends every session of the account and removes this sign-in's push device. */
    suspend fun signOut(token: String): ApiResult<Unit> =
        unitCall(ContractV1.SIGN_OUT, token, body = "{}")

    // ---- data routes ---------------------------------------------------

    suspend fun me(token: String): ApiResult<Me> = call(ContractV1.ME, token) { json ->
        parseUser(json.obj("user"), json.strOrNull("expiresAt"))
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

    /** Returns the account's unread count after marking. */
    suspend fun markRead(token: String, ids: List<String>): ApiResult<Int> {
        require(ids.size in ContractV1.MARK_READ_IDS) { "1 to 100 ids per call" }
        val body = buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) }.toString()
        return call(ContractV1.NOTIFICATIONS_READ, token, body = body) { it.int("unread") }
    }

    suspend fun markAllRead(token: String): ApiResult<Int> =
        call(ContractV1.NOTIFICATIONS_READ, token, body = buildJsonObject { put("all", true) }.toString()) { it.int("unread") }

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

    internal sealed interface Sent {
        data class Response(val response: HttpResponse) : Sent
        data class Error(val error: ApiError) : Sent
    }

    /**
     * [idempotencyKey] goes only in the `Idempotency-Key` header (contract step 1.5), never in the URL or a log. A key
     * outside the contract's pattern is never sent.
     */
    internal suspend fun send(
        route: Route, token: String?, body: String? = null, query: String? = null, pathId: String? = null, idempotencyKey: String? = null,
        upload: MultipartBody? = null,
    ): Sent {
        check(route in ContractV1.routes) { "route is not in the app contract" }
        check(upload == null || (body == null && !route.method.idempotent)) { "an upload is a single POST" }
        check(idempotencyKey == null || isIdempotencyKey(idempotencyKey)) { "idempotency key does not fit the contract" }
        // A route with `{id}` takes exactly one id of the contract's id pattern; callers check it first (isPathId).
        check((pathId != null) == (ID_SLOT in route.path) && (pathId == null || isPathId(pathId))) { "path id does not fit the route" }
        val path = if (pathId == null) route.path else route.path.replace(ID_SLOT, pathId)
        val headers = headers(token, json = body != null, upload = upload, idempotencyKey = idempotencyKey)
        val url = host.origin + path + (if (query.isNullOrEmpty()) "" else "?$query")
        return exchange(route, HttpRequest(route.method, url, headers, body, upload?.bytes))
    }

    /**
     * A GET whose 2xx answer is read as bytes (the signing document, contract step 1.3 part 2b), in memory only and
     * within [HttpRequest.MAX_BINARY_BYTES]. An error answer is still the platform's JSON.
     */
    internal suspend fun sendBinary(route: Route, token: String, pathId: String): Sent {
        check(route in ContractV1.routes && route.method == HttpMethod.GET) { "route is not a contract GET" }
        check(ID_SLOT in route.path && isPathId(pathId)) { "path id does not fit the route" }
        val headers = headers(token, json = false, upload = null, idempotencyKey = null) + ("Accept" to "application/pdf, application/json")
        val url = host.origin + route.path.replace(ID_SLOT, pathId)
        return exchange(route, HttpRequest(route.method, url, headers, binary = true))
    }

    private suspend fun exchange(route: Route, request: HttpRequest): Sent {
        var attempt = 0
        while (true) {
            val response = try {
                transport.execute(request)
            } catch (ignored: NetworkUnavailable) {
                if (route.method.idempotent && route.retries && attempt < maxRetries) {
                    delay(backoffMillis(attempt)); attempt++; continue
                }
                return Sent.Error(ApiError.Offline)
            }
            val retryable = route.method.idempotent && route.retries && attempt < maxRetries
            when {
                response.status >= 500 && retryable -> {
                    delay(backoffMillis(attempt)); attempt++; continue
                }
                // Step 1.1: an answer without the platform's marker came from in front of it (a login wall, a captive
                // portal, a proxy). Its body is never read and a 401 there is never a sign-out. That includes a 404: the
                // platform's own 404 carries the marker, so one without it is not "not available here" (D-116).
                !fromPlatform(response) -> return Sent.Error(ApiError.ServiceUnreachable)
                // 410 `host_moved`: the request reached an address the platform has left. The contract's answer is "update the
                // app", so it reads as the update screen, never as "something went wrong" (owner device test, dev.10).
                response.status == 426 || (response.status == HTTP_GONE && codeOrNull(response) == HOST_MOVED) ->
                    return Sent.Error(ApiError.UpdateRequired)
                response.status == 429 -> {
                    val wait = retryAfterSeconds(response)
                    if (retryable && wait <= MAX_INLINE_RETRY_AFTER_SECONDS) {
                        delay(wait * 1000); attempt++; continue
                    }
                    return Sent.Error(ApiError.TooManyRequests(wait))
                }
                // A redirect or refusal that is not the platform's own JSON error came from in front of it.
                isEdgeRefusal(response) -> return Sent.Error(ApiError.ServiceUnreachable)
                else -> return Sent.Response(response)
            }
        }
    }

    private fun headers(token: String?, json: Boolean, upload: MultipartBody?, idempotencyKey: String?): Map<String, String> = buildMap {
        put("Accept", "application/json")
        if (json) put("Content-Type", "application/json")
        // Step 1.6: an upload answers 400 without its length.
        if (upload != null) { put("Content-Type", upload.contentType); put("Content-Length", upload.bytes.size.toString()) }
        if (token != null) put("Authorization", "Bearer $token")
        put("Cache-Control", "no-store")
        put("X-App-Version", appVersion)
        if (idempotencyKey != null) put("Idempotency-Key", idempotencyKey)
    }

    /**
     * Sends [route] and parses a 2xx answer with [parse]. An answer that cannot be parsed is [ApiError.Unexpected],
     * unless [unreadable] is given: then the success stands and [unreadable] is the value (for a send, so a message the
     * school already has is never offered for sending again).
     */
    internal suspend fun <T> call(
        route: Route, token: String, query: String? = null, body: String? = null, pathId: String? = null, unreadable: T? = null,
        parse: (JsonObject) -> T,
    ): ApiResult<T> = answer(send(route, token, body = body, query = query, pathId = pathId), unreadable, parse)

    /** Sends [body] to [route] with [idempotencyKey] in its header, and parses a 2xx answer with [parse]. */
    internal suspend fun <T> callWithKey(route: Route, token: String, body: String, idempotencyKey: String, parse: (JsonObject) -> T): ApiResult<T> =
        answer(send(route, token, body = body, idempotencyKey = idempotencyKey), null, parse)

    /** Sends one multipart [upload] to [route] (never repeated: it is a POST) and parses a 2xx answer with [parse]. */
    internal suspend fun <T> upload(route: Route, token: String, upload: MultipartBody, unreadable: T? = null, parse: (JsonObject) -> T): ApiResult<T> {
        val sent = send(route, token, upload = upload)
        // Step 1.6: 413 is a file over the limit or the school's storage full, a refusal of this file.
        if (sent is Sent.Response && sent.response.status == HTTP_TOO_LARGE) return ApiResult.Failed(ApiError.Invalid(codeOrNull(sent.response) ?: TOO_LARGE))
        return answer(sent, unreadable, parse)
    }

    private fun <T> answer(sent: Sent, unreadable: T?, parse: (JsonObject) -> T): ApiResult<T> =
        when (sent) {
            is Sent.Error -> ApiResult.Failed(sent.error)
            is Sent.Response -> {
                val response = sent.response
                if (response.status in 200..299) parsed(response.body, unreadable, parse) else ApiResult.Failed(errorFor(response))
            }
        }

    /** A 2xx [body] parsed with [parse]; when it cannot be read, [unreadable] if given, else [ApiError.Unexpected]. */
    private fun <T> parsed(body: String, unreadable: T?, parse: (JsonObject) -> T): ApiResult<T> {
        val fallback: () -> ApiResult<T> = { unreadable?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.Unexpected) }
        return try {
            ApiResult.Ok(parse(parseObject(body)))
        } catch (ignored: JsonShapeException) {
            fallback()
        } catch (ignored: IllegalArgumentException) {
            fallback()
        }
    }

    internal suspend fun unitCall(route: Route, token: String, body: String?): ApiResult<Unit> =
        when (val r = send(route, token, body = body)) {
            is Sent.Error -> ApiResult.Failed(r.error)
            is Sent.Response ->
                if (r.response.status in 200..299) ApiResult.Ok(Unit) else ApiResult.Failed(errorFor(r.response))
        }

    internal fun errorFor(response: HttpResponse): ApiError = when (response.status) {
        401 -> ApiError.SignInAgain
        403 -> codeOrNull(response).let { code -> if (code == STEP_UP_REQUIRED) ApiError.StepUpRequired else ApiError.Forbidden(code) }
        404 -> ApiError.NotFound
        409 -> ApiError.Conflict(codeOrNull(response))
        400, 422 -> ApiError.Invalid(codeOrNull(response), platformErrorText(response))
        429 -> ApiError.TooManyRequests(retryAfterSeconds(response))
        in 500..599 -> ApiError.Server(response.status)
        else -> ApiError.Unexpected
    }

    /**
     * A redirect, 401, 403 or 407 without the contract's JSON error was answered by something in front of
     * the platform: a login wall, a proxy or a captive portal. Other statuses keep their meaning even
     * without JSON, so the platform's own plain 404 still reads as "not available here".
     */
    private fun isEdgeRefusal(response: HttpResponse): Boolean =
        (response.status in 300..399 || response.status in EDGE_REFUSAL_STATUSES) && !isPlatformError(response)

    /** Contract v1 errors are JSON objects `{ "error": string, "code"?: string }`, sent as JSON. */
    private fun isPlatformError(response: HttpResponse): Boolean {
        val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() ?: return false
        if (type != "application/json" && !type.endsWith("+json")) return false
        return try {
            (parseObject(response.body)["error"] as? JsonPrimitive)?.isString == true
        } catch (ignored: JsonShapeException) {
            false
        }
    }

    internal fun codeOrNull(response: HttpResponse): String? =
        try { parseObject(response.body).strOrNull("code") } catch (ignored: JsonShapeException) { null }

    companion object {
        const val MAX_INLINE_RETRY_AFTER_SECONDS = 10L
        private const val DEFAULT_RETRY_AFTER_SECONDS = 30L
        private val EDGE_REFUSAL_STATUSES = setOf(401, 403, 407)
        /** Step 1.1: every answer the platform gives on a contract route carries this header with [PLATFORM_MARKER_VALUE]. */
        const val PLATFORM_MARKER = "X-Starucation-Platform"
        const val PLATFORM_MARKER_VALUE = "1"
        private const val HTTP_GONE = 410
        private const val HOST_MOVED = "host_moved"
        const val STEP_UP_REQUIRED = "step_up_required"
        /** The code given to a 413 that carries none (step 1.6). */
        const val TOO_LARGE = "too_large"
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_TOO_LARGE = 413
        private val ACCEPT_STEP_1_7 = JsonArray(listOf(JsonPrimitive("setup"), JsonPrimitive("password")))

        /** `{ token, expiresAt, user }`, the answer that opens a session (second step, set-up, password change). */
        internal fun parseNewSession(json: JsonObject, recoveryCodesLeft: Int? = null): NewSession {
            val expiresAt = json.str("expiresAt")
            return NewSession(json.str("token"), expiresAt, parseUser(json.obj("user"), expiresAt), recoveryCodesLeft)
        }

        fun backoffMillis(attempt: Int): Long = 500L shl attempt.coerceAtMost(5)

        fun retryAfterSeconds(response: HttpResponse): Long =
            response.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1, 3600) ?: DEFAULT_RETRY_AFTER_SECONDS

        /** `User` of contract v1. A role outside the six native roles fails the parse; `schoolId` is optional (D-199). */
        internal fun parseUser(user: JsonObject, expiresAt: String?): Me {
            val role = Role.fromWire(user.str("role"))?.takeIf { it in Role.NATIVE } ?: throw JsonShapeException("role not on the app")
            // An empty schoolId is no school: the earlier key stays, as for an answer without the field (D-199).
            val schoolId = user.strOrNull("schoolId")?.takeIf { it.isNotEmpty() }
            return Me(
                id = user.str("id"), name = user.str("name"), role = role, schoolName = user.str("schoolName"),
                expiresAt = expiresAt, schoolId = schoolId,
            )
        }

        /** `Notification` of contract v1: `{ id, type, body, link, readAt, createdAt, route }`. */
        internal fun parseNotification(item: JsonObject): NotificationItem = NotificationItem(
            id = item.str("id"),
            type = item.str("type"),
            body = item.str("body"),
            link = item.strOrNull("link"),
            readAt = item.strOrNull("readAt"),
            createdAt = item.str("createdAt"),
            route = parseNotificationRoute(item["route"]),
        )

        private val SCREEN = Regex("^[a-z][a-z0-9_.-]{0,31}$")

        /**
         * `route` (step 1.1): `{ screen, id? }` or null. A route that does not fit (not an object, no screen, a screen
         * outside a short lower-case name) reads as null, so the notification still shows and offers the web: it never
         * fails the page. An `id` outside the contract's pattern is dropped and the screen opens without it.
         */
        internal fun parseNotificationRoute(value: JsonElement?): NotificationRoute? {
            val r = value as? JsonObject ?: return null
            val screen = r.plainString("screen")?.takeIf { SCREEN.matches(it) } ?: return null
            return NotificationRoute(screen, r.plainString("id")?.takeIf(::isPathId))
        }

        private fun JsonObject.plainString(name: String): String? =
            (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

        private const val ID_SLOT = "{id}"
        private val PATH_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

        /** True for an id the contract allows in a path (`^[A-Za-z0-9_-]{1,64}$`); anything else is never sent. */
        fun isPathId(id: String): Boolean = PATH_ID.matches(id)

        private val IDEMPOTENCY_KEY = Regex("^[A-Za-z0-9_-]{16,64}$")

        /** True for a key the contract accepts in `Idempotency-Key` (`^[A-Za-z0-9_-]{16,64}$`). */
        fun isIdempotencyKey(key: String): Boolean = IDEMPOTENCY_KEY.matches(key)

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

/**
 * Step 1.1: the answer carries the platform marker. A header repeated by a proxy arrives joined with commas
 * ("1, 1"); it counts only when every part is the marker value.
 */
private fun fromPlatform(response: HttpResponse): Boolean =
    response.header(MobileApi.PLATFORM_MARKER)?.split(',')?.all { it.trim() == MobileApi.PLATFORM_MARKER_VALUE } == true
