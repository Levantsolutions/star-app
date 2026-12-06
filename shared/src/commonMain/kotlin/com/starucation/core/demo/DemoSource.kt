package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.Access
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.AttendanceRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterPupil
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.Decision
import com.starucation.core.data.HomeworkTask
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.json.long
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import com.starucation.core.data.Child
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
import com.starucation.core.data.Lesson
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.SignRequest
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.format.plusDays
import com.starucation.core.json.parseObject
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.strings
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Money
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationPage
import com.starucation.core.model.Role
import com.starucation.core.photo.PhotoLimits
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Small key-value storage on the device, encrypted by the platform layer. Demo data never leaves it. */
interface DemoProgressStore {
    fun load(): String?
    fun save(json: String)
    fun clear()
}

/**
 * What the person has done in the demo: items read, signed, paid, submitted,
 * decided. Kept on the device until "Reset demo" (section 0.1.3).
 */
class DemoProgress(private val store: DemoProgressStore) {
    private val done: MutableSet<String> = load()

    /** Expense claims made in the demo, oldest first (journey 14.5). Never a receipt photo: those are dropped. */
    private val claims: MutableList<JsonObject> = loadClaims()

    fun madeClaims(): List<JsonObject> = claims.toList()

    fun addClaim(claim: JsonObject) {
        claims += claim
        save()
    }

    fun isDone(id: String) = id in done

    fun markDone(ids: Collection<String>) {
        done += ids
        save()
    }

    private fun save() = store.save(
        buildJsonObject {
            put("done", JsonArray(done.sorted().map { JsonPrimitive(it) }))
            put("claims", JsonArray(claims))
        }.toString()
    )

    /** Removes the recorded ids that match, so a saved register can be saved again with other marks. */
    fun forget(match: (String) -> Boolean) {
        done.removeAll(match)
        save()
    }

    fun reset() {
        done.clear()
        claims.clear()
        store.clear()
    }

    private fun load(): MutableSet<String> = try {
        store.load()?.let { parseObject(it).arrOrEmpty("done").strings().toMutableSet() } ?: mutableSetOf()
    } catch (ignored: Exception) {
        mutableSetOf()
    }

    private fun loadClaims(): MutableList<JsonObject> = try {
        store.load()?.let { parseObject(it).arrOrEmpty("claims").objects().toMutableList() } ?: mutableListOf()
    } catch (ignored: Exception) {
        mutableListOf()
    }
}

/**
 * The demo data source. No network calls and no platform sign-in: the demo
 * session is a persona chosen on the device. Payments are simulated and
 * marked "Demo: no payment is taken" by the screen.
 */
