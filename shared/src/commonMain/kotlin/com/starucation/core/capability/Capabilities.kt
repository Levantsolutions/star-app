package com.starucation.core.capability

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.ContractV1
import com.starucation.core.api.DevicePlatform
import com.starucation.core.api.MobileApi
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.intOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.objOrNull
import com.starucation.core.json.parseObject
import com.starucation.core.json.bool
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import com.starucation.core.model.Role
import com.starucation.core.update.AppVersion

/** Every area of section 4.1. One feature module each. */
enum class Module(val key: String) {
    TODAY("today"),
    NOTIFICATIONS("notifications"),
    MESSAGES("messages"),
    CHAT("chat"),
    ANNOUNCEMENTS("announcements"),
    CALENDAR("calendar"),
    EVENTS("events"),
    TIMETABLE("timetable"),
    HOMEWORK("homework"),
    ATTENDANCE("attendance"),
    GRADES("grades"),
    DOCUMENTS("documents"),
    FORMS("forms"),
    POLICIES("policies"),
    SIGNATURES("signatures"),
    SEND_FOR_SIGNATURE("send_for_signature"),
    FEES("fees"),
    EXPENSES("expenses"),
    EXPENSE_APPROVALS("expense_approvals"),
    LEAVE("leave"),
    HR("hr"),
    SAFEGUARDING_RAISE("safeguarding_raise"),
    SAFEGUARDING_HANDLE("safeguarding_handle"),
    APPROVALS("approvals"),
    REPORTS("reports"),
    CLASSES("classes");

    companion object {
        fun fromKey(key: String): Module? = entries.firstOrNull { it.key == key }
    }
}

/** Read and write access to one feature, as the platform answers it. */
data class Access(val read: Boolean, val write: Boolean)

/**
 * What the platform says this person, at this school, may use: the answer of
 * `GET /api/v1/mobile/capabilities` (contract v1 step 1.1):
 * `{ contract: { version, steps[] }, minAppVersion: { android, ios }, role,
 *    features: { <key>: { read, write } }, stepUp: { proofs, windowSeconds },
 *    uploads: { maxBytes, maxFiles, types }, school: { name, timeZone, locale, currency? } }`.
 * The server computes `features` from the role, permissions and the school's modules, and a
 * feature that is off is absent. The app never adds to it. [featureKeys] keeps the platform's keys
 * as answered; [features] is what the app's screens may show ([PlatformFeatures]).
 */
