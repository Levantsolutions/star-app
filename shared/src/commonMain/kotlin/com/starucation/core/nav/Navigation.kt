package com.starucation.core.nav

import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.model.Role

/** A slot in the bottom bar. MORE is always last. */
sealed interface BottomItem {
    data class Feature(val module: Module) : BottomItem
    data object More : BottomItem
}

/**
 * Bottom bar per role (section 13.2), at most five items. Items the capability
 * engine hides drop out; More stays.
 */
object RoleNavigation {
    private val bottom: Map<Role, List<Module>> = mapOf(
        Role.GUARDIAN to listOf(Module.TODAY, Module.CALENDAR, Module.MESSAGES, Module.FEES),
        Role.STUDENT to listOf(Module.TODAY, Module.TIMETABLE, Module.HOMEWORK, Module.MESSAGES),
        Role.TEACHER to listOf(Module.TODAY, Module.CLASSES, Module.ATTENDANCE, Module.MESSAGES),
        Role.STAFF to listOf(Module.TODAY, Module.APPROVALS, Module.MESSAGES, Module.CALENDAR),
        Role.PRINCIPAL to listOf(Module.TODAY, Module.APPROVALS, Module.MESSAGES, Module.CALENDAR),
        Role.VICE_PRINCIPAL to listOf(Module.TODAY, Module.APPROVALS, Module.MESSAGES, Module.CALENDAR),
        Role.BOARD to listOf(Module.TODAY, Module.APPROVALS, Module.MESSAGES, Module.CALENDAR),
    )

    /**
     * Order of the remaining modules in More. Placeholder order until the
     * platform's navigation order can be read (docs/HANDOFF.md).
     */
    private val moreOrder: List<Module> = listOf(
        Module.NOTIFICATIONS, Module.ANNOUNCEMENTS, Module.CALENDAR, Module.EVENTS, Module.TIMETABLE,
        Module.HOMEWORK, Module.ATTENDANCE, Module.GRADES, Module.CLASSES, Module.CHAT,
        Module.DOCUMENTS, Module.FORMS, Module.POLICIES, Module.SIGNATURES, Module.SEND_FOR_SIGNATURE,
        Module.FEES, Module.EXPENSES, Module.EXPENSE_APPROVALS, Module.LEAVE, Module.HR,
        Module.APPROVALS, Module.REPORTS, Module.SAFEGUARDING_HANDLE,
    )

    fun bottomBar(role: Role, engine: CapabilityEngine): List<BottomItem> {
        val items = bottom.getValue(role)
            .filter { it == Module.TODAY || engine.isVisibleFor(role, it) }
            .map { BottomItem.Feature(it) }
        return (items + BottomItem.More).take(MAX_ITEMS)
    }

    /**
     * One entry per task (owner, Step B): expense claims wait in Approvals with every other request, and Documents
     * to sign is the documents entry. The second of each pair shows only when the first is not there.
     */
    private val shownInstead: Map<Module, Module> = mapOf(
        Module.EXPENSE_APPROVALS to Module.APPROVALS,
        Module.DOCUMENTS to Module.SIGNATURES,
    )

    fun moreList(role: Role, engine: CapabilityEngine): List<Module> {
        val inBar = bottom.getValue(role).toSet()
        return moreOrder.filter { m ->
            m !in inBar && engine.isVisibleFor(role, m) && shownInstead[m]?.let { engine.isVisibleFor(role, it) } != true
        }
    }

    /** Raising a concern is reachable from Today for every role, when the school has the feature (the More entry is not built yet). */
    fun showsRaiseConcern(role: Role, engine: CapabilityEngine): Boolean = engine.isVisibleFor(role, Module.SAFEGUARDING_RAISE)

    const val MAX_ITEMS = 5
}
