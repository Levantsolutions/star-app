package com.starucation.core.demo

import com.starucation.core.capability.Module
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.boolOrFalse
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.long
import com.starucation.core.json.objects
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import kotlinx.serialization.json.JsonObject

/**
 * The made-up dataset for sales demonstrations (section 0.1.3). Every name in
 * it is invented. Dates are stored as offsets from "today" so the demo never
 * goes stale. Schema version [SCHEMA]; a bundle with another schema resets demo
 * progress with a notice.
 */
data class DemoDataset(
    val schema: Int,
    val schools: List<DemoSchool>,
    val personas: List<DemoPersona>,
    val children: List<DemoChild>,
    val classes: List<DemoClass>,
    val pupils: List<DemoPupil>,
    val lessons: List<DemoLesson>,
    val homework: List<DemoHomework>,
    val notifications: List<DemoNotification>,
    val messages: List<DemoMessage>,
    val invoices: List<DemoInvoice>,
    val signRequests: List<DemoTask>,
    val forms: List<DemoTask>,
    val expenseClaims: List<DemoExpense>,
    val leave: List<DemoLeave>,
    val approvals: List<DemoApproval>,
    /** Each school's expense categories, the platform's five, named in the school's data language. */
    val expenseCategories: List<DemoCategory> = emptyList(),
    /** Each school's announcements, newest first, from the platform's demo dataset. */
    val announcements: List<DemoAnnouncement> = emptyList(),
    /** Each student persona's graded work, newest first (wiring step 5). */
    val grades: List<DemoGrade> = emptyList(),
) {
    fun school(id: String) = schools.first { it.id == id }
    fun personasOf(schoolId: String) = personas.filter { it.schoolId == schoolId }

    companion object {
        const val SCHEMA = 1

        fun parse(text: String): DemoDataset {
            val j = parseObject(text)
            val schema = j.int("schema")
            if (schema != SCHEMA) throw JsonShapeException("unknown demo schema")
            val data = DemoDataset(
                schema = schema,
                schools = j.arr("schools").objects().map(DemoSchool::from),
                personas = j.arr("personas").objects().map(DemoPersona::from),
                children = j.arrOrEmpty("children").objects().map(DemoChild::from),
                classes = j.arrOrEmpty("classes").objects().map(DemoClass::from),
                pupils = j.arrOrEmpty("pupils").objects().map(DemoPupil::from),
                lessons = j.arrOrEmpty("lessons").objects().map(DemoLesson::from),
                homework = j.arrOrEmpty("homework").objects().map(DemoHomework::from),
                notifications = j.arrOrEmpty("notifications").objects().map(DemoNotification::from),
                messages = j.arrOrEmpty("messages").objects().map(DemoMessage::from),
                invoices = j.arrOrEmpty("invoices").objects().map(DemoInvoice::from),
                signRequests = j.arrOrEmpty("signRequests").objects().map(DemoTask::from),
                forms = j.arrOrEmpty("forms").objects().map(DemoTask::from),
                expenseClaims = j.arrOrEmpty("expenseClaims").objects().map(DemoExpense::from),
                leave = j.arrOrEmpty("leave").objects().map(DemoLeave::from),
                approvals = j.arrOrEmpty("approvals").objects().map(DemoApproval::from),
                expenseCategories = j.arrOrEmpty("expenseCategories").objects().map(DemoCategory::from),
                announcements = j.arrOrEmpty("announcements").objects().map(DemoAnnouncement::from),
                grades = j.arrOrEmpty("grades").objects().map(DemoGrade::from),
            )
            data.validate()
            return data
        }
    }

    private fun validate() {
        if (schools.size != 3) throw JsonShapeException("the demo has exactly three schools")
        val schoolIds = schools.map { it.id }.toSet()
        val ids = (personas.map { it.id } + children.map { it.id })
        if (ids.size != ids.toSet().size) throw JsonShapeException("duplicate demo id")
        val known = ids.toSet() + children.map { it.id }
        personas.forEach { p ->
            if (p.role == Role.STUDENT && p.pupilId == null) throw JsonShapeException("student persona needs a pupil")
            if (p.schoolId !in schoolIds) throw JsonShapeException("persona in unknown school")
            if (p.children.any { it !in known }) throw JsonShapeException("unknown child")
        }
        schools.forEach { s ->
            val roles = personasOf(s.id).map { it.role }.toSet()
            if (roles != Role.entries.toSet()) throw JsonShapeException("each demo school needs one persona per role")
        }
        val owners = listOf(lessons.map { it.forId }, homework.map { it.forId }, notifications.map { it.forId },
            messages.map { it.forId }, invoices.map { it.forId }, signRequests.map { it.forId }, forms.map { it.forId },
            expenseClaims.map { it.forId }, leave.map { it.forId }, approvals.map { it.forId }, grades.map { it.forId }).flatten()
        if (owners.any { it !in known }) throw JsonShapeException("item for unknown person")
        if (grades.any { it.total <= 0 || it.grade < 0 }) throw JsonShapeException("demo grade needs a total above zero")
        if (announcements.any { it.schoolId !in schoolIds }) throw JsonShapeException("announcement in unknown school")
    }
}

