package com.starucation.app

import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.SaveProblem
import com.starucation.app.ui.screens.TeachingModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ClassRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterChange
import com.starucation.core.data.RegisterRow
import com.starucation.core.data.RosterPupil
import com.starucation.core.data.SavedRow
import com.starucation.core.data.TeachingClass
import com.starucation.core.data.TeachingData
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A teacher's register (wiring step 6a): only changed rows are sent, the answer becomes the state, refusals read right. */
class TeachingModelTest {
    private val today = CalendarDate(2026, 12, 7)
    private val rows = listOf(
        RegisterRow("e1", "Child One", Mark.PRESENT, "Left at noon", 90.0, familyNotice = true),
        RegisterRow("e2", "Child Two", null, null, null, familyNotice = false),
        RegisterRow("e3", "Child Three", null, null, null, familyNotice = false),
    )

    private class Fake(private val today: CalendarDate, private val rows: List<RegisterRow>) : TeachingData {
        val registerCalls = mutableListOf<Pair<String, CalendarDate?>>()
        val saves = mutableListOf<List<RegisterChange>>()
        var saveAnswer: (List<RegisterChange>) -> ApiResult<List<SavedRow>> = { c ->
            ApiResult.Ok(c.map { SavedRow(it.enrollmentId, it.mark, it.note, 50.0) })
        }
        var registerAnswer: ((String, CalendarDate?) -> ApiResult<ClassRegister>)? = null

        /** When set, a read or save waits on the gate it returns, so a test can answer calls late or out of order. */
        var registerGate: ((String, CalendarDate?) -> CompletableDeferred<Unit>?)? = null
        var saveGate: CompletableDeferred<Unit>? = null

        var classes = listOf(TeachingClass("c1", "Grade 5A", null, null, null, 3), TeachingClass("c2", "Grade 6B", null, null, null, 0))

        override suspend fun teachingClasses(): ApiResult<List<TeachingClass>> = ApiResult.Ok(classes)
        override suspend fun roster(classId: String): ApiResult<List<RosterPupil>> =
            if (classId == "c1") ApiResult.Ok(listOf(RosterPupil("e1", "Child One", "c1", 90.0))) else ApiResult.Failed(ApiError.NotFound)
        override suspend fun register(classId: String, date: CalendarDate?): ApiResult<ClassRegister> {
            registerCalls += classId to date
            registerGate?.invoke(classId, date)?.await()
            registerAnswer?.let { return it(classId, date) }
            return ApiResult.Ok(ClassRegister(classId, "Grade 5A", date ?: today, rows))
        }
        override suspend fun saveRegister(classId: String, date: CalendarDate, changes: List<RegisterChange>): ApiResult<List<SavedRow>> {
            saves += changes
            saveGate?.await()
            return saveAnswer(changes)
        }
    }

    private fun model(fake: Fake, errors: MutableList<ApiError> = mutableListOf()) =
        TeachingModel(fake, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) { errors += it }.also { it.refresh() }

    private fun TeachingModel.register() = (state.value.register as Load.Ready).value

    @Test
    fun theClassListNeverReadsARegister() {
        val fake = Fake(today, rows)
        val m = TeachingModel(fake, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) {}
        m.refresh(withRegister = false)
        assertTrue(m.state.value.classes is Load.Ready)
        assertTrue(fake.registerCalls.isEmpty())
        m.showRoster("c1")
        assertEquals(1, (m.state.value.roster as Load.Ready).value.size)
    }

    @Test
    fun theFirstClassOpensOnTodayWithNoDateSent() {
        val fake = Fake(today, rows)
        val m = model(fake)
        assertEquals("c1", m.state.value.classId)
        assertEquals(listOf("c1" to null as CalendarDate?), fake.registerCalls)
        assertEquals(today, m.state.value.today)
    }

    @Test
    fun onlyTheRowsChangedInThisVisitAreSentWithTheirLoadedNote() {
        val fake = Fake(today, rows)
        val m = model(fake)
        m.mark("e1", Mark.ABSENT)
        m.mark("e2", Mark.LATE)
        m.mark("e3", Mark.PRESENT)
        m.mark("e3", Mark.PRESENT)
        m.mark("e2", Mark.LATE)
        assertTrue(m.save())
        val sent = fake.saves.single()
        assertEquals(
            listOf(RegisterChange("e1", Mark.ABSENT, "Left at noon"), RegisterChange("e2", Mark.LATE, null), RegisterChange("e3", Mark.PRESENT, null)),
            sent,
        )
        val m2 = model(Fake(today, rows).also { f -> f.saves.clear() })
        m2.mark("e1", Mark.ABSENT)
        m2.mark("e1", Mark.PRESENT)
        // Setting a row back to its loaded mark leaves nothing to send.
        assertFalse(m2.save())
    }

