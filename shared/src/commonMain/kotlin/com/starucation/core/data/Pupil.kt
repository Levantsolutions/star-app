package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.CalendarDate

/**
 * Step pupil (wiring step 5): a pupil's own work, read only. Pupils use the app only for testing, where the platform's
 * pupil test switch is on; elsewhere they are refused at sign-in. Handing work in stays on the web.
 */

/** A task due within a week, from `pupil/overview` `dueSoon[]`. [dueAt] is a platform instant, or null. */
data class PupilDue(val id: String, val title: String, val className: String?, val dueAt: String?) {
    override fun toString() = "PupilDue(id=$id)"
}

/** Where the pupil's latest attempt stands, read from its timestamps only, never from the web's status words. */
enum class AttemptState { NONE, STARTED, HANDED_IN, MARKED }

/** One task from `pupil/work`: no answer text, file or answer key is sent. */
data class PupilTask(
    val id: String,
    val title: String,
    val className: String?,
    val subjectName: String?,
    val dueAt: String?,
    val attempt: AttemptState,
) {
    override fun toString() = "PupilTask(id=$id, attempt=$attempt)"
}

/** One piece of graded work from `pupil/progress`. [feedback] is the teacher's plain text to the pupil. */
data class PupilGrade(
    val id: String,
    val task: String,
    val className: String?,
    val grade: Double?,
    val total: Double?,
    val feedback: String?,
    val gradedAt: String?,
    /** The school day of [gradedAt], filled in by the source that knows the school's zone. */
    val gradedOn: CalendarDate? = null,
) {
    /** Never prints the task, the class, the mark or the feedback: they are the pupil's own. */
    override fun toString() = "PupilGrade(id=$id, marked=${grade != null}, feedback=${feedback != null})"
}

/** The pupil's graded work, newest first, and the average the platform gives. */
data class PupilProgress(val overallAvg: Double?, val graded: List<PupilGrade>) {
    override fun toString() = "PupilProgress(average=${overallAvg != null}, graded=${graded.size})"
}

/** The pupil's graded work. Demo mode simulates it; real mode reads `pupil/progress`. */
interface GradesData {
    suspend fun progress(): ApiResult<PupilProgress>
}
