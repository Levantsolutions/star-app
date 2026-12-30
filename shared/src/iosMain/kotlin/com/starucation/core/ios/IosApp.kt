package com.starucation.core.ios

import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoRoleRow
import com.starucation.core.demo.DemoSchoolRow
import com.starucation.core.demo.pickerRoles
import com.starucation.core.demo.pickerSchool
import com.starucation.core.demo.pickerSchools
import com.starucation.core.offline.StoreThread
import com.starucation.core.platform.parseIsoInstantMillis
import com.starucation.core.platform.schoolClockAt
import com.starucation.core.state.AppModel
import com.starucation.core.state.AppPlatform
import com.starucation.core.state.Screen
import com.starucation.core.state.ScreenKind
import com.starucation.core.state.kind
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
class IosApp(
    /** The bundled demo dataset's text, or null for a build without the demo. */
    demoText: String?,
    appVersion: String,
    /** Where the demo's progress is kept: memory only until I5e. */
    demoStore: DemoProgressStore = MemoryDemoProgressStore(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val graph = IosAppGraph(demoText, demoStore, appVersion)

    val model: AppModel = AppModel(
        graph, scope, Dispatchers.Default,
        AppPlatform(
            storeThread = BackgroundStoreThread,
            // The concern draft is I15's; until then there is none to clear.
            clearConcern = {},
            schoolDay = { iso, zone -> parseIsoInstantMillis(iso)?.let { at -> schoolClockAt { at }.today(zone) } },
            demoEnabled = graph.offersDemo,
        ),
    )

    fun screenKind(): ScreenKind = model.screen.value.kind()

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
