package com.starucation.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.starucation.app.ui.theme.DarkMode
import com.starucation.app.ui.theme.StarDarkColors
import com.starucation.app.ui.theme.StarLightColors
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.view.contentcapture.ContentCaptureManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.rememberDisplaySize
import com.starucation.core.state.Screen
import com.starucation.app.ui.screens.ChallengeEndedScreen
import com.starucation.app.ui.screens.AppearanceChoice
import com.starucation.core.state.ChildMemory
import com.starucation.app.ui.screens.RecoveryHintDialog
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.DemoPickerScreen
import com.starucation.app.ui.screens.RefusalScreen
import com.starucation.app.ui.screens.AccountActions
import com.starucation.app.ui.screens.AccountContent
import com.starucation.app.ui.screens.SettingsActions
import com.starucation.app.ui.screens.SettingsScreen
import com.starucation.app.ui.screens.LocalConfigSync
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellMemory
import com.starucation.app.ui.components.SecureWindow
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.core.session.lockDue
import com.starucation.core.state.keep
import com.starucation.core.state.restore
import com.starucation.app.ui.screens.SignInScreen
import com.starucation.app.ui.screens.TwoStepScreen
import com.starucation.app.ui.screens.SetUpTwoStepScreen
import com.starucation.app.ui.screens.RecoveryCodesScreen
import com.starucation.app.ui.screens.NewPasswordScreen
import com.starucation.app.ui.screens.UpdateRequiredScreen
import com.starucation.app.ui.screens.WelcomeScreen
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.ui.theme.StarThemes
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.Role
import java.util.Locale
import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.InLanguage
import com.starucation.app.ui.demoLanguage
import com.starucation.core.state.demoSchool
import com.starucation.app.ui.screens.LanguageChoice

/**
 * The single activity. Language and theme switch at once (section 4.3); the theme
 * choice is not personal data and is kept in plain preferences.
 */
class MainActivity : FragmentActivity() {
    /**
     * Made from this activity's own application. The default factory goes through lifecycle's (2.9.4) process-wide
     * AndroidViewModelFactory.getInstance(application), which keeps the first application it was given; a phone has one,
     * but a test JVM makes one per test, so a later test's model read an earlier test's graph (run 53068840774, D-326).
     * Not to be read before the activity is attached, as the initializer reads [application]: it is read from onCreate on.
     */
    private val vm: AppViewModel by viewModels { viewModelFactory { initializer { AppViewModel(application) } } }
    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private val graph get() = (application as StarApplication).graph
    private val locked = mutableStateOf(false)
    /** Opens the app lock's key (MASVS-GAP-7, D-142). */
    private val keyPrompt by lazy { com.starucation.app.platform.AppLockPrompt(this, graph.sessionLock.lock) }
    /** Locks a sealed session after 5 minutes in the background, so its data leaves memory then, not at the return. */
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val lockInBackground = Runnable {
        if (vm.locking.lockNow()) {
            setLocked(true)
            dropUi()
        }
    }

    /**
     * The app is in the background, so the screen would not change until the return: the composition goes now, and with
     * it the session's screens, their models and their work (D-142). It is made again at the return. Also run by the
     * watch of another window's lock (D-227); a value, which keeps the class within its function count.
     */
    private val dropUi = {
        (findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? androidx.compose.ui.platform.ComposeView)
            ?.disposeComposition()
        uiDropped = true
    }

    /** Watches this window's screen while the activity lives (D-227). */
    private val windowScope = MainScope()

    /** True from [onStart] to [onStop]. */
    private var started = false
    /** True once the composition was dropped by [lockInBackground]: the return makes it again. */
    private var uiDropped = false


