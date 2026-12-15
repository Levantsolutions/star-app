package com.starucation.core.api

import com.starucation.core.net.HttpMethod

/**
 * The routes open to the app token, contract v1 (docs/PROMPT.md section 5).
 *
 * This list is the only place routes are written down. The client refuses to
 * call anything else, and the contract test checks this list against the
 * platform's machine-readable contract once it is available to the build
 * (see docs/HANDOFF.md). New routes join here only when the platform contract
 * lists them; screens for planned routes switch on through the capability
 * answer, not by editing this list in a hurry.
 */
/** [retries] false: the client never repeats this call by itself, even a GET (a payment's result: 429 says "try again shortly"). */
data class Route(val method: HttpMethod, val path: String, val retries: Boolean = true)

object ContractV1 {
    const val VERSION = "1"

    val SIGN_IN = Route(HttpMethod.POST, "/api/auth/native/sign-in")
    val SECOND_STEP = Route(HttpMethod.POST, "/api/auth/native/second-step")
    val SIGN_OUT = Route(HttpMethod.POST, "/api/auth/native/sign-out")

    val ME = Route(HttpMethod.GET, "/api/v1/mobile/me")
    val NOTIFICATIONS = Route(HttpMethod.GET, "/api/v1/mobile/notifications")
    val NOTIFICATIONS_READ = Route(HttpMethod.POST, "/api/v1/mobile/notifications/read")
    val DEVICE_PUT = Route(HttpMethod.PUT, "/api/v1/mobile/device")
    val DEVICE_DELETE = Route(HttpMethod.DELETE, "/api/v1/mobile/device")

    // Step 1.1: capabilities and step-up.
    val CAPABILITIES = Route(HttpMethod.GET, "/api/v1/mobile/capabilities")
    val STEP_UP = Route(HttpMethod.POST, "/api/v1/mobile/step-up")

    // Step 1.7: two-step set-up, temporary password, password change, recovery codes.
    val TWO_STEP_ENROL = Route(HttpMethod.POST, "/api/auth/native/two-step/enrol")
    val TWO_STEP_CONFIRM = Route(HttpMethod.POST, "/api/auth/native/two-step/confirm")
    val NATIVE_PASSWORD = Route(HttpMethod.POST, "/api/auth/native/password")
    val ACCOUNT_PASSWORD = Route(HttpMethod.POST, "/api/v1/mobile/account/password")
    val ACCOUNT_RECOVERY_CODES = Route(HttpMethod.POST, "/api/v1/mobile/account/recovery-codes")

    // Step 1.2 (wiring step 3a): the guardian's overview, one child's page and the announcements.
    val FAMILY_OVERVIEW = Route(HttpMethod.GET, "/api/v1/mobile/family/overview")
    val FAMILY_CHILD = Route(HttpMethod.GET, "/api/v1/mobile/family/children/{id}")
    val ANNOUNCEMENTS = Route(HttpMethod.GET, "/api/v1/mobile/announcements")

    // Step 1.2 (wiring step 3c-1): the children's published timetable.
    val TIMETABLE = Route(HttpMethod.GET, "/api/v1/mobile/timetable")

    // Step pupil (wiring step 5): a pupil's own overview, work, graded work and timetable. STUDENT tokens only, and
    // only where the platform's pupil test switch is on.
    val PUPIL_OVERVIEW = Route(HttpMethod.GET, "/api/v1/mobile/pupil/overview")
    val PUPIL_WORK = Route(HttpMethod.GET, "/api/v1/mobile/pupil/work")
    val PUPIL_PROGRESS = Route(HttpMethod.GET, "/api/v1/mobile/pupil/progress")
    val PUPIL_TIMETABLE = Route(HttpMethod.GET, "/api/v1/mobile/pupil/timetable")

    // Step 1.2 (wiring step 3c-2): a month of the family calendar.
    val CALENDAR = Route(HttpMethod.GET, "/api/v1/mobile/calendar")

    // Step 1.2 (wiring step 3c-3): the family's school week, feeding a guardian's Today.
    val FAMILY_WEEK = Route(HttpMethod.GET, "/api/v1/mobile/family/week")

    // Step 1.2 (wiring step 3d-1): the events the children see, one event, and a reply for one child.
    val EVENTS = Route(HttpMethod.GET, "/api/v1/mobile/events")
    val EVENT = Route(HttpMethod.GET, "/api/v1/mobile/events/{id}")
    val EVENT_REPLY = Route(HttpMethod.POST, "/api/v1/mobile/events/{id}/reply")