class DemoSource(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    private val personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
    /** Wall-clock time "HH:mm" in the school's zone. */
    private val nowTime: () -> String = { "09:00" },
) : SchoolDataSource {
    override val mode = SchoolDataSource.Mode.DEMO

    private val persona = data.personas.first { it.id == personaId }
    private val school = data.school(persona.schoolId)

    override suspend fun me(): ApiResult<Me> = ApiResult.Ok(
        Me(persona.id, persona.name, persona.role, school.name, expiresAt = "")
    )

    override suspend fun capabilities(): ApiResult<CapabilityAnswer> {
        val features = school.modules.filter { roleMayUse(persona.role, it) }.associateWith { Access(read = true, write = true) }
        return ApiResult.Ok(CapabilityAnswer(features, "demo", schoolName = school.name, schoolTimeZone = school.timeZone, schoolCurrency = school.currency))
    }

    override suspend fun children(): ApiResult<List<Child>> = ApiResult.Ok(
        persona.children.map { id -> data.children.first { it.id == id } }.map { Child(it.id, it.name, it.className) }
    )

    // One flat list of what needs the person today; each line is a simple filter, kept together to read as the screen does.
    @Suppress("CyclomaticComplexMethod")
    override suspend fun today(childId: String?): ApiResult<TodaySnapshot> {
        if (childId != null && childId !in persona.children) return ApiResult.Failed(ApiError.NotFound)
        val subject = childId ?: when (persona.role) {
            Role.GUARDIAN -> persona.children.firstOrNull() ?: persona.id
            Role.STUDENT -> persona.pupilId ?: persona.id
            else -> persona.id
        }
        val date = today()
        val items = buildList {
            data.homework.filter { it.forId == subject && !progress.isDone(it.id) && it.dueInDays in 0..7 }
                .sortedBy { it.dueInDays }
                .forEach {
                    add(TodayItem(TodayItem.Kind.HOMEWORK_DUE, it.id, it.title, it.subject, due = date.plusDays(it.dueInDays), target = Module.HOMEWORK))
                }

            val unreadMessages = data.messages.count { it.forId == persona.id && it.unread && !progress.isDone(it.id) }
            if (unreadMessages > 0) add(TodayItem(TodayItem.Kind.UNREAD_MESSAGES, "messages", "", null, unreadMessages, target = Module.MESSAGES))

            data.signRequests.filter { (it.forId == persona.id || it.forId == subject) && !progress.isDone(it.id) }
                .forEach { add(TodayItem(TodayItem.Kind.TO_SIGN, it.id, it.title, null, due = it.dueInDays?.let(date::plusDays), target = Module.SIGNATURES)) }

            data.forms.filter { (it.forId == persona.id || it.forId == subject) && !progress.isDone(it.id) }
                .forEach { add(TodayItem(TodayItem.Kind.FORM_TO_FILL, it.id, it.title, null, due = it.dueInDays?.let(date::plusDays), target = Module.FORMS)) }

            if (persona.role != Role.STUDENT) {
                data.invoices.filter { it.forId == subject && !it.paid && !progress.isDone(it.id) }
                    .forEach {
                        val due = date.plusDays(it.dueInDays)
                        add(TodayItem(TodayItem.Kind.TO_PAY, it.id, it.title, null, due = due, amount = it.amount, target = Module.FEES))
                    }
            }

            val waiting = data.approvals.count { it.forId == persona.id && !progress.isDone(it.id) }
            if (waiting > 0) add(TodayItem(TodayItem.Kind.APPROVALS_WAITING, "approvals", "", null, waiting, target = Module.APPROVALS))

            val unreadNotes = data.notifications.count { it.forId == persona.id && !it.read && !progress.isDone(it.id) }
            if (unreadNotes > 0) add(TodayItem(TodayItem.Kind.UNREAD_NOTIFICATIONS, "notifications", "", null, unreadNotes, target = Module.NOTIFICATIONS))
        }
        val weekday = date.isoDayOfWeek()
        val lessons = data.lessons.filter { it.forId == subject && it.weekday == weekday }
            .sortedBy { it.start }
            .map { Lesson(it.start, it.end, it.subject, it.room, it.teacher) }
        return ApiResult.Ok(TodaySnapshot(date, items, lessons))
    }

    override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean): ApiResult<NotificationPage> {
        val mine = data.notifications.filter { it.forId == persona.id }.sortedBy { it.hoursAgo }
        val items = mine.map {
            val read = it.read || progress.isDone(it.id)
            NotificationItem(it.id, "announcement", it.title, link = null, readAt = if (read) nowIso(0) else null, createdAt = nowIso(it.hoursAgo))
        }.filter { !unreadOnly || !it.read }
        val start = if (before == null) 0 else items.indexOfFirst { it.id == before } + 1
        val page = items.drop(start).take(limit)
        val next = if (start + limit < items.size) page.lastOrNull()?.id else null
        return ApiResult.Ok(NotificationPage(page, items.count { !it.read }, next))
    }

    override suspend fun markRead(ids: List<String>): ApiResult<Unit> {
        progress.markDone(ids); return ApiResult.Ok(Unit)
    }

    override suspend fun markAllRead(): ApiResult<Unit> {
        progress.markDone(data.notifications.filter { it.forId == persona.id }.map { it.id }); return ApiResult.Ok(Unit)
    }

    /** The person's own documents, and their children's for a guardian (a student's are their own). */
    private fun signers(): Set<String> = setOfNotNull(persona.id, persona.pupilId) + persona.children

    override suspend fun documentsToSign(): ApiResult<List<SignRequest>> {
        val date = today()
        val names = data.children.associate { it.id to it.name }
        val mine = data.signRequests.filter { it.forId in signers() }.map {
            SignRequest(
                id = it.id, title = it.title,
                childName = if (persona.role == Role.GUARDIAN) names[it.forId] else null,
                due = it.dueInDays?.let(date::plusDays), signed = progress.isDone(it.id),
            )
        }
        return ApiResult.Ok(mine.sortedWith(compareBy<SignRequest> { it.signed }.thenBy(nullsLast()) { it.due }))
    }

    /** Simulated signature: recorded on the device only. */
    override suspend fun sign(id: String): ApiResult<Unit> {
        val request = data.signRequests.firstOrNull { it.id == id && it.forId in signers() } ?: return ApiResult.Failed(ApiError.NotFound)
        progress.markDone(listOf(request.id))
        return ApiResult.Ok(Unit)
    }

    /** Guardians see their children's invoices; students never see fees (platform rule). */
    private fun payable() = if (persona.role == Role.GUARDIAN) data.invoices.filter { it.forId in persona.children } else emptyList()

    private fun receiptFor(id: String, amount: Money) = Receipt("DEMO-" + id.uppercase(), amount)

    override suspend fun fees(): ApiResult<List<Invoice>> {
        if (persona.role == Role.STUDENT) return ApiResult.Failed(ApiError.NotFound)
        val date = today()
        val names = data.children.associate { it.id to it.name }
        val list = payable().map {
            val paid = it.paid || progress.isDone(it.id)
            Invoice(it.id, it.title, names[it.forId], it.amount, date.plusDays(it.dueInDays), if (paid) receiptFor(it.id, it.amount) else null)
        }
        return ApiResult.Ok(list.sortedWith(compareBy<Invoice> { it.paid }.thenBy { it.due }))
    }

    override suspend fun checkout(invoiceId: String): ApiResult<CheckoutStep> {
        val invoice = payable().firstOrNull { it.id == invoiceId } ?: return ApiResult.Failed(ApiError.NotFound)
        if (invoice.paid || progress.isDone(invoice.id)) return ApiResult.Failed(ApiError.Conflict("already_paid"))
        progress.markDone(listOf(invoice.id))
        return ApiResult.Ok(CheckoutStep.Simulated(receiptFor(invoice.id, invoice.amount)))
    }

    override suspend fun approvals(): ApiResult<List<ApprovalRequest>> {
        val mine = data.approvals.filter { it.forId == persona.id }.map {
            val kind = when (it.kind) {
                "expense" -> ApprovalKind.EXPENSE
                "leave" -> ApprovalKind.LEAVE
                "signature" -> ApprovalKind.SIGNATURE
                else -> ApprovalKind.OTHER
            }
            ApprovalRequest(it.id, kind, it.title, it.requestedBy, it.amount, decisionOf(it.id))
        }
        return ApiResult.Ok(mine.sortedBy { it.decision != null })
    }

    /** Recorded on the device only. A decision, once made, stands until the demo is reset. */
    override suspend fun decide(id: String, decision: Decision): ApiResult<Unit> {
        val request = data.approvals.firstOrNull { it.id == id && it.forId == persona.id } ?: return ApiResult.Failed(ApiError.NotFound)
        if (decisionOf(request.id) != null) return ApiResult.Failed(ApiError.Conflict("already_decided"))
        progress.markDone(if (decision == Decision.REJECTED) listOf(request.id, request.id + REJECTED) else listOf(request.id))
        return ApiResult.Ok(Unit)
    }

    private fun decisionOf(id: String): Decision? = when {
        progress.isDone(id + REJECTED) -> Decision.REJECTED
        progress.isDone(id) -> Decision.APPROVED
        else -> null
    }

    private fun homeworkOwners(): Set<String> = when (persona.role) {
        Role.STUDENT -> setOfNotNull(persona.pupilId)
        Role.GUARDIAN -> persona.children.toSet()
        else -> emptySet()
    }

    override suspend fun homework(): ApiResult<List<HomeworkTask>> {
        val owners = homeworkOwners()
        if (owners.isEmpty()) return ApiResult.Failed(ApiError.NotFound)
        val date = today()
        val names = data.children.associate { it.id to it.name }
        val list = data.homework.filter { it.forId in owners }.map {
            HomeworkTask(
                id = it.id, title = it.title, subject = it.subject,
                childName = if (persona.role == Role.GUARDIAN) names[it.forId] else null,
                due = date.plusDays(it.dueInDays), submitted = progress.isDone(it.id),
                canSubmit = persona.role == Role.STUDENT,
            )
        }
        return ApiResult.Ok(list.sortedWith(compareBy<HomeworkTask> { it.submitted }.thenBy { it.due }))
    }

    /** The photo is checked and then dropped: the demo keeps only the fact that it was handed in. */
    override suspend fun submitHomework(id: String, photo: ByteArray): ApiResult<Unit> {
        if (persona.role != Role.STUDENT) return ApiResult.Failed(ApiError.NotFound)
        val task = data.homework.firstOrNull { it.id == id && it.forId in homeworkOwners() } ?: return ApiResult.Failed(ApiError.NotFound)
        if (!PhotoLimits.acceptable(photo)) return ApiResult.Failed(ApiError.Invalid("photo"))
        progress.markDone(listOf(task.id))
        return ApiResult.Ok(Unit)
    }

    private fun mayClaim() = roleMayUse(persona.role, Module.EXPENSES) && Module.EXPENSES in school.modules

    private fun categories(): List<ExpenseCategory> =
        data.expenseCategories.filter { it.schoolId == school.id }.map { ExpenseCategory(it.id, it.name) }

    /** The dataset's claims for this persona, then the ones made in this demo, newest first. */
    override suspend fun expenses(): ApiResult<ExpenseClaims> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        val date = today()
        val categories = categories()
        val names = categories.associate { it.id to it.name }
        val given = data.expenseClaims.filter { it.forId == persona.id }.map {
            ExpenseClaim(
                it.id, it.title, it.amount, it.category?.let(names::get), it.incurredDaysAgo?.let { ago -> date.plusDays(-ago) },
                ExpenseStatus.fromWire(it.status) ?: ExpenseStatus.SUBMITTED,
            )
        }
        val made = progress.madeClaims().filter { it.str("for") == persona.id }.map {
            ExpenseClaim(
                it.str("id"), it.str("title"), Money(it.long("amountMinor"), it.str("currency")),
                it.strOrNull("category")?.let(names::get), CalendarDate.parse(it.str("incurred")), ExpenseStatus.SUBMITTED,
            )
        }
        val madeIds = made.map { it.id }.toSet()
        val all = (given + made).sortedWith(compareByDescending<ExpenseClaim> { it.incurred }.thenByDescending { it.id in madeIds })
        return ApiResult.Ok(ExpenseClaims(all, categories, school.currency))
    }

    /** The receipt is checked and then dropped: the demo keeps the claim's details, never the photo. */
    override suspend fun submitExpense(claim: NewExpenseClaim, receipt: ByteArray): ApiResult<Unit> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        if (claim.amount.currency != school.currency) return ApiResult.Failed(ApiError.Invalid("currency"))
        claim.problem(today(), categories())?.let { return ApiResult.Failed(ApiError.Invalid(it.name.lowercase())) }
        if (!PhotoLimits.acceptable(receipt)) return ApiResult.Failed(ApiError.Invalid("receipt"))
        val n = progress.madeClaims().count { it.str("for") == persona.id } + 1
        progress.addClaim(
            buildJsonObject {
                put("id", "${persona.id}-made-$n")
                put("for", persona.id)
                put("title", claim.title.trim())
                put("amountMinor", claim.amount.minor)
                put("currency", claim.amount.currency)
                claim.categoryId?.let { put("category", it) }
                put("incurred", claim.incurred.iso())
            }
        )
        return ApiResult.Ok(Unit)
    }

    override suspend fun currentRegister(): ApiResult<AttendanceRegister?> {
        if (persona.role != Role.TEACHER) return ApiResult.Failed(ApiError.NotFound)
        val date = today()
        val lessons = data.lessons.filter { it.forId == persona.id && it.weekday == date.isoDayOfWeek() && it.classId != null }
            .sortedBy { it.start }
        val now = nowTime()
        val lesson = lessons.firstOrNull { now >= it.start && now < it.end }
            ?: lessons.firstOrNull { now < it.start }
            ?: lessons.lastOrNull()
            ?: return ApiResult.Ok(null)
        val classId = lesson.classId ?: return ApiResult.Ok(null)
        val key = "${persona.id}-${date.iso()}-${lesson.start}"
        val saved = progress.isDone(key)
        val pupils = data.pupils.filter { it.classId == classId }.map {
            val mark = when {
                !saved -> null
                progress.isDone("$key#absent:${it.id}") -> Mark.ABSENT
                progress.isDone("$key#late:${it.id}") -> Mark.LATE
                progress.isDone("$key#present:${it.id}") -> Mark.PRESENT
                else -> null
            }
            RegisterPupil(it.id, it.name, mark)
        }
        val className = data.classes.firstOrNull { it.id == classId }?.name.orEmpty()
        return ApiResult.Ok(AttendanceRegister(key, date, lesson.start, lesson.end, lesson.subject, className, pupils, saved))
    }

    /** Recorded on the device only. Saving again replaces the marks. */
    override suspend fun saveRegister(lessonKey: String, marks: Map<String, Mark>): ApiResult<Unit> {
        val register = (currentRegister() as? ApiResult.Ok)?.value
        if (register == null || register.lessonKey != lessonKey) return ApiResult.Failed(ApiError.NotFound)
        val ids = register.pupils.map { it.id }.toSet()
        if (marks.isEmpty() || !ids.containsAll(marks.keys)) return ApiResult.Failed(ApiError.Invalid("marks"))
        progress.forget { it.startsWith("$lessonKey#") }
        progress.markDone(listOf(lessonKey) + marks.map { (id, mark) -> "$lessonKey#${mark.name.lowercase()}:$id" })
        return ApiResult.Ok(Unit)
    }

    /** Simulated payment: no gateway, no card, nothing leaves the device. */
    fun simulatePayment(invoiceId: String): Boolean {
        val invoice = data.invoices.firstOrNull { it.id == invoiceId } ?: return false
        if (persona.role == Role.STUDENT) return false
        progress.markDone(listOf(invoice.id)); return true
    }

    fun markDone(id: String) = progress.markDone(listOf(id))

    companion object {
        private const val REJECTED = "#rejected"

        /** Section 4.1, as the demo applies it. Real mode reads permissions from the platform instead. */
        fun roleMayUse(role: Role, module: Module): Boolean = when (module) {
            Module.FEES -> role == Role.GUARDIAN || role == Role.STAFF || role == Role.PRINCIPAL || role == Role.VICE_PRINCIPAL
            Module.EXPENSES, Module.LEAVE, Module.HR, Module.APPROVALS ->
                role != Role.GUARDIAN && role != Role.STUDENT
            Module.EXPENSE_APPROVALS -> role == Role.PRINCIPAL || role == Role.VICE_PRINCIPAL || role == Role.BOARD || role == Role.STAFF
            Module.SEND_FOR_SIGNATURE -> role == Role.STAFF || role == Role.PRINCIPAL || role == Role.VICE_PRINCIPAL
            Module.SAFEGUARDING_HANDLE -> role == Role.PRINCIPAL || role == Role.VICE_PRINCIPAL
            Module.CLASSES -> role == Role.TEACHER
            Module.HOMEWORK, Module.GRADES, Module.ATTENDANCE -> role != Role.BOARD && role != Role.STAFF
            Module.REPORTS -> role != Role.GUARDIAN && role != Role.STUDENT
            Module.CHAT -> role != Role.GUARDIAN
            else -> true
        }
    }
}
