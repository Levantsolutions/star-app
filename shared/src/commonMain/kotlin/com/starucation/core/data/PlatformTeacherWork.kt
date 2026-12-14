package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.TeacherWorkApi
import com.starucation.core.capability.PlatformFeatures

/**
 * A teacher's assessments and grading queue in real mode (step 1.4; wiring step 6b), read only. Each route is called
 * only while the answer lists its key (`teacher.assignments`, `teacher.grading`). The platform lists these for TEACHER,
 * PRINCIPAL and VICEPRINCIPAL alone, so a guardian or a pupil never calls them.
 */
class PlatformTeacherWork(
    private val api: TeacherWorkApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : TeacherWorkData {
    override suspend fun assignments(): ApiResult<List<TeacherAssignment>> =
        if (answers.value.has(PlatformFeatures.TEACHER_ASSIGNMENTS)) api.assignments(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun gradingQueue(): ApiResult<List<QueueSubmission>> =
        if (answers.value.has(PlatformFeatures.TEACHER_GRADING)) api.gradingQueue(token()) else ApiResult.Failed(ApiError.NotOpenToApp)
}
