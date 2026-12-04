package com.starucation.core.capability

import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.objOrNull
import com.starucation.core.json.parseObject
import com.starucation.core.json.bool
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import com.starucation.core.model.Role

/** Every area of section 4.1. One feature module each. */
enum class Module(val key: String) {
    TODAY("today"),
    NOTIFICATIONS("notifications"),
    MESSAGES("messages"),
    CHAT("chat"),
    ANNOUNCEMENTS("announcements"),
    CALENDAR("calendar"),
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
 * `GET /api/v1/mobile/capabilities` (MOBILE-API-2 decision 4, contract step 1.1):
 * `{ contract: { version, steps[] }, minAppVersion: { android, ios }, role,
 *    features: { <key>: { read, write } }, stepUp, uploads: { maxBytes, maxFiles, types },
 *    school: { name, timeZone, locale, currency } }`.
 * The server computes `features` from the role, permissions and the school's modules, and a
 * feature that is off is absent. The app never adds to it.
 *
 * Feature key names are the platform's `NATIVE_FEATURES` table, defined in slice 1.1; until
 * that lands, the app's [Module.key] values are the expected names (docs/APIS-NEEDED.md #2).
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
) {
    companion object {
        /**
         * Before the capability endpoint exists, real mode shows only what contract v1 serves:
         * Today (with notifications) and Notifications. Nothing is guessed.
         */
        fun contractV1Only(): CapabilityAnswer = CapabilityAnswer(
            features = mapOf(Module.TODAY to Access(true, false), Module.NOTIFICATIONS to Access(true, true)),
            contractVersion = "1",
        )

        fun parse(text: String): CapabilityAnswer {
            val json = parseObject(text)
            val contract = json.obj("contract")
            val features = json.obj("features").mapNotNull { (key, value) ->
                val module = Module.fromKey(key) ?: return@mapNotNull null // unknown feature: ignored
                val o = value as? kotlinx.serialization.json.JsonObject ?: throw JsonShapeException("feature is not an object")
                module to Access(o.bool("read"), o.bool("write"))
            }.toMap()
            val school = json.objOrNull("school")
            return CapabilityAnswer(
                features = features + (Module.TODAY to Access(true, false)),
                contractVersion = contract.str("version"),
                steps = contract.arrOrEmpty("steps").strings().toSet(),
                schoolName = school?.strOrNull("name"),
                schoolTimeZone = school?.strOrNull("timeZone"),
                schoolLocale = school?.strOrNull("locale"),
                schoolCurrency = school?.strOrNull("currency"),
                uploadMaxBytes = json.objOrNull("uploads")?.let { u -> u["maxBytes"]?.let { u.long("maxBytes") } },
            )
        }
    }
}

/**
 * Decides what the app shows: a feature the answer grants for reading, not paused by a
 * kill switch from the app config. The engine never grants anything the answer does not,
 * and every route still authorises on its own.
 */
class CapabilityEngine(
    private val answer: CapabilityAnswer,
    private val killSwitches: Set<Module> = emptySet(),
) {
    fun isVisible(module: Module): Boolean = module !in killSwitches && answer.features[module]?.read == true

    fun canWrite(module: Module): Boolean = isVisible(module) && answer.features[module]?.write == true

    fun visibleModules(): Set<Module> = Module.entries.filter(::isVisible).toSet()

    /** Students never see fees, whatever any answer says (platform rule CS-22). */
    fun isVisibleFor(role: Role, module: Module): Boolean {
        if (role == Role.STUDENT && module == Module.FEES) return false
        return isVisible(module)
    }
}
