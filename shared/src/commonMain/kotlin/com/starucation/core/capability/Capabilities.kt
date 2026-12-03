package com.starucation.core.capability

import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.objOrNull
import com.starucation.core.json.parseObject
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

/**
 * What the platform says this person, at this school, may see.
 * Comes from the capability endpoint (APIs needed #2). Until that endpoint
 * exists, [CapabilityAnswer.contractV1Only] is used: it opens only what contract
 * v1 serves and decides nothing about permissions itself.
 */
data class CapabilityAnswer(
    /** Modules the platform allows for this role and person. */
    val allowedModules: Set<Module>,
    /** Modules the school has switched on. */
    val schoolModules: Set<Module>,
    /** Modules whose routes are open to the app token. */
    val openToApp: Set<Module>,
    /** Fine-grained actions, e.g. "announcements.post", "attendance.take". */
    val actions: Set<String>,
    val schoolLanguage: String?,
    val schoolTimeZone: String?,
    val theme: String?,
    val contractVersion: String,
) {
    companion object {
        /**
         * Today's real-mode answer: the five v1 data routes back Today (with
         * notifications only), notifications and settings. Raising a concern needs
         * its route opened before it can show in real mode.
         */
        fun contractV1Only(): CapabilityAnswer {
            val v1 = setOf(Module.TODAY, Module.NOTIFICATIONS)
            return CapabilityAnswer(v1, v1, v1, emptySet(), null, null, null, "1")
        }

        /**
         * PROPOSED SHAPE, pending the platform (docs/APIS-NEEDED.md #2):
         * `{contractVersion, modules:{allowed:[], school:[], app:[]}, actions:[], school:{language, timeZone, theme}}`.
         * Unknown module keys are ignored so the platform can add modules before the app knows them.
         */
        fun parse(text: String): CapabilityAnswer {
            val json = parseObject(text)
            val modules = json.objOrNull("modules") ?: throw JsonShapeException("missing modules")
            fun set(name: String) = modules.arrOrEmpty(name).strings().mapNotNull(Module::fromKey).toSet()
            val school = json.objOrNull("school")
            return CapabilityAnswer(
                allowedModules = set("allowed"),
                schoolModules = set("school"),
                openToApp = set("app"),
                actions = json.arrOrEmpty("actions").strings().toSet(),
                schoolLanguage = school?.strOrNull("language"),
                schoolTimeZone = school?.strOrNull("timeZone"),
                theme = school?.strOrNull("theme"),
                contractVersion = json.str("contractVersion"),
            )
        }
    }
}

/**
 * Decides what the app shows. A module is shown only when the platform allows
 * it for the person, the school has it on, and its API is open to the app
 * (section 4). Kill switches from the nightly update pause a module on top.
 * The engine never grants anything the answer does not.
 */
class CapabilityEngine(
    private val answer: CapabilityAnswer,
    private val killSwitches: Set<Module> = emptySet(),
) {
    /** In demo mode the answer comes from the demo dataset's own capability block; the rules are the same. */
    fun isVisible(module: Module): Boolean {
        if (module in killSwitches) return false
        return module in answer.allowedModules && module in answer.schoolModules && module in answer.openToApp
    }

    fun can(action: String): Boolean = action in answer.actions

    fun visibleModules(): Set<Module> = Module.entries.filter(::isVisible).toSet()

    /** Students never see fees, whatever any answer says (platform rule, section 4.1 and 16). */
    fun isVisibleFor(role: Role, module: Module): Boolean {
        if (role == Role.STUDENT && module == Module.FEES) return false
        return isVisible(module)
    }
}