    override fun attachBaseContext(base: Context) {
        // Before Android 13 there is no per-app language setting; apply the saved choice here.
        val tag = base.getSharedPreferences("ui", MODE_PRIVATE).getString("language", null)
        val config = Configuration(base.resources.configuration)
        val savedChoice = tag != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        if (savedChoice) config.setLocale(Locale.forLanguageTag(tag))
        // Arabic shows Western digits 0 to 9 (platform rule), including numbers formatted by string resources.
        val current = config.locales[0]
        val latin = withLatinDigits(current)
        if (latin != current) config.setLocale(latin)
        if (savedChoice || latin != current) super.attachBaseContext(base.createConfigurationContext(config))
        else super.attachBaseContext(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Counts this start before any bundle is read; rolls back after two starts that never drew a frame.
        if (savedInstanceState == null) graph.updater?.onAppStart()
        super.onCreate(savedInstanceState)
        // No content capture of this app (D-248, the liaison's ruling): the phone's content capture service would get
        // every field's text, private ones too, and each change; turned off before anything is drawn.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getSystemService(ContentCaptureManager::class.java)?.setContentCaptureEnabled(false)
        }
        liveWindows.incrementAndGet()
        // Locked by another window's lock while this one is in the background (D-227): its composition goes too, as at
        // its own lock in the background, so the session's screens leave memory now, not at the return.
        // A session ended in another window (D-230 review L1) drops it too: its screens leave memory now, not at the return.
        windowScope.launch {
            var was: Screen? = null
            vm.screen.collect {
                val left = was is Screen.Signed && it !is Screen.Signed
                was = it
                if ((it is Screen.Locked || left) && !started && !uiDropped) dropUi()
            }
        }
        enableEdgeToEdge()
        // Cold start with a restored session: lock if the app was away long enough (also after process death). The
        // session may still be opening (Starting): then the lock is decided as it first shows.
        noteLock()
        setContent { Root() }
    }

    override fun onStop() {
        super.onStop()
        started = false
        // Wall-clock time, saved, so the lock also works after the process is killed in the background.
        prefs.edit().putLong("backgroundedAt", System.currentTimeMillis()).apply()
        // Best effort: a phone may pause the app before this runs; the return checks again (D-142).
        if (!isChangingConfigurations) handler.postDelayed(lockInBackground, LOCK_AFTER_MILLIS)
    }

    override fun onDestroy() {
        // A timer left by this activity never fires on the shared ViewModel after it is made again (a language change
        // while away): the new activity posts its own at its next stop (D-142).
        handler.removeCallbacks(lockInBackground)
        windowScope.cancel()
        // Closed for good (Back on the root screen): the data key leaves memory now, as the timer would have done; the
        // next start finds the session sealed and opens on the lock.
        // Only when it was the last open window: another (a second task, a new window) may still show the session. Not
        // only when finishing: an activity the system destroys in the background (not a configuration change) closes the
        // key too, or it would stay open with no limit; the next start finds the session sealed and opens on the lock (E2).
        if (liveWindows.decrementAndGet() == 0 && !isChangingConfigurations) graph.sessionLock.closeLock()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        started = true
        handler.removeCallbacks(lockInBackground)
        if (uiDropped) { uiDropped = false; setContent { Root() } }
        graph.updateIfDue(this)
        noteLock()
        if (locked.value) askToUnlock()
    }

    private fun noteLock() {
        // An unlock still on its way after long enough away (the background timer not run, the phone asleep) is locked
        // again: what it reads never shows, and the prompt asks for the key (D-217). Only on the lock: a shown session
        // is lockAtStart's, with the person's lock choice.
        if (lockUnlockOnItsWay(vm.screen.value, vm.locking.unlockPending, awayLongEnough())) {
            setLocked(true); vm.locking.lockNow(); return
        }
        // Locked and not yet unlocked counts as away: closing the app at the prompt, or the activity being made
        // again (a language change), never opens it unlocked. A window made again reads its own kept lock, which
        // another window's unlock never lifts; a new window or process reads the preference (D-249 CLAIM-1).
        val kept = vm.locking.lockKept ?: prefs.getBoolean(LOCKED_KEY, false)
        when (lockAtStart(vm.screen.value, awayLongEnough() || kept, ::lockOnFor)) {
            // A sealed session also leaves memory (D-142); one that is not sealed keeps the screen-only lock.
            LockNow.LOCK -> { setLocked(true); vm.locking.lockNow() }
            LockNow.PENDING -> vm.coldLockPending.value = true
            LockNow.NONE -> Unit
        }
    }

