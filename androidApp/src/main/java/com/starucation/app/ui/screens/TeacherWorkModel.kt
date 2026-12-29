package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.QueueSubmission
import com.starucation.core.data.TeacherAssignment
import com.starucation.core.data.TeacherWorkData
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A teacher's assessments and grading queue (wiring step 6b), read only. Held in memory only: nothing of it is saved,
 * logged or notified (docs/SECURITY.md). Each list is read once when its screen opens and again only when asked; a
 * refusal is shown, never retried on its own. Refusals go through [onError] as on every screen.
 */
class TeacherWorkModel(
    private val source: TeacherWorkData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _assignments = MutableStateFlow<Load<List<TeacherAssignment>>>(Load.Loading)
    val assignments: StateFlow<Load<List<TeacherAssignment>>> = _assignments

    private val _queue = MutableStateFlow<Load<List<QueueSubmission>>>(Load.Loading)
    val queue: StateFlow<Load<List<QueueSubmission>>> = _queue

    // One counter per list: an answer to an older read is dropped, so quick tab switches never show stale rows.
    private val reads = IntArray(2)

    fun refreshAssignments() = read(_assignments, ASSIGNMENTS) { source.assignments() }

    fun refreshQueue() = read(_queue, QUEUE) { source.gradingQueue() }

    private fun <T> read(into: MutableStateFlow<Load<T>>, slot: Int, call: suspend () -> ApiResult<T>) {
        val mine = ++reads[slot]
        scope.launch {
            val r = guarded(call)
            if (mine != reads[slot]) return@launch
            val previous = into.value
            into.value = when (r) {
                is ApiResult.Ok -> Load.Ready(r.value, now())
                is ApiResult.Failed -> {
                    onError(r.error)
                    // Offline: keep what is on screen rather than blanking it.
                    if (previous is Load.Ready && keepsScreen(r.error)) previous.copy(problem = r.error) else Load.Failed(r.error)
                }
            }
        }
    }

    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    private companion object {
        const val ASSIGNMENTS = 0
        const val QUEUE = 1
    }
}
