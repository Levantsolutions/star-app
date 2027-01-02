package com.starucation.core.ios

import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoRoleRow
import com.starucation.core.demo.DemoSchoolRow
import com.starucation.core.demo.pickerRoles
import com.starucation.core.demo.pickerSchool
import com.starucation.core.demo.pickerSchools
import com.starucation.core.offline.StoreThread
import com.starucation.core.platform.SchoolClock
import com.starucation.core.platform.systemSchoolClock
import com.starucation.core.state.AppModel
import com.starucation.core.state.AppPlatform
import com.starucation.core.state.OnboardingFrame
import com.starucation.core.state.Screen
import com.starucation.core.state.ScreenKind
import com.starucation.core.state.kind
import com.starucation.core.state.onboardingFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app's state on iOS (I8a, D-345): one [AppModel] on the main thread, as Android's `AppViewModel` holds one, with
 * the iOS graph ([IosAppGraph]). Swift holds this for as long as its window lives and calls [close] at the end; it
 * reads the screen as a [ScreenKind] ([screenKind], [watchScreen]) and drives the model through [model].
 */
class IosApp internal constructor(
    /** The bundled demo dataset's text, or null for a build without the demo. */
    demoText: String?,
    /** The app's version (CFBundleShortVersionString): the capability answer's minimum, and Welcome's "Version". */
    private val appVersion: String,
    /** Where the demo's progress is kept: memory only (I5e keeps the offline copy only, D-330). */
    demoStore: DemoProgressStore,
    /**
     * The one school clock of the demo and its shell (D-350): the demo's "today", times and instants, and the shell's
     * greeting hour and day. The system's in the app; a render test passes a fixed one, so its pictures are the same
     * on every run.
     */
    private val schoolClock: SchoolClock,
    /** What the process keeps of the account (I8b1, D-338): the process's one in the app, a window's own otherwise. */
    sessions: IosSessionRun,
) {
    /**
     * The app's own (I8b1, D-338): the system clock, and the Keychain handed over for the process's one session run
     * ([IosSessions]); a later window's Keychain is not used, as the first one's run is every window's.
     */
    constructor(demoText: String?, appVersion: String, demoStore: DemoProgressStore, keychain: (store: String) -> IosSecureStore) :
        this(demoText, appVersion, demoStore, systemSchoolClock(), IosSessions.runFor(keychain))

    /** A window with no Keychain, with the system clock: it keeps nothing of an account and shares nothing. */
    constructor(demoText: String?, appVersion: String, demoStore: DemoProgressStore) :
        this(demoText, appVersion, demoStore, systemSchoolClock())

    /** A render test's, with its fixed clock: it keeps nothing of an account and shares nothing. */
    constructor(demoText: String?, appVersion: String, demoStore: DemoProgressStore, schoolClock: SchoolClock) :
        this(demoText, appVersion, demoStore, schoolClock, IosSessionRun.keepsNothing())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val graph = IosAppGraph(demoText, demoStore, appVersion, sessions = sessions)
        // The pending sign-outs, once for the process, counted before the model starts (D-338, D-030).
        .also { it.retryPendingSignOut() }

    val model: AppModel = AppModel(
        graph, scope, Dispatchers.Default,
        AppPlatform(
            storeThread = BackgroundStoreThread,
            // The concern draft is I15's; until then there is none to clear.
            clearConcern = {},
            // An instant's school day by the seam (D-370, D-371): none for a text that is not an instant or a zone refused.
            schoolDay = { iso, zone -> schoolClock.momentOf(iso, zone)?.day },
            demoEnabled = graph.offersDemo,
            schoolClock = schoolClock,
            // The demo's "now" (its messages' and notices' times) from the same clock: the system's in the app.
            now = schoolClock::nowMillis,
        ),
    )

    fun screenKind(): ScreenKind = model.screen.value.kind()

    /**
     * The onboarding page showing, or null on any other screen (I8b2a, D-354; D-356): Welcome offers Sign in only while
     * requests may be sent.
     */
    fun onboarding(): OnboardingFrame? =
        onboardingFrame(model.screen.value, model.demoEnabled, appVersion, signInOffered = requestsAllowed())

    /**
     * The demo's shell for the Demo screen now, or null on any other screen (I9b2b, D-348): a new one for each role
     * started, as Android's DemoShell remembers one per persona. The caller closes it when the screen goes.
     */
    fun openDemoShell(): IosShell? {
        val demo = model.screen.value as? Screen.Demo ?: return null
        val role = model.demoDataset().personas.firstOrNull { it.id == demo.personaId }?.role ?: return null
        return IosShell(demo.source, role, schoolClock).also { it.start() }
    }

    /** The demo role's name key and the demo school's language, for the demo bar (Demo.kt:99-170). */
    fun demoRoleRow(): DemoRoleRow? {
        val demo = model.screen.value as? Screen.Demo ?: return null
        val persona = model.demoDataset().personas.firstOrNull { it.id == demo.personaId } ?: return null
        return DemoRoleRow(persona.role, persona.id, persona.name)
    }

    /** The demo school of the Demo screen now, for its language; null elsewhere. */
    fun demoSchoolNow(): DemoSchoolRow? {
        val demo = model.screen.value as? Screen.Demo ?: return null
        val persona = model.demoDataset().personas.firstOrNull { it.id == demo.personaId } ?: return null
        return model.demoDataset().pickerSchool(persona.schoolId)
    }

    /** The demo picker's school when it is on a school's role step, else null (I9b1, D-346). */
    fun pickerSchoolId(): String? = (model.screen.value as? Screen.DemoPicker)?.schoolId

    /** The picker's rows, from the dataset; empty when this build offers no demo. */
    fun demoSchools(): List<DemoSchoolRow> = if (model.demoEnabled) model.demoDataset().pickerSchools() else emptyList()

    fun demoRoles(schoolId: String): List<DemoRoleRow> =
        if (model.demoEnabled) model.demoDataset().pickerRoles(schoolId) else emptyList()

    fun demoSchool(schoolId: String): DemoSchoolRow? = if (model.demoEnabled) model.demoDataset().pickerSchool(schoolId) else null

    /**
     * Each screen the model moves to, on the main thread, until the returned [Watch] is cancelled: its kind, and the
     * demo picker's school (a role step) from the same screen value, so the two never disagree (I9b1 review L2).
     */
    fun watchScreen(onEach: (ScreenKind, String?) -> Unit): Watch =
        watch(model.screen) { onEach(it.kind(), (it as? Screen.DemoPicker)?.schoolId) }

    /** Read and written on the main thread only. */
    private var windowEnded = false

    /**
     * Ends everything the model started; the window is gone (R2's M1 on #267). Safe from any thread, and more than once:
     * the scope's cancel is thread-safe, and the window's close (D-249) runs once, on the main thread (at once when this
     * is the main thread).
     */
    fun close() {
        scope.cancel()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            if (!windowEnded) {
                windowEnded = true
                model.locking.windowClosed()
            }
        }
    }

    /** True once [close] has run: the model's work has ended. */
    val isClosed: Boolean get() = !scope.isActive
}

/** The offline store's work off the main thread (PERF-6), as Android's IO threads. */
private object BackgroundStoreThread : StoreThread {
    override suspend fun <T> run(block: () -> T): T = withContext(Dispatchers.Default) { block() }
}