    /** The lock, kept in preferences too until unlocked, so it outlives the activity and the process. */
    private fun setLocked(on: Boolean) {
        locked.value = on
        // Written at once (commit), so a kill straight after locking cannot lose it. An unlock leaves it set while
        // another live window keeps its lock (D-249 CLAIM-1).
        prefs.edit().putBoolean(LOCKED_KEY, vm.locking.keepLock(on)).commit()
    }

    private fun awayLongEnough(): Boolean {
        val at = prefs.getLong("backgroundedAt", 0L)
        val now = System.currentTimeMillis()
        // A clock set backwards counts as away, so changing the time cannot skip the lock (the shared rule, D-333).
        return lockDue(at, now)
    }

    // ---- preferences --------------------------------------------------------

    private fun theme(): StarThemeName =
        prefs.getString("theme", null)?.let { n -> StarThemeName.entries.firstOrNull { it.name == n } } ?: StarThemes.default

    /** Status and navigation bars follow light or dark: their icons stay readable on the app's own colours. */
    @Composable
    private fun SystemBars(dark: Boolean) {
        val view = LocalView.current
        SideEffect {
            val bars = WindowCompat.getInsetsController(window, view)
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
            @Suppress("DEPRECATION") // Ignored from Android 15, where the app draws behind the bars itself.
            run {
                window.statusBarColor = (if (dark) StarDarkColors else StarLightColors).surface.toArgb()
                window.navigationBarColor = (if (dark) StarDarkColors else StarLightColors).canvas.toArgb()
            }
        }
    }

    private fun displaySizeKey(screen: Screen): String {
        val who = when (screen) {
            is Screen.Signed -> "user:" + com.starucation.core.session.AccountScope.person(screen.session)
            is Screen.Demo -> "demo:" + screen.personaId
            else -> "device"
        }
        return com.starucation.app.ui.displaySizeKey(who)
    }

    /** The demo's last child chosen (demo data only), kept as a hash of their id under the persona's hashed key. */
    private inner class PrefsChildMemory(private val key: String) : ChildMemory {
        private fun hash(id: String) = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            .joinToString("") { "%02x".format(it) }
        override fun isLast(childId: String) = prefs.getString(key, null) == hash(childId)
        override fun remember(childId: String) = prefs.edit().putString(key, hash(childId)).apply()
    }

    /** The language the app is showing: the phone's (English when the phone's is not one of the four) or the chosen one. */
    private fun currentLanguage(): AppLanguage = AppLanguage.of(resources.configuration.locales[0])

