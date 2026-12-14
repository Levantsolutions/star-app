package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.TeacherApi
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.CalendarDate

/**
 * A teacher's classes and registers in real mode (step 1.4; wiring step 6a). Classes and rosters are read only while
 * the answer lists `teacher.classes`, registers while it lists `teacher.attendance`, and a register is saved only when
 * that key is listed for writing. The platform lists these keys for TEACHER, PRINCIPAL and VICEPRINCIPAL alone, so a
 * guardian or a pupil never calls them. A class id the app never received is not sent.
 */
class PlatformTeaching(
    private val api: TeacherApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : TeachingData {
    override suspend fun teachingClasses(): ApiResult<List<TeachingClass>> {
        if (!answers.value.has(PlatformFeatures.TEACHER_CLASSES)) return ApiResult.Failed(ApiError.NotOpenToApp)
        return api.classes(token())
    }

    override suspend fun roster(classId: String): ApiResult<List<RosterPupil>> {
        if (!answers.value.has(PlatformFeatures.TEACHER_CLASSES)) return ApiResult.Failed(ApiError.NotOpenToApp)
        if (!validId(classId)) return ApiResult.Failed(ApiError.NotFound)
        return api.roster(token(), classId)
    }

    override suspend fun register(classId: String, date: CalendarDate?): ApiResult<ClassRegister> {
        if (!answers.value.has(PlatformFeatures.TEACHER_ATTENDANCE)) return ApiResult.Failed(ApiError.NotOpenToApp)
        if (!validId(classId)) return ApiResult.Failed(ApiError.NotFound)
        return api.register(token(), classId, date)
    }

    override suspend fun saveRegister(classId: String, date: CalendarDate, changes: List<RegisterChange>): ApiResult<List<SavedRow>> {
        if (!answers.value.canWrite(PlatformFeatures.TEACHER_ATTENDANCE)) return ApiResult.Failed(ApiError.NotOpenToApp)
        if (!validId(classId)) return ApiResult.Failed(ApiError.NotFound)
        return api.save(token(), classId, date, changes)
    }

    private fun validId(id: String) = id.isNotBlank() && id.length <= MAX_ID

    private companion object {
        /** The contract's bound on `classId`. */
        const val MAX_ID = 64
    }
}