    // Step 1.2 (wiring step 3d-2): the forms list, one form, and signing a permission slip (step-up `consent.sign`).
    val FORMS = Route(HttpMethod.GET, "/api/v1/mobile/forms")
    val FORM = Route(HttpMethod.GET, "/api/v1/mobile/forms/{id}")
    val FORM_SLIP = Route(HttpMethod.POST, "/api/v1/mobile/forms/{id}/slip")

    // Step 1.2 (wiring step 3d-3a): the guardian's absence notices and pickup changes, and cancelling one.
    val FAMILY_NOTICES = Route(HttpMethod.GET, "/api/v1/mobile/family/notices")
    val FAMILY_NOTICE_CANCEL = Route(HttpMethod.PATCH, "/api/v1/mobile/family/notices/{id}")

    // Wiring step 3d-3b: a new absence notice or pickup change.
    val FAMILY_NOTICE_CREATE = Route(HttpMethod.POST, "/api/v1/mobile/family/notices")

    // Step 1.2 (wiring step 3d-4a): one page of a folder of the school inbox.
    val INBOX = Route(HttpMethod.GET, "/api/v1/mobile/inbox")

    // Wiring step 3d-4b: a reply to a message in the inbox.
    val INBOX_SEND = Route(HttpMethod.POST, "/api/v1/mobile/inbox")

    // NATIVE-INBOX-RECIPIENTS-1 (feature `inbox`, after step 1.9): whom a new message may go to (D-119).
    val INBOX_RECIPIENTS = Route(HttpMethod.GET, "/api/v1/mobile/inbox/recipients")

    // Step 1.2 (wiring step 4a): the fees of the guardian's linked children, read only.
    val FEES = Route(HttpMethod.GET, "/api/v1/mobile/fees")

    // Step 1.5 (wiring step 4b): paying one invoice through the school's hosted card checkout, and reading its result.
    val FEES_CHECKOUT = Route(HttpMethod.POST, "/api/v1/mobile/fees/checkout")
    val FEES_CHECKOUT_STATUS = Route(HttpMethod.GET, "/api/v1/mobile/fees/checkout/{id}", retries = false)

    // Step 1.4 (wiring step 6a): a teacher's classes, rosters and daily registers. Saving a register replaces the day's
    // marks of the rows sent, so the PUT is idempotent.
    val TEACHER_CLASSES = Route(HttpMethod.GET, "/api/v1/mobile/teacher/classes")
    val TEACHER_ROSTER = Route(HttpMethod.GET, "/api/v1/mobile/teacher/roster")
    val TEACHER_ATTENDANCE = Route(HttpMethod.GET, "/api/v1/mobile/teacher/attendance")
    val TEACHER_ATTENDANCE_SAVE = Route(HttpMethod.PUT, "/api/v1/mobile/teacher/attendance")

    // Step 1.4 (wiring step 6b): a teacher's assessments and grading queue, read only. Marking stays on the web.
    val TEACHER_ASSIGNMENTS = Route(HttpMethod.GET, "/api/v1/mobile/teacher/assignments")
    val TEACHER_GRADING_QUEUE = Route(HttpMethod.GET, "/api/v1/mobile/teacher/grading-queue")

    // Step 1.3 part 1 (expenses) and step 1.6 (receipts), wiring step 7a. No route here is repeated on its own.
    val EXPENSES = Route(HttpMethod.GET, "/api/v1/mobile/expenses")
    val EXPENSE_CREATE = Route(HttpMethod.POST, "/api/v1/mobile/expenses")
    val EXPENSE = Route(HttpMethod.GET, "/api/v1/mobile/expenses/{id}")
    val EXPENSE_RECEIPTS = Route(HttpMethod.PATCH, "/api/v1/mobile/expenses/{id}")
    val EXPENSE_RECEIPT_UPLOAD = Route(HttpMethod.POST, "/api/v1/mobile/expenses/receipts")
    val EXPENSE_SUBMIT = Route(HttpMethod.POST, "/api/v1/mobile/expenses/{id}/submit")
    val EXPENSE_DECIDE = Route(HttpMethod.POST, "/api/v1/mobile/expenses/{id}/decide")

    // Step 1.3 part 1 (leave) and part 2 (family notices to the office), wiring step 7b. No write here is repeated on its own.
    val LEAVE = Route(HttpMethod.GET, "/api/v1/mobile/leave")
    val LEAVE_CREATE = Route(HttpMethod.POST, "/api/v1/mobile/leave")
    val LEAVE_ACTION = Route(HttpMethod.PATCH, "/api/v1/mobile/leave")
    val LEAVE_CALENDAR = Route(HttpMethod.GET, "/api/v1/mobile/leave/calendar")
    val STAFF_NOTICES = Route(HttpMethod.GET, "/api/v1/mobile/school/family-notices")
    val STAFF_NOTICE_ACTION = Route(HttpMethod.PATCH, "/api/v1/mobile/school/family-notices")