    @Test
    fun anUntouchedRowIsNeverSent() {
        val fake = Fake(today, rows)
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        assertEquals(listOf("e2"), fake.saves.single().map { it.enrollmentId })
    }

    @Test
    fun theSavedRowsBecomeTheState() {
        val fake = Fake(today, rows)
        // The platform answers its own view of the row (a teacher on the web set it LATE meanwhile).
        fake.saveAnswer = { ApiResult.Ok(listOf(SavedRow("e2", Mark.LATE, "From the web", 75.0))) }
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        val r = m.register()
        assertEquals(Mark.LATE, r.rows[1].mark)
        assertEquals("From the web", r.rows[1].note)
        assertEquals(Mark.PRESENT, r.rows[0].mark)
        assertTrue(m.state.value.edits.isEmpty())
        assertTrue(m.state.value.justSaved)
    }

    @Test
    fun theRestArePresentWithoutTouchingMarkedRows() {
        val fake = Fake(today, rows)
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.markRestPresent()
        assertEquals(mapOf("e2" to Mark.ABSENT, "e3" to Mark.PRESENT), m.state.value.edits)
    }

    @Test
    fun anInvalidSaveSaysCheckTheMarksAndIsNotRetried() {
        val fake = Fake(today, rows)
        fake.saveAnswer = { ApiResult.Failed(ApiError.Invalid("invalid")) }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.mark("e2", Mark.ABSENT)
        m.save()
        assertEquals(SaveProblem.CHECK_MARKS, m.state.value.problem)
        assertEquals(1, fake.saves.size)
        assertEquals(mapOf("e2" to Mark.ABSENT), m.state.value.edits)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun aRefusedOrLostSaveKeepsTheMarks() {
        val fake = Fake(today, rows)
        fake.saveAnswer = { ApiResult.Failed(ApiError.Forbidden("school_suspended")) }
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        assertEquals(SaveProblem.ON_THE_WEB, m.state.value.problem)
        fake.saveAnswer = { ApiResult.Failed(ApiError.Offline) }
        m.save()
        assertEquals(SaveProblem.TRY_AGAIN, m.state.value.problem)
        assertEquals(mapOf("e2" to Mark.ABSENT), m.state.value.edits)
        fake.saveAnswer = { ApiResult.Failed(ApiError.NotFound) }
        m.save()
        assertEquals(SaveProblem.NOT_YOUR_CLASS, m.state.value.problem)
        assertFalse(m.state.value.saving)
    }

    @Test
    fun aClassNotTaughtIsNotYourClassNotAnErrorLoop() {
        val fake = Fake(today, rows)
        fake.registerAnswer = { id, _ ->
            if (id == "c2") ApiResult.Failed(ApiError.NotFound) else ApiResult.Ok(ClassRegister(id, "Grade 5A", today, rows))
        }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.chooseClass("c2")
        assertTrue(m.state.value.notYourClass)
        assertEquals(2, fake.registerCalls.size)
        assertTrue(errors.isEmpty())
        m.showRoster("c2")
        assertEquals(Load.Failed(ApiError.NotFound), m.state.value.roster)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun noDayAfterTheSchoolsTodayIsOffered() {
        val fake = Fake(today, rows)
        val m = model(fake)
        m.stepDay(forward = true)
        assertEquals(1, fake.registerCalls.size)
        m.stepDay(forward = false)
        assertEquals("c1" to CalendarDate(2026, 12, 6), fake.registerCalls.last())
        m.stepDay(forward = true)
        // Back to today: no date is sent.
        assertEquals("c1" to null as CalendarDate?, fake.registerCalls.last())
    }

    @Test
    fun changingTheDayDropsUnsavedMarks() {
        val m = model(Fake(today, rows))
        m.mark("e2", Mark.ABSENT)
        m.stepDay(forward = false)
        assertTrue(m.state.value.edits.isEmpty())
        assertNull(m.state.value.problem)
    }

    @Test
    fun theStateNeverPrintsNames() {
        val m = model(Fake(today, rows))
        m.mark("e2", Mark.ABSENT)
        assertFalse("Child" in m.state.value.toString() || "noon" in m.state.value.toString())
    }

    @Test
    fun aMarkMadeWhileSavingStaysToBeSentNext() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>().also { fake.saveGate = it }
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        m.mark("e3", Mark.LATE)
        gate.complete(Unit)
        assertEquals(mapOf("e3" to Mark.LATE), m.state.value.edits)
        assertEquals(Mark.ABSENT, m.register().rows[1].mark)
        assertFalse(m.state.value.saving)
    }

    @Test
    fun aSaveAnswerIsNotLaidOverAnotherDay() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>().also { fake.saveGate = it }
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        m.stepDay(forward = false)
        gate.complete(Unit)
        val r = m.register()
        assertEquals(CalendarDate(2026, 12, 6), r.date)
        assertNull(r.rows[1].mark)
        assertFalse(m.state.value.saving)
        assertFalse(m.state.value.justSaved)
    }

