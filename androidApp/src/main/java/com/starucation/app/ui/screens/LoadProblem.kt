package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.starucation.app.R
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import kotlinx.coroutines.launch

/**
 * A screen's load that failed (STATE-3): what went wrong in the screen's words, and "Try again" when trying again can
 * help (no network, the service busy or not answering). A refusal (not open for the account, not available) reads as
 * information, never as an error to retry. [text] lets a screen keep its own wording for a missing item.
 */
@Composable
fun LoadProblem(error: ApiError, text: String = loadProblemText(error), onRetry: (suspend () -> Unit)?) {
    val scope = rememberCoroutineScope()
    var trying by remember(error) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        Notice(text, if (isRefusal(error)) NoticeTone.INFO else NoticeTone.ERROR)
        if (onRetry != null && isRetryable(error)) {
            SecondaryButton(stringResource(R.string.attendance_try_again), {
                if (!trying) {
                    trying = true
                    scope.launch { try { onRetry() } finally { trying = false } }
                }
            })
        }
    }
}

/**
 * A screen load's problem in plain words (STATE-2, STATE-6, STATE-10): "not available here" for a 404 or a feature
 * not open to the app (never the sign-in wording), "not open for your account" for a 403, "busy" for a 429; anything
 * else as everywhere else.
 */
@Composable
fun loadProblemText(error: ApiError): String = when (error) {
    ApiError.NotFound, ApiError.NotOpenToApp -> stringResource(R.string.problem_screen_unavailable)
    is ApiError.Forbidden -> stringResource(R.string.problem_not_open)
    is ApiError.TooManyRequests -> stringResource(R.string.problem_screen_busy)
    else -> problemText(error)
}

private fun isRefusal(error: ApiError) = error == ApiError.NotFound || error == ApiError.NotOpenToApp || error is ApiError.Forbidden

/** Trying again can help: no answer, the service busy or failing, or an answer the app could not read. */
fun isRetryable(error: ApiError): Boolean = when (error) {
    ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Unexpected -> true
    is ApiError.Server, is ApiError.TooManyRequests -> true
    else -> false
}

/**
 * Data kept on screen after a refresh failed for a passing reason (STATE-5, STATE-7; D-121): the reason, when the data
 * on screen was loaded, and "Try again". Nothing is shown while the data is fresh.
 */
fun androidx.compose.foundation.lazy.LazyListScope.keptNote(load: Load<*>?, onRetry: (suspend () -> Unit)?) {
    val ready = load as? Load.Ready<*> ?: return
    val problem = ready.problem ?: return
    // No key: a screen can show two of these (Attendance: classes and register).
    item { KeptNote(problem, ready.refreshedAtMillis, onRetry) }
}

@Composable
private fun KeptNote(problem: ApiError, loadedAtMillis: Long, onRetry: (suspend () -> Unit)?) {
    val saved = java.time.Instant.ofEpochMilli(loadedAtMillis).atZone(java.time.ZoneId.systemDefault())
    val time = "%02d:%02d".format(java.util.Locale.ROOT, saved.hour, saved.minute)
    LoadProblem(problem, stringResource(R.string.kept_note, problemText(problem), com.starucation.app.ui.leftToRight(time)), onRetry)
}