    // Step 1.3 (event fee reviews), wiring step 7c. The review is never repeated on its own.
    val FEE_REVIEWS = Route(HttpMethod.GET, "/api/v1/mobile/events/fee-reviews")
    val FEE_REVIEW = Route(HttpMethod.POST, "/api/v1/mobile/events/{id}/fee/review")

    // Step chat (guardians' conversations), wiring step 8a: read and block. The reads are polled, so the client never
    // repeats one by itself (the next tick is the retry); the block is a POST and never repeated either.
    val CHAT = Route(HttpMethod.GET, "/api/v1/mobile/chat", retries = false)
    val CHAT_THREAD = Route(HttpMethod.GET, "/api/v1/mobile/chat/{id}", retries = false)
    val CHAT_BLOCK = Route(HttpMethod.POST, "/api/v1/mobile/chat/{id}/block")

    // Wiring step 8b: a message, into a conversation or to a contact. A POST, never repeated by the client.
    val CHAT_SEND = Route(HttpMethod.POST, "/api/v1/mobile/chat")

    // Step 1.3 part 2b (signing documents), wiring step 8c. Opening a session records it as viewed, which the platform
    // does once, so the reads may be repeated; the signature is a POST and never repeated by the client.
    val SIGNING = Route(HttpMethod.GET, "/api/v1/mobile/signing")
    val SIGNING_SESSION = Route(HttpMethod.GET, "/api/v1/mobile/signing/{id}")
    // Never repeated by the client: a document can be large, and a person on a slow link asks again themselves.
    val SIGNING_DOCUMENT = Route(HttpMethod.GET, "/api/v1/mobile/signing/{id}/document", retries = false)
    val SIGNING_SIGN = Route(HttpMethod.POST, "/api/v1/mobile/signing/{id}/sign")

    val routes: Set<Route> = setOf(
        SIGN_IN, SECOND_STEP, SIGN_OUT,
        ME, NOTIFICATIONS, NOTIFICATIONS_READ, DEVICE_PUT, DEVICE_DELETE,
        CAPABILITIES, STEP_UP,
        TWO_STEP_ENROL, TWO_STEP_CONFIRM, NATIVE_PASSWORD, ACCOUNT_PASSWORD, ACCOUNT_RECOVERY_CODES,
        FAMILY_OVERVIEW, FAMILY_CHILD, ANNOUNCEMENTS, TIMETABLE, CALENDAR, FAMILY_WEEK,
        EVENTS, EVENT, EVENT_REPLY,
        FORMS, FORM, FORM_SLIP,
        FAMILY_NOTICES, FAMILY_NOTICE_CANCEL, FAMILY_NOTICE_CREATE,
        INBOX, INBOX_SEND, INBOX_RECIPIENTS,
        FEES, FEES_CHECKOUT, FEES_CHECKOUT_STATUS,
        PUPIL_OVERVIEW, PUPIL_WORK, PUPIL_PROGRESS, PUPIL_TIMETABLE,
        TEACHER_CLASSES, TEACHER_ROSTER, TEACHER_ATTENDANCE, TEACHER_ATTENDANCE_SAVE,
        TEACHER_ASSIGNMENTS, TEACHER_GRADING_QUEUE,
        EXPENSES, EXPENSE_CREATE, EXPENSE, EXPENSE_RECEIPTS, EXPENSE_RECEIPT_UPLOAD, EXPENSE_SUBMIT, EXPENSE_DECIDE,
        LEAVE, LEAVE_CREATE, LEAVE_ACTION, LEAVE_CALENDAR, STAFF_NOTICES, STAFF_NOTICE_ACTION,
        FEE_REVIEWS, FEE_REVIEW,
        CHAT, CHAT_THREAD, CHAT_BLOCK, CHAT_SEND,
        SIGNING, SIGNING_SESSION, SIGNING_DOCUMENT, SIGNING_SIGN,
    )

    /** Notification page size bounds from the contract. */
    val NOTIFICATION_LIMIT = 1..50
    const val NOTIFICATION_LIMIT_DEFAULT = 20
    val MARK_READ_IDS = 1..100

    /** Announcements page size bounds (step 1.2). */
    val ANNOUNCEMENT_LIMIT = 1..200
}
