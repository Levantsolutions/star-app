package com.starucation.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starucation.app.BuildConfig
import com.starucation.app.StarApplication
import com.starucation.core.api.ApiError
import com.starucation.core.api.MobileApi
import com.starucation.core.api.NewSession
import com.starucation.core.api.Refusal
import com.starucation.core.auth.SignInFlow
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoSource
import com.starucation.core.discovery.DiscoverySource
import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.discovery.schoolFromInvitationLink
import com.starucation.core.discovery.signInIdDomain
import com.starucation.core.model.CalendarDate
import com.starucation.core.session.ReturnPoint
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Every place the app can be, outside the signed-in shell's own tabs. */
sealed interface Screen {
    data object Welcome : Screen
    data class EnterAddress(val invalid: Boolean = false, val notASchool: Boolean = false) : Screen
    data class EnterSignInId(val noSchool: Boolean = false) : Screen
    data object ShortCodeUnavailable : Screen
    data object Checking : Screen
    data class ConfirmSchool(val school: SchoolAddress, val source: DiscoverySource, val signInId: String?) : Screen
    data class SignIn(val school: SchoolAddress, val prefill: String?, val wrong: Boolean = false, val busy: Boolean = false, val problem: ApiError? = null, val again: Boolean = false) : Screen
    data class TwoStep(val school: SchoolAddress, val attemptsLeft: Int, val wrong: Boolean, val busy: Boolean = false, val problem: ApiError? = null) : Screen
    data class ChallengeEnded(val school: SchoolAddress) : Screen
    data class Refused(val refusal: Refusal, val school: SchoolAddress) : Screen
    data class Signed(val session: SchoolSession, val source: SchoolDataSource, val fewRecoveryCodes: Boolean) : Screen
    data object DemoPicker : Screen
    data class Demo(val personaId: String, val source: DemoSource) : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as StarApplication).graph
    private val _screen = MutableStateFlow<Screen>(Screen.Welcome)
    val screen: StateFlow<Screen> = _screen

    private var flow: SignInFlow? = null
    private var returnPoint: ReturnPoint? = null

    init {
        graph.savedSession()?.let { saved ->
            if (!saved.isExpired(System.currentTimeMillis())) enterSession(saved, fewCodes = false)
            else _screen.value = Screen.SignIn(saved.school, prefill = null, again = true)
        }
    }

    // ---- discovery ---------------------------------------------------------

    /**
     * Invitation links are only followed from the welcome and discovery screens. A link tapped
     * while signed in or in the demo is ignored, so a link cannot pose as "sign in again".
     */
    fun openLink(link: String) {
        val here = screen.value
        val idle = here is Screen.Welcome || here is Screen.EnterAddress || here is Screen.EnterSignInId || here is Screen.ShortCodeUnavailable
        if (!idle) return
        val school = schoolFromInvitationLink(link, BuildConfig.ALLOW_LOCAL_HOSTS) ?: return
        confirm(school, DiscoverySource.INVITATION_LINK, signInId = null)
    }

    fun chooseAddress() { _screen.value = Screen.EnterAddress() }
    fun chooseSignInId() { _screen.value = Screen.EnterSignInId() }
    fun chooseShortCode() { _screen.value = Screen.ShortCodeUnavailable }
    fun backToWelcome() { _screen.value = Screen.Welcome }

    fun submitAddress(text: String) {
        val school = SchoolAddress.parse(text, BuildConfig.ALLOW_LOCAL_HOSTS)
        if (school == null) { _screen.value = Screen.EnterAddress(invalid = true); return }
        confirm(school, DiscoverySource.TYPED_ADDRESS, signInId = null)
    }

    fun submitSignInId(id: String) {
        val school = signInIdDomain(id)?.let { SchoolAddress.parse(it, BuildConfig.ALLOW_LOCAL_HOSTS) }
        if (school == null) { _screen.value = Screen.EnterSignInId(noSchool = true); return }
        confirm(school, DiscoverySource.SIGN_IN_ID, signInId = id)
    }

    private fun confirm(school: SchoolAddress, source: DiscoverySource, signInId: String?) {
        _screen.value = Screen.Checking
        viewModelScope.launch {
            when (graph.api(school).confirmSchool()) {
                MobileApi.SchoolCheck.CONFIRMED -> _screen.value = Screen.ConfirmSchool(school, source, signInId)
                MobileApi.SchoolCheck.NOT_A_SCHOOL ->
                    _screen.value = if (source == DiscoverySource.SIGN_IN_ID) Screen.EnterSignInId(noSchool = true)
                    else Screen.EnterAddress(notASchool = true)
                MobileApi.SchoolCheck.OFFLINE -> _screen.value = Screen.EnterAddress(notASchool = true)
            }
        }
    }

    fun schoolConfirmed(s: Screen.ConfirmSchool) {
        flow = SignInFlow(graph.api(s.school), System::currentTimeMillis)
        _screen.value = Screen.SignIn(s.school, s.signInId)
    }

    // ---- sign-in -------------------------------------------------------------

    fun signIn(school: SchoolAddress, id: String, password: String) {
        val f = flow ?: SignInFlow(graph.api(school), System::currentTimeMillis).also { flow = it }
        _screen.value = (screen.value as? Screen.SignIn)?.copy(busy = true, wrong = false, problem = null) ?: return
        viewModelScope.launch { render(school, f.submitCredentials(id, password), id) }
    }

    fun submitCode(school: SchoolAddress, code: String) {
        val f = flow ?: return
        (screen.value as? Screen.TwoStep)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch { render(school, f.submitCode(code), null) }
    }

    fun startAgain(school: SchoolAddress) {
        flow?.startAgain()
        _screen.value = Screen.SignIn(school, prefill = null)
    }

    private fun render(school: SchoolAddress, state: SignInFlow.State, id: String?) {
        _screen.value = when (state) {
            SignInFlow.State.EnterCredentials -> Screen.SignIn(school, id)
            SignInFlow.State.WrongCredentials -> Screen.SignIn(school, id, wrong = true)
            is SignInFlow.State.EnterCode -> Screen.TwoStep(school, state.attemptsLeft, state.wrongCode)
            is SignInFlow.State.Refused -> Screen.Refused(state.refusal, school)
            SignInFlow.State.ChallengeEnded -> Screen.ChallengeEnded(school)
            is SignInFlow.State.Problem -> when (val cur = screen.value) {
                is Screen.TwoStep -> cur.copy(busy = false, problem = state.error)
                is Screen.SignIn -> cur.copy(busy = false, problem = state.error)
                else -> Screen.SignIn(school, id, problem = state.error)
            }
            is SignInFlow.State.SignedIn -> {
                val session = toSession(school, state.session)
                graph.saveSession(session)
                graph.registerDevice(session)
                enterSessionScreen(session, state.fewRecoveryCodesLeft)
            }
        }
    }

    private fun toSession(school: SchoolAddress, s: NewSession) = SchoolSession(
        school = school,
        token = s.token,
        expiresAtMillis = runCatching { Instant.parse(s.expiresAt).toEpochMilli() }.getOrDefault(0L),
        me = s.me,
    )

    private fun enterSession(session: SchoolSession, fewCodes: Boolean) {
        graph.registerDevice(session)
        _screen.value = enterSessionScreen(session, fewCodes)
    }

    private fun enterSessionScreen(session: SchoolSession, fewCodes: Boolean): Screen.Signed {
        val source = PlatformSource(graph.api(session.school), token = { session.token }, today = { today() })
        return Screen.Signed(session, source, fewCodes)
    }

    /** Any 401: clear the token, keep drafts and the place, ask to sign in again (section 5.2.4). */
    fun sessionEnded(session: SchoolSession, place: ReturnPoint?) {
        returnPoint = place
        graph.clearSession()
        flow = SignInFlow(graph.api(session.school), System::currentTimeMillis)
        _screen.value = Screen.SignIn(session.school, prefill = null, again = true)
    }

    fun takeReturnPoint(): ReturnPoint? = returnPoint.also { returnPoint = null }

    fun signOut(session: SchoolSession) {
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
        val source = DemoSource(data, graph.demoProgress, personaId, { today(zone) }) { hoursAgo ->
            Instant.now().minusSeconds(hoursAgo * 3600L).toString()
        }
        _screen.value = Screen.Demo(personaId, source)
    }

    fun switchDemoRole() { _screen.value = Screen.DemoPicker }
    fun endDemo() { _screen.value = Screen.Welcome }
    fun resetDemo(personaId: String) {
        graph.demoProgress.reset()
        startDemo(personaId)
    }

    fun demoDataset() = graph.demoDataset()

    /**
     * "Today" in the school's time zone. Contract v1 does not send the zone; until the capability
     * answer does (APIs needed #2), real mode uses the device zone.
     */
    private fun today(zone: String? = null): CalendarDate {
        val id = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        return LocalDate.now(id).let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }
    }
}
