package com.starucation.core.capability

/**
 * The platform's feature keys (capability answer `features`, contract v1) and the app areas each one opens.
 *
 * A module shows in real mode only when the answer lists one of its keys AND the app has wired that key's
 * routes ([WIRED]). A key the answer lists but the app has not wired yet keeps its area hidden, so a person
 * never reaches a screen the app cannot fill. Keys are never renamed or reused on the platform.
 */
object PlatformFeatures {
    const val NOTIFICATIONS = "notifications"
    const val STEP_UP = "stepup"
    const val ACCOUNT_PASSWORD = "account.password"
    const val ACCOUNT_RECOVERY = "account.recovery"
    const val FAMILY = "family"
    const val ANNOUNCEMENTS = "announcements"
    const val TIMETABLE = "timetable"
    const val CALENDAR = "calendar"
    const val EVENTS = "events"
    const val FORMS = "forms"
    const val NOTICES = "notices"
    const val INBOX = "inbox"
    const val FEES = "fees"
    const val FEES_CHECKOUT = "fees.checkout"
    const val PUPIL = "pupil"
    const val TEACHER_CLASSES = "teacher.classes"
    const val TEACHER_ATTENDANCE = "teacher.attendance"
    const val TEACHER_ASSIGNMENTS = "teacher.assignments"
    const val TEACHER_GRADING = "teacher.grading"
    const val EXPENSES = "expenses"
    const val LEAVE = "leave"
    const val APPROVALS = "approvals"
    const val EVENTS_FEES = "events.fees"
    const val CHAT = "chat"
    /** Wired in step 8c: the core in 8c-1, the screens in 8c-2. */
    const val SIGNING = "signing"

    /** The step that brings two-step set-up and the temporary-password change into the app. */
    const val STEP_ACCOUNT = "1.7"

    /**
     * Platform key to the app areas it opens. Keys that open no area of their own are absent: step-up, account,
     * `family`, which fills home (the children and each child's page) rather than an area, and `notices`, which shows on
     * home and each child's page.
     */
    val MODULES: Map<String, Set<Module>> = mapOf(
        NOTIFICATIONS to setOf(Module.NOTIFICATIONS),
        CALENDAR to setOf(Module.CALENDAR),
        EVENTS to setOf(Module.EVENTS),
        TIMETABLE to setOf(Module.TIMETABLE),
        ANNOUNCEMENTS to setOf(Module.ANNOUNCEMENTS),
        FORMS to setOf(Module.FORMS),
        FEES to setOf(Module.FEES),
        INBOX to setOf(Module.MESSAGES),
        CHAT to setOf(Module.CHAT),
        PUPIL to setOf(Module.HOMEWORK, Module.GRADES, Module.TIMETABLE),
        EXPENSES to setOf(Module.EXPENSES),
        LEAVE to setOf(Module.LEAVE),
        APPROVALS to setOf(Module.APPROVALS),
        // Fee reviews show on the approvals screen, so a principal with only `events.fees` still sees it.
        EVENTS_FEES to setOf(Module.APPROVALS),
        SIGNING to setOf(Module.SIGNATURES),
        TEACHER_CLASSES to setOf(Module.CLASSES),
        TEACHER_ATTENDANCE to setOf(Module.ATTENDANCE),
        TEACHER_ASSIGNMENTS to setOf(Module.HOMEWORK),
        TEACHER_GRADING to setOf(Module.GRADES),
    )

    /** Every platform feature key the app knows; a kill switch with one of these acts only as that key (SEC-1). */
    val KEYS: Set<String> = setOf(
        NOTIFICATIONS, STEP_UP, ACCOUNT_PASSWORD, ACCOUNT_RECOVERY, FAMILY, ANNOUNCEMENTS, TIMETABLE, CALENDAR, EVENTS, FORMS,
        NOTICES, INBOX, FEES, FEES_CHECKOUT, PUPIL, TEACHER_CLASSES, TEACHER_ATTENDANCE, TEACHER_ASSIGNMENTS, TEACHER_GRADING,
        EXPENSES, LEAVE, APPROVALS, EVENTS_FEES, CHAT, SIGNING,
    )

    /** Keys whose routes real mode calls today. Each wiring PR adds its keys here (docs/HANDOFF.md). */
    val WIRED: Set<String> = setOf(
        NOTIFICATIONS, FAMILY, ANNOUNCEMENTS, TIMETABLE, CALENDAR, EVENTS, FORMS, NOTICES, INBOX, FEES, FEES_CHECKOUT, PUPIL,
        TEACHER_CLASSES, TEACHER_ATTENDANCE, TEACHER_ASSIGNMENTS, TEACHER_GRADING, EXPENSES, LEAVE, APPROVALS, EVENTS_FEES,
        CHAT, SIGNING,
    )

    /** The app areas the answer opens, limited to [wired] keys. Several keys on one area combine their access. */
    fun modules(features: Map<String, Access>, wired: Set<String> = WIRED): Map<Module, Access> {
        val out = mutableMapOf<Module, Access>()
        for ((key, access) in features) {
            if (key !in wired || !access.read) continue
            for (module in MODULES[key].orEmpty()) {
                val held = out[module]
                out[module] = if (held == null) access else Access(true, held.write || access.write)
            }
        }
        return out
    }
}
