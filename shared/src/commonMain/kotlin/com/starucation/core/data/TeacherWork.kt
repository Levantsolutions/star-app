package com.starucation.core.data

import com.starucation.core.api.ApiResult

/**
 * An assessment of a class the teacher teaches (step 1.4, `TeacherAssignment`), read only. Only what the screen shows is
 * kept: no instructions, points, attempts, groups or status. [dueAt] is the platform instant, or null when there is no
 * due date. The counts are the platform's marking counts.
 */
data class TeacherAssignment(
    val id: String,
    val title: String,
    val classId: String,
    val className: String,
    val dueAt: String?,
    val submissions: Int,
    val graded: Int,
    val pending: Int,
) {
    override fun toString(): String = "TeacherAssignment(id=$id, submissions=$submissions, graded=$graded, pending=$pending)"
}

/**
 * A submission waiting to be marked (`TeacherQueueItem`). The pupil by name only; the work itself (text, file, answers,
 * any AI draft) is never read, and marking happens on the web. [groupName] is set for a group's submission, which the
 * platform lists once.
 */
data class QueueSubmission(
    val id: String,
    val pupilName: String,
    val assignmentTitle: String,
    val className: String,
    val submittedAt: String?,
    val late: Boolean,
    val groupName: String?,
) {
    override fun toString(): String = "QueueSubmission(id=$id, late=$late, group=${groupName != null})"
}

/**
 * A teacher's assessments and grading queue (step 1.4, features `teacher.assignments` and `teacher.grading`; wiring step
 * 6b). Read only: authoring and marking stay on the web. Nothing of it is cached, logged or notified (docs/SECURITY.md).
 */
interface TeacherWorkData {
    /** The assessments of every class the account teaches, newest first. */
    suspend fun assignments(): ApiResult<List<TeacherAssignment>>

    /** The submissions waiting to be marked in those classes. */
    suspend fun gradingQueue(): ApiResult<List<QueueSubmission>>
}
