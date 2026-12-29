package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ClassRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RosterPupil
import com.starucation.core.data.TeachingClass
import com.starucation.core.data.TeachingData
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Why a register could not be saved, as the screen words it. */
enum class SaveProblem {
    /** 400: the platform refused the marks. Shown once; never sent again by itself. */
    CHECK_MARKS,

    /** 403: the register is taken on the web for now (for example a suspended school). */
    ON_THE_WEB,

    /** 404: the class is not one this account teaches. */
    NOT_YOUR_CLASS,

    /** Anything else (offline, busy, server): the marks stay and "Try again" sends them. */
    TRY_AGAIN,
}

/**
 * What the Classes and Attendance screens show. [edits] are the marks the teacher set in this visit, by enrolment;
 * they live in memory only and are never queued offline. [today] is the school's today, as the platform gave it for
 * the first register read without a date; days after it are never offered.
 */
data class TeachingState(
    val classes: Load<List<TeachingClass>> = Load.Loading,
    val classId: String? = null,
    val register: Load<ClassRegister>? = null,
    val today: CalendarDate? = null,
    val edits: Map<String, Mark> = emptyMap(),
    val saving: Boolean = false,
    val justSaved: Boolean = false,
    val problem: SaveProblem? = null,
    /** The roster on show in Classes, with its class id; null while the class list shows. */
    val rosterOf: String? = null,
    val roster: Load<List<RosterPupil>>? = null,
) {
    /** True when the class could not be opened because it is not this account's (404). */
    val notYourClass: Boolean get() = (register as? Load.Failed)?.error == ApiError.NotFound

    override fun toString(): String = "TeachingState(classId=$classId, edits=${edits.size}, saving=$saving, problem=$problem)"
}

/**
 * A teacher's classes, rosters and registers (wiring step 6a). Held in memory only: nothing is saved, logged or
 * notified (docs/SECURITY.md). A save sends only the rows changed in this visit, each with its loaded note, and the
 * saved rows the platform answers become the new state. Kept apart from [ShellModel] so each stays small; refusals go
 * through [onError] as on every screen, except a 404, which reads as "not your class".
 */
