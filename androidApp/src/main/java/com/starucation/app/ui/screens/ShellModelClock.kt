package com.starucation.app.ui.screens

import com.starucation.core.api.Refusal
import com.starucation.core.capability.KillSwitches
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.platform.JavaTimeSchoolClock
import com.starucation.core.platform.systemNowMillis
import com.starucation.core.platform.systemSchoolClock
import com.starucation.core.state.ShellMemory
import com.starucation.core.state.ShellModel
import kotlinx.coroutines.CoroutineScope

/**
 * A [ShellModel] on a `java.time.Clock` (I3g, D-312): the model is in the shared core and takes a `SchoolClock`; this
 * keeps every Android caller that passes a fixed `Clock` as it was. The other arguments and defaults are the model's.
 */
@Suppress("FunctionName", "LongParameterList")
fun ShellModel(
    source: SchoolDataSource,
    scope: CoroutineScope,
    killSwitches: () -> KillSwitches,
    onSignInAgain: (Refusal?) -> Unit,
    onUpdateRequired: () -> Unit,
    now: () -> Long = ::systemNowMillis,
    hourOfDay: () -> Int = { systemSchoolClock().hourOfDay() },
    memory: ShellMemory = ShellMemory(),
    clock: java.time.Clock,
): ShellModel = ShellModel(source, scope, killSwitches, onSignInAgain, onUpdateRequired, now, hourOfDay, memory, JavaTimeSchoolClock(clock))
