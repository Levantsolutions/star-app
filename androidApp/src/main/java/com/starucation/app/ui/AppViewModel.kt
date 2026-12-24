package com.starucation.app.ui

import com.starucation.core.demo.DemoDataset
import com.starucation.app.ui.screens.KeptWork
import com.starucation.app.ui.screens.KeptHolder
import com.starucation.app.ui.screens.schoolDate
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.offline.OfflineSource
import com.starucation.core.offline.StoreThread
import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starucation.app.BuildConfig
import com.starucation.app.AccountKeys
import com.starucation.app.AppServices
import com.starucation.app.SessionEnd
import com.starucation.app.SessionLock
import com.starucation.app.StarApplication
import com.starucation.core.api.ApiError
import com.starucation.core.api.NewSession
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.auth.AccountFlow
import com.starucation.core.auth.RecoveryHint
import com.starucation.core.auth.SignInFlow
import com.starucation.core.capability.capabilities
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    data class SignIn(
        val wrong: Boolean = false, val busy: Boolean = false, val problem: ApiError? = null, val again: Boolean = false,
        /** The platform refused the request itself: check the email or sign-in ID (never the server's words). */
        val checkDetails: Boolean = false,
    ) : Screen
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
    data class Signed(
        val session: SchoolSession,
        val source: SchoolDataSource,
        /** This account's open card checkouts, kept across the app being closed (D-113). */
        val checkouts: CheckoutMemory = CheckoutMemory.None,
    ) : Screen {
        override fun toString() = "Signed(role=${session.me.role})"
    }
    /** The demo picker: the school list, or the role step for [schoolId], which shows in that school's language. */
    data class DemoPicker(val schoolId: String? = null) : Screen
    data class Demo(val personaId: String, val source: DemoSource) : Screen
    /**
     * The app is locked and its session sealed under the app lock's key (MASVS-GAP-7, D-142): nothing of the session is
     * in memory, only the role for the lock screen's look. The unlock opens the key and the session is read again.
     */
    data class Locked(val role: Role?) : Screen

    /** The platform (426) or the verified app config says this version is too old. */
    data object UpdateRequired : Screen

    /**
     * The first moments of a start, while a saved session is read and decrypted off the main thread (PERF-2). Shows
     * nothing of any account; the app lock is decided before the session it opens is first drawn.
     */
    data object Starting : Screen
}