/**
 * [language] is the interface language; [dataLanguage] the records' (the Lycée: English labels, French data); [locale]
 * the school's locale tag from the platform's own demo file, as a real school's capability answer gives `school.locale`
 * (I10b, D-373: the timetable's week starts by it).
 */
data class DemoSchool(
    val id: String, val name: String, val language: String, val dataLanguage: String, val rtl: Boolean,
    val timeZone: String, val currency: String, val theme: String, val modules: Set<Module>, val locale: String? = null,
) {
    companion object {
        fun from(o: JsonObject) = DemoSchool(
            id = o.str("id"), name = o.str("name"), language = o.str("language"),
            dataLanguage = o.strOrNull("dataLanguage") ?: o.str("language"), rtl = o.boolOrFalse("rtl"),
            timeZone = o.str("timeZone"), currency = o.str("currency"), theme = o.str("theme"),
            modules = o.arr("modules").strings().mapNotNull(Module::fromKey).toSet(),
            locale = o.strOrNull("locale"),
        )
    }
}

/** A student persona sees the records of [pupilId], one of the platform dataset's pupils. */
data class DemoPersona(val id: String, val schoolId: String, val role: Role, val name: String, val children: List<String>, val pupilId: String? = null) {
    companion object {
        fun from(o: JsonObject) = DemoPersona(
            id = o.str("id"), schoolId = o.str("schoolId"),
            role = Role.fromWire(o.str("role")) ?: throw JsonShapeException("unknown role"),
            name = o.str("name"), children = o.arrOrEmpty("children").strings(), pupilId = o.strOrNull("pupilId"),
        )
    }
}

data class DemoChild(val id: String, val schoolId: String, val name: String, val className: String) {
    companion object {
        fun from(o: JsonObject) = DemoChild(o.str("id"), o.str("schoolId"), o.str("name"), o.str("className"))
    }
}

/** [weekday] is ISO: Monday 1 to Friday 5, from the platform's five-day timetable. */
data class DemoLesson(
    val forId: String, val weekday: Int, val start: String, val end: String, val subject: String,
    val room: String?, val teacher: String?, val classId: String? = null,
) {
    companion object {
        fun from(o: JsonObject) = DemoLesson(
            o.str("for"), o.int("weekday"), clock(o.str("start")), clock(o.str("end")), o.str("subject"), o.strOrNull("room"),
            o.strOrNull("teacher"), o.strOrNull("classId"),
        )

        private val CLOCK = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")

        /** A lesson's time as the timetable reads it ("09:25"); anything else is refused here, never later (D-186). */
        private fun clock(value: String): String = value.takeIf(CLOCK::matches) ?: throw JsonShapeException("not a lesson time")
    }
}

/** A class the demo teacher teaches. */
data class DemoClass(val id: String, val schoolId: String, val name: String) {
    companion object {
        fun from(o: JsonObject) = DemoClass(o.str("id"), o.str("schoolId"), o.str("name"))
    }
}

/** A pupil on a demo class register. */
data class DemoPupil(val id: String, val classId: String, val name: String) {
    companion object {
        fun from(o: JsonObject) = DemoPupil(o.str("id"), o.str("classId"), o.str("name"))
    }
}

