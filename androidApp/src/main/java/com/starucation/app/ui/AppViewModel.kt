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
import com.starucation.core.api.Refusal
import com.starucation.core.auth.SignInFlow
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
                if (!saved.isExpired(System.currentTimeMillis())) enterSession(saved, fewCodes = false)
                else _screen.value = Screen.SignIn(again = true)
            }
        }
    }

    fun chooseSignIn() {
        flow = SignInFlow(graph.api(), System::currentTimeMillis)
        _screen.value = Screen.SignIn()
    }

    fun backToWelcome() { flow?.startAgain(); _screen.value = Screen.Welcome }

    // ---- sign-in -------------------------------------------------------------

    fun signIn(id: String, password: String) {
        val f = flow ?: SignInFlow(graph.api(), System::currentTimeMillis).also { flow = it }
        _screen.value = (screen.value as? Screen.SignIn)?.copy(busy = true, wrong = false, problem = null) ?: return
        viewModelScope.launch { render(f.submitCredentials(id, password)) }
    }

    fun submitCode(code: String) {
        val f = flow ?: return
        (screen.value as? Screen.TwoStep)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch { render(f.submitCode(code)) }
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
            is SignInFlow.State.Problem ->
                if (state.error == ApiError.UpdateRequired) Screen.UpdateRequired
                else when (val cur = screen.value) {
                    is Screen.TwoStep -> cur.copy(busy = false, problem = state.error)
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

    private fun enterSession(session: SchoolSession, fewCodes: Boolean) {
        _screen.value = enterSessionScreen(session, fewCodes)
    }

    private fun enterSessionScreen(session: SchoolSession, fewCodes: Boolean): Screen.Signed {
        // Reading works offline from an encrypted copy (prompt section 18); actions always go to the platform.
        val source = OfflineSource(
            PlatformSource(graph.api(), token = { session.token }, today = { today() }), graph.offlineStore(session), System::currentTimeMillis,
        )
        return Screen.Signed(session, source, fewCodes)
    }

    /** Any 401: clear the token, keep drafts and the place, ask to sign in again (section 5.2.4). */
    fun sessionEnded(place: ReturnPoint?) {
        ConcernDraft.clear()
        returnPoint = place
        graph.clearSession()
        flow = SignInFlow(graph.api(), System::currentTimeMillis)
        _screen.value = Screen.SignIn(again = true)
    }

    fun updateRequired() { ConcernDraft.clear(); _screen.value = Screen.UpdateRequired }

    fun takeReturnPoint(): ReturnPoint? = returnPoint.also { returnPoint = null }

    fun signOut(session: SchoolSession) {
        ConcernDraft.clear()
        viewModelScope.launch {
            graph.signOut(session)
            _screen.value = Screen.Welcome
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