    @Test
    fun anotherDayLoadsBeforeAnyMarkCanLand() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>()
        fake.registerGate = { _, date -> gate.takeIf { date != null } }
        val m = model(fake)
        m.stepDay(forward = false)
        assertEquals(Load.Loading, m.state.value.register)
        m.mark("e2", Mark.ABSENT)
        m.markRestPresent()
        assertTrue(m.state.value.edits.isEmpty())
        assertFalse(m.save())
        gate.complete(Unit)
        assertEquals(CalendarDate(2026, 12, 6), m.register().date)
    }

    @Test
    fun aLateRegisterAnswerIsDropped() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>()
        fake.registerGate = { _, date -> gate.takeIf { date != null } }
        val m = model(fake)
        m.stepDay(forward = false)
        // Back to today before the earlier day answers: today's answer comes first and stays.
        m.chooseClass("c1")
        assertEquals(today, m.register().date)
        gate.complete(Unit)
        assertEquals(today, m.register().date)
    }

    @Test
    fun theRestPresentClearsCheckTheMarks() {
        val fake = Fake(today, rows)
        fake.saveAnswer = { ApiResult.Failed(ApiError.Invalid("invalid")) }
        val m = model(fake)
        m.mark("e2", Mark.ABSENT)
        m.save()
        assertEquals(SaveProblem.CHECK_MARKS, m.state.value.problem)
        m.markRestPresent()
        assertNull(m.state.value.problem)
    }

    @Test
    fun aRowMarkedAgainWhileSavingKeepsTheLastTap() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>().also { fake.saveGate = it }
        val m = model(fake)
        m.mark("e1", Mark.ABSENT)
        m.save()
        // Back to the loaded mark while the save is on its way: the platform will hold ABSENT, so PRESENT must be sent next.
        m.mark("e1", Mark.PRESENT)
        gate.complete(Unit)
        assertEquals(Mark.ABSENT, m.register().rows[0].mark)
        assertEquals(mapOf("e1" to Mark.PRESENT), m.state.value.edits)
        fake.saveGate = null
        m.save()
        assertEquals(listOf(RegisterChange("e1", Mark.PRESENT, "Left at noon")), fake.saves.last())
    }

    @Test
    fun aClassThatLeftTheListStillLoadsTheOneChosenInstead() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>()
        fake.registerGate = { id, _ -> gate.takeIf { id == "c2" } }
        val m = model(fake)
        m.chooseClass("c2")
        fake.classes = fake.classes.take(1)
        m.refresh()
        assertEquals("c1", m.state.value.classId)
        assertEquals("c1", m.register().classId)
        gate.complete(Unit)
        assertEquals("c1", m.register().classId)
    }

    @Test
    fun aReadFromBeforeTheSaveNeverCoversTheSavedRows() {
        val fake = Fake(today, rows)
        val m = model(fake)
        val gate = CompletableDeferred<Unit>()
        fake.registerGate = { _, _ -> gate }
        m.refresh()
        m.mark("e2", Mark.ABSENT)
        m.save()
        gate.complete(Unit)
        assertEquals(Mark.ABSENT, m.register().rows[1].mark)
        assertTrue(m.state.value.justSaved)
    }

    @Test
    fun aRefreshWhileTheSameRegisterLoadsDoesNotReadItTwice() {
        val fake = Fake(today, rows)
        val gate = CompletableDeferred<Unit>()
        val m = model(fake)
        fake.registerGate = { _, _ -> gate }
        m.chooseClass("c2")
        val before = fake.registerCalls.size
        m.refresh()
        assertEquals(before, fake.registerCalls.size)
        gate.complete(Unit)
    }
}
