package com.starucation.app.ui

import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.offline.OfflineSource
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starucation.app.BuildConfig
import com.starucation.app.StarApplication
import com.starucation.core.api.ApiError
import com.starucation.core.api.NewSession
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.SignInFlow
import com.starucation.core.capability.capabilities
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.session.ReturnPoint
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.ZoneId

/**
 * Every place the app can be, outside the signed-in shell's own tabs. There is no school
 * discovery: the host is fixed by the build, and no school name or list shows before sign-in.
 */
sealed interface Screen {
    data object Welcome : Screen
    data class SignIn(val wrong: Boolean = false, val busy: Boolean = false, val problem: ApiError? = null, val again: Boolean = false) : Screen
    data class TwoStep(val attemptsLeft: Int, val wrong: Boolean, val busy: Boolean = false, val problem: ApiError? = null) : Screen
    data object ChallengeEnded : Screen
    /** Step 1.7: turn on two-step sign-in in the app. [key] is a secret: the screen is a secure window. */
    data class SetUpTwoStep(
        val key: SignInFlow.SetupKey?, val wrong: Boolean, val attemptsLeft: Int, val busy: Boolean = false, val problem: ApiError? = null,
    ) : Screen
    /** Recovery codes, shown once in a secure window. */
    data class RecoveryCodes(val codes: List<String>, val then: SignInFlow.AfterCodes) : Screen {
        override fun toString(): String = "RecoveryCodes(${codes.size})"
    }
    /** Step 1.7: replace a temporary password. */
    data class NewPassword(val rejected: PasswordRule?, val busy: Boolean = false, val problem: ApiError? = null) : Screen
    data class Refused(val refusal: Refusal) : Screen
    data class Signed(val session: SchoolSession, val source: SchoolDataSource, val fewRecoveryCodes: Boolean) : Screen
    data object DemoPicker : Screen
    data class Demo(val personaId: String, val source: DemoSource) : Screen
    /** The platform (426) or the verified app config says this version is too old. */
    data object UpdateRequired : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as StarApplication).graph
    private val _screen = MutableStateFlow<Screen>(Screen.Welcome)
    val screen: StateFlow<Screen> = _screen

    private var flow: SignInFlow? = null
    private var returnPoint: ReturnPoint? = null

    /** The web address for steps the app sends to the browser (two-step set-up, password change, privacy). */
    val webOrigin: String get() = graph.host.origin

    init {
        when {
            graph.updateRequiredByConfig() -> _screen.value = Screen.UpdateRequired
            else -> graph.savedSession()?.let { saved ->
                if (!saved.isExpired(System.currentTimeMillis())) _screen.value = enterSessionScreen(saved, fewCodes = false)
                else _screen.value = Screen.SignIn(again = true)
            }
        }
    }

    private fun newFlow() = SignInFlow(graph.api(), System::currentTimeMillis)

    fun chooseSignIn() {
        flow = newFlow()
        _screen.value = Screen.SignIn()
    }

    fun backToWelcome() { flow?.startAgain(); _screen.value = Screen.Welcome }

    // ---- sign-in -------------------------------------------------------------

    fun signIn(id: String, password: String) {
        val f = flow ?: newFlow().also { flow = it }
        _screen.value = (screen.value as? Screen.SignIn)?.copy(busy = true, wrong = false, problem = null) ?: return
        viewModelScope.launch { render(f.submitCredentials(id, password)) }
    }

    fun submitCode(code: String) {
        val f = flow ?: return
        (screen.value as? Screen.TwoStep)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch { render(f.submitCode(code)) }
    }

    /** Two-step set-up: a null [code] fetches (or replaces) the key; a code confirms it. */
    fun setUpTwoStep(code: String?) {
        val f = flow ?: return
        (screen.value as? Screen.SetUpTwoStep)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch { render(if (code == null) f.fetchSetupKey() else f.confirmSetup(code)) }
    }

    fun codesKept() { flow?.let { render(it.codesKept()) } }

    fun submitNewPassword(password: String) {
        val f = flow ?: return
        (screen.value as? Screen.NewPassword)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch { render(f.submitNewPassword(password)) }
    }

    fun startAgain() {
        flow?.startAgain()
        _screen.value = Screen.SignIn()
    }

    private fun render(state: SignInFlow.State) {
        _screen.value = when (state) {
            SignInFlow.State.EnterCredentials -> Screen.SignIn()
            SignInFlow.State.WrongCredentials -> Screen.SignIn(wrong = true)
            is SignInFlow.State.EnterCode -> Screen.TwoStep(state.attemptsLeft, state.wrongCode)
            is SignInFlow.State.Refused -> Screen.Refused(state.refusal)
            SignInFlow.State.ChallengeEnded -> Screen.ChallengeEnded
            is SignInFlow.State.SetUpTwoStep -> Screen.SetUpTwoStep(state.key, state.wrongCode, state.attemptsLeft)
            is SignInFlow.State.KeepRecoveryCodes -> Screen.RecoveryCodes(state.codes, state.then)
            is SignInFlow.State.ChangeTemporaryPassword -> Screen.NewPassword(state.rejected)
            is SignInFlow.State.Problem ->
                if (state.error == ApiError.UpdateRequired) Screen.UpdateRequired
                else when (val cur = screen.value) {
                    is Screen.TwoStep -> cur.copy(busy = false, problem = state.error)
                    is Screen.SetUpTwoStep -> cur.copy(busy = false, problem = state.error)
                    is Screen.NewPassword -> cur.copy(busy = false, problem = state.error)
                    is Screen.SignIn -> cur.copy(busy = false, problem = state.error)
                    else -> Screen.SignIn(problem = state.error)
                }
            is SignInFlow.State.SignedIn -> {
                val session = toSession(state.session)
                graph.saveSession(session)
                enterSessionScreen(session, state.fewRecoveryCodesLeft)
            }
        }
    }

    private fun toSession(s: NewSession) = SchoolSession(
        host = graph.host,
        token = s.token,
        expiresAtMillis = runCatching { Instant.parse(s.expiresAt).toEpochMilli() }.getOrDefault(0L),
        me = s.me,
    )

    private fun enterSessionScreen(session: SchoolSession, fewCodes: Boolean): Screen.Signed {
        // Reading works offline from an encrypted copy (prompt section 18); actions always go to the platform.
        val source = OfflineSource(
            PlatformSource(
                graph.api(), token = { session.token }, today = { today() },
                capabilityFetcher = { graph.api().capabilities(session.token) },
            ),
            graph.offlineStore(session), System::currentTimeMillis,
        )
        return Screen.Signed(session, source, fewCodes)
    }

    /** Any 401: clear the token, keep drafts and the place, ask to sign in again (section 5.2.4). */
    fun sessionEnded(place: ReturnPoint?) {
        closeAccount()
        _passwordChanged.value = false
        ConcernDraft.clear()
        returnPoint = place
        graph.clearSession()
        flow = newFlow()
        _screen.value = Screen.SignIn(again = true)
    }

    fun updateRequired() { closeAccount(); ConcernDraft.clear(); _screen.value = Screen.UpdateRequired }

    fun takeReturnPoint(): ReturnPoint? = returnPoint.also { returnPoint = null }

    fun signOut(session: SchoolSession) {
        closeAccount()
        _passwordChanged.value = false
        ConcernDraft.clear()
        viewModelScope.launch {
            graph.signOut(session)
            _screen.value = Screen.Welcome
        }
    }

    // ---- account (Settings, contract step 1.7) -------------------------------------

    private var account: AccountFlow? = null
    private val _account = MutableStateFlow<AccountFlow.State?>(null)

    /** The open account screen in Settings, or null. Kept here so new recovery codes survive a rotation. */
    val accountState: StateFlow<AccountFlow.State?> = _account

    private val _passwordChanged = MutableStateFlow(false)

    /** True after a password change in this session, so Settings can say other sessions were signed out. */
    val passwordChanged: StateFlow<Boolean> = _passwordChanged

    fun openAccount(task: AccountFlow.Task) {
        if (_screen.value !is Screen.Signed) return
        val f = AccountFlow(AccountSecurityApi(graph.api())) { (_screen.value as? Screen.Signed)?.session?.token.orEmpty() }
        account = f
        _passwordChanged.value = false
        _account.value = f.open(task)
    }

    fun changePassword(current: String, new: String) = runAccount { it.changePassword(current, new) }
    fun newRecoveryCodes(code: String) = runAccount { it.newRecoveryCodes(code) }
    fun confirmStepUp(code: String) = runAccount { it.confirmStepUp(code) }

    /** Leaves the account screens; a password or code held for a step-up is dropped. */
    fun closeAccount() {
        account?.close()
        account = null
        _account.value = null
    }

    private fun runAccount(call: suspend (AccountFlow) -> AccountFlow.State) {
        val f = account ?: return
        _account.value = when (val now = _account.value) {
            is AccountFlow.State.Form -> if (now.busy) return else now.copy(busy = true, problem = null)
            is AccountFlow.State.StepUp -> if (now.busy) return else now.copy(busy = true, problem = null)
            else -> return
        }
        val signedAs = (_screen.value as? Screen.Signed)?.session?.token
        viewModelScope.launch {
            val next = call(f)
            val ends = next is AccountFlow.State.PasswordChanged || next is AccountFlow.State.SignInAgain
            when {
                account === f -> onAccount(next)
                // Closed meanwhile (back, another tab): a new session or a sign-out still applies while the same session is
                // signed in, so a changed password never leaves the app on the revoked token. Anything else is dropped.
                ends && signedAs != null && (_screen.value as? Screen.Signed)?.session?.token == signedAs -> onAccount(next)
            }
        }
    }

    private fun onAccount(state: AccountFlow.State) {
        val problem = (state as? AccountFlow.State.Form)?.problem ?: (state as? AccountFlow.State.StepUp)?.problem
        when {
            (problem as? AccountFlow.Problem.Error)?.error == ApiError.UpdateRequired -> updateRequired()
            state is AccountFlow.State.PasswordChanged -> {
                // Store the new token at once: the old one and every other session are already signed out.
                closeAccount()
                val session = toSession(state.session)
                graph.saveSession(session)
                _passwordChanged.value = true
                _screen.value = enterSessionScreen(session, fewCodes = false)
            }
            state is AccountFlow.State.SignInAgain -> {
                closeAccount()
                val refusal = state.refusal
                if (refusal == null) sessionEnded(null)
                else {
                    ConcernDraft.clear()
                    graph.clearSession()
                    flow = newFlow()
                    _screen.value = Screen.Refused(refusal)
                }
            }
            else -> _account.value = state
        }
    }

    // ---- demo ------------------------------------------------------------------

    val demoEnabled: Boolean get() = BuildConfig.DEMO_ENABLED

    fun openDemo() { if (demoEnabled) _screen.value = Screen.DemoPicker }

    fun startDemo(personaId: String) {
        val data = graph.demoDataset()
        val zone = data.personas.firstOrNull { it.id == personaId }?.let { p -> data.school(p.schoolId).timeZone }
        val source = DemoSource(
            data, graph.demoProgress, personaId, { today(zone) },
            nowIso = { hoursAgo -> Instant.now().minusSeconds(hoursAgo * 3600L).toString() },
            nowTime = { nowTime(zone) },
        )
        _screen.value = Screen.Demo(personaId, source)
    }

    fun switchDemoRole() { ConcernDraft.clear(); _screen.value = Screen.DemoPicker }
    fun endDemo() { ConcernDraft.clear(); _screen.value = Screen.Welcome }
    /** "Reset demo" on the role picker: every demo role starts again from the beginning. */
    fun resetDemoProgress() = graph.demoProgress.reset()

    fun demoDataset() = graph.demoDataset()

    /**
     * "Today" in the school's time zone. Contract v1 does not send the zone; the capability answer
     * will (school.timeZone). Until then real mode uses the device zone.
     */
    /** "HH:mm" in the school's zone (the device zone if unknown). */
    private fun nowTime(zone: String?): String {
        val id = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        return LocalTime.now(id).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    }

    private fun today(zone: String? = null): CalendarDate {
        val id = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        return LocalDate.now(id).let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }
    }
}
