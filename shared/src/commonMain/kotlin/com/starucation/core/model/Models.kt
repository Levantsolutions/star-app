package com.starucation.core.model

/** School roles as the platform names them. Platform staff accounts never use the app. */
enum class Role(val wire: String) {
    PRINCIPAL("PRINCIPAL"),
    VICE_PRINCIPAL("VICEPRINCIPAL"),
    BOARD("BOARD"),
    STAFF("STAFF"),
    TEACHER("TEACHER"),
    GUARDIAN("GUARDIAN"),
    STUDENT("STUDENT");

    val isAdministrator: Boolean get() = this == PRINCIPAL || this == VICE_PRINCIPAL || this == BOARD

    /** Family and student screens use the friendly face (Nunito) and roomier spacing. */
    val usesFamilyFace: Boolean get() = this == GUARDIAN || this == STUDENT

    companion object {
        fun fromWire(value: String): Role? = entries.firstOrNull { it.wire == value }

        /**
         * Roles contract v1 signs in. A pupil signs in only for testing, where the platform's pupil test switch is on
         * (step pupil); elsewhere the platform answers `student_web_only` and the app explains that pupils use the web.
         */
        val NATIVE: Set<Role> = setOf(PRINCIPAL, VICE_PRINCIPAL, BOARD, STAFF, TEACHER, GUARDIAN, STUDENT)
    }
}

/** The signed-in person, as `GET /api/v1/mobile/me` returns it. */
data class Me(
    val id: String,
    val name: String,
    val role: Role,
    val schoolName: String,
    /** ISO-8601 instant, or null when the platform sends none. */
    val expiresAt: String?,
    /**
     * Contract `User.schoolId` (MOBILE-USER-ID-SCOPE): the account's school, opaque. Compared for equality only, inside
     * [com.starucation.core.session.AccountScope]'s keys; never parsed, shown, logged or sent. Null while a server's
     * answer has none (D-199). User ids are unique only within a school.
     */
    val schoolId: String? = null,
) {
    /** The person's and the school's names, and the school's id, stay out of logs and crash text (SEC-8). */
    override fun toString(): String = "Me(id=$id, role=$role, expiresAt=$expiresAt)"
}

/** Contract v1 `Notification`. `body` is user text: plain text with automatic direction, never HTML. */
data class NotificationItem(
    val id: String,
    val type: String,
    val body: String,
    /** A web path on the school's address, or null. Opened in the browser only when [route] names no screen the app has. */
    val link: String?,
    /** ISO-8601 instant, or null while unread. */
    val readAt: String?,
    /** ISO-8601 instant. */
    val createdAt: String,
    /** The app screen this notification opens (step 1.1), or null: then [link] is the only way on. */
    val route: NotificationRoute? = null,
) {
    val read: Boolean get() = readAt != null

    /** The body is user text (it can name a pupil): out of logs and crash text (SEC-8). */
    override fun toString(): String = "NotificationItem(id=$id, type=$type, read=$read, route=${route?.screen})"
}

/**
 * Contract v1 `Notification.route`: `{ screen, id? }`. [id] is a hint only; the screen's own route authorizes again,
 * so another school's or a withdrawn item reads as missing there. Kept only when it fits the contract's id pattern.
 */
data class NotificationRoute(val screen: String, val id: String?)

data class NotificationPage(
    val items: List<NotificationItem>,
    val unread: Int,
    /** Cursor for the next page, or null at the end. */
    val next: String?,
)

/**
 * A money amount exactly as the platform sends it: integer minor units plus an
 * ISO 4217 currency code. Never a floating-point number.
 */
data class Money(val minor: Long, val currency: String)

/**
 * A calendar date (due date, holiday). It is not an instant and never shifts
 * across time zones.
 */
data class CalendarDate(val year: Int, val month: Int, val day: Int) : Comparable<CalendarDate> {
    init {
        require(month in 1..12) { "month out of range" }
        require(day in 1..daysInMonth(year, month)) { "day out of range" }
    }

    override fun compareTo(other: CalendarDate): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day })

    fun iso(): String = "${year.toString().padStart(4, '0')}-${month.pad2()}-${day.pad2()}"

    companion object {
        /** Parses `YYYY-MM-DD` only. A full timestamp is rejected, so no zone conversion can creep in. */
        fun parse(value: String): CalendarDate {
            val m = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(value)
                ?: throw IllegalArgumentException("not a calendar date")
            return CalendarDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }

        fun isLeap(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

        fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeap(year)) 29 else 28
            else -> throw IllegalArgumentException("month out of range")
        }
    }
}

private fun Int.pad2() = toString().padStart(2, '0')