class AppViewModel @VisibleForTesting constructor(
    app: Application,
    private val graph: AppServices,
    /** Where the saved session is opened and a sign-out is sent: the IO threads; tests run them in place (D-133). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(app) {
    /** The one Android makes: the app's own graph. */
    constructor(app: Application) : this(app, (app as StarApplication).graph)

    private val _screen = MutableStateFlow<Screen>(Screen.Starting)
    val screen: StateFlow<Screen> = _screen

    /**
     * The start's end and this window's registration with the key's holders, in either order (D-263): the start can end
     * before the window is registered (in place, while the ViewModel is still made), and its key check then waits for it.
     * Both run on the main thread in the app; synchronized for a start that ends on another thread (a test's dispatcher).
     */
    private val startCheck = object {
        private var registered = false
        private var ended = false
        @Synchronized fun startEnded() { ended = true; if (registered) graph.sessionLock.windows.recheck() }
        @Synchronized fun windowRegistered() { registered = true; if (ended) graph.sessionLock.windows.recheck() }
    }

    /**
     * Which account a refusal is for (D-208): each session shown this run is noted under one-way hashes of its token
     * and of its account ([AccountKeys.account]), in memory only, the newest [Refusals.KEPT]. The account in is the
     * one shown, or the one locked (noted at the lock, so nothing of the session itself stays while locked).
     */
    private val refusals = Refusals()
    // Set on the main thread at a lock, a refusal, a sign-out, a password change's save under the lock (D-220) and an
    // unlock that read the session but stays locked (D-223); to null on the IO threads by forget. Read on the main thread.
    // The locked session's keys, its own and the one from before it learnt its school, in one holder: each write is one
    // assignment, so both are always the same session's (D-224, D-219's low 2).
    @Volatile private var locked: LockedKeys? = null

    /**
     * The token key of the sealed session a start (or an unlock's read) found locked, read from beside it (D-230): a window
     * that starts on its lock knows no other key of it, and an end told by another window is matched by this one.
     */
    @Volatile private var lockedAtStartKey: String? = null
    private val lockedAccount: String? get() = locked?.account
    /** Refusals that matched no account noted this run: counted only, nothing else is kept of them (D-208). */
    internal var unmatchedRefusals = 0
        private set

    private var flow: SignInFlow? = null

    /**
     * The app was away long enough while the saved session was still being opened (PERF-2): the lock is decided when
     * that session first shows, in the same frame, so not one frame of it is drawn unlocked. Kept here, not in the
     * activity, so an activity made again before the session opens does not lose it.
     */
    val coldLockPending = androidx.compose.runtime.mutableStateOf(false)

    /**
     * Suggests new recovery codes after one was used or when few are left (D-115); in memory, ends with the session.
     * Declared before `init`, which may enter a saved session.
     */
    private val _recoveryHintState = MutableStateFlow<RecoveryHint.Hint?>(null)
    val recoveryHint = RecoveryHint { _recoveryHintState.value = it }

    /** What the shell shows for [recoveryHint]: the one-time prompt and the Settings notice. */
    val recoveryHintState: StateFlow<RecoveryHint.Hint?> get() = _recoveryHintState
    /** What a person was doing when the platform asked them to sign in again (D-131): memory only. */
    val kept = KeptHolder()

    /** Kept work and the concern being written go: another person, the demo, Welcome or a sign-out comes next. */
    private fun dropKept() {
        kept.drop()
        ConcernDraft.clear()
    }

    /** The web address for steps the app sends to the browser (two-step set-up, password change, privacy). */
    val webOrigin: String get() = graph.host.origin

    init {
        // The config, the saved session and its two encrypted stores are read on the IO threads, not before the
        // first frame (PERF-2); the screen then moves on from Starting, once.
        viewModelScope.launch {
            // The key is every window's: another window's lock may close it under this read, while this window is still
            // Starting and so not yet told of locks (D-227 low): the close itself counts, as at an unlock.
            val closedAt = graph.sessionLock.closes
            // A lock told under the read is a lock whatever follows it: its window may wipe at once (the key gone, or
            // "Sign in again instead", D-153), which leaves the session unsealed too (review F1).
            val toldAt = graph.sessionLock.windowLocks.value
            /*
             * The session read at the start, when the key was closed under the read while it is still sealed (another
             * window's lock, D-229): never shown; this window starts on its lock instead, with the session's keys held
             * for a refusal, and the activity asks for the key as at any lock. Nothing is wiped and the key is not closed
             * again: an unlock another window made since keeps its key. A close by the read's own reseal turning the lock
             * off is no lock, unless a lock was told under the read: another window's lock then wiping (the key gone,
             * "Sign in again instead") also leaves the session unsealed, so only a told lock tells them apart (review F1).
             * A session that ended in another window under the read is not shown either (D-230). Local, not a member: it
             * runs inside init and so uses only what is declared before it.
             */
            fun shownAtStart(opened: Screen): Screen? {
                // A start that lands on its lock with its session already ended elsewhere goes there now, unread, with
                // nothing wiped (the end came while it read; the re-verifier's low 2).
                if (opened is Screen.Locked) {
                    val key = lockedAtStartKey ?: return null
                    return graph.sessionLock.sessionEnds.value.lastOrNull { it.tokenKey == key }?.nextScreen()
                }
                val s = opened as? Screen.Signed ?: return null
                // Its session ended in another window while it was read, or was wiped there with no word (D-230): never
                // shown; it goes where that window went, with nothing of it kept (no account screen opened yet).
                val ended = graph.sessionLock.endOf(s.session.token)
                    ?: SessionEnd(0, Refusals.tokenKey(s.session.token), SessionEnd.Cause.ENDED).takeIf { !graph.sessionLock.sessionLive(s.session.token) }
                ended?.let { end ->
                    recoveryHint.clear()
                    dropKept()
                    if (end.cause != SessionEnd.Cause.ENDED) refusals.clear()
                    flow = newFlow()
                    return end.nextScreen()
                }
                val told = graph.sessionLock.windowLocks.value != toldAt
                if (!told && (graph.sessionLock.closes == closedAt || !graph.sessionLock.sealsSession())) return null
                // As a lock (SessionLocking.lock): nothing of the session stays but its one-way keys. The account
                // screens never opened (this window was Starting), so there is nothing of them to reset.
                recoveryHint.clear()
                dropKept()
                locked = LockedKeys.of(s.session)
                return Screen.Locked(s.session.me.role)
            }
            // A store that cannot be opened (the Keystore failing, the disk full) asks for sign-in again rather than
            // crashing at every start; nothing of the session is shown.
            @Suppress("TooGenericExceptionCaught")
            suspend fun open() = try { withContext(io) { openAtStart() } } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
                Screen.SignIn(again = true)
            }
            // A whole-store wipe while this start read its lock (told only to windows past Starting) left nothing of
            // that session: it reads again, as a fresh start would (re-check L13). Twice at most, then it stays.
            var wipesAt = graph.sessionLock.wipes
            var opened = open()
            repeat(2) {
                if (opened is Screen.Locked && graph.sessionLock.wipes != wipesAt) {
                    wipesAt = graph.sessionLock.wipes
                    lockedAtStartKey = null
                    opened = open()
                }
            }
            if (_screen.value == Screen.Starting) _screen.value = shownAtStart(opened) ?: opened
        }.invokeOnCompletion {
            // The start's read may reseal the session under a new key (AppGraph's resealIfNeeded) while this window is
            // still Starting, which holds nothing: when it ends, in whatever screen, or with the window gone, the key
            // closes if no window holds it then (D-263, the liaison's L1 on #218).
            startCheck.startEnded()
        }
    }

    /** What the app opens on: the update screen, a saved session that has not expired, sign-in again, or Welcome. */
    private fun openAtStart(): Screen {
        if (graph.updateRequiredByConfig()) return Screen.UpdateRequired
        graph.sessionLock.lockedSession()?.let { locked ->
            // A sealed session that has expired is of no use: it goes, with its key, and the person signs in again.
            // Sealed at the start: whose it is cannot be read, and no screen of it has asked anything yet (D-208).
            // The lock's account is left as it is: null at a start (a new ViewModel), the lock's at an unlock (as the lock
            // or a password change's save under it set it), so a refusal while still locked is matched (D-208, D-223).
            if (!locked.isExpired(System.currentTimeMillis())) {
                lockedAtStartKey = locked.tokenKey
                return Screen.Locked(locked.role)
            }
            // Expired, it was the same person's, so their checkouts wait for them as after a 401 (D-139). With no
            // readable role and expiry, whose it was is unknown too: what sign-out wipes goes (D-153).
            // A refusal's mark left by a process end: that account goes whole, its files too (D-219, review round 1).
            val wholly = locked.role == null || graph.accountRefusals.marks().isNotEmpty()
            // Only the lock's own session (re-check HIGH 1 (ii)); the store-wide end and its token are told.
            if (wholly) graph.sessionLock.forgetLockedAccount(locked.tokenKey) else graph.sessionLock.forgetLockedSession(locked.tokenKey)
            locked.tokenKey?.let { graph.sessionLock.noteSessionEnd(it, SessionEnd.Cause.ENDED) }
            // What a 401 left goes once too old, as for any start with no usable session (D-139; E2).
            runCatching { graph.savedSession() }
            return Screen.SignIn(again = true)
        }
        // A refusal whose wipe a process end cut short is settled at this first read of the session (D-219): the
        // refused account's session (or none left, or none readable) is wiped whole; another account's stays, and only
        // the refused account's last child goes, as the wipe's own check in turn does (D-208). The mark may hold the key
        // from before the session learnt its school (the screen's session keeps the earlier one until the next start),
        // so either key matches. A sealed session waits for the unlock.
        // Read once: a refusal while locked may mark anew on the main thread meanwhile (review round 3). Every refused
        // account waiting for its wipe is settled, not only the newest (D-221).
        val marks = graph.accountRefusals.marks()
        var unread = false
        @Suppress("TooGenericExceptionCaught")
        val saved = if (marks.isEmpty()) graph.savedSession() else try { graph.savedSession() } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            unread = true
            null
        }
        // Nothing read, and the session is sealed again: the key was closed between the two reads (another window's lock,
        // D-223 review). Still locked, and no refusal's mark is settled: the unlock decides, as for a closed key.
        val sealedAgain = if (saved == null && !unread) graph.sessionLock.lockedSession() else null
        if (sealedAgain == null) settleMarks(graph, marks, saved, unread)?.let { return it }
        saved ?: return sealedAgain?.let { lockedAtStartKey = it.tokenKey; Screen.Locked(it.role) } ?: Screen.Welcome
        if (saved.isExpired(System.currentTimeMillis())) {
            // An expired session is of no use: it goes, and the lock's data key with it (E2). A window still showing it
            // leaves it too (D-230), told after the clear.
            graph.clearSession(saved.token)
            graph.sessionLock.noteSessionEnd(Refusals.tokenKey(saved.token), SessionEnd.Cause.ENDED)
            return Screen.SignIn(again = true)
        }
        return enterSessionScreen(saved)
    }

    private fun newFlow() = SignInFlow(graph.api(), System::currentTimeMillis)

    fun chooseSignIn() {
        flow = newFlow()
        _screen.value = Screen.SignIn()
    }

    fun backToWelcome() { dropKept(); flow?.startAgain(); _screen.value = Screen.Welcome }

    // ---- sign-in -------------------------------------------------------------

    fun signIn(id: String, password: String) {
        val f = flow ?: newFlow().also { flow = it }
        _screen.value = (screen.value as? Screen.SignIn)?.copy(busy = true, wrong = false, checkDetails = false, problem = null) ?: return
        // The app lock's key is made now, off the main thread, so the sign-in's seal needs no slow key generation (D-142),
        // after any wipe still waiting (a refused session's, D-206), which would otherwise delete the key just made.
        newSessions.prepareLockAfterSaves()
        viewModelScope.launch {
            graph.signOutsSettled()
            render(f.submitCredentials(id, password))
        }
    }

    fun submitCode(code: String) {
        val f = flow ?: return
        (screen.value as? Screen.TwoStep)?.let { _screen.value = it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            graph.signOutsSettled()
            render(f.submitCode(code))
        }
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
            SignInFlow.State.CheckDetails -> Screen.SignIn(checkDetails = true)
            is SignInFlow.State.EnterCode -> Screen.TwoStep(state.attemptsLeft, state.wrongCode)
            is SignInFlow.State.Refused -> { dropKept(); Screen.Refused(state.refusal) }
            SignInFlow.State.ChallengeEnded -> Screen.ChallengeEnded
            is SignInFlow.State.SetUpTwoStep -> Screen.SetUpTwoStep(state.key, state.wrongCode, state.attemptsLeft)
            is SignInFlow.State.KeepRecoveryCodes -> Screen.RecoveryCodes(state.codes, state.then)
            is SignInFlow.State.ChangeTemporaryPassword -> Screen.NewPassword(state.rejected)
            is SignInFlow.State.Problem ->
                if (state.error == ApiError.UpdateRequired) { dropKept(); Screen.UpdateRequired }
                else when (val cur = screen.value) {
                    is Screen.TwoStep -> cur.copy(busy = false, problem = state.error)
                    is Screen.SetUpTwoStep -> cur.copy(busy = false, problem = state.error)
                    is Screen.NewPassword -> cur.copy(busy = false, problem = state.error)
                    is Screen.SignIn -> cur.copy(busy = false, problem = state.error)
                    else -> Screen.SignIn(problem = state.error)
                }
            is SignInFlow.State.SignedIn -> {
                newSessions.enter(toSession(state.session), state.recoveryHint)
                return
            }
        }
    }

    /** New sessions are saved off the main thread, one at a time and in order, then entered (D-143). */
    private val newSessions = NewSessions()

    private inner class NewSessions {
        /** The save in progress, and the screen it left: a second tap there does not save or enter twice. */
        @Volatile private var saving: Job? = null
        private var savingFrom: Screen? = null
        /** Saves, and the removal of a save the person left, run one at a time and in order. */
        private val saves = Mutex()
        /** The unlocks waiting for a save to finish before they read the session (E2), counted (D-223). */
        private val unlockWaits = UnlockWaits()

        /** True while a save is on its way (D-249): its window holds the app lock's key. */
        val saveOnItsWay: Boolean get() = saving?.isActive == true

        /** True while an unlock waits for a save to finish before reading the session (E2). */
        val unlockWaiting: Boolean get() = unlockWaits.any

        /** Runs [block] after any save in progress, never alongside one (an unlock reading the session, E2). */
        suspend fun <T> afterSaves(block: suspend () -> T): T = unlockWaits.after(saves, block)

        /** Runs [block] after any save in progress and before any later one (D-214). */
        suspend fun <T> inTurn(block: suspend () -> T): T = saves.withLock { block() }

        /**
         * A 401 for [token]: the saved session goes off the main thread, after any save in progress and before any later
         * one, only when it is [token]'s (D-230). Then every other window showing that session is told: after the clear,
         * so a told window's own sign-in again saves after it and is never cleared by it.
         */
        fun clearAfterSaves(token: String) {
            // Not cancelled by the window closing (review M1): the clear and its tell always run.
            viewModelScope.launch(start = CoroutineStart.ATOMIC) {
                withContext(NonCancellable) {
                    saves.withLock { withContext(io) { graph.clearSession(token) } }
                    graph.sessionLock.noteSessionEnd(Refusals.tokenKey(token), SessionEnd.Cause.ENDED)
                }
            }
        }

        /**
         * A refused session (SEC-5): everything of the [refused] account goes off the main thread (the wipe waits for the
         * account lock, which a save may hold while it seals, D-152), after any save in progress and before any later
         * one, so a sign-in from the refusal's screen always saves after it. Once started it is not cancelled (D-206).
         * If an account is in by its turn, only the refused one's last child goes (D-208).
         */
        fun dropRefusedAfterSaves(refused: String?, then: () -> Unit = {}) {
            // ATOMIC: the body runs even if the scope is already cancelled (the screen gone); NonCancellable keeps it going.
            viewModelScope.launch(start = CoroutineStart.ATOMIC) {
                withContext(NonCancellable) {
                    saves.withLock {
                        // Checked again in turn: an account that came in meanwhile (a save that ran first) is never wiped,
                        // even the refused person's own new session (its own next read meets the refusal and ends it
                        // properly); only the refused account's last child goes then (D-208).
                        val now = liveAccount
                        when {
                            now == null -> withContext(io) { graph.accountRefusals.drop(refused) }
                            refused != null -> withContext(io) { graph.accountRefusals.forgetChild(refused) }
                        }
                    }
                    then()
                }
            }
        }

        /** An earlier account's refusal while another is in: only its last child goes, in turn with the saves (D-208). */
        fun forgetChildAfterSaves(refused: String) {
            viewModelScope.launch(start = CoroutineStart.ATOMIC) {
                withContext(NonCancellable) { saves.withLock { withContext(io) { graph.accountRefusals.forgetChild(refused) } } }
            }
        }

        /** The app lock's key, made off the main thread after any save or wipe in progress (D-142, D-206). */
        fun prepareLockAfterSaves() {
            viewModelScope.launch { saves.withLock { withContext(io) { graph.sessionLock.prepareLock() } } }
        }

        /** Set by a sign-out: the session being saved is handed to it, never entered. */
        private var handOver = false
        private var handedOver: SchoolSession? = null

        /**
         * For a sign-out while a password change's new session is being saved: waits for the save, never enters it,
         * and gives back that session so its token, not the one the change already ended, is the one signed out.
         */
        suspend fun takeForSignOut(): SchoolSession? {
            val job = saving?.takeIf { it.isActive } ?: return null
            handOver = true
            job.join()
            return handedOver.also { handedOver = null; handOver = false }
        }

        /**
         * Saves [session] off the main thread (Tink, and the app lock's seal, D-142), then enters it. The screen it
         * leaves stays until then. [hint] is the sign-in's recovery-code hint; [replacing] is the session a password
         * change replaces: the new one is entered only while that one is still shown (not after a lock or a sign-out).
         */
        fun enter(session: SchoolSession, hint: RecoveryHint.Reason? = null, replacing: String? = null) {
            val from = _screen.value
            if (saving?.isActive == true && savingFrom === from) return
            if (replacing == null) recoveryHint.clear() // a fresh sign-in, perhaps by someone else, never inherits a hint
            savingFrom = from
            replacingToken = replacing
            // The session a password change replaces, the same person's (D-156): its token's late refusal is this one's.
            // The same person: the same school's account when both carry their school, else the same id (D-220).
            val replaced = (from as? Screen.Signed)?.session?.takeIf {
                it.token == replacing && if (AccountScope.isScoped(it) && AccountScope.isScoped(session)) {
                    AccountScope.person(it) == AccountScope.person(session)
                } else {
                    AccountScope.earlierPerson(it) == AccountScope.earlierPerson(session)
                }
            }?.token
            // In order: a later sign-in waits for an earlier save to finish (and be removed, if its person left), so
            // the earlier one's removal can never delete the later one's session.
            // The ends told from here on (review CC-4): one that ends this session before it is entered stops it.
            val endsAt = graph.sessionLock.sessionEnds.value.lastOrNull()?.seq ?: 0
            saving = viewModelScope.launch {
                saves.withLock {
                    withContext(io) { graph.saveSession(session) }
                    if (handOver) { handedOver = session; return@withLock }
                    // Another window's sign-out or refusal of this account (or a wipe of the store) landed while it was
                    // saved: it is never entered, and what its save wrote goes (review CC-4).
                    if (endedSince(session, endsAt)) {
                        // Not cancelled by the window closing (re-check M1): the clear and its tell always run.
                        withContext(NonCancellable) {
                            withContext(io) { graph.clearSession(session.token) }
                            // A window that started meanwhile may show it: told too (re-check M1).
                            graph.sessionLock.noteSessionEnd(Refusals.tokenKey(session.token), SessionEnd.Cause.ENDED)
                        }
                        // A sign-in still waiting on its screen asks again, never left busy.
                        if (_screen.value === from) { flow = newFlow(); _screen.value = Screen.SignIn(again = true) }
                        return@withLock
                    }
                    val still = if (replacing == null) _screen.value === from else signedToken == replacing
                    // Kept, shown now or after the unlock, it is the account's valid session (D-220).
                    if (still || (replacing != null && _screen.value is Screen.Locked)) replaced?.let { refusals.alias(it, session) }
                    if (still) {
                        _screen.value = enterSessionScreen(session, hint)
                    } else if (replacing != null && _screen.value is Screen.Locked) {
                        // The lock fell while a password change's new session was saved: that session is the valid one,
                        // so it stays saved (sealed) for the unlock, and the key its save opened leaves memory (E2),
                        // unless an unlock is already waiting to read it: then that unlock's key is the one to keep.
                        // That close tells the other windows (D-230): one still showing the session locks too.
                        if (!unlockWaiting) graph.sessionLock.closeLock()
                        // The sealed session is this one now, whoever's: a refusal while locked is matched to its account
                        // (D-220), so a refusal for the replaced token of another person ends nothing of it.
                        locked = LockedKeys.of(session)
                    } else {
                        // The person left (back, the lock) while it was saved: what was saved does not outlive that.
                        // Not cancelled by the window closing (D-249), as the clear above: the clear and its tell run.
                        withContext(NonCancellable) {
                            withContext(io) { graph.clearSession(session.token) }
                            // A window that started meanwhile may show it: told too (re-check M1).
                            graph.sessionLock.noteSessionEnd(Refusals.tokenKey(session.token), SessionEnd.Cause.ENDED)
                        }
                    }
                }
            }.also { job ->
                job.invokeOnCompletion {
                    // The save ended (entered, left, or its window closed): the key closes if no window holds it (D-249).
                    graph.sessionLock.windows.recheck()
                    if (replacingToken == replacing) replacingToken = null
                    // The screen it left holds a session (its token, its offline source): not kept once saved (D-220).
                    if (savingFrom === from) savingFrom = null
                }
            }
        }

        /** [session]'s token is no longer live, or an end told after [endsAt] ends it (review CC-4). */
        private fun endedSince(session: SchoolSession, endsAt: Int): Boolean {
            val key = Refusals.tokenKey(session.token)
            val account = AccountKeys.account(AccountScope.person(session))
            return !graph.sessionLock.sessionLive(session.token) ||
                graph.sessionLock.sessionEnds.value.any { it.seq > endsAt && it.endsSession(key, account, earlierKeyOf(session)) }
        }

        /** The token a password change's new session, still being saved, replaces: already ended by the change (D-156). */
        var replacingToken: String? = null
            private set
    }

    private fun toSession(s: NewSession) = SchoolSession(
        host = graph.host,
        token = s.token,
        expiresAtMillis = runCatching { Instant.parse(s.expiresAt).toEpochMilli() }.getOrDefault(0L),
        me = s.me,
    )

    private fun enterSessionScreen(session: SchoolSession, hint: RecoveryHint.Reason? = null): Screen.Signed {
        when (hint) {
            RecoveryHint.Reason.USED_ONE -> recoveryHint.recoveryCodeUsed()
            RecoveryHint.Reason.FEW_LEFT -> recoveryHint.fewLeft()
            null -> Unit
        }
        // Reading works offline from an encrypted copy (prompt section 18); actions always go to the platform.
        val source = OfflineSource(
            PlatformSource(
                graph.api(), token = { session.token }, today = { today() },
                capabilityFetcher = { graph.api().capabilities(session.token) },
                schoolDay = { iso, zone -> schoolDate(iso, zone) },
                security = AccountSecurityApi(graph.api(), recoveryCodeUsedBy(session.token)),
            ),
            graph.offlineStore(session), io = IoStoreThread, now = System::currentTimeMillis,
        )
        // Kept work goes back only to the same person, once; anyone else signing in drops it and the concern (D-131).
        kept.signedIn(session)
        refusals.note(session)
        return Screen.Signed(session, source, graph.checkoutMemory(session))
    }

    private val signedToken: String? get() = (_screen.value as? Screen.Signed)?.session?.token

    /**
     * The key from before the account learnt its school (D-199), when it differs: the shown session's, or the locked
     * one's (D-224). A refusal's mark holds it too.
     */
    private val liveEarlierAccount: String?
        get() = when (val s = _screen.value) {
            is Screen.Signed -> earlierKeyOf(s.session)
            is Screen.Locked -> locked?.earlier
            else -> null
        }

    private val liveAccount: String?
        get() = when (val s = _screen.value) {
            is Screen.Signed -> AccountKeys.account(AccountScope.person(s.session))
            is Screen.Locked -> lockedAccount
            else -> null
        }

    /**
     * `GET /me` answered for [session] (D-199). When the session was saved without its school and the answer names it
     * for the same person, it is saved with it, off the main thread; the keys move at the next start. Only while that
     * session is still the one shown.
     */
    val learnSchool: (session: SchoolSession, me: Me) -> Unit = learn@{ session, me ->
        val school = me.schoolId ?: return@learn
        if (session.me.schoolId != null || me.id != session.me.id || signedToken != session.token) return@learn
        // The graph's save writes nothing for a session already wiped (D-152), nor over a newer one.
        viewModelScope.launch(io) { graph.schoolLearning.learn(session, school) }
    }

    /** A step-up that answers after sign-out, or after another sign-in, sets no hint (D-115). */
    private fun recoveryCodeUsedBy(token: String?): () -> Unit = {
        if (token != null && signedToken == token) recoveryHint.recoveryCodeUsed()
    }

    /**
     * Any 401: clear the token, keep drafts and the place, ask to sign in again (section 5.2.4).
     *
     * With a [refusal] (a pupil's 403 `student_web_only` while the platform's pupil switch is off) the session ends
     * for good: nothing is retried, the token and offline copy are wiped without a network call, and the refusal's
     * own screen shows.
     *
     * [token] is the session the answer was for. A 401 for a token that is no longer the session's ends nothing: a
     * request made before a password change, answered after it, was for the token the change already ended, and the
     * new session is valid (D-156). A refusal is matched to the account its token was for (D-208, [refused]).
     */
    fun sessionEnded(work: KeptWork?, refusal: Refusal? = null, token: String? = null) {
        if (refusal != null) return refusalMatching.refused(refusal, token)
        // Several reads can each get the 401; only the first ends the session, so its kept work is not thrown away.
        if (_screen.value !is Screen.Signed) return
        // The second test covers the window while the new session is saved and the replaced token still shows.
        if (token != null && (token != signedToken || token == newSessions.replacingToken)) return
        account.reset()
        recoveryHint.clear()
        // The concern never waits for a sign-in again: the account key cannot rule out two people matching (D-131).
        ConcernDraft.clear()
        // The words stay in memory for this same person only (D-131).
        val signed = _screen.value as Screen.Signed
        kept.keepFor(signed.session, work)
        // Off the main thread (it waits for the account lock, which a save may hold while it seals, D-152), and after
        // any save in progress, so the next sign-in's save always lands after it.
        newSessions.clearAfterSaves(signed.session.token)
        flow = newFlow()
        _screen.value = Screen.SignIn(again = true)
    }

    private val refusalMatching = RefusalMatching()

    /** A refusal for good matched to its own account (D-208). */
    private inner class RefusalMatching {
        /**
         * A refusal for good (403 `student_web_only`) for the session of [token], matched to its own account (D-208):
         * - the account in (shown, or locked): it ends, everything of it goes with its last child, the refusal's screen shows;
         * - an earlier account while another is in: only the earlier one's last child goes; the account in is untouched;
         * - no account in: when the refused account is the last one shown, everything of it goes, its kept work too, and the
         *   screen stays (a sign-in may be under way; the platform refuses that person's next sign-in itself); when another
         *   account was shown after it, whose data may wait for it after a 401 (D-139), only the refused one's last child goes.
         * A refusal whose token matches no account noted this run (or that came with none) wipes nothing and ends nothing:
         * when unsure, the account in and the children's data are kept (fail closed). It is only counted, in memory.
         */
        fun refused(refusal: Refusal, token: String?) {
            // One read of the screen and of the lock's holder (D-226): the account in, its keys, and whose token is locked.
            val screen = _screen.value
            val keys = when (screen) {
                is Screen.Signed -> LockedKeys.of(screen.session)
                is Screen.Locked -> locked
                else -> null
            }
            val live = keys?.account
            // Both of the token's keys in one read (D-226 review): an IO re-note between two reads cannot split them.
            val (refusedAccount, refusedEarlier) = token?.let(refusals::entryOf) ?: run { unmatchedRefusals++; return }
            // The locked session's own token (D-225): an unlock's read may have noted it since under the key with its school
            // learnt, so its key differs from the lock's; the same token is the same session, never another person's.
            val lockedToken = screen is Screen.Locked && keys?.isFor(token) == true
            when {
                live != null && (refusedAccount == live || lockedToken) -> {
                    // On disk before the wipe is queued: a process end before the wipe still wipes at the next read (D-219).
                    // A commit on the main thread, as the lock's own flag: a few bytes (a StrictMode disk write, accepted).
                    // Every key of the account in one write: its earlier one, and the one its token has now (D-225, D-226).
                    graph.accountRefusals.mark(live, keys.earlier, refusedAccount)
                    account.reset()
                    recoveryHint.clear()
                    // The concern never waits for a sign-in again: the account key cannot rule out two people matching (D-131).
                    ConcernDraft.clear()
                    dropKept()
                    locked = null
                    flow = newFlow()
                    // The screen first: the wipe's check in turn (which may run at once) then finds no account in (D-208).
                    _screen.value = Screen.Refused(refusal)
                    // The other windows showing the refused session go to its screen too, after the wipe (D-230).
                    newSessions.dropRefusedAfterSaves(live) { graph.sessionLock.tellEnd(token, SessionEnd.Cause.REFUSED, refusal, live) }
                }
                live != null || refusedAccount != refusals.newest() -> newSessions.forgetChildAfterSaves(refusedAccount)
                else -> {
                    // On disk first (D-219), with the account's key from before it learnt its school (D-226).
                    graph.accountRefusals.mark(refusedAccount, refusedEarlier)
                    dropKept() // the words kept at its 401 are the refused person's (D-131)
                    // Another window may still show the refused session: it goes to the refusal's screen (D-230).
                    newSessions.dropRefusedAfterSaves(refusedAccount) { graph.sessionLock.tellEnd(token, SessionEnd.Cause.REFUSED, refusal, refusedAccount) }
                }
            }
        }
    }

    // ---- the app lock bound to a key (MASVS-GAP-7, D-142) ------------------------------------

    /** Locking and unlocking a session sealed under the app lock's key. */
    val locking = SessionLocking()

    inner class SessionLocking internal constructor() {
        // Main thread only, as the rest of SessionLocking (D-217): locks taken, unlocks started, unlocks on their way.
        // Declared first, before the watches below start (D-230 review L2).
        private var locks = 0
        private var unlocks = 0
        // Volatile: read by the windows' recheck, which runs on the main thread in practice (re-verifier N1).
        @Volatile private var unlocking = 0

        /** This window, for the process's count of the windows that hold the key (D-249 M1). */
        // A sign-in's save on its way holds it too: its seal may have opened a new key (D-249 review M1-race).
        internal val window = SessionLock.Window { _screen.value is Screen.Signed || unlocking > 0 || newSessions.saveOnItsWay }

        /**
         * This window's own kept lock (D-249 CLAIM-1), set by the activity at each lock and unlock; it outlives the
         * activity made again (a locale change). Null until first set: the activity then reads its preference.
         */
        var lockKept: Boolean? = null
            private set

        /** Keeps or lifts this window's lock; true while it or another live window keeps one (D-249 CLAIM-1). */
        fun keepLock(on: Boolean): Boolean {
            lockKept = on
            return graph.sessionLock.windows.keep(window, on)
        }

        /** The end told while this window was on its lock, for its session: the unlock goes there (D-230). */
        private var endedWhileLocked: SessionEnd? = null

        /** [end]'s refusal, when it is the refusal of the session a store-wide end just sent this window away from. */
        private fun refusalOfWiped(end: SessionEnd): Refusal? {
            val from = leftByWipe ?: return null
            if (_screen.value != Screen.SignIn(again = true) || end.cause != SessionEnd.Cause.REFUSED) return null
            return end.refusal?.takeIf { end.endsSession(from.tokenKey, from.account, from.earlier) }
        }

        /** The keys of the session a store-wide end sent this window away from, until a refusal's own end names it. */
        private var leftByWipe: LockedKeys? = null

        /** The locked session's token key: from its keys when this window locked, else from beside it at a start (D-230). */
        private val lockedTokenKey: String? get() = locked?.tokenKey ?: lockedAtStartKey ?: graph.sessionLock.learntKey

        /** True when [end] ends the session this window holds on its lock (D-230). */
        private fun endsLocked(end: SessionEnd) =
            end.tokenKey == SessionEnd.WIPED || end.endsSession(lockedTokenKey, locked?.account, locked?.earlier)

        /**
         * Locks a signed-in session whose saved copy is sealed under the app lock: the data key, the session, its
         * screens, kept work and the account screens leave memory, so nothing personal stays while locked. False when
         * the session is not sealed (no key on this phone): the activity's lock then only covers the screen, as before.
         */
        fun lockNow(): Boolean {
            // Every lock counts, also one while already locked: an unlock still on its way then shows nothing (D-217).
            val s = _screen.value as? Screen.Signed ?: return (_screen.value is Screen.Locked).also { if (it) locks++ }
            if (!graph.sessionLock.sealsSession()) return false
            lock(s)
            // The close tells the other windows showing the session, which lock too (D-227, D-230). After this window's
            // screen moved, so its own watch finds it locked already.
            graph.sessionLock.closeLock()
            return true
        }

        private fun lock(s: Screen.Signed) {
            locks++
            // A new lock: an end told for an earlier lock is no longer this one's (review H1).
            endedWhileLocked = null
            account.reset()
            recoveryHint.clear()
            dropKept()
            // Only the account's one-way key stays, so a refusal arriving while locked is matched to it (D-208).
            locked = LockedKeys.of(s.session)
            _screen.value = Screen.Locked(s.session.me.role)
        }

        init {
            graph.sessionLock.windows.opened(window)
            startCheck.windowRegistered()
            // Closed for good, not by a configuration change: the key closes if no other window holds it (D-249 M1).
            addCloseable { graph.sessionLock.windows.closed(window) }
        }

        init {
            // Another window locked (D-227): the key is every window's and was closed there, so a sealed session still
            // shown here leaves memory too, and this window's lock asks for the key. The key is not closed again: an
            // unlock another window made since keeps its key. Only locks after this window began count (not the count before).
            val before = graph.sessionLock.windowLocks.value
            viewModelScope.launch {
                graph.sessionLock.windowLocks.filter { it > before }.collect {
                    // A window on its lock stays so; an unlock of its own still reading sees the key closed (unlocked()).
                    val now = _screen.value as? Screen.Signed ?: return@collect
                    if (graph.sessionLock.sealsSession()) lock(now)
                }
            }
        }

        init {
            // The wipe's session is left behind once the screen moves on from signing in again, or a session is entered
            // (re-check L5): a later refusal's end for it then moves nothing.
            viewModelScope.launch { _screen.collect { if (it != Screen.SignIn(again = true)) leftByWipe = null } }
        }

        init {
            // A session ended in another window (D-230: a 401, an expiry, a sign-out, a refusal, the key gone at the lock).
            // A window showing it leaves it as that window did, so it never stays in memory, unsealed, under a screen-only
            // lock; one on its lock goes there at its unlock. Only ends after this window began count (news only). A
            // password change's replaced token ends nothing here (D-156). The store is not cleared again here.
            val seenTo = graph.sessionLock.sessionEnds.value.lastOrNull()?.seq ?: 0
            var seen = seenTo
            viewModelScope.launch {
                graph.sessionLock.sessionEnds.collect { ends ->
                    val news = ends.filter { it.seq > seen }
                    seen = ends.lastOrNull()?.seq ?: seen
                    news.forEach(::told)
                }
            }
        }

        private fun told(end: SessionEnd) {
            // A wipe of the whole store (review H1 (c)): every window whose shown token it ended leaves, whatever its
            // keys say; a window on its lock goes where the wipe went at its unlock, wiping nothing more.
            if (end.tokenKey == SessionEnd.WIPED) {
                val now = _screen.value
                // A sign-out or refusal told before stands over a later 401-like wipe (CC-6, re-check L4).
                if (now is Screen.Locked) endedWhileLocked = end.over(endedWhileLocked)
                if (now !is Screen.Signed || graph.sessionLock.sessionLive(now.session.token)) return
                _screen.value = leave(end)
                // Only a refusal's wipe is followed by that refusal's own end (re-check L5).
                if (end.cause == SessionEnd.Cause.REFUSED) leftByWipe = LockedKeys.of(now.session)
                return
            }
            // The refusal's own end after its wipe already sent this window to sign in: it moves on to that refusal's
            // screen, as the refused window did (the wipe's end names no refusal).
            refusalOfWiped(end)?.let {
                leftByWipe = null
                _screen.value = Screen.Refused(it)
                return
            }
            when (val now = _screen.value) {
                is Screen.Signed -> {
                    val s = now.session
                    val mine = end.endsSession(Refusals.tokenKey(s.token), AccountKeys.account(AccountScope.person(s)), earlierKeyOf(s))
                    // A password change's replaced token: its 401 ends nothing of the new session (D-156); a sign-out
                    // or a refusal of the account ends it all the same (review M2).
                    val replaced = end.cause == SessionEnd.Cause.ENDED && s.token == newSessions.replacingToken
                    if (mine && !replaced) {
                        _screen.value = leave(end)
                        // Ended by its account under another token (a sign-out or refusal): its own save goes too, by its key
                        // (re-check M2); a newer session is untouched.
                        if (Refusals.tokenKey(s.token) != end.tokenKey) newSessions.clearAfterSaves(s.token)
                    }
                }
                // A password change's replaced token, saved under this window's lock, ends nothing of it (D-156, D-220).
                is Screen.Locked -> if (endsLocked(end) &&
                    !(end.cause == SessionEnd.Cause.ENDED && end.tokenKey == newSessions.replacingToken?.let(Refusals::tokenKey))
                ) {
                    endedWhileLocked = end.over(endedWhileLocked)
                }
                else -> Unit
            }
        }

        /**
         * Where a window goes when its session ended elsewhere (D-230): as that window did, with the account screens,
         * the hint, kept work and the concern gone (nothing kept: this window's screen handed no work over; accepted by
         * the liaison, D-131, D-173). A sign-out or refusal drops the one-way keys too. The store is left as it is.
         */
        private fun leave(end: SessionEnd): Screen {
            endedWhileLocked = null
            leftByWipe = null
            account.reset()
            recoveryHint.clear()
            // Kept work and the concern go. The concern is one per process, so this also clears one being written by the
            // same person in a window that continues (a password change's, exempt from the tell): accepted, fail-safe
            // (review L3): kept, it could outlive a sign-in by someone else in this process.
            dropKept()
            if (end.cause != SessionEnd.Cause.ENDED) { refusals.clear(); locked = null }
            flow = newFlow()
            return end.nextScreen()
        }

        /** The unlock opened the key: the sealed session is read again, off the main thread. */
        fun unlocked() {
            // A prompt's success after this window closed for good (D-249 review L1): the key it opened is no window's.
            if (!viewModelScope.isActive) { graph.sessionLock.windows.recheck(); return }
            // The locked session ended in another window while locked (D-230): the person proved it is them; it goes
            // where that window went, unread, and nothing is wiped as at sign-out.
            // Checked again: only an end of the session locked now counts (review H1).
            endedWhileLocked?.takeIf(::endsLocked)?.let { end ->
                if (_screen.value !is Screen.Locked) return
                _screen.value = leave(end)
                // The key this unlock's prompt opened leaves memory: nothing is shown under it (review L1). Its close
                // tells the other windows, as any close (a window showing a sealed session locks: fail-safe).
                graph.sessionLock.closeLock()
                return
            }
            endedWhileLocked = null
            val lockedAt = locks
            val mine = ++unlocks
            // The key is every window's: another window's lock may close it under this read (D-223).
            val closedAt = graph.sessionLock.closes
            // A lock told by another window under this read (D-229 review F1): never shown, sealed or not.
            val toldAt = graph.sessionLock.windowLocks.value
            // Whatever the unlock ends in (shown, not shown, a store failure, locked again, its window gone), the key its
            // prompt opened closes if no window holds it then (D-249 review L1, re-verifier L-a).
            viewModelScope.launch {
                // Counted inside: a scope already gone runs nothing, so it never stays counted as on its way.
                unlocking++
                @Suppress("TooGenericExceptionCaught")
                val opened = try {
                    // Locked again while it waited its turn: nothing is read.
                    newSessions.afterSaves { if (locks != lockedAt) null else withContext(io) { openAtStart() } }
                } catch (e: CancellationException) {
                    throw e
                } catch (ignored: Exception) {
                    Screen.SignIn(again = true)
                } finally {
                    unlocking--
                }
                // Still locked after the unlock means the key did not open; Welcome means the key opened but the sealed
                // session could not be read: either way it opened nothing, so never show anything; sign in again, with
                // what sign-out wipes gone (D-153). A store that cannot be read now (the exception above) only asks to
                // sign in again and sweeps nothing, as at a start (D-139): it may be a moment's failure.
                if (_screen.value !is Screen.Locked) return@launch
                // The session was read, but the key was closed since this unlock began (another window's lock, D-227
                // review): what was read never shows with the key closed. Its turn back can come before that lock's
                // word reaches this window, so the close itself is what counts. Only while the session is still sealed:
                // the read's own reseal may turn the lock off (a lock choice reset), which also closes the key (re-verifier).
                // A told lock counts whatever followed it: its window may have wiped at once (the key gone, "Sign in again
                // instead"), leaving the session unsealed like a reseal turning the lock off (D-229 review F1).
                val told = graph.sessionLock.windowLocks.value != toldAt
                val closedUnder = opened is Screen.Signed &&
                    (told || graph.sessionLock.closes != closedAt && graph.sessionLock.sealsSession())
                if (opened == null || locks != lockedAt || closedUnder) {
                    // Locked again on its way (five minutes in the background, or the return after them): what it read
                    // is dropped, so nothing shows under the activity's lock, and the next unlock asks for the key. The
                    // key closes again unless a later prompt opened it for its own unlock, which then reads (D-217), or
                    // it was closed already under the read (D-227): a prompt since keeps the key it opened. The recovery
                    // hint goes too, as at any lock (D-229 review TA-3).
                    dropKept()
                    recoveryHint.clear()
                    // That close tells the other windows (D-230): one whose prompt opened the key since and that shows
                    // the session now locks too, as at any lock (D-217 fails safe).
                    if (unlocks == mine && !closedUnder) graph.sessionLock.closeLock()
                    // The read noted the token under the session as read (its school perhaps learnt since the lock): the
                    // lock's account is that one, so a refusal while still locked is matched (D-223 re-verifier).
                    (opened as? Screen.Signed)?.let { locked = LockedKeys.of(it.session) }
                    return@launch
                }
                if (opened is Screen.Locked && graph.sessionLock.closes != closedAt) {
                    // The key was closed since this unlock began (another window's lock): not a key that failed to
                    // open, so nothing is wiped; this window stays on its lock, with its account, and its button asks
                    // for the key again (D-223). Nothing kept to drop: it was locked already.
                    return@launch
                }
                val openedNothing = opened is Screen.Locked || opened == Screen.Welcome
                // In turn with the saves, as keyGone's (review): the wipe tells every window itself (the store-wide end).
                if (openedNothing) newSessions.inTurn { withContext(io) { forget(lockedTokenKey) } }
                // A session that ended in another window under the read is not shown (D-230): the watch acts only on news.
                // A session wiped under the read with no word (its token no longer live) is not shown either.
                val endedUnder = endedUnderRead(opened)
                _screen.value = if (openedNothing) Screen.SignIn(again = true) else endedUnder?.let(::leave) ?: opened
            }.invokeOnCompletion { graph.sessionLock.windows.recheck() }
        }

        /**
         * Why the session an unlock read is not shown, if it is not (D-230): it is not the lock's own session (re-check
         * HIGH 1 (iv): a newer one saved by another window while this one was locked), it ended in another window under
         * the read (the watch acts only on news), or it was wiped there with no word (its token no longer live).
         */
        private fun endedUnderRead(opened: Screen?): SessionEnd? {
            val o = opened as? Screen.Signed ?: return null
            val key = Refusals.tokenKey(o.session.token)
            return SessionEnd(0, key, SessionEnd.Cause.ENDED).takeIf { lockedTokenKey != key }
                ?: graph.sessionLock.endOf(o.session.token)
                ?: SessionEnd(0, key, SessionEnd.Cause.ENDED).takeIf { !graph.sessionLock.sessionLive(o.session.token) }
        }

        /** True while an unlock is on its way: a return after long enough away locks it again (D-217). */
        val unlockPending: Boolean get() = unlocking > 0

        /**
         * The key is gone for good (the screen lock removed), or the person chose to sign in again from the lock: the
         * sealed session goes, unread; sign in again.
         */
        fun keyGone(): Boolean {
            // Only from the lock: a stale tap, or a late "key gone" after an unlock finished, never wipes a live session.
            // False then, so the activity keeps its own lock as it is (D-214).
            if (_screen.value !is Screen.Locked) return false
            // The locked session ended in another window already (D-230 review H1 (a)): its wipe or clear was done
            // there, and the store may hold a newer session now: sign in again, wiping nothing, as the unlock does.
            endedWhileLocked?.takeIf(::endsLocked)?.let {
                _screen.value = leave(it)
                return true
            }
            // The lock is left at once (D-214): an unlock already reading the session then finds the screen no longer
            // locked and shows nothing. The wipe runs in turn with the saves, after that read, and is not cancelled.
            _screen.value = Screen.SignIn(again = true)
            val gone = lockedTokenKey
            endedWhileLocked = null
            viewModelScope.launch(start = CoroutineStart.ATOMIC) {
                withContext(NonCancellable) {
                    // Only the lock's own session is wiped (review H1 (b)): a store holding another token's session (a
                    // sign-in since, in another window) is left as it is, and only the lock's own token is ended. The
                    // wipe itself tells every window (the store-wide end, review H1 (c)); this tells the token too.
                    newSessions.inTurn { withContext(io) { forget(gone) } }
                    gone?.let { graph.sessionLock.noteSessionEnd(it, SessionEnd.Cause.ENDED) }
                }
            }
            return true
        }

        /**
         * Off the main thread; sets no screen (D-215: only the main thread's callers do). With [tokenKey], only while the
         * store still holds that token's session (review H1 (b)). With none, and no key learnt at a read, a store that holds
         * a keyed session is newer and is left as it is, unwiped (rule (ii), D-249); a key-less store is wiped.
         */
        private fun forget(tokenKey: String? = null) {
            // Whoever signs in next may be someone else: what sign-out wipes goes too (D-153), and so do the keys a
            // refusal is matched by (D-208).
            refusals.clear()
            locked = null
            lockedAtStartKey = null
            graph.sessionLock.forgetLockedAccount(tokenKey)
        }
    }

    fun updateRequired() {
        account.close()
        recoveryHint.clear()
        dropKept()
        _screen.value = Screen.UpdateRequired
    }


    fun signOut(session: SchoolSession) {
        // Everything of the account goes at sign-out; so do the one-way keys a refusal is matched by (D-208).
        refusals.clear()
        locked = null
        account.reset()
        recoveryHint.clear()
        dropKept()
        // Not cancelled by the window closing (review M1): the wipe, the platform's end and the tells always run.
        viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                // A password change's new session still being saved is handed over, never shown, so the sign-out ends
                // that one, not the token the change already ended (D-143).
                val replaced = newSessions.takeForSignOut()
                // The phone is wiped before Welcome shows; the platform calls carry on in the app's scope (SEC-2).
                withContext(io) { graph.signOut(replaced ?: session) }
                _screen.value = Screen.Welcome
                // Every other window showing the account leaves it too, to Welcome, after the wipe (D-230), by the
                // account too: the platform's sign-out ends every session of it, whatever its token.
                val signedOut = AccountKeys.account(AccountScope.person(session))
                graph.sessionLock.tellEnd(session.token, SessionEnd.Cause.SIGNED_OUT, account = signedOut)
                graph.sessionLock.tellEnd(replaced?.token, SessionEnd.Cause.SIGNED_OUT, account = signedOut)
            }
        }
    }

    // ---- account (Settings, contract step 1.7) -------------------------------------

    /** Settings > Account; see [AccountModel]. */
    val account = AccountModel(
        viewModelScope,
        newFlow = {
            AccountFlow(AccountSecurityApi(graph.api(), recoveryCodeUsedBy(signedToken))) { signedToken.orEmpty() }
        },
        signedToken = { this.signedToken },
        onOutcome = { state, sentWith ->
            when (state) {
                // Store the new token at once: the old one and every other session are already signed out.
                is AccountFlow.State.PasswordChanged -> {
                    newSessions.enter(toSession(state.session), replacing = signedToken)
                }
                is AccountFlow.State.SignInAgain -> state.refusal?.let { refusal ->
                    recoveryHint.clear()
                    ConcernDraft.clear()
                    // The session is over for good: everything of the account goes, as for any refused session (SEC-5).
                    // The account is read before the screen changes; the screen changes before the wipe's check (D-208).
                    val refusedAccount = liveAccount
                    // On disk before the wipe is queued (D-219). Never null here: a refusal's outcome needs a shown session.
                    refusedAccount?.let { graph.accountRefusals.mark(it, liveEarlierAccount) }
                    flow = newFlow()
                    // The other windows on the refused account go to the refusal's screen too, after the wipe (review H3).
                    val shownToken = signedToken
                    _screen.value = Screen.Refused(refusal)
                    newSessions.dropRefusedAfterSaves(refusedAccount) {
                        graph.sessionLock.tellEnd(sentWith ?: shownToken, SessionEnd.Cause.REFUSED, refusal, refusedAccount)
                    }
                } ?: sessionEnded(null, token = sentWith) // a late 401 for a replaced token ends nothing (D-156)
                else -> updateRequired()
            }
        },
        onNewCodes = recoveryHint::clear,
    )

    // ---- demo ------------------------------------------------------------------

    val demoEnabled: Boolean get() = BuildConfig.DEMO_ENABLED

    /** The demo picker: the school list, or the role step of [schoolId] (a school chosen on the list). */
    fun openDemo(schoolId: String? = null) { if (demoEnabled) _screen.value = Screen.DemoPicker(schoolId) }

    fun startDemo(personaId: String) {
        // Nothing of a real account (a kept message, a concern being written) ever shows in the demo.
        dropKept()
        val data = graph.demoDataset()
        val zone = data.personas.firstOrNull { it.id == personaId }?.let { p -> data.school(p.schoolId).timeZone }
        val source = DemoSource(
            data, graph.demoProgress, personaId, { today(zone) },
            nowIso = { hoursAgo -> Instant.now().minusSeconds(hoursAgo * 3600L).toString() },
            nowTime = { nowTime(zone) },
            atSchoolTime = { day, clock -> schoolInstant(zone, day, clock) },
        )
        _screen.value = Screen.Demo(personaId, source)
    }

    /** "Switch role" opens the role step of the school in use, in that school's language. */
    fun switchDemoRole() {
        ConcernDraft.clear()
        _screen.value = Screen.DemoPicker(_screen.value.demoSchool(graph.demoDataset()))
    }
    fun endDemo() { dropKept(); _screen.value = Screen.Welcome }
    /** "Reset demo" on the role picker: every demo role starts again from the beginning. */
    fun resetDemoProgress() = graph.demoProgress.reset()

    fun demoDataset() = graph.demoDataset()

    internal companion object {
        /** How long a sign-in waits for a sign-out call on its way (D-139). */
        const val SIGN_OUT_WAIT_MILLIS = 10_000L
    }
}

