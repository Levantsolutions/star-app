package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.GradesData
import com.starucation.core.data.PupilProgress
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A pupil's marked work and overall average (wiring step 5), read only. Held in memory only: nothing of it is saved,
 * logged or notified (docs/SECURITY.md). Kept apart from
 * [ShellModel] so each stays small; refusals go through [onError] as on every screen.
 */
class GradesModel(
    private val source: GradesData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow<Load<PupilProgress>>(Load.Loading)
    val state: StateFlow<Load<PupilProgress>> = _state

    /** Reads the marks again; what is on screen stays while offline. */
    fun refresh() {
        scope.launch {
            val r = guarded { source.progress() }
            val previous = _state.value
            _state.value = when (r) {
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
}
