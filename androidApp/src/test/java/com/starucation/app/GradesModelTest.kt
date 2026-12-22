package com.starucation.app

import com.starucation.app.ui.screens.GradesModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.GradesData
import com.starucation.core.data.PupilGrade
import com.starucation.core.data.PupilProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** A pupil's marks (wiring step 5): shown when they come, a problem when they do not, and kept while offline. */
class GradesModelTest {
    private class Answers(vararg val answers: () -> ApiResult<PupilProgress>) : GradesData {
        var calls = 0
        override suspend fun progress(): ApiResult<PupilProgress> = answers[calls++]()
    }

    private val progress = PupilProgress(85.5, listOf(PupilGrade("g1", "Spelling test", "Class 4A", 17.0, 20.0, null, null)))

    private fun model(source: GradesData, errors: MutableList<ApiError>) =
        GradesModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) { errors += it }

    @Test
    fun marksThatComeAreShown() {
        val errors = mutableListOf<ApiError>()
        val m = model(Answers({ ApiResult.Ok(progress) }), errors)
        m.refresh()
        assertEquals(Load.Ready(progress, 7L), m.state.value)
        assertEquals(emptyList<ApiError>(), errors)
    }

    @Test
    fun aThrowingClientShowsAProblem() {
        val errors = mutableListOf<ApiError>()
        val m = model(Answers({ error("boom") }), errors)
        m.refresh()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value)
        assertEquals(listOf<ApiError>(ApiError.Unexpected), errors)
    }

    @Test
    fun aRefusalShowsAndIsPassedOn() {
        val errors = mutableListOf<ApiError>()
        val m = model(Answers({ ApiResult.Failed(ApiError.Forbidden("forbidden")) }), errors)
        m.refresh()
        assertEquals(Load.Failed(ApiError.Forbidden("forbidden")), m.state.value)
        assertEquals(listOf<ApiError>(ApiError.Forbidden("forbidden")), errors)
    }

    @Test
    fun offlineKeepsTheMarksOnScreen() {
        val errors = mutableListOf<ApiError>()
        val m = model(Answers({ ApiResult.Ok(progress) }, { ApiResult.Failed(ApiError.Offline) }), errors)
        m.refresh()
        m.refresh()
        assertEquals(Load.Ready(progress, 7L, problem = ApiError.Offline), m.state.value)
        assertEquals(listOf<ApiError>(ApiError.Offline), errors)
    }
}