data class CapabilityAnswer(
    val features: Map<Module, Access>,
    val contractVersion: String,
    val steps: Set<String> = emptySet(),
    val schoolName: String? = null,
    val schoolTimeZone: String? = null,
    val schoolLocale: String? = null,
    val schoolCurrency: String? = null,
    val uploadMaxBytes: Long? = null,
    val featureKeys: Map<String, Access> = emptyMap(),
    val stepUpWindowSeconds: Int? = null,
    val uploadMaxFiles: Int? = null,
    val uploadTypes: List<String> = emptyList(),
    /** `minAppVersion.android`: an older app shows the update screen (D-116). Null when absent or not x.y.z. */
    val minAppVersionAndroid: AppVersion? = null,
    /** `minAppVersion.ios`, read the same way, for the iOS app (step I3a, D-306). */
    val minAppVersionIos: AppVersion? = null,
) {
    /**
     * True when [appVersion] (this build's version name) is a release below [platform]'s minimum. A test build (a
     * "-" label such as "-dev.N", or a version before 1.0.0) is never held to it: the platform's minimum counts from
     * the first release, 1.0.0, so it would lock out every build made before then (D-116).
     */
    fun requiresUpdate(appVersion: String, platform: DevicePlatform = DevicePlatform.ANDROID): Boolean {
        val min = (if (platform == DevicePlatform.IOS) minAppVersionIos else minAppVersionAndroid) ?: return false
        if ('-' in appVersion) return false
        val build = runCatching { AppVersion.parse(appVersion) }.getOrNull() ?: return false
        return build.major >= 1 && build < min
    }

    /** True when the answer lists the platform feature [key] for reading. */
    fun has(key: String): Boolean = featureKeys[key]?.read == true

    /** True when the answer lists the platform feature [key] with write access. */
    fun canWrite(key: String): Boolean = featureKeys[key]?.let { it.read && it.write } == true

    companion object {
        /**
         * Before the capability answer is read (or when it cannot be read), real mode shows only what the
         * first contract routes serve: Today (with notifications) and Notifications. Nothing is guessed.
         */
        fun contractV1Only(): CapabilityAnswer = CapabilityAnswer(
            features = mapOf(Module.TODAY to Access(true, false), Module.NOTIFICATIONS to Access(true, true)),
            contractVersion = "1",
        )

        fun parse(text: String, wired: Set<String> = PlatformFeatures.WIRED): CapabilityAnswer = fromJson(parseObject(text), wired)

        fun fromJson(json: JsonObject, wired: Set<String> = PlatformFeatures.WIRED): CapabilityAnswer {
            val contract = json.obj("contract")
            val keys = json.obj("features").mapValues { (_, value) ->
                val o = value as? JsonObject ?: throw JsonShapeException("feature is not an object")
                Access(o.bool("read"), o.bool("write"))
            }
            val school = json.objOrNull("school")
            val uploads = json.objOrNull("uploads")
            return CapabilityAnswer(
                features = PlatformFeatures.modules(keys, wired) + (Module.TODAY to Access(true, false)),
                contractVersion = (contract["version"] as? JsonPrimitive)?.content ?: throw JsonShapeException("no contract version"),
                steps = contract.arrOrEmpty("steps").strings().toSet(),
                schoolName = school?.strOrNull("name"),
                schoolTimeZone = school?.strOrNull("timeZone"),
                schoolLocale = school?.strOrNull("locale"),
                schoolCurrency = school?.strOrNull("currency"),
                uploadMaxBytes = uploads?.let { u -> u["maxBytes"]?.let { u.long("maxBytes") } },
                featureKeys = keys,
                stepUpWindowSeconds = json.objOrNull("stepUp")?.intOrNull("windowSeconds"),
                uploadMaxFiles = uploads?.intOrNull("maxFiles"),
                uploadTypes = uploads?.arrOrEmpty("types")?.strings().orEmpty(),
                minAppVersionAndroid = json.objOrNull("minAppVersion")?.strOrNull("android")
                    ?.let { runCatching { AppVersion.parse(it) }.getOrNull() },
                minAppVersionIos = json.objOrNull("minAppVersion")?.strOrNull("ios")
                    ?.let { runCatching { AppVersion.parse(it) }.getOrNull() },
            )
        }
    }
}

/**
 * `GET /api/v1/mobile/capabilities`: call after sign-in and on each app start. When this app is older than the
 * answer's `minAppVersion` for this app's platform (`android` or `ios`) it is [ApiError.UpdateRequired], so the update
 * screen shows (D-116).
 */
suspend fun MobileApi.capabilities(token: String): ApiResult<CapabilityAnswer> =
    when (val answer = call(ContractV1.CAPABILITIES, token) { CapabilityAnswer.fromJson(it) }) {
        is ApiResult.Ok -> if (answer.value.requiresUpdate(clientVersion, platform)) ApiResult.Failed(ApiError.UpdateRequired) else answer
        else -> answer
    }

/**
 * Decides what the app shows: a feature the answer grants for reading, not paused by a
 * kill switch from the app config. The engine never grants anything the answer does not,
 * and every route still authorises on its own.
 */
class CapabilityEngine(
    answer: CapabilityAnswer,
    private val killSwitches: KillSwitches = KillSwitches.NONE,
) {
    /** The platform's answer as given; [answer] is it under the kill switches, which is what every gate reads. */
    private val given = answer
    private val answer = killSwitches.apply(answer)

    fun isVisible(module: Module): Boolean = answer.features[module]?.read == true

    fun canWrite(module: Module): Boolean = isVisible(module) && answer.features[module]?.write == true

    fun visibleModules(): Set<Module> = Module.entries.filter(::isVisible).toSet()

    /** The same answer under the kill switches of a newer config (pull to refresh, D-114). */
    fun withKillSwitches(switches: KillSwitches): CapabilityEngine = CapabilityEngine(given, switches)

    /** True when the answer lists the platform feature [key] for reading, and its area is not paused by a kill switch. */
    fun hasFeature(key: String, module: Module): Boolean = isVisible(module) && answer.has(key)

    /** True when the answer lists the platform feature [key] (one with no area of its own, such as `account.password`) for writing. */
    fun canWriteFeature(key: String): Boolean = answer.canWrite(key)

    /** Students never see fees, and only guardians see chat, whatever any answer says (platform rules). */
    fun isVisibleFor(role: Role, module: Module): Boolean {
        if (role == Role.STUDENT && module == Module.FEES) return false
        if (module == Module.CHAT && role != Role.GUARDIAN) return false
        return isVisible(module)
    }
}