    /** The language chosen under More > Language, or null when the app follows the phone (the default). */
    private fun chosenLanguage(): AppLanguage? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android's own per-app language, which the phone's settings can also change.
            getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.let { AppLanguage.of(it[0]) }
        } else AppLanguage.fromTag(prefs.getString("language", null))

    /** Keeps the choice on this phone; null goes back to the phone's language. The screen redraws in the new language. */
    private fun setLanguage(choice: AppLanguage?) {
        prefs.edit().apply { if (choice == null) remove("language") else putString("language", choice.tag) }.apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSystemService(LocaleManager::class.java).applicationLocales =
                if (choice == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(choice.tag)
        } else recreate()
    }

    private fun languageChoice() = LanguageChoice(chosenLanguage(), onChoose = ::setLanguage)

    /**
     * Set when "Same as phone" is picked inside a demo that shows its school's language: the demo then follows the
     * phone for as long as it runs. Never saved; ending the demo clears it (D-107).
     */
    private var demoFollowsPhone by mutableStateOf(false)

    /** More > Language inside a demo: the row in use is the demo's language, and "Same as phone" returns to the phone's. */
    private fun demoLanguageChoice(demoLanguage: AppLanguage?): LanguageChoice {
        val chosen = chosenLanguage()
        return LanguageChoice(
            chosen,
            onChoose = { c -> if (c == null && chosen == null) demoFollowsPhone = true else setLanguage(c) },
            shown = chosen ?: demoLanguage,
        )
    }

    /**
     * The demo school's language, which the demo shows while nobody chose a language under More > Language; null when
     * the app already shows it, or a choice was made (the choice wins).
     */
    private fun demoLanguage(schoolId: String): AppLanguage? {
        val school = vm.demoDatasetOrNull()?.schools?.firstOrNull { it.id == schoolId }
        return demoLanguage(chosen = chosenLanguage(), shown = currentLanguage(), schoolLanguage = school?.language)
    }

    private fun lockOnFor(role: Role): Boolean = graph.sessionLock.lockOn(role)

    /** Default on for administrators and staff, off for guardians and students (section 11). */
    private fun askToUnlock() {
        // A sealed session opens only with the key the prompt releases (D-142).
        if (vm.screen.value is Screen.Locked) {
            keyPrompt.open(onOpened = { setLocked(false); vm.locking.unlocked() }, onGone = ::signInFromLock)
            return
        }
        // No key on this phone: the screen-only lock, as before (on Android 9 and 10 with a prompt the library accepts).
        keyPrompt.confirm { setLocked(false) }
    }

    /** The sealed session goes, unread, and the person signs in again (D-142): a key gone, or their choice at the lock. */
    private fun signInFromLock() {
        // The activity's lock is lifted only when the ViewModel left its lock: a stale tap after the session was shown
        // again (and locked again) never lifts the activity's lock over it (D-214).
        if (vm.locking.keyGone()) setLocked(false)
    }

    private fun killSwitches(): KillSwitches = graph.killSwitches()

    // ---- UI -----------------------------------------------------------------

    @Composable
    private fun Root() {
        val screen by vm.screen.collectAsState()
        var theme by remember { mutableStateOf(theme()) }
        val pendingLock by vm.coldLockPending
        // A session that has just opened with a cold-start lock pending is drawn locked from its first frame; the
        // effect then makes the lock real and asks to unlock (or, if the lock is off for this person, lets it show).
        val holdForLock = holdForColdLock(screen, pendingLock, ::lockOnFor)
        LaunchedEffect(screen, pendingLock) {
            if (pendingLock && screen != Screen.Starting) {
                vm.coldLockPending.value = false
                // A sealed session drops out of memory here too, so the unlock is the key's prompt, not the screen-only one (E2).
                // Decided with the screen as it is now, as the line above: the value of the frame that launched this effect
                // may be Starting's, which would drop the pending lock unlocked (D-249, a fault found on main).
                if (holdForColdLock(screen, true, ::lockOnFor)) { setLocked(true); vm.locking.lockNow(); askToUnlock() }
            }
        }
        val isLocked = locked.value || holdForLock || screen is Screen.Locked
        // A start that finds the session sealed opens on the lock and asks at once (D-142).
        LaunchedEffect(screen) { if (screen is Screen.Locked && !locked.value) { setLocked(true); askToUnlock() } }
        // Confirms a clean start only after the first frame is drawn with the current bundles.
        // Not the blank Starting frame: a bundle that breaks the screen the app opens on must still count as a failed
        // start, so it is rolled back (D-129).
        val opened = screen != Screen.Starting && screen !is Screen.Locked && !locked.value
        LaunchedEffect(opened) { if (opened) { withFrameNanos { }; graph.updater?.confirmCleanStart() } }
        // No session showing (signed out, a 401, a refusal, the update screen): nothing to lock, so a lock left from
        // that session never falls on the next person who signs in (D-129).
        LaunchedEffect(screen) { if (nothingToLock(screen) && (locked.value || prefs.getBoolean(LOCKED_KEY, false))) setLocked(false) }
        val role = when (val s = screen) {
            is Screen.Signed -> s.session.me.role
            is Screen.Locked -> s.role
            else -> null
        }
        // Display size is kept per person on this phone (per demo role in the demo), under a hashed key.
        val (size, onSize) = rememberDisplaySize(prefs, displaySizeKey(screen))
        var mode by remember {
            mutableStateOf(prefs.getString("darkMode", null)?.let { n -> DarkMode.entries.firstOrNull { it.name == n } } ?: DarkMode.SYSTEM)
        }
        val dark = when (mode) {
            DarkMode.SYSTEM -> isSystemInDarkTheme()
            DarkMode.LIGHT -> false
            DarkMode.DARK -> true
        }
        var haptics by remember { mutableStateOf(prefs.getBoolean("haptics", true)) }
        SystemBars(dark)
        // The role picker and the demo show the school's language (D-107); the school list keeps the app's.
        val demoSchool = remember(screen) { vm.demoDatasetOrNull()?.let { screen.demoSchool(it) } }  // D-326: none, no demo
        // "Same as phone" lasts while the same school is in use: another school, or leaving the demo, starts afresh.
        LaunchedEffect(demoSchool) { demoFollowsPhone = false }
        val demoLanguage = remember(demoSchool, demoFollowsPhone) { demoSchool?.takeIf { !demoFollowsPhone }?.let(::demoLanguage) }
        val arabic = (demoLanguage ?: currentLanguage()) == AppLanguage.AR
        val familyFace = role?.usesFamilyFace ?: true
        InLanguage(demoLanguage) { StarTheme(theme, familyFace = familyFace, arabic = arabic, displaySize = size, dark = dark, haptics = haptics) {
            val onTheme: (StarThemeName) -> Unit = { t -> theme = t; prefs.edit().putString("theme", t.name).apply() }
            val look = AppearanceChoice(
                theme, onTheme, size, onSize,
                mode, { m -> mode = m; prefs.edit().putString("darkMode", m.name).apply() },
                haptics, { h -> haptics = h; prefs.edit().putBoolean("haptics", h).apply() },
            )
            if (isLocked) {
                // Nothing of the session shows while locked; the button asks again if the prompt was cancelled.
                Box(
                    Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        com.starucation.app.ui.components.PrimaryButton(
                            androidx.compose.ui.res.stringResource(R.string.settings_app_lock), ::askToUnlock,
                            Modifier.padding(com.starucation.app.ui.theme.StarSpace.xl),
                        )
                        // A sealed session that will not open (a sensor that fails, a key the phone broke) is never a
                        // dead end: it can be left, unread, to sign in again (D-142).
                        if (screen is Screen.Locked) {
                            com.starucation.app.ui.components.QuietButton(
                                androidx.compose.ui.res.stringResource(R.string.lock_sign_in_again), ::signInFromLock,
                            )
                        }
                    }
                }
            } else when (val s = screen) {
                // Nothing yet: the saved session is being opened off the main thread (PERF-2).
                Screen.Starting -> Box(Modifier.fillMaxSize())
                Screen.Welcome -> WelcomeScreen(vm)
                is Screen.SignIn -> SignInScreen(vm, s)
                is Screen.TwoStep -> TwoStepScreen(vm, s)
                Screen.ChallengeEnded -> ChallengeEndedScreen(vm)
                is Screen.SetUpTwoStep -> SetUpTwoStepScreen(vm, s)
                is Screen.RecoveryCodes -> RecoveryCodesScreen(vm, s)
                is Screen.NewPassword -> NewPasswordScreen(vm, s)
                is Screen.Refused -> RefusalScreen(vm, s)
                is Screen.DemoPicker -> DemoPickerScreen(vm, s.schoolId)
                // Only a signed-in session syncs the config on pull to refresh; the demo makes no network call.
                is Screen.Signed -> CompositionLocalProvider(LocalConfigSync provides graph::syncConfig) { SignedShell(s, look) }
                is Screen.Demo -> DemoShell(s, look, demoLanguage)
                Screen.UpdateRequired -> UpdateRequiredScreen()
                // Drawn as the lock above; nothing of the session exists to draw (D-142).
                is Screen.Locked -> Box(Modifier.fillMaxSize())
            }
        } }
    }

    @Composable
    private fun SignedShell(s: Screen.Signed, look: AppearanceChoice) {
        // A real session shows pupils' data on almost every screen: none of it may be captured in a screenshot,
        // a screen recording or the Recents view (MASVS-GAP-1, D-138). The demo, with made-up data, stays capturable.
        SecureWindow()
        val scope = rememberCoroutineScope()
        val model = remember(s.session.token) {
            lateinit var made: ShellModel
            made = ShellModel(
                s.source, scope, ::killSwitches,
                // A 401 keeps the screen and the words being written for this same person (D-131); a refusal keeps nothing.
                // The shell's own token goes with it: a late 401 for a token a password change replaced ends nothing (D-156).
                onSignInAgain = { refusal ->
                    vm.sessionEnded(if (refusal == null) made.keep() else null, refusal, token = s.session.token)
                },
                onUpdateRequired = vm::updateRequired,
                memory = ShellMemory(
                    graph.childMemory(s.session), s.checkouts, knownMe = s.session.me,
                    onMe = { me -> vm.learnSchool(s.session, me) },
                ),
            ).also { it.webOrigin = vm.webOrigin }
            made
        }
        // Work kept from before a sign-in again comes back once, into this new session's models (D-131); a shell made
        // again for the same session (the lock, a language change) gets nothing.
        val restored = remember(s.session.token) { vm.kept.take(s.session.token)?.also(model::restore) }
        var lock by remember { mutableStateOf(graph.sessionLock.lockOn(s.session.me.role)) }
        val shell by model.state.collectAsState()
        // Read off the main thread: the check opens the stored bundle (D-114).
        val configStale by produceState(false) { value = withContext(Dispatchers.IO) { graph.configStale() } }
        val accountState by vm.account.state.collectAsState()
        val passwordChanged by vm.account.passwordChanged.collectAsState()
        val recoveryHint by vm.recoveryHintState.collectAsState()
        val canRenewCodes = shell.engine.canWriteFeature(PlatformFeatures.ACCOUNT_RECOVERY)
        // Not over the account screens: a step-up there that spends a recovery code is about to issue new ones.
        // Held until the capability answer is in (me is set with it), so the prompt names the right place at once.
        recoveryHint?.takeIf { it.prompt && accountState == null && shell.me != null }?.let { hint ->
            RecoveryHintDialog(hint.reason, inApp = canRenewCodes, onSeen = vm.recoveryHint::promptSeen)
        }
        Shell(
            model = model, theme = look.theme, onTheme = look.onTheme, demoBar = null,
            // Back where the person was before a sign-in again (D-131), or Today.
            initialTab = restored?.module?.let { Tab.Feature(it) } ?: Tab.Feature(Module.TODAY),
            displaySize = look.size, onDisplaySize = look.onSize, darkMode = look.mode, onDarkMode = look.onMode,
            haptics = look.haptics, onHaptics = look.onHaptics, language = languageChoice(),
            settings = { padding ->
                // Leaving Settings for another tab closes the account screens, so no typed secret or shown code stays in
                // memory; a rotation keeps them.
                DisposableEffect(Unit) { onDispose { if (!isChangingConfigurations) vm.account.close() } }
                val account = accountState
                if (account != null) {
                    AccountContent(
                        padding, account,
                        AccountActions(
                            onBack = vm.account::close, onChangePassword = vm.account::changePassword, onNewCodes = vm.account::newRecoveryCodes,
                            onStepUp = vm.account::confirmStepUp, onCodesKept = vm.account::close,
                        ),
                    )
                } else SettingsScreen(
                    padding,
                    SettingsActions(
                        theme = look.theme, onTheme = look.onTheme,
                        appLock = lock,
                        // Turning it on or off asks first, then seals the saved session or opens it again (D-142).
                        onAppLock = { on ->
                            keyPrompt.confirm {
                                // The prompt may answer after this session ended (a refusal, a 401): its choice then
                                // belongs to no one and is not kept (D-157).
                                val still = (vm.screen.value as? Screen.Signed)?.session?.token == s.session.token
                                if (!still) return@confirm
                                graph.sessionLock.setLockChoice(on)
                                lock = on
                                // The key is made first, outside the account lock, so the save holds that lock only
                                // briefly: checkout calls on the main thread wait on it (D-154).
                                scope.launch(Dispatchers.IO) {
                                    if (on) graph.sessionLock.prepareLock()
                                    graph.saveSession(s.session)
                                }
                            }
                        },
                        appLockAvailable = graph.sessionLock.deviceSecure(),
                        schoolOrigin = vm.webOrigin,
                        onSignOut = {
                            prefs.edit().remove(displaySizeKey(s) + ".child").apply()
                            vm.signOut(s.session)
                        },
                        canChangePassword = shell.engine.canWriteFeature(PlatformFeatures.ACCOUNT_PASSWORD),
                        canRenewCodes = canRenewCodes,
                        onAccount = vm.account::open,
                        passwordChanged = passwordChanged,
                        recoveryHint = recoveryHint?.reason,
                        configStale = configStale,
                        onConfigUpdated = model::applyKillSwitches,
                    ),
                    graph.updater, graph.configStore, graph::isMetered,
                )
            },
        )
    }

    @Composable
    private fun DemoShell(s: Screen.Demo, look: AppearanceChoice, demoLanguage: AppLanguage?) {
        val scope = rememberCoroutineScope()
        val model = remember(s.personaId, s.source) {
            ShellModel(
                s.source, scope, ::killSwitches, onSignInAgain = { _ -> }, onUpdateRequired = {},
                memory = ShellMemory(PrefsChildMemory(displaySizeKey(s) + ".child")),
            )
        }
        val data = remember { vm.demoDataset() }
        val persona = data.personas.first { it.id == s.personaId }
        val label = roleName(persona.role)
        Shell(
            model = model, theme = look.theme, onTheme = look.onTheme,
            displaySize = look.size, onDisplaySize = look.onSize, darkMode = look.mode, onDarkMode = look.onMode,
            haptics = look.haptics, onHaptics = look.onHaptics, language = demoLanguageChoice(demoLanguage),
            demoBar = { DemoBar(label, vm::switchDemoRole, vm::endDemo) },
            settings = null, // no profile or account screen in the demo (owner decision)
        )
    }

    companion object {
        /** Set while the app is locked and not yet unlocked (D-129). Nothing personal: a yes or no. */
        private const val LOCKED_KEY = "lockedOpen"
        /** Open activities in this process: the data key is closed for good only when the last one finishes (D-142). */
        private val liveWindows = java.util.concurrent.atomic.AtomicInteger(0)
        const val LOCK_AFTER_MILLIS = com.starucation.core.session.LOCK_AFTER_MILLIS
    }
}

