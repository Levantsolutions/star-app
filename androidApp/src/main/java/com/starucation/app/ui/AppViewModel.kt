package com.starucation.app.ui

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starucation.app.BuildConfig
import com.starucation.app.StarApplication
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.app.ui.screens.schoolDate
import com.starucation.core.api.Refusal
import com.starucation.core.demo.DemoDataset
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.offline.StoreThread
import com.starucation.core.platform.systemSchoolClock
import com.starucation.core.session.AppServices
import com.starucation.core.session.SchoolSession
import com.starucation.core.state.AppModel
import com.starucation.core.state.AppPlatform
import com.starucation.core.state.KeptWork
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android's holder of the shared [AppModel] (I3i, D-314): the start, sign-in, lock, sign-in-again and sign-out run there,
 * on this ViewModel's scope, with Android's IO threads, the concern draft's clear, the school-day reading and the demo
 * flag. What only Compose needs ([coldLockPending]) stays here. Every member is the model's, as before.
 */
class AppViewModel @VisibleForTesting constructor(
    app: Application,
    private val graph: AppServices,
    /** Where the saved session is opened and a sign-out is sent: the IO threads; tests run them in place (D-133). */
    io: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(app) {
    /** The one Android makes: the app's own graph. */
    constructor(app: Application) : this(app, (app as StarApplication).graph)

    private val model = AppModel(
        graph, viewModelScope, io,
        AppPlatform(
            storeThread = IoStoreThread,
            clearConcern = { ConcernDraft.clear() },
            schoolDay = { iso, zone -> schoolDate(iso, zone) },
            demoEnabled = BuildConfig.DEMO_ENABLED,
        ),
    )

    init {
        // The window's close for good, not by a configuration change (D-249 M1), as before.
        addCloseable { model.locking.windowClosed() }
    }

    val screen get() = model.screen

    /** Refusals that matched no account noted this run: counted only, nothing else is kept of them (D-208). */
    internal val unmatchedRefusals: Int get() = model.unmatchedRefusals

    /**
     * The app was away long enough while the saved session was still being opened (PERF-2): the lock is decided when
     * that session first shows, in the same frame, so not one frame of it is drawn unlocked. Kept here, not in the
     * activity, so an activity made again before the session opens does not lose it.
     */
    val coldLockPending = mutableStateOf(false)

    val recoveryHint get() = model.recoveryHint
    val recoveryHintState get() = model.recoveryHintState
    val kept get() = model.kept
    val webOrigin: String get() = model.webOrigin

    fun chooseSignIn() = model.chooseSignIn()
    fun backToWelcome() = model.backToWelcome()
    fun signIn(id: String, password: String) = model.signIn(id, password)
    fun submitCode(code: String) = model.submitCode(code)
    fun setUpTwoStep(code: String?) = model.setUpTwoStep(code)
    fun codesKept() = model.codesKept()
    fun submitNewPassword(password: String) = model.submitNewPassword(password)
    fun startAgain() = model.startAgain()

    val learnSchool: (session: SchoolSession, me: Me) -> Unit get() = model.learnSchool
    fun sessionEnded(work: KeptWork?, refusal: Refusal? = null, token: String? = null) = model.sessionEnded(work, refusal, token)
    val locking get() = model.locking
    fun updateRequired() = model.updateRequired()
    fun signOut(session: SchoolSession) = model.signOut(session)
    val account get() = model.account

    /** The build allows the demo and a dataset parses (D-326: a signed one that does not parse is never a crash). */
    val demoEnabled: Boolean get() = model.demoEnabled && offersDemo()
    fun openDemo(schoolId: String? = null) { if (offersDemo()) model.openDemo(schoolId) }
    private fun offersDemo(): Boolean = (graph as? com.starucation.app.AppGraph)?.offersDemo != false
    fun startDemo(personaId: String) = model.startDemo(personaId)
    fun switchDemoRole() = model.switchDemoRole()
    fun endDemo() = model.endDemo()
    fun resetDemoProgress() = model.resetDemoProgress()
    fun demoDataset() = model.demoDataset()

    /** The demo dataset, or null when none parses (D-326): what a screen reads when it may not be in the demo. */
    fun demoDatasetOrNull(): DemoDataset? = if (offersDemo()) model.demoDataset() else null

    internal companion object {
        /** How long a sign-in waits for a sign-out call on its way (D-139). */
        const val SIGN_OUT_WAIT_MILLIS = AppModel.SIGN_OUT_WAIT_MILLIS
    }
}

/** The instant of [clock] ("HH:mm") on [day] in the school's zone (the device zone if unknown), as the platform writes it. */
internal fun schoolInstant(zone: String?, day: CalendarDate, clock: String): String =
    systemSchoolClock().instantOf(zone, day, clock)

/** The offline store's encrypt, write, read and decrypt, on the IO threads (PERF-6). */
private object IoStoreThread : StoreThread {
    override suspend fun <T> run(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
