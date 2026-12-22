package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.ApprovalKind
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.Decision
import com.starucation.core.data.EventCounts
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.MailFolder
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipValue
import com.starucation.core.forms.AnswerInput
import com.starucation.core.forms.SlipFlow
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterChange
import com.starucation.core.data.MonthId
import com.starucation.core.model.Money
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.TodayItem
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoDatasetTest {
    private val text: String = listOf("demo/demo-v1.json", "shared/demo/demo-v1.json")
        .map(::File).first { it.exists() }.readText()
    private val data = DemoDataset.parse(text)

    private class Memory : DemoProgressStore {
        var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun source(personaId: String, store: Memory = Memory(), time: String = "09:00") =
        DemoSource(data, DemoProgress(store), personaId, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-03T10:00:00Z" }, nowTime = { time })

    @Test
    fun threeSchoolsEveryRole() {
        assertEquals(listOf("river", "lycee", "arabic"), data.schools.map { it.id })
        assertTrue(data.schools.single { it.id == "arabic" }.rtl)
        assertEquals(listOf("CAD", "EUR", "QAR"), data.schools.map { it.currency })
        assertEquals("مدرسة ستاريوكيشن العربية", data.schools.single { it.id == "arabic" }.name)
        // The glossary's retired word for family, kept out of the dataset (stored escaped so the strings gate stays clean).
        assertFalse(text.contains("\u0627\u0644\u0623\u0633\u0631\u0629"))
        data.schools.forEach { s -> assertEquals(Role.entries.toSet(), data.personasOf(s.id).map { it.role }.toSet()) }
    }

    @Test
    fun guardianTodayHasEverythingThatNeedsThem() = runSuspend {
        val today = (source("river-guardian").today(null) as ApiResult.Ok).value
        val kinds = today.items.map { it.kind }.toSet()
        assertTrue(TodayItem.Kind.HOMEWORK_DUE in kinds)
        assertTrue(TodayItem.Kind.TO_SIGN in kinds)
        assertTrue(TodayItem.Kind.TO_PAY in kinds)
        assertTrue(TodayItem.Kind.UNREAD_MESSAGES in kinds)
        assertTrue(today.lessons.isNotEmpty())
    }

    @Test
    fun childSwitcherOnlyForOwnChildren() = runSuspend {
        val s = source("river-guardian")
        assertTrue(s.today("river-pup-6") is ApiResult.Ok)
        assertTrue(s.today("lycee-pup-5") is ApiResult.Failed)
    }

    @Test
    fun studentsNeverSeeFees() = runSuspend {
        val s = source("river-student")
        val today = (s.today(null) as ApiResult.Ok).value
        assertFalse(today.items.any { it.kind == TodayItem.Kind.TO_PAY })
        val engine = CapabilityEngine((s.capabilities() as ApiResult.Ok).value)
        assertFalse(engine.isVisibleFor(Role.STUDENT, Module.FEES))
        assertFalse(s.simulatePayment("river-inv-3"))
    }

    @Test
    fun principalSeesApprovals() = runSuspend {
        val today = (source("arabic-principal").today(null) as ApiResult.Ok).value
        assertTrue(today.items.any { it.kind == TodayItem.Kind.APPROVALS_WAITING && it.count >= 2 })
    }

    @Test
    fun progressPersistsUntilReset() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        assertTrue(s.simulatePayment("river-inv-3"))
        val again = source("river-guardian", store)
        val items = (again.today(null) as ApiResult.Ok).value.items
        assertFalse(items.any { it.id == "river-inv-3" })
        DemoProgress(store).reset()
        val fresh = (source("river-guardian", store).today(null) as ApiResult.Ok).value.items
        assertTrue(fresh.any { it.id == "river-inv-3" })
    }

    @Test
    fun notificationsPageAndMarkRead() = runSuspend {
        val s = source(data.personasOf("lycee").first { it.role == Role.TEACHER }.id)
        val page = (s.notifications(null, 2, false) as ApiResult.Ok).value
        assertEquals(2, page.items.size)
        assertEquals(2, page.unread)
        s.markAllRead()
        assertEquals(0, (s.notifications(null, 20, false) as ApiResult.Ok).value.unread)
    }

    @Test
    fun datasetRejectsMissingRole() {
        val broken = text.replace("\"role\": \"BOARD\"", "\"role\": \"TEACHER\"")
        assertTrue(runCatching { DemoDataset.parse(broken) }.isFailure)
    }

    @Test
    fun guardianSignsThePermissionSlipInTwoTaps() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        // Tap 1: the Today item names the document and opens it.
        val item = (s.today(null) as ApiResult.Ok).value.items.single { it.kind == TodayItem.Kind.TO_SIGN }
        assertEquals(Module.SIGNATURES, item.target)
        val request = (s.documentsToSign() as ApiResult.Ok).value.single { it.id == item.id }
        assertFalse(request.signed)
        assertEquals("river-pup-5", data.children.first { it.name == request.childName }.id)
        // Tap 2: sign.
        assertTrue(s.sign(item.id) is ApiResult.Ok)
        assertTrue((s.documentsToSign() as ApiResult.Ok).value.single { it.id == item.id }.signed)
        assertFalse((s.today(null) as ApiResult.Ok).value.items.any { it.id == item.id })
        // Kept on the device until the demo is reset.
        assertTrue((source("river-guardian", store).documentsToSign() as ApiResult.Ok).value.single { it.id == item.id }.signed)
    }

    @Test
    fun nobodySignsSomeoneElsesDocument() = runSuspend {
        val s = source("river-guardian")
        assertTrue(s.sign("river-office-sign-1") is ApiResult.Failed)
        assertTrue(s.sign("lycee-pup-1-sign-1") is ApiResult.Failed)
        val office = (source("river-office").documentsToSign() as ApiResult.Ok).value
        assertEquals(listOf("river-office-sign-1"), office.map { it.id })
        assertEquals(null, office.single().childName)
    }

    @Test
    fun guardianPaysAFeeAndSeesTheReceipt() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        val item = (s.today(null) as ApiResult.Ok).value.items.single { it.kind == TodayItem.Kind.TO_PAY }
        assertEquals(Module.FEES, item.target)
        val invoice = (s.fees() as ApiResult.Ok).value.single { it.id == item.id }
        assertFalse(invoice.paid)
        val step = (s.checkout(item.id, "demo-attempt-key-0001") as ApiResult.Ok).value
        val receipt = (step as CheckoutStep.Simulated).receipt
        assertEquals(invoice.amount, receipt.amount)
        val after = (source("river-guardian", store).fees() as ApiResult.Ok).value.single { it.id == item.id }
        assertEquals(receipt, after.receipt)
        assertFalse((s.today(null) as ApiResult.Ok).value.items.any { it.id == item.id })
        // Paying twice is refused, and nobody pays another family's invoice.
        assertTrue(s.checkout(item.id, "demo-attempt-key-0001") is ApiResult.Failed)
        assertTrue(source("river-office").checkout(item.id, "demo-attempt-key-0001") is ApiResult.Failed)
        assertTrue(source("river-student").fees() is ApiResult.Failed)
    }

    @Test
    fun principalClearsTheApprovalsInbox() = runSuspend {
        val store = Memory()
        val s = source("river-principal", store)
        val inbox = (s.approvals() as ApiResult.Ok).value
        assertEquals(setOf(ApprovalKind.EXPENSE, ApprovalKind.LEAVE, ApprovalKind.SIGNATURE), inbox.map { it.kind }.toSet())
        assertTrue(inbox.all { it.decision == null })
        assertTrue(inbox.single { it.kind == ApprovalKind.EXPENSE }.amount != null)
        inbox.forEachIndexed { i, r -> assertTrue(s.decide(r.id, if (i == 1) Decision.REJECTED else Decision.APPROVED) is ApiResult.Ok) }
        val after = (source("river-principal", store).approvals() as ApiResult.Ok).value
        assertEquals(listOf(Decision.APPROVED, Decision.REJECTED, Decision.APPROVED), inbox.map { r -> after.single { it.id == r.id }.decision })
        assertFalse((s.today(null) as ApiResult.Ok).value.items.any { it.kind == TodayItem.Kind.APPROVALS_WAITING })
        // A decision stands; nobody decides someone else's request.
        assertTrue(s.decide(inbox.first().id, Decision.REJECTED) is ApiResult.Failed)
        assertTrue(source("river-guardian").decide("river-vice-appr-1", Decision.APPROVED) is ApiResult.Failed)
    }

    @Test
    fun teacherTakesTheRegisterOfTheCurrentClass() = runSuspend {
        val store = Memory()
        // 2026-12-07 is a Monday; at 09:40 the lesson of 09:25 to 10:10 is in progress, so its class comes first.
        val s = source("river-tch-3", store, time = "09:40")
        val classes = (s.teachingClasses() as ApiResult.Ok).value
        assertTrue(classes.isNotEmpty() && classes.all { it.students > 0 })
        val cls = classes.first()
        val register = (s.register(cls.id, null) as ApiResult.Ok).value
        assertEquals(CalendarDate(2026, 12, 7), register.date)
        assertTrue(register.rows.isNotEmpty() && register.rows.all { it.mark == null })
        assertEquals(1, register.rows.count { it.familyNotice })
        // Only the rows changed are sent; the others stay as they were.
        val first = register.rows.first()
        val saved = (s.saveRegister(cls.id, register.date, listOf(RegisterChange(first.enrollmentId, Mark.EXCUSED, null))) as ApiResult.Ok).value
        assertEquals(listOf(first.enrollmentId), saved.map { it.enrollmentId })
        val again = (source("river-tch-3", store, time = "09:40").register(cls.id, null) as ApiResult.Ok).value
        assertEquals(Mark.EXCUSED, again.rows.first().mark)
        assertTrue(again.rows.drop(1).all { it.mark == null })
        // Saving again replaces that row's mark.
        assertTrue(s.saveRegister(cls.id, register.date, listOf(RegisterChange(first.enrollmentId, Mark.LATE, null))) is ApiResult.Ok)
        assertEquals(Mark.LATE, (s.register(cls.id, null) as ApiResult.Ok).value.rows.first().mark)
        // An earlier day is its own register; a later one is refused.
        assertTrue((s.register(cls.id, CalendarDate(2026, 12, 4)) as ApiResult.Ok).value.rows.all { it.mark == null })
        assertTrue(s.register(cls.id, CalendarDate(2026, 12, 8)) is ApiResult.Failed)
        assertEquals(cls.students, (s.roster(cls.id) as ApiResult.Ok).value.size)
    }

    @Test
    fun registerRefusesStrangersAndOtherClasses() = runSuspend {
        val s = source("river-tch-3", time = "08:00")
        val cls = (s.teachingClasses() as ApiResult.Ok).value.first()
        val day = CalendarDate(2026, 12, 7)
        val row = (s.register(cls.id, null) as ApiResult.Ok).value.rows.first()
        assertTrue(s.saveRegister(cls.id, day, listOf(RegisterChange("lycee-pup-1", Mark.PRESENT, null))) is ApiResult.Failed)
        assertTrue(s.saveRegister(cls.id, day, emptyList()) is ApiResult.Failed)
        val twice = listOf(RegisterChange(row.enrollmentId, Mark.PRESENT, null), RegisterChange(row.enrollmentId, Mark.ABSENT, null))
        assertTrue(s.saveRegister(cls.id, day, twice) is ApiResult.Failed)
        assertTrue(s.saveRegister(cls.id, CalendarDate(2026, 12, 8), listOf(RegisterChange(row.enrollmentId, Mark.PRESENT, null))) is ApiResult.Failed)
        assertEquals(ApiResult.Failed(com.starucation.core.api.ApiError.NotFound), s.register("lycee-cls-2", null))
        assertEquals(ApiResult.Failed(com.starucation.core.api.ApiError.NotFound), s.roster("lycee-cls-2"))
        assertTrue(source("river-guardian").teachingClasses() is ApiResult.Failed)
        assertTrue(source("river-guardian").register(cls.id, null) is ApiResult.Failed)
    }

    @Test
    fun theDemoTeacherSeesAssignmentsAndAQueueThatMatchesThem() = runSuspend {
        val s = source("river-tch-3")
        val taught = (s.teachingClasses() as ApiResult.Ok).value.map { it.id }.toSet()
        val assignments = (s.assignments() as ApiResult.Ok).value
        assertTrue(assignments.isNotEmpty() && assignments.all { it.classId in taught })
        assertTrue(assignments.all { it.graded + it.pending == it.submissions && it.dueAt != null })
        val queue = (s.gradingQueue() as ApiResult.Ok).value
        assertTrue(queue.isNotEmpty())
        for (a in assignments) assertTrue(queue.count { it.assignmentTitle == a.title && it.className == a.className } <= a.pending)
        assertEquals(queue.size, queue.map { it.id }.toSet().size)
        for (other in listOf("river-guardian", "river-student", "river-principal")) {
            assertTrue(source(other).assignments() is ApiResult.Failed)
            assertTrue(source(other).gradingQueue() is ApiResult.Failed)
        }
    }

    // A minimal well-formed JPEG: SOI, a scan with one byte of data, EOI.
    private val cleanJpeg = byteArrayOf(-1, -40, -1, -38, 0, 2, 0x11, -1, -39)
    private val jpegWithExif = byteArrayOf(-1, -40, -1, -31, 0, 8, 0x45, 0x78, 0x69, 0x66, 0, 0, -1, -38, 0, 2, 0x11, -1, -39)

    @Test
    fun studentHandsInHomeworkWithACleanPhotoOnly() = runSuspend {
        val store = Memory()
        val s = source("river-student", store)
        val task = (s.homework() as ApiResult.Ok).value.first()
        assertTrue(task.canSubmit && !task.submitted)
        // A photo that still carries metadata is refused; the clean one is accepted.
        assertTrue(s.submitHomework(task.id, jpegWithExif) is ApiResult.Failed)
        assertTrue(s.submitHomework(task.id, byteArrayOf(1, 2, 3)) is ApiResult.Failed)
        assertTrue(s.submitHomework(task.id, cleanJpeg) is ApiResult.Ok)
        assertTrue((source("river-student", store).homework() as ApiResult.Ok).value.single { it.id == task.id }.submitted)
        // The photo itself is not kept anywhere in the demo's saved progress.
        assertFalse(store.saved.orEmpty().contains("\u00ff"))
        assertFalse(store.saved.orEmpty().contains("Exif"))
    }

    @Test
    fun guardiansSeeHomeworkButDoNotHandItIn() = runSuspend {
        val s = source("river-guardian")
        val list = (s.homework() as ApiResult.Ok).value
        assertTrue(list.isNotEmpty() && list.none { it.canSubmit } && list.all { it.childName != null })
        assertTrue(s.submitHomework(list.first().id, cleanJpeg) is ApiResult.Failed)
        assertTrue(source("river-tch-3").homework() is ApiResult.Failed)
    }

    @Test
    fun everyPieceOfHomeworkHasTheSubjectItBelongsTo() {
        // A demo that files a fractions sheet under Art looks careless to a school (owner review, 6 Dec).
        val expected = mapOf(
            "Reading log, chapter 4" to "English", "Fractions practice sheet" to "Mathematics", "Plant cell diagram" to "Science",
            "Exercices 4 à 9, page 52" to "Mathématiques", "Lecture du chapitre 3" to "Français",
            "Préparer un exposé de deux minutes sur les volcans" to "Sciences",
            "حل تمارين الكسور، صفحة 22" to "الرياضيات", "كتابة فقرة عن فصل الشتاء" to "اللغة العربية", "رسم دورة الماء في الطبيعة" to "العلوم",
        )
        assertTrue(data.homework.isNotEmpty())
        data.homework.forEach { assertEquals(expected[it.title], it.subject, it.title) }
    }

    @Test
    fun teachersSeeTheirClaimsWithThePlatformsCategories() = runSuspend {
        val r = (source("river-tch-3").expenses() as ApiResult.Ok).value
        assertEquals("CAD", r.currency)
        assertEquals(listOf("Classroom materials", "Travel", "Training", "Events", "Equipment"), r.categories.map { it.name })
        assertEquals(listOf("Science club materials", "Train fare, teacher training"), r.claims.map { it.title })
        assertEquals(listOf(ExpenseStatus.SUBMITTED, ExpenseStatus.APPROVED), r.claims.map { it.status })
        assertEquals(CalendarDate(2026, 12, 4), r.claims.first().incurred)
        assertEquals("QAR", (source("arabic-tch-3").expenses() as ApiResult.Ok).value.currency)
        assertEquals("تدريب", (source("arabic-tch-3").expenses() as ApiResult.Ok).value.categories[2].name)
        assertTrue(source("river-guardian").expenses() is ApiResult.Failed)
        assertTrue(source("river-student").expenses() is ApiResult.Failed)
    }

    @Test
    fun aClaimIsMadeWithACleanReceiptAndTheReceiptIsNotKept() = runSuspend {
        val store = Memory()
        val s = source("river-tch-3", store)
        val today = CalendarDate(2026, 12, 7)
        val claim = NewExpenseClaim("Glue sticks for the art club", Money(1299, "CAD"), "river-MAT", today)
        assertTrue(s.uploadReceipt(ReceiptFile(jpegWithExif, ReceiptType.JPEG)) is ApiResult.Failed, "a photo with metadata never goes")
        assertTrue(s.uploadReceipt(ReceiptFile(cleanJpeg, ReceiptType.PNG)) is ApiResult.Failed, "the type is the bytes', not the label's")
        val receipt = (s.uploadReceipt(ReceiptFile(cleanJpeg, ReceiptType.JPEG)) as ApiResult.Ok).value
        assertTrue(s.createClaim(claim.copy(amount = Money(1299, "EUR")), listOf(receipt)) is ApiResult.Failed)
        assertTrue(s.createClaim(claim.copy(categoryId = null), listOf(receipt)) is ApiResult.Failed)
        val bare = (s.createClaim(claim, emptyList()) as ApiResult.Ok).value
        assertEquals(ExpenseStatus.DRAFT, bare.status)
        assertTrue(s.submitClaim(bare.id) is ApiResult.Failed, "a claim without a receipt is not submitted")
        assertTrue(s.replaceReceipts(bare.id, listOf(receipt)) is ApiResult.Ok)
        assertEquals(ExpenseStatus.SUBMITTED, (s.submitClaim(bare.id) as ApiResult.Ok).value.status)
        val first = (source("river-tch-3", store).expenses() as ApiResult.Ok).value.claims.first()
        assertEquals("Glue sticks for the art club", first.title)
        assertEquals(ExpenseStatus.SUBMITTED, first.status)
        assertEquals("Classroom materials", first.category)
        // Only the claim's details are saved: never the receipt.
        assertFalse(store.saved.orEmpty().contains("\u00ff"))
        assertFalse(store.saved.orEmpty().contains("Exif"))
        // Another person's demo does not see it, and Reset demo removes it.
        assertTrue((source("river-office", store).expenses() as ApiResult.Ok).value.claims.none { it.title.startsWith("Glue") })
        DemoProgress(store).reset()
        assertTrue((source("river-tch-3", store).expenses() as ApiResult.Ok).value.claims.none { it.title.startsWith("Glue") })
    }

    @Test
    fun aConcernIsNeverKeptByTheDemo() = runSuspend {
        // Every role can raise one; the demo's saved progress is never written, so nothing of it reaches storage.
        for (persona in listOf("river-guardian", "river-student", "river-tch-3", "arabic-guardian")) {
            val store = Memory()
            val s = source(persona, store)
            assertTrue(s.raiseConcern("Something I saw at the gate this morning worried me.") is ApiResult.Ok)
            assertTrue(s.raiseConcern("too short") is ApiResult.Failed)
            assertEquals(null, store.saved)
        }
    }

    /**
     * Without the expense-approval permission, no expense claim is in Approvals, it cannot be decided, and the
     * waiting count on Today and the home tile counts only what the person can see (owner, Step B2).
     */
    @Test
    fun expenseClaimsOnlyForThoseWhoMayApproveThem() = runSuspend {
        // River School without expense approvals: its principal keeps Approvals but loses the expense permission.
        val first = text.indexOf("\"expense_approvals\",")
        val without = DemoDataset.parse(text.removeRange(first, first + "\"expense_approvals\",".length))
        assertFalse(Module.EXPENSE_APPROVALS in without.school("river").modules)
        fun sourceIn(d: DemoDataset, persona: String) =
            DemoSource(d, DemoProgress(Memory()), persona, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-03T10:00:00Z" }, nowTime = { "09:00" })

        for ((d, maySee) in listOf(data to true, without to false)) {
            val s = sourceIn(d, "river-principal")
            val inbox = (s.approvals() as ApiResult.Ok).value
            assertEquals(maySee, inbox.any { it.kind == ApprovalKind.EXPENSE }, "expense claims shown: $maySee")
            val waiting = (s.today(null) as ApiResult.Ok).value.items.filter { it.kind == TodayItem.Kind.APPROVALS_WAITING }.sumOf { it.count }
            assertEquals(inbox.count { it.decision == null }, waiting, "the count matches what can be seen")
            if (!maySee) {
                val hidden = d.approvals.first { it.forId == "river-principal" && it.kind == "expense" }
                assertTrue(s.decide(hidden.id, Decision.APPROVED) is ApiResult.Failed, "a hidden claim cannot be decided")
            }
        }
    }

    @Test
    fun childPagePartsAreSteadyAndWithinRange() = runSuspend {
        val page = (source("river-guardian").childPage("river-pup-5") as ApiResult.Ok).value
        assertEquals(page.enrollments.size, page.progress.size, "one unit per subject")
        assertTrue(page.progress.all { it.pct in 0..100 && (it.started || it.pct == 0) })
        assertEquals(3, page.gradedWork.size, "the child's three homework items, marked")
        assertTrue(page.gradedWork.all { it.grade != null && it.pct in 0..100 && it.className == "Grade 4A" })
        assertEquals(20, page.attendance.counts?.total)
        assertTrue(page.attendance.marks.all { it.date < CalendarDate(2026, 12, 7) })
        assertTrue(page.decisions.isEmpty() && page.portfolio.isEmpty(), "not in the demo data, so not shown")
        assertEquals(page, (source("river-guardian").childPage("river-pup-5") as ApiResult.Ok).value, "the same every time")
    }

    @Test
    fun timetableComesFromTheDemoLessons() = runSuspend {
        val tt = (source("river-guardian").timetable() as ApiResult.Ok).value
        assertTrue(tt.published)
        assertEquals(listOf(1, 2, 3, 4, 5), tt.days)
        assertEquals(tt.periods.sortedBy { it.startMin }, tt.periods)
        assertTrue(tt.periods.all { it.startMin < it.endMin })
        val periodIds = tt.periods.map { it.id }.toSet()
        assertTrue(tt.entries.all { it.periodId in periodIds && it.day in tt.days })
        val child = tt.children.single { it.id == "river-pup-5" }
        assertTrue(tt.entriesOn(1, child.classIds).isNotEmpty(), "the child has lessons on Monday")
        assertTrue(tt.entries.all { e -> tt.children.any { e.classId in it.classIds } }, "only the guardian's children's classes")
        assertEquals(tt, (source("river-guardian").timetable() as ApiResult.Ok).value, "the same every time")
        // Anyone else sees their own lessons, with no children listed.
        val teacher = (source("river-tch-3").timetable() as ApiResult.Ok).value
        assertTrue(teacher.published && teacher.children.isEmpty() && teacher.entries.isNotEmpty())
        // The term is named in the school's data language, as its other records are.
        assertEquals("Autumn term", tt.termName)
        assertEquals("Premier trimestre", (source("lycee-guardian").timetable() as ApiResult.Ok).value.termName)
        assertEquals("الفصل الدراسي الأول", (source("arabic-guardian").timetable() as ApiResult.Ok).value.termName)
    }

    @Test
    fun calendarComesFromTheDemoHomeworkAndInvoices() = runSuspend {
        val month = (source("river-guardian").calendar(null) as ApiResult.Ok).value
        assertEquals(MonthId(2026, 12), month.month)
        assertEquals(CalendarDate(2026, 12, 7), month.today)
        assertEquals(CalendarDate(2026, 12, 1) to CalendarDate(2026, 12, 31), month.from to month.to)
        val homework = month.items.filterIsInstance<CalendarItem.Homework>()
        assertEquals(3, homework.size, "one item per piece set to both children")
        assertTrue(homework.all { it.childIds == listOf("river-pup-5", "river-pup-6") && it.states.size == 2 })
        val payment = month.items.filterIsInstance<CalendarItem.Payment>().single()
        assertEquals(listOf("river-pup-5"), payment.childIds)
        assertEquals(listOf(CalendarDate(2026, 12, 21)), payment.days)
        assertFalse(payment.canPay, "paying is not wired yet")
        assertEquals(month.items.map { it.key }.toSet().size, month.items.size, "keys are unique")
        assertTrue(month.agenda("river-pup-6").none { (_, items) -> items.any { it is CalendarItem.Payment } }, "the other child's invoice")
        assertEquals(month, (source("river-guardian").calendar(MonthId(2026, 12)) as ApiResult.Ok).value, "the same every time")
        // Another month has nothing due; more than 12 months away is refused, as the platform does; other roles get 403.
        assertTrue((source("river-guardian").calendar(MonthId(2027, 12)) as ApiResult.Ok).value.items.isEmpty())
        assertEquals(ApiResult.Failed(ApiError.Invalid("invalid_month")), source("river-guardian").calendar(MonthId(2028, 1)))
        assertEquals(ApiResult.Failed(ApiError.Invalid("invalid_month")), source("river-guardian").calendar(MonthId(2025, 11)))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), source("river-tch-3").calendar(null))
        // Homework is due at the end of the school day, in the school's zone as the app gives it; without one, noon UTC.
        assertTrue(homework.all { it.dueAt.endsWith("T12:00:00.000Z") })
        val zoned = DemoSource(
            data, DemoProgress(Memory()), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-03T10:00:00Z" },
            atSchoolTime = { d, clock -> "$d $clock" },
        )
        val due = (zoned.calendar(null) as ApiResult.Ok).value.items.filterIsInstance<CalendarItem.Homework>().map { it.dueAt }
        assertTrue(due.isNotEmpty() && due.all { it.endsWith(" 15:00") }, due.toString())
    }

    @Test
    fun formsAreTheGuardiansAndASignatureStaysInMemory() = runSuspend {
        val slipId = "demo-form-trip-slip"
        val store = Memory()
        val s = source("river-guardian", store)
        val list = (s.forms() as ApiResult.Ok).value
        assertEquals(listOf(slipId, "river-guardian-form-1"), list.map { it.id })
        assertTrue(list[0].permissionSlip)
        assertFalse(list[1].permissionSlip)
        val slip = (s.form(slipId) as ApiResult.Ok).value
        assertEquals(listOf("river-pup-5"), slip.slip!!.children.map { it.id }, "the trip's slip is for that class's child only")
        assertTrue(SlipFlow.signable(slip, canWrite = true))
        assertFalse(SlipFlow.signable((s.form("river-guardian-form-1") as ApiResult.Ok).value, canWrite = true), "answered on the web")

        // The demo slip asks one required question and two optional ones, answered in the app (D-120).
        assertEquals(listOf("TEXT" to true, "PARAGRAPH" to false, "CHOICE" to false), slip.fields.map { it.type to it.required })
        assertTrue(slip.earlier.values.isEmpty(), "nothing answered yet in this visit")
        val choice = mapOf("river-pup-5" to SlipDecision.GRANTED)
        assertEquals(null, SlipFlow.signature(slip, choice, "Demo Guardian", consent = true), "the required answer is missing")
        val unanswered = SlipSignature(choice.toList(), "Demo Guardian", slip.slip!!.formChecksum)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), s.signSlip(slipId, unanswered), "422 for a missing required answer")
        val sig = SlipFlow.signature(slip, choice, "Demo Guardian", consent = true, answers = mapOf("slip-contact" to AnswerInput.Typed("0100 000 000")))!!
        val r = (s.signSlip(slipId, sig) as ApiResult.Ok).value
        assertEquals(1, r.granted)
        val again = (s.form(slipId) as ApiResult.Ok).value
        assertEquals(SlipDecision.GRANTED, again.slip!!.children.single().mine?.decision)
        assertTrue(again.answered)
        assertEquals(mapOf("slip-contact" to SlipValue.Text("0100 000 000")), again.earlier.values, "kept for this visit, as the platform would")
        assertEquals(null, store.saved, "nothing of a signature is saved on the phone")
        assertEquals(null, (source("river-guardian").form(slipId) as ApiResult.Ok).value.slip!!.children.single().mine)

        // A changed checksum, another family's child, an unknown form and other roles are refused.
        val stale = SlipSignature(sig.decisions, "Demo Guardian", "old", sig.answers)
        assertEquals(ApiResult.Failed(ApiError.Conflict("changed")), s.signSlip(slipId, stale))
        val other = SlipSignature(listOf("river-pup-6" to SlipDecision.GRANTED), "Demo Guardian", sig.formChecksum, sig.answers)
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.signSlip(slipId, other))
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.form("nope"))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), source("river-tch-3").forms())
        assertEquals("Autorisation de sortie au musée", (source("lycee-guardian").form(slipId) as ApiResult.Ok).value.title)
        assertEquals("إذن رحلة المتحف", (source("arabic-guardian").form(slipId) as ApiResult.Ok).value.title)
    }

    @Test
    fun noticesAreTheGuardiansAndACancelStaysInMemory() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        val list = (s.familyNotices() as ApiResult.Ok).value
        assertEquals(listOf(NoticeKind.PICKUP, NoticeKind.ABSENCE), list.notices.map { it.kind })
        assertTrue(list.notices.all { it.studentId == "river-pup-5" })
        val pickup = list.notices[0]
        val absence = list.notices[1]
        assertFalse(pickup.cancellable)
        assertEquals(NoticeStatus.ACKNOWLEDGED, pickup.status)
        assertTrue(absence.cancellable)

        assertEquals(ApiResult.Failed(ApiError.Conflict("not_cancellable")), s.cancelNotice(pickup.id, NoticeKind.PICKUP))
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.cancelNotice(absence.id, NoticeKind.PICKUP), "the kind must match")
        assertEquals(NoticeStatus.CANCELLED, (s.cancelNotice(absence.id, NoticeKind.ABSENCE) as ApiResult.Ok).value.status)
        val again = (s.familyNotices() as ApiResult.Ok).value.notices[1]
        assertEquals(NoticeStatus.CANCELLED, again.status)
        assertFalse(again.cancellable)
        assertEquals(null, store.saved, "nothing of a cancel is saved on the phone")
        assertEquals(NoticeStatus.OPEN, (source("river-guardian").familyNotices() as ApiResult.Ok).value.notices[1].status)
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), source("river-tch-3").familyNotices())
    }

    @Test
    fun aNewNoticeFollowsTheRulesAndStaysInMemory() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        val child = "river-pup-5"
        val away = NewNotice.Absence(child, "2026-12-14", "2026-12-15", AbsenceReason.ILLNESS, " Fever ")
        val sent = (s.sendNotice(away) as ApiResult.Ok).value
        assertEquals(NoticeStatus.OPEN, sent.status)
        assertEquals("Fever", sent.note)
        assertTrue(sent.cancellable)
        assertEquals(3, (s.familyNotices() as ApiResult.Ok).value.notices.size)
        assertEquals(ApiResult.Failed(ApiError.Conflict("overlap")), s.sendNotice(away.copy(firstDay = "2026-12-15", lastDay = "2026-12-16")))
        assertEquals(ApiResult.Failed(ApiError.Conflict("overlap")), s.sendNotice(away.copy(firstDay = "2026-12-10", lastDay = "2026-12-10")))
        val pickup = NewNotice.Pickup(child, "2026-12-08", "A Collector", CollectorRelation.CARER, null)
        assertEquals(ApiResult.Failed(ApiError.Conflict("pickup_exists")), s.sendNotice(pickup), "one is already on file that day")
        assertTrue(s.sendNotice(pickup.copy(day = "2026-12-09")) is ApiResult.Ok)
        assertEquals(ApiResult.Failed(ApiError.Invalid("outside_rules")), s.sendNotice(pickup.copy(day = "2026-12-06")))
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.sendNotice(pickup.copy(studentId = "lycee-pup-1")))
        assertEquals(NoticeStatus.CANCELLED, (s.cancelNotice(sent.id, NoticeKind.ABSENCE) as ApiResult.Ok).value.status)
        assertEquals(null, store.saved, "nothing of a new notice is saved on the phone")
        assertEquals(2, (source("river-guardian").familyNotices() as ApiResult.Ok).value.notices.size)
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), source("river-tch-3").sendNotice(away))
    }

    @Test
    fun theInboxListsThisPersonsMessagesOnly() = runSuspend {
        val s = source("river-guardian")
        val page = (s.inbox(MailFolder.INBOX, 1) as ApiResult.Ok).value
        assertEquals(listOf("river-guardian-river-msg-2"), page.items.map { it.id })
        val m = page.items.single()
        assertEquals("Reading at home", m.subject)
        assertTrue(m.unread)
        assertEquals(1, page.unread)
        assertFalse(page.more)
        val today = (s.today(null) as ApiResult.Ok).value.items.single { it.kind == TodayItem.Kind.UNREAD_MESSAGES }
        assertEquals(today.count, page.unread, "home and the inbox agree on unread")
        MailFolder.entries.filter { it != MailFolder.INBOX }.forEach { assertTrue((s.inbox(it, 1) as ApiResult.Ok).value.items.isEmpty(), it.wire) }
        assertTrue((s.inbox(MailFolder.INBOX, 2) as ApiResult.Ok).value.items.isEmpty())
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), s.inbox(MailFolder.INBOX, 0))
        assertTrue((source("river-principal").inbox(MailFolder.INBOX, 1) as ApiResult.Ok).value.items.none { it.id == m.id })
    }

    @Test
    fun aDemoReplyIsAcceptedAndKeptNowhere() = runSuspend {
        val s = source("river-guardian")
        val m = (s.inbox(MailFolder.INBOX, 1) as ApiResult.Ok).value.items.single()
        val sent = (s.reply(m, "Thank you") as ApiResult.Ok).value
        assertFalse(sent.flagged)
        assertNull(sent.notice)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), s.reply(m, "  "))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), s.reply(m.copy(isSystem = true), "Thank you"), "no reply to a system message")
        assertEquals(listOf(m), (s.inbox(MailFolder.INBOX, 1) as ApiResult.Ok).value.items, "nothing new is listed or saved")
    }

    @Test
    fun eventsAreTheGuardiansAndRepliesStayInMemory() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        val upcoming = (s.events(EventWindow.UPCOMING) as ApiResult.Ok).value
        assertEquals(listOf("demo-event-fair", "demo-event-coffee", "demo-event-trip"), upcoming.events.map { it.id }, "soonest first")
        assertFalse(upcoming.truncated)
        val trip = upcoming.events.single { it.id == "demo-event-trip" }
        assertEquals(Money(1500, "CAD"), trip.fee?.amount)
        assertEquals(listOf("river-pup-5"), trip.children.map { it.studentId }, "a class trip is for that class's child only")
        assertTrue(upcoming.events.single { it.id == "demo-event-coffee" }.cancelled)
        val past = (s.events(EventWindow.PAST) as ApiResult.Ok).value.events
        assertEquals(listOf("demo-event-sports"), past.map { it.id })

        // A priced "going" shows a demo charge; the counts and the child's answer follow the reply.
        val r = (s.replyEvent("demo-event-trip", "river-pup-5", EventResponse.GOING) as ApiResult.Ok).value
        assertEquals(19, r.counts.going)
        assertTrue(r.charge != null)
        val again = (s.event("demo-event-trip") as ApiResult.Ok).value
        assertEquals(EventResponse.GOING, again.children.single().response)
        val changed = (s.replyEvent("demo-event-trip", "river-pup-5", EventResponse.NOT_GOING) as ApiResult.Ok).value
        assertEquals(EventCounts(18, 2, 2), changed.counts)
        assertEquals(null, changed.charge)
        assertEquals(null, store.saved, "nothing of a reply is saved on the phone")
        assertEquals(null, (source("river-guardian").event("demo-event-trip") as ApiResult.Ok).value.children.single().response)

        // Another family's child, an unknown event, a cancelled or past one, and other roles are refused.
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.replyEvent("demo-event-trip", "river-pup-6", EventResponse.GOING))
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.replyEvent("demo-event-fair", "lycee-pup-5", EventResponse.GOING))
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.event("nope"))
        assertEquals(ApiResult.Failed(ApiError.Conflict("closed")), s.replyEvent("demo-event-coffee", "river-pup-5", EventResponse.GOING))
        assertEquals(ApiResult.Failed(ApiError.Conflict("closed")), s.replyEvent("demo-event-sports", "river-pup-5", EventResponse.MAYBE))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")), source("river-tch-3").events(EventWindow.UPCOMING))

        // The calendar shows the same events, with the event's id to open it.
        val month = (s.calendar(null) as ApiResult.Ok).value.items.filterIsInstance<CalendarItem.Event>()
        assertEquals(setOf("demo-event-fair", "demo-event-coffee", "demo-event-trip"), month.map { it.id }.toSet())
        assertEquals("Fête de la science", (source("lycee-guardian").event("demo-event-fair") as ApiResult.Ok).value.title)
        assertEquals("معرض العلوم", (source("arabic-guardian").event("demo-event-fair") as ApiResult.Ok).value.title)
        val engine = CapabilityEngine((s.capabilities() as ApiResult.Ok).value)
        assertTrue(engine.isVisibleFor(Role.GUARDIAN, Module.EVENTS))
        assertFalse(CapabilityEngine((source("river-tch-3").capabilities() as ApiResult.Ok).value).isVisible(Module.EVENTS))
    }

    @Test
    fun childPageOnlyForTheGuardiansOwnChildren() = runSuspend {
        val s = source("river-guardian")
        val page = (s.childPage("river-pup-5") as ApiResult.Ok).value
        assertTrue(page.enrollments.isNotEmpty())
        assertTrue(page.enrollments.all { it.className == "Grade 4A" && it.subject != null })
        assertEquals(page.enrollments.size, page.enrollments.map { it.subject }.toSet().size, "one line per subject")
        assertTrue(page.fees.isNotEmpty())
        assertTrue(page.fees.all { it.dueAt.endsWith("T12:00:00.000Z") })
        // Another school's child, a child not linked to this guardian, and a non-guardian all read as missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), s.childPage("lycee-pup-5"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), source("river-tch-3").childPage("river-pup-5"))
        val children = (s.children() as ApiResult.Ok).value
        assertTrue(children.all { it.summary?.classNames == listOf(it.className) })
        // Every grade names the student's own class, in each school.
        assertTrue(data.grades.isNotEmpty())
        assertTrue(data.grades.all { g -> g.className == data.children.single { it.id == g.forId }.className })
    }

    @Test
    fun aPaidFeeHasNothingOpen() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        val fee = (s.childPage("river-pup-5") as ApiResult.Ok).value.fees.first { it.status != FeeStatus.PAID }
        DemoProgress(store).markDone(listOf(fee.id))
        val after = (source("river-guardian", store).childPage("river-pup-5") as ApiResult.Ok).value.fees.single { it.id == fee.id }
        assertEquals(FeeStatus.PAID, after.status)
        assertEquals(0L, after.open.minor)
    }

    @Test
    fun announcementsForTheSchoolPinnedFirst() = runSuspend {
        val list = (source("lycee-student").announcements() as ApiResult.Ok).value
        assertEquals(listOf("lycee-ann-1", "lycee-ann-2", "lycee-ann-3"), list.map { it.id })
        assertTrue(list.first().pinned)
        assertTrue(list.all { it.publishedAt != null && it.author == null })
    }
}