/** Arabic locales get the Latin numbering system, so formatted numbers use the digits 0 to 9. */
internal fun withLatinDigits(locale: Locale): Locale =
    if (locale.language == "ar" && locale.getUnicodeLocaleType("nu") == null) {
        Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("nu", "latn").build()
    } else locale

/**
 * True when [screen] is a session that has just opened while a cold-start lock was pending and the lock is on for
 * this person: it is then drawn locked from its first frame (PERF-2). Any other screen never waits for the lock.
 */
internal fun nothingToLock(screen: Screen): Boolean =
    screen !is Screen.Signed && screen !is Screen.Locked && screen != Screen.Starting

internal fun holdForColdLock(screen: Screen, pending: Boolean, lockOn: (Role) -> Boolean): Boolean =
    pending && screen is Screen.Signed && lockOn(screen.session.me.role)

internal enum class LockNow { LOCK, PENDING, NONE }

/**
 * At a start or a return: an unlock still on its way locks again when the app was away long enough, as the background
 * timer would have done had it run (the phone asleep), so what it reads never shows without a new prompt (D-217).
 */
internal fun lockUnlockOnItsWay(screen: Screen, unlockPending: Boolean, awayLongEnough: Boolean): Boolean =
    screen is Screen.Locked && unlockPending && awayLongEnough

/**
 * At a start or a return: a shown session locks when the app was away long enough (or was left locked) and the lock is
 * on for this person; a session still being opened gets a pending lock, decided when it first shows (D-129).
 */
internal fun lockAtStart(screen: Screen, awayOrLeftLocked: Boolean, lockOn: (Role) -> Boolean): LockNow = when {
    !awayOrLeftLocked -> LockNow.NONE
    screen is Screen.Signed -> if (lockOn(screen.session.me.role)) LockNow.LOCK else LockNow.NONE
    screen == Screen.Starting -> LockNow.PENDING
    else -> LockNow.NONE
}