data class DemoHomework(val id: String, val forId: String, val subject: String, val title: String, val dueInDays: Int) {
    companion object {
        fun from(o: JsonObject) = DemoHomework(o.str("id"), o.str("for"), o.str("subject"), o.str("title"), o.int("dueInDays"))
    }
}

/** A pupil's graded work. [feedback] is the teacher's note, absent when there is none. */
data class DemoGrade(
    val id: String, val forId: String, val task: String, val className: String, val grade: Int, val total: Int,
    val feedback: String?, val daysAgo: Int,
) {
    companion object {
        fun from(o: JsonObject) = DemoGrade(
            o.str("id"), o.str("for"), o.str("task"), o.str("class"), o.int("grade"), o.int("total"), o.strOrNull("feedback"), o.int("daysAgo"),
        )
    }
}

data class DemoNotification(val id: String, val forId: String, val title: String, val body: String?, val hoursAgo: Int, val read: Boolean) {
    companion object {
        fun from(o: JsonObject) = DemoNotification(o.str("id"), o.str("for"), o.str("title"), o.strOrNull("body"), o.int("hoursAgo"), o.boolOrFalse("read"))
    }
}

data class DemoMessage(val id: String, val forId: String, val from: String, val subject: String, val hoursAgo: Int, val unread: Boolean) {
    companion object {
        fun from(o: JsonObject) = DemoMessage(o.str("id"), o.str("for"), o.str("from"), o.str("subject"), o.int("hoursAgo"), o.boolOrFalse("unread"))
    }
}

data class DemoInvoice(val id: String, val forId: String, val title: String, val amount: Money, val dueInDays: Int, val paid: Boolean) {
    companion object {
        fun from(o: JsonObject) = DemoInvoice(
            o.str("id"), o.str("for"), o.str("title"), Money(o.long("amountMinor"), o.str("currency")), o.int("dueInDays"), o.boolOrFalse("paid"),
        )
    }
}

/** A document to sign or a form to fill. */
data class DemoTask(val id: String, val forId: String, val title: String, val dueInDays: Int?) {
    companion object {
        fun from(o: JsonObject) = DemoTask(o.str("id"), o.str("for"), o.str("title"), o.intOrNull("dueInDays"))
    }
}

data class DemoExpense(
    val id: String, val forId: String, val title: String, val amount: Money, val status: String,
    val category: String? = null, val incurredDaysAgo: Int? = null,
) {
    companion object {
        fun from(o: JsonObject) = DemoExpense(
            o.str("id"), o.str("for"), o.str("title"), Money(o.long("amountMinor"), o.str("currency")), o.str("status"),
            o.strOrNull("category"), o.intOrNull("incurredDaysAgo"),
        )
    }
}

data class DemoCategory(val id: String, val schoolId: String, val name: String) {
    companion object {
        fun from(o: JsonObject) = DemoCategory(o.str("id"), o.str("schoolId"), o.str("name"))
    }
}

data class DemoLeave(val id: String, val forId: String, val type: String, val startInDays: Int, val days: Int, val status: String) {
    companion object {
        fun from(o: JsonObject) = DemoLeave(o.str("id"), o.str("for"), o.str("type"), o.int("startInDays"), o.int("days"), o.str("status"))
    }
}

data class DemoApproval(val id: String, val forId: String, val kind: String, val title: String, val requestedBy: String, val amount: Money?) {
    companion object {
        fun from(o: JsonObject): DemoApproval {
            val minor = o["amountMinor"]?.let { o.long("amountMinor") }
            return DemoApproval(
                o.str("id"), o.str("for"), o.str("kind"), o.str("title"), o.str("requestedBy"),
                minor?.let { Money(it, o.str("currency")) },
            )
        }
    }
}

data class DemoAnnouncement(val id: String, val schoolId: String, val title: String, val body: String, val hoursAgo: Int, val pinned: Boolean) {
    companion object {
        fun from(o: JsonObject) = DemoAnnouncement(o.str("id"), o.str("schoolId"), o.str("title"), o.str("body"), o.int("hoursAgo"), o.boolOrFalse("pinned"))
    }
}
