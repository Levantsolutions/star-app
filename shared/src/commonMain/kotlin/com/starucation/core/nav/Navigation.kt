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
        Module.NOTIFICATIONS, Module.ANNOUNCEMENTS, Module.CALENDAR, Module.TIMETABLE,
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

    fun moreList(role: Role, engine: CapabilityEngine): List<Module> {
        val inBar = bottom.getValue(role).toSet()
        return moreOrder.filter { it !in inBar && engine.isVisibleFor(role, it) }
    }

    /** Raising a concern is reachable from Today for every role, when the school has the feature (the More entry is not built yet). */
    fun showsRaiseConcern(role: Role, engine: CapabilityEngine): Boolean = engine.isVisibleFor(role, Module.SAFEGUARDING_RAISE)

    const val MAX_ITEMS = 5
}