/**
 * A sign-in waits, busy, until no sign-out call is on its way (D-139): the platform's sign-out ends every session of
 * the account, the new one too. At most [AppViewModel.SIGN_OUT_WAIT_MILLIS], then it goes ahead (a token not ended by
 * then stays pending for the next start).
 */
private suspend fun AppServices.signOutsSettled() {
    withTimeoutOrNull(AppViewModel.SIGN_OUT_WAIT_MILLIS) { awaitSignOutsSettled() }
}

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

/** The instant of [clock] ("HH:mm") on [day] in the school's zone (the device zone if unknown), as the platform writes it. */
internal fun schoolInstant(zone: String?, day: CalendarDate, clock: String): String {
    val id = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
    return LocalDate.of(day.year, day.month, day.day).atTime(LocalTime.parse(clock)).atZone(id).toInstant().toString()
}

/** The demo school this screen belongs to: the picker's chosen school, or the school of the demo role in use. */
fun Screen.demoSchool(data: DemoDataset): String? = when (this) {
    is Screen.DemoPicker -> schoolId
    is Screen.Demo -> data.personas.firstOrNull { it.id == personaId }?.schoolId
    else -> null
}

/** The offline store's encrypt, write, read and decrypt, on the IO threads (PERF-6). */
private object IoStoreThread : StoreThread {
    override suspend fun <T> run(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}

/**
 * Every refused account waiting for its wipe, settled at a read of the session (D-219, D-221): the screen to open
 * on when the session goes, or null to go on with [saved].
 */
private fun settleMarks(graph: AppServices, marks: List<List<String>>, saved: SchoolSession?, unread: Boolean): Screen? {
    if (marks.isEmpty()) return null
    // The saved session's own key against every key of a mark (its replacement saved without a school), and a
    // mark's own key against the saved session's earlier one (it learnt its school after the mark). Never two
    // earlier keys: a scoped key is unique, an id alone may be another school's (review round 3).
    val mine = saved?.let { s ->
        val own = AccountKeys.account(AccountScope.person(s))
        val earlier = AccountKeys.account(AccountScope.earlierPerson(s))
        marks.firstOrNull { keys -> own in keys || keys.first() == earlier }
    }
    // Past the kept marks, one asks for every account to go (D-221 review): wiped whole, as for a match.
    val everyAccount = marks.any { it.first() == com.starucation.app.RefusedMark.ALL }
    if (saved == null || mine != null || everyAccount) {
        // Wiped whole: every account's data goes, and with it every mark, each with its last child.
        graph.accountRefusals.drop((mine ?: marks.last()).first())
        // A store that could not be read asks to sign in again, as without a mark (D-139); nothing saved, Welcome.
        return if (saved == null && !unread) Screen.Welcome else Screen.SignIn(again = true)
    }
    // Each refused account's last child, under each of its keys (D-221 review); each mark goes by its own.
    marks.flatten().forEach(graph.accountRefusals::forgetChild)
    return null
}

/** [s]'s key from before it learnt its school (D-199), or null when it is the same as its own key. */
internal fun earlierKeyOf(s: SchoolSession): String? =
    AccountKeys.account(AccountScope.earlierPerson(s)).takeIf { it != AccountKeys.account(AccountScope.person(s)) }

/** Tells the other windows that [token]'s session ended for [cause] (D-230); nothing for no token. */
private fun SessionLock.tellEnd(token: String?, cause: SessionEnd.Cause, refusal: Refusal? = null, account: String? = null) {
    token?.let { noteSessionEnd(Refusals.tokenKey(it), cause, refusal, account) }
}

/**
 * True when [end] is the end of this session (D-230): its token; or, for a sign-out or a refusal, which end every session
 * of the account, its account by either of its one-way keys (review M1). A 401 or an expiry says nothing of another token.
 */
private fun SessionEnd.endsSession(tokenKey: String?, account: String?, earlier: String?): Boolean =
    tokenKey != null && tokenKey == this.tokenKey ||
        cause != SessionEnd.Cause.ENDED && this.account != null && (this.account == account || this.account == earlier)

/** The end told for [token]'s session, if any (D-230). */
internal fun SessionLock.endOf(token: String): SessionEnd? = Refusals.tokenKey(token).let { k -> sessionEnds.value.lastOrNull { it.tokenKey == k } }

/** Where a window goes whose session ended so (D-230): sign in again, Welcome, or the refusal's screen. */
internal fun SessionEnd.nextScreen(): Screen = when (cause) {
    SessionEnd.Cause.ENDED -> Screen.SignIn(again = true)
    SessionEnd.Cause.SIGNED_OUT -> Screen.Welcome
    SessionEnd.Cause.REFUSED -> refusal?.let { Screen.Refused(it) } ?: Screen.SignIn(again = true)
}

/**
 * A locked session's one-way keys (D-224): its own, and its earlier one ([earlierKeyOf]) when it differs. A refusal also
 * reads a shown session's keys through it (D-226), where its token's hash goes unused.
 */
internal class LockedKeys private constructor(val account: String, val earlier: String?, private val token: String) {
    companion object {
        fun of(s: SchoolSession) =
            LockedKeys(AccountKeys.account(AccountScope.person(s)), earlierKeyOf(s), Refusals.tokenKey(s.token))
    }

    /** The locked session's token's one-way key, matched against the ends told by other windows (D-230). */
    val tokenKey: String get() = token

    /** True when [token] is the locked session's own: the same session, whatever key it was noted under since (D-225). */
    fun isFor(token: String): Boolean = Refusals.tokenKey(token) == this.token

    /** One-way keys only, but kept out of any text all the same. */
    override fun toString() = "LockedKeys"
}
