package com.starucation.core.ios

import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.nav.BottomItem
import com.starucation.core.state.ScreenKind
import com.starucation.core.state.ShellModel
import com.starucation.core.state.TodayFrame
import com.starucation.core.state.monthNamesOf
import com.starucation.core.state.savedAtParts
import com.starucation.core.state.builtBottomBar
import com.starucation.core.state.todayFrame
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The demo's shell on iOS (I9b2b, D-348): one [ShellModel] on the Demo screen's source, on the main thread, as
 * Android's DemoShell holds one (MainActivity.kt:548-566). Swift reads Today as a [TodayFrame] and the bar's items,
 * and drives the model (a child chosen, a refresh) through [model]. [close] ends its work when the shell goes.
 */
class IosShell internal constructor(source: SchoolDataSource, private val role: Role) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * The kill switches are none until the platform's verified config reaches the shell (I6's config is read at start
     * on iOS, not yet handed to the shell); the demo reads no school's data, so none applies to it (D-348).
     */
    val model: ShellModel = ShellModel(source, scope, killSwitches = { KillSwitches.NONE }, onSignInAgain = {}, onUpdateRequired = {})

    fun start() = model.start()

    /** Guardians and students see the family face (Android's `usesFamilyFace`): bigger rows, friendlier type. */
    val familyFace: Boolean get() = role.usesFamilyFace

    /** Today from the shell's state now, with the month names and date pattern of the shown language. */
    fun today(months: List<String>, datePattern: String): TodayFrame =
        todayFrame(model.state.value, role, model.hourOfDay(), monthNamesOf(months, datePattern), BUILT)

    /** The saved copy's date and time for the offline note, or none while Today is live (Android's OfflineNote). */
    fun offlineParts(months: List<String>, datePattern: String): List<String> =
        model.state.value.todaySavedAt?.let { savedAtParts(it, monthNamesOf(months, datePattern)) }.orEmpty()

    /** A child chosen on Today's chips (guardians with more than one child): Today loads for that child. */
    fun selectChild(id: String) = model.selectChild(id)

    /**
     * Today again, after a problem the person may try again: LoadProblem's retry, as Android's Home.kt:232. It returns
     * when the reload has ended, so the caller's one-try guard holds until then (R2's N1 on #276, D-349).
     */
    suspend fun refreshToday() = model.refreshToday()

    /** The bar's modules the app has built, in RoleNavigation's order (More once it is built, I9b3). */
    fun barModules(): List<Module> =
        builtBottomBar(role, model.state.value, BUILT, moreBuilt = false).filterIsInstance<BottomItem.Feature>().map { it.module }

    /** The school's name for the top bar, once the shell has read the person. */
    fun schoolName(): String = model.state.value.me?.schoolName.orEmpty()

    /** Each change of the shell's state, on the main thread, until the returned [Watch] is cancelled. */
    fun watchChanges(onEach: () -> Unit): Watch = watch(model.state) { onEach() }

    fun close() = scope.cancel()

    companion object {
        /** The modules whose screens the iOS app has (D-346's rule): each step adds its own. */
        val BUILT: Set<Module> = setOf(Module.TODAY)
    }
}

/**
 * Whether this screen is the demo's shell (I9b2b, D-348): Swift reads it as the kind's own property, since the app's
 * Swift may not name `demo` (a member name of the secure store's).
 */
val ScreenKind.isDemoShell: Boolean get() = this == ScreenKind.DEMO
