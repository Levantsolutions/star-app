package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.CalendarDate

/**
 * A class the teacher teaches (step 1.4, `TeacherClass`). Only what the screens show is kept: no capacity, term or
 * colleagues' names. [students] counts ACTIVE enrolments.
 */
data class TeachingClass(
    val id: String,
    val name: String,
    val subjectName: String?,
    val room: String?,
    val schedule: String?,
    val students: Int,
) {
    override fun toString(): String = "TeachingClass(id=$id, students=$students)"
}

/** One ACTIVE enrolment of a class (`TeacherRosterRow`): the pupil by name only. No progress or risk is read. */
data class RosterPupil(
    val enrollmentId: String,
    val name: String,
    val classId: String,
    val attendancePct: Double?,
) {
    override fun toString(): String = "RosterPupil(enrollmentId=$enrollmentId)"
}

/** The register's marks, as the platform names them. */
enum class Mark { PRESENT, ABSENT, LATE, EXCUSED }

/**
 * One pupil's row of a day's register. [mark] is null while the day is not taken for them. [note] is the note on
 * file, kept so that saving a changed mark never erases it (the platform clears a note a save leaves out).
 * [familyNotice] says only that the family has a live absence or pickup notice for the day; its details stay on the web.
 */
data class RegisterRow(
    val enrollmentId: String,
    val name: String,
    val mark: Mark?,
    val note: String?,
    val attendancePct: Double?,
    val familyNotice: Boolean,
) {
    override fun toString(): String = "RegisterRow(enrollmentId=$enrollmentId, mark=$mark, note=${note != null}, notice=$familyNotice)"
}

/** A class's register for one school day (`TeacherRegister`, without the month grid). */
data class ClassRegister(
    val classId: String,
    val className: String,
    val date: CalendarDate,
    val rows: List<RegisterRow>,
) {
    override fun toString(): String = "ClassRegister(classId=$classId, date=${date.iso()}, rows=${rows.size})"

    /**
     * What to send for the marks the teacher set in this visit ([edits], by enrolment): only rows whose mark differs from
     * the loaded one, each with the note it was loaded with, so a row left alone (or changed on the web since) is never
     * overwritten and no note is erased. Edits for rows not on this register are ignored.
     */
    fun changes(edits: Map<String, Mark>): List<RegisterChange> = rows.mapNotNull { row ->
        edits[row.enrollmentId]?.takeIf { it != row.mark }?.let { RegisterChange(row.enrollmentId, it, row.note) }
    }

    /** The register after a save: each saved row takes the platform's answer; rows not sent stay as loaded. */
    fun withSaved(saved: List<SavedRow>): ClassRegister {
        val byId = saved.associateBy { it.enrollmentId }
        return copy(
            rows = rows.map { row ->
                byId[row.enrollmentId]?.let { s -> row.copy(mark = s.mark, note = s.note, attendancePct = s.attendancePct) } ?: row
            },
        )
    }
}

/** A row the teacher changed in this visit, with the note it was loaded with. */
data class RegisterChange(val enrollmentId: String, val mark: Mark, val note: String?) {
    override fun toString(): String = "RegisterChange(enrollmentId=$enrollmentId, mark=$mark)"
}

/** One row of the platform's answer to a save. */
data class SavedRow(val enrollmentId: String, val mark: Mark?, val note: String?, val attendancePct: Double?) {
    override fun toString(): String = "SavedRow(enrollmentId=$enrollmentId, mark=$mark)"
}

/**
 * A teacher's classes, rosters and registers (step 1.4, features `teacher.classes` and `teacher.attendance`; wiring
 * step 6a). Nothing of it is cached, logged or notified (docs/SECURITY.md). A class the account does not teach is
 * missing (404).
 */
interface TeachingData {
    suspend fun teachingClasses(): ApiResult<List<TeachingClass>>

    suspend fun roster(classId: String): ApiResult<List<RosterPupil>>

    /** The register of [classId] for [date], or for today in the school's zone when [date] is null. */
    suspend fun register(classId: String, date: CalendarDate?): ApiResult<ClassRegister>

    /** Saves [changes] only (1 to 300 rows) and answers the saved rows. Saving again replaces the day's marks. */
    suspend fun saveRegister(classId: String, date: CalendarDate, changes: List<RegisterChange>): ApiResult<List<SavedRow>>
}
