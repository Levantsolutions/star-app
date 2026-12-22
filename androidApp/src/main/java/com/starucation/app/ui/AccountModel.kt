package com.starucation.app.ui

import com.starucation.core.api.ApiError
import com.starucation.core.auth.AccountFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Settings > Account (contract step 1.7) for the view model: the open account flow and what Settings shows. It lives in
 * the view model so new recovery codes survive a rotation; a typed password or code is held only by the flow while a
 * step-up is open and is dropped on close. [onOutcome] gets the answers that leave Settings: a new session after a
 * password change, an ended or refused session, or "update required", with the token the request was sent with, so a
 * late 401 for a token a password change replaced ends nothing (D-156).
 */
class AccountModel internal constructor(
    private val scope: CoroutineScope,
    private val newFlow: () -> AccountFlow,
    private val signedToken: () -> String?,
    private val onOutcome: (AccountFlow.State, String?) -> Unit,
    /** New recovery codes were issued and are on screen (the old ones no longer work). */
    private val onNewCodes: () -> Unit = {},
) {
    private var flow: AccountFlow? = null
    private val _state = MutableStateFlow<AccountFlow.State?>(null)

    /** The open account screen in Settings, or null. */
    val state: StateFlow<AccountFlow.State?> = _state

    private val _passwordChanged = MutableStateFlow(false)

    /** True after a password change in this session, so Settings can say other sessions were signed out. */
    val passwordChanged: StateFlow<Boolean> = _passwordChanged

    fun open(task: AccountFlow.Task) {
        if (signedToken() == null) return
        val f = newFlow()
        flow = f
        _passwordChanged.value = false
        _state.value = f.open(task)
    }

    fun changePassword(current: String, new: String) = send { it.changePassword(current, new) }
    fun newRecoveryCodes(code: String) = send { it.newRecoveryCodes(code) }
    fun confirmStepUp(code: String) = send { it.confirmStepUp(code) }

    /** Leaves the account screens; a password or code held for a step-up is dropped. */
    fun close() {
        flow?.close()
        flow = null
        _state.value = null
    }

    /** Sign-out or an ended session: also forgets the password-changed note. */
    fun reset() {
        close()
        _passwordChanged.value = false
    }

    private fun send(call: suspend (AccountFlow) -> AccountFlow.State) {
        val f = flow ?: return
        _state.value = when (val now = _state.value) {
            is AccountFlow.State.Form -> if (now.busy) return else now.copy(busy = true, problem = null)
            is AccountFlow.State.StepUp -> if (now.busy) return else now.copy(busy = true, problem = null)
            else -> return
        }
        scope.launch {
            val next = call(f)
            // The token this action was actually sent with (D-161): a token read before the launch could differ from it.
            val sentWith = f.sentWith
            val ends = next is AccountFlow.State.PasswordChanged || next is AccountFlow.State.SignInAgain
            val sameSession = sentWith != null && signedToken() == sentWith
            when {
                flow === f -> answer(next, sentWith)
                // Closed meanwhile (back, another tab): a new session or a sign-out still applies while the same session is
                // signed in, so a changed password never leaves the app on the revoked token.
                ends && sameSession -> answer(next, sentWith)
                // New codes are shown only once and the old ones no longer work, so they come back rather than being lost.
                next is AccountFlow.State.Codes && sameSession -> {
                    flow?.close()
                    flow = f
                    _state.value = next
                }
                else -> return@launch // anything else is dropped
            }
            if (next is AccountFlow.State.Codes) onNewCodes()
        }
    }

    private fun answer(state: AccountFlow.State, sentWith: String?) {
        val problem = (state as? AccountFlow.State.Form)?.problem ?: (state as? AccountFlow.State.StepUp)?.problem
        val updateRequired = (problem as? AccountFlow.Problem.Error)?.error == ApiError.UpdateRequired
        if (updateRequired || state is AccountFlow.State.PasswordChanged || state is AccountFlow.State.SignInAgain) {
            close()
            if (state is AccountFlow.State.PasswordChanged) _passwordChanged.value = true
            onOutcome(state, sentWith)
        } else _state.value = state
    }
}