class TeachingModel(
    private val source: TeachingData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(TeachingState())

    /** The latest register read asked for; an answer to any earlier one is dropped, so a late answer never shows another day. */
    private var registerRequest = 0
    val state: StateFlow<TeachingState> = _state

    /**
     * Reads the classes again, then, with [withRegister], the register of the chosen class (the first one when none is
     * chosen yet). Classes passes false so a class list never reads a register.
     */
    fun refresh(withRegister: Boolean = true) {
        scope.launch {
            val r = guarded { source.teachingClasses() }
            val previous = _state.value
            when (r) {
                is ApiResult.Ok -> {
                    val chosen = previous.classId?.takeIf { id -> r.value.any { it.id == id } } ?: r.value.firstOrNull()?.id
                    _state.value = previous.copy(classes = Load.Ready(r.value, now()), classId = chosen)
                    val inFlight = previous.register == Load.Loading && previous.classId == chosen
                    if (withRegister && chosen != null && previous.edits.isEmpty() && !inFlight) loadRegister(chosen, shownDate())
                }
                is ApiResult.Failed -> {
                    report(r.error)
                    _state.value = previous.copy(classes = keep(previous.classes, r.error))
                }
            }
        }
    }

    /** Opens [classId]'s register for today. Unsaved marks of the class left behind are dropped. */
    fun chooseClass(classId: String) {
        if (_state.value.classes.let { it is Load.Ready && it.value.none { c -> c.id == classId } }) return
        _state.value = _state.value.copy(classId = classId, register = Load.Loading, edits = emptyMap(), justSaved = false, problem = null)
        scope.launch { loadRegister(classId, null) }
    }

    /** One school day earlier or later; never after the school's today. Unsaved marks are dropped. */
    fun stepDay(forward: Boolean) {
        val s = _state.value
        val shown = (s.register as? Load.Ready)?.value?.date ?: return
        val today = s.today ?: return
        val target = shown.plusDays(if (forward) 1 else -1)
        if (target > today) return
        val classId = s.classId ?: return
        _state.value = s.copy(register = Load.Loading, edits = emptyMap(), justSaved = false, problem = null)
        scope.launch { loadRegister(classId, target.takeIf { it != today }) }
    }

    /** Sets one pupil's mark in this visit. Setting it back to the loaded mark takes the row out of the save. */
    fun mark(enrollmentId: String, mark: Mark) {
        val s = _state.value
        val register = (s.register as? Load.Ready)?.value ?: return
        val row = register.rows.firstOrNull { it.enrollmentId == enrollmentId } ?: return
        // While a save is on its way the row's mark may be about to change, so every tap is kept and settled when it answers.
        val edits = if (row.mark == mark && !s.saving) s.edits - enrollmentId else s.edits + (enrollmentId to mark)
        _state.value = s.copy(edits = edits, justSaved = false, problem = if (s.problem == SaveProblem.CHECK_MARKS) null else s.problem)
    }

    /** Marks present every pupil who has no mark yet, on file or in this visit. Marks already set stay. */
    fun markRestPresent() {
        val s = _state.value
        val register = (s.register as? Load.Ready)?.value ?: return
        val rest = register.rows.filter { it.mark == null && it.enrollmentId !in s.edits }.associate { it.enrollmentId to Mark.PRESENT }
        if (rest.isNotEmpty()) {
            _state.value = s.copy(edits = s.edits + rest, justSaved = false, problem = if (s.problem == SaveProblem.CHECK_MARKS) null else s.problem)
        }
    }

    /** Sends the changed rows. False when there is nothing to send (the screen then asks for a mark first). */
    fun save(): Boolean {
        val s = _state.value
        val register = (s.register as? Load.Ready)?.value ?: return false
        if (s.saving) return true
        val changes = register.changes(s.edits)
        if (changes.isEmpty()) return false
        _state.value = s.copy(saving = true, problem = null, justSaved = false)
        // A read of this register already on its way answers from before the save, so it is dropped; the screen stays as it is.
        registerRequest++
        scope.launch {
            val r = guarded { source.saveRegister(register.classId, register.date, changes) }
            val current = _state.value
            // The answer belongs to the register it was sent for; if another class or day is on screen now, it is not laid over it.
            val shown = (current.register as? Load.Ready)?.value?.takeIf { it.classId == register.classId && it.date == register.date }
            if (shown == null) {
                // A refusal such as 401 still ends the session; nothing else is shown on the other register.
                if (r is ApiResult.Failed) report(r.error)
                _state.value = current.copy(saving = false)
                return@launch
            }
            _state.value = when (r) {
                // The platform's saved rows are the new state; the marks sent are not laid over them. A mark changed while
                // the save was on its way stays, to be sent next.
                is ApiResult.Ok -> {
                    val saved = shown.withSaved(r.value)
                    current.copy(
                        register = Load.Ready(saved, now()), saving = false, justSaved = true,
                        // What was sent is settled by the answer; a later tap stays unless it matches the saved row.
                        edits = current.edits.filter { (id, mark) ->
                            changes.none { it.enrollmentId == id && it.mark == mark } && saved.rows.any { it.enrollmentId == id && it.mark != mark }
                        },
                    )
                }
                is ApiResult.Failed -> {
                    val problem = problemOf(r.error)
                    if (problem == SaveProblem.TRY_AGAIN) report(r.error)
                    current.copy(saving = false, problem = problem)
                }
            }
        }
        return true
    }

    /** Opens [classId]'s roster in Classes; null goes back to the class list. */
    fun showRoster(classId: String?) {
        _state.value = _state.value.copy(rosterOf = classId, roster = classId?.let { Load.Loading })
        if (classId == null) return
        scope.launch {
            val r = guarded { source.roster(classId) }
            if (_state.value.rosterOf != classId) return@launch
            _state.value = _state.value.copy(
                roster = when (r) {
                    is ApiResult.Ok -> Load.Ready(r.value, now())
                    is ApiResult.Failed -> {
                        if (r.error != ApiError.NotFound) report(r.error)
                        Load.Failed(r.error)
                    }
                },
            )
        }
    }

    /** What a failed save means on screen. A 401 and the like also go to [onError] through [report]. */
    private fun problemOf(error: ApiError): SaveProblem = when (error) {
        is ApiError.Invalid -> SaveProblem.CHECK_MARKS
        is ApiError.Forbidden -> { onError(error); SaveProblem.ON_THE_WEB }
        ApiError.NotFound -> SaveProblem.NOT_YOUR_CLASS
        else -> SaveProblem.TRY_AGAIN
    }

    private fun shownDate(): CalendarDate? {
        val s = _state.value
        val shown = (s.register as? Load.Ready)?.value?.date ?: return null
        return shown.takeIf { it != s.today }
    }

    private suspend fun loadRegister(classId: String, date: CalendarDate?) {
        val previous = _state.value.register
        val request = ++registerRequest
        // Another class or day never stays tappable while its register loads, so no mark lands on the wrong one.
        val same = previous is Load.Ready && previous.value.classId == classId && previous.value.date == (date ?: _state.value.today)
        if (!same) _state.value = _state.value.copy(register = Load.Loading)
        val r = guarded { source.register(classId, date) }
        val s = _state.value
        if (request != registerRequest || s.classId != classId) return
        _state.value = when (r) {
            is ApiResult.Ok -> s.copy(
                register = Load.Ready(r.value, now()),
                // The first register read for today sets the school's today; later ones never move it forward by guesswork.
                today = if (date == null) r.value.date else s.today,
            )
            is ApiResult.Failed -> {
                if (r.error != ApiError.NotFound) report(r.error)
                // Offline keeps what is on screen only when it is the very register asked for, never another class or day.
                s.copy(register = if (same && previous != null) keep(previous, r.error) else Load.Failed(r.error))
            }
        }
    }

    private fun report(error: ApiError) = onError(error)

    private fun <T> keep(previous: Load<T>, error: ApiError): Load<T> =
        if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)

    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }
}
