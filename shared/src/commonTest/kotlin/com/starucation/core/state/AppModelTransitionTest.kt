package com.starucation.core.state

import com.starucation.core.api.Refusal
import com.starucation.core.ok
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The app's state machine (I3i, D-314) as a table: every screen [AppModel] can show, against every event it takes, and
 * the screen that follows ("=" where the event is refused and nothing changes). Run on the JVM against the code Android
 * runs and on the iOS simulator, from the same table, so both platforms move alike; the reviewer compares the same
 * table with Android's `AppViewModel` before I3i.
 */
class AppModelTransitionTest {
    private class App(val model: AppModel, val fake: FakeServices, val held: HeldDispatcher?)

    private fun app(fake: FakeServices = FakeServices(), holdStart: Boolean = false): App {
        val held = if (holdStart) HeldDispatcher() else null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        return App(AppModel(fake, scope, held ?: Dispatchers.Unconfined, testPlatform()), fake, held)
    }

    private fun App.answerEverything() = with(fake.transport) {
        routes.clear()
        // The platform never answers a sign-in with a session: it asks for the second step (contract v1).
        answer("/auth/native/sign-in", *Array(3) { MFA })
        answer("/auth/native/second-step", *Array(3) { SIGNED_IN })
        answer("/two-step/enrol", *Array(3) { KEY })
        answer("/two-step/confirm", *Array(3) { CODES })
        answer("/auth/native/password", *Array(3) { SIGNED_IN })
        answer("/auth/native/sign-out", *Array(3) { ok("{}") })
        answer("/account/password", *Array(3) { accountAnswer })
        answer("/account/recovery-codes", *Array(3) { ok("""{"recoveryCodes":["r1","r2"]}""") })
        answer("/mobile/step-up", *Array(3) { ok("""{"ok":true,"method":"totp","until":"2100-01-01T00:00:00Z"}""") })
    }

    /** What Settings > Account's password change is answered with, for the account columns. */
    private var accountAnswer = SIGNED_IN

    /** Each screen, reached the way the app reaches it; a label's screen is the part before any "(". */
    private val states: Map<String, () -> App> = linkedMapOf(
        "Starting" to { app(FakeServices(demoSession()), holdStart = true) },
        "Welcome" to { app() },
        "SignIn" to { app().also { it.model.chooseSignIn() } },
        "TwoStep" to { app().also { it.fake.transport.answer("/auth/native/sign-in", MFA); it.model.chooseSignIn(); it.model.signIn("a", "b") } },
        "ChallengeEnded" to {
            app().also {
                it.fake.transport.answer("/auth/native/sign-in", MFA)
                it.fake.transport.answer("/auth/native/second-step", *Array(5) { WRONG })
                it.model.chooseSignIn(); it.model.signIn("a", "b"); repeat(5) { _ -> it.model.submitCode("000000") }
            }
        },
        "SetUpTwoStep" to { app().also { it.fake.transport.answer("/auth/native/sign-in", SETUP); it.model.chooseSignIn(); it.model.signIn("a", "b") } },
        "RecoveryCodes" to {
            app().also {
                it.fake.transport.answer("/auth/native/sign-in", SETUP)
                it.fake.transport.answer("/two-step/enrol", KEY)
                it.fake.transport.answer("/two-step/confirm", CODES)
                it.model.chooseSignIn(); it.model.signIn("a", "b"); it.model.setUpTwoStep(null); it.model.setUpTwoStep("123456")
            }
        },
        "NewPassword" to {
            app().also {
                it.fake.transport.answer("/auth/native/sign-in", MFA)
                it.fake.transport.answer("/auth/native/second-step", TICKET)
                it.model.chooseSignIn(); it.model.signIn("a", "b"); it.model.submitCode("123456")
            }
        },
        "Refused" to { app().also { it.fake.transport.answer("/auth/native/sign-in", REFUSED); it.model.chooseSignIn(); it.model.signIn("a", "b") } },
        "Signed" to { app(FakeServices(demoSession()).also { f -> f.lock.sealed = true; f.lock.session = f.stored }) },
        "Signed(after sign-in)" to {
            app().also {
                it.fake.transport.answer("/auth/native/sign-in", MFA)
                it.fake.transport.answer("/auth/native/second-step", SIGNED_IN)
                it.model.chooseSignIn(); it.model.signIn("a", "b"); it.model.submitCode("123456")
            }
        },
        "SignIn(again)" to { app(FakeServices(demoSession())).also { it.model.sessionEnded(null, token = "T") } },
        "DemoPicker" to { app().also { it.model.openDemo() } },
        "Demo" to { app().also { it.model.startDemo(PERSONA) } },
        "Locked" to {
            app(FakeServices(demoSession()).also { f -> f.lock.sealed = true; f.lock.keyOpen = false; f.lock.session = f.stored })
        },
        "UpdateRequired" to { app(FakeServices(updateRequired = true)) },
    )

    /** Each event, as the screens and the platform send it. */
    private val events: Map<String, (App) -> Unit> = linkedMapOf(
        "chooseSignIn" to { it.model.chooseSignIn() },
        "backToWelcome" to { it.model.backToWelcome() },
        "signIn" to { it.model.signIn("a", "b") },
        "submitCode" to { it.model.submitCode("123456") },
        "setUpTwoStep(key)" to { it.model.setUpTwoStep(null) },
        "setUpTwoStep(code)" to { it.model.setUpTwoStep("123456") },
        "codesKept" to { it.model.codesKept() },
        "submitNewPassword" to { it.model.submitNewPassword("long-enough-1") },
        "startAgain" to { it.model.startAgain() },
        "sessionEnded(401)" to { it.model.sessionEnded(null, token = (it.model.screen.value as? Screen.Signed)?.session?.token) },
        "sessionEnded(refusal)" to { it.model.sessionEnded(null, Refusal.SCHOOL_CLOSED, "T") },
        "updateRequired" to { it.model.updateRequired() },
        "signOut" to { it.model.signOut((it.model.screen.value as? Screen.Signed)?.session ?: demoSession()) },
        "openDemo" to { it.model.openDemo() },
        "startDemo" to { it.model.startDemo(PERSONA) },
        "switchDemoRole" to { it.model.switchDemoRole() },
        "endDemo" to { it.model.endDemo() },
        "lockNow" to { it.model.locking.lockNow() },
        "unlocked" to { it.fake.lock.keyOpen = true; it.model.locking.unlocked() },
        "keyGone" to { it.model.locking.keyGone() },
        "unlocked(key still closed)" to { it.model.locking.unlocked() },
        "keepLock" to { it.model.locking.keepLock(true) },
        "account:passwordChanged" to { a -> account(a, SIGNED_IN) },
        "account:refused" to { a -> account(a, REFUSED) },
        "account:401" to { a -> account(a, status(401)) },
        "account:updateRequired" to { a -> account(a, status(426)) },
        "learnSchool" to { a ->
            val s = (a.model.screen.value as? Screen.Signed)?.session ?: demoSession()
            a.model.learnSchool(s, s.me.copy(schoolId = "river"))
        },
        "resetDemoProgress" to { it.model.resetDemoProgress() },
        "windowClosed" to { it.model.locking.windowClosed() },
        "account:newRecoveryCodes" to {
            it.model.account.open(com.starucation.core.auth.AccountFlow.Task.RECOVERY_CODES)
            it.model.account.newRecoveryCodes("123456")
        },
        "account:confirmStepUp" to {
            it.model.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
            it.model.account.confirmStepUp("123456")
        },
        "account:close" to { it.model.account.close() },
    )

    /** Settings > Account: the password form opened and sent, answered with [answer]. */
    private fun account(a: App, answer: com.starucation.core.net.HttpResponse) {
        accountAnswer = answer
        a.answerEverything()
        a.model.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        a.model.account.changePassword("old1pass", "new1pass")
        accountAnswer = SIGNED_IN
    }

    @Test
    fun everyStateAgainstEveryEvent() {
        val actual = states.mapValues { (name, make) ->
            events.mapValues { (_, event) ->
                val a = make()
                val screen = name.substringBefore("(after")
                assertEquals(screen, nameOf(a.model.screen.value), "set-up of $name")
                a.answerEverything()
                val shown = a.model.screen.value
                val calls = a.fake.events.toList()
                val sent = a.fake.transport.sent.size
                event(a)
                val after = a.model.screen.value
                when {
                    nameOf(after) != screen -> nameOf(after)
                    // Refused: the very same screen (its session, its flags), no call to the app graph and nothing sent.
                    after == shown && a.fake.events == calls && a.fake.transport.sent.size == sent -> "="
                    // The same screen, but something happened: its details, a call or a request.
                    else -> "~"
                }
            }
        }
        val wrong = TABLE.flatMap { (state, row) ->
            row.mapNotNull { (event, expected) -> (actual.getValue(state).getValue(event)).takeIf { it != expected }?.let { "$state × $event: expected $expected, got $it" } }
        }
        if (wrong.isNotEmpty()) fail(wrong.joinToString("\n") + "\n\nactual:\n" + render(actual))
        assertEquals(states.keys, TABLE.keys, "every state is in the table")
        TABLE.values.forEach { assertEquals(events.keys, it.keys, "every event is in every row") }
    }

    private fun render(t: Map<String, Map<String, String>>) =
        t.entries.joinToString("\n") { (s, row) -> "\"$s\" to row(" + row.values.joinToString(", ") { "\"$it\"" } + ")," }

    private fun nameOf(s: Screen): String = when (s) {
        Screen.Welcome -> "Welcome"
        is Screen.SignIn -> if (s.again) "SignIn(again)" else "SignIn"
        is Screen.TwoStep -> "TwoStep"
        Screen.ChallengeEnded -> "ChallengeEnded"
        is Screen.SetUpTwoStep -> "SetUpTwoStep"
        is Screen.RecoveryCodes -> "RecoveryCodes"
        is Screen.NewPassword -> "NewPassword"
        is Screen.Refused -> "Refused"
        is Screen.Signed -> "Signed"
        is Screen.DemoPicker -> "DemoPicker"
        is Screen.Demo -> "Demo"
        is Screen.Locked -> "Locked"
        Screen.UpdateRequired -> "UpdateRequired"
        Screen.Starting -> "Starting"
    }

    private companion object {
        const val PERSONA = "river-principal"
        val SIGNED_IN = ok("""{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Demo Person","role":"GUARDIAN","schoolName":"River School","schoolId":"river"}}""")
        val MFA = status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        val WRONG = status(401, """{"error":"bad code"}""")
        val SETUP = status(401, """{"error":"x","code":"two_step_setup","setupRequired":"two_step","challenge":"setup-challenge","expiresAt":"z"}""")
        val KEY = ok("""{"otpauthUri":"otpauth://totp/x?secret=K","manualKey":"KEYKEY","expiresAt":"z"}""")
        val CODES = ok("""{"recoveryCodes":["r1","r2"],"token":"T3","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Demo Person","role":"GUARDIAN","schoolName":"River School","schoolId":"river"}}""")
        val TICKET = ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z"}""")
        val REFUSED = status(403, """{"error":"x","code":"school_closed"}""")

        fun row(vararg next: String): Map<String, String> = EVENTS.zip(next.toList()).toMap().also { require(next.size == EVENTS.size) }

        val EVENTS = listOf(
            "chooseSignIn", "backToWelcome", "signIn", "submitCode", "setUpTwoStep(key)", "setUpTwoStep(code)", "codesKept",
            "submitNewPassword", "startAgain", "sessionEnded(401)", "sessionEnded(refusal)", "updateRequired", "signOut",
            "openDemo", "startDemo", "switchDemoRole", "endDemo", "lockNow", "unlocked", "keyGone",
            "unlocked(key still closed)", "keepLock", "account:passwordChanged", "account:refused", "account:401",
            "account:updateRequired", "learnSchool", "resetDemoProgress", "windowClosed", "account:newRecoveryCodes",
            "account:confirmStepUp", "account:close",
        )

        /**
         * Each state's row, in [EVENTS] order: the next screen's name; "=" where the event is refused (the very same
         * screen, its session and flags, with no call to the app graph and nothing sent); "~" where the screen stays but
         * something happens (its details change, the graph is called, or a request goes out). Read from the code Android ran before I3i and checked by hand against it:
         * - no screen guards [chooseSignIn], [backToWelcome], [startAgain], [updateRequired], the demo or [signOut]: the
         *   screens offer them where they belong, and the model follows wherever it is asked;
         * - a sign-in is only taken on SignIn, a lock only on Signed, an unlock and "the key is gone" only on Locked, and a
         *   401 only on Signed (a late or second one ends nothing);
         * - a two-step code, the set-up's key or code, and a new password are taken only on their own screen (I3j,
         *   D-315), and "codes kept" only on RecoveryCodes (I3k, D-317): anywhere else, Signed after a sign-in too, nothing
         *   happens;
         * - a password change in Settings enters the new session (Signed again); its refusal, 401 or "update required"
         *   leaves as the shown session's would; an unlock whose key stayed closed signs in again, as the key gone;
         * - a refusal ends a shown session it matches; a start that opened on its lock knows no account, so the refusal
         *   is only counted (D-208);
         * - Starting holds its reads back here, so a sign-out's wipe on the IO threads has not come back yet.
         */
        val TABLE: Map<String, Map<String, String>> = linkedMapOf(
            // Columns: EVENTS, in order.
            "Starting" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "=", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "=", "=", "=", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "Welcome" to row("SignIn", "=", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "~", "DemoPicker", "Demo", "DemoPicker", "=", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "SignIn" to row("=", "Welcome", "TwoStep", "=", "=", "=", "=", "=", "=", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "TwoStep" to row("SignIn", "Welcome", "=", "Signed", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "ChallengeEnded" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "SetUpTwoStep" to row("SignIn", "Welcome", "=", "=", "~", "RecoveryCodes", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "RecoveryCodes" to row("SignIn", "Welcome", "=", "=", "=", "=", "Signed", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "NewPassword" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "Signed", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "Refused" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "Signed" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "SignIn(again)", "Refused", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "Locked", "~", "=", "~", "~", "~", "Refused", "SignIn(again)", "UpdateRequired", "=", "=", "~", "~", "=", "="),
            "Signed(after sign-in)" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "SignIn(again)", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "~", "Refused", "SignIn(again)", "UpdateRequired", "=", "=", "~", "~", "=", "="),
            "SignIn(again)" to row("SignIn", "Welcome", "TwoStep", "=", "=", "=", "=", "=", "SignIn", "=", "~", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "DemoPicker" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "=", "Demo", "=", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "Demo" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "~", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "Locked" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "UpdateRequired", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "Signed", "SignIn(again)", "SignIn(again)", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
            "UpdateRequired" to row("SignIn", "Welcome", "=", "=", "=", "=", "=", "=", "SignIn", "=", "=", "=", "Welcome", "DemoPicker", "Demo", "DemoPicker", "Welcome", "=", "~", "=", "~", "~", "=", "=", "=", "=", "=", "=", "~", "=", "=", "="),
        )
    }
}

/** D-315: a two-step step sent from anywhere but its own screen is refused, and nothing is sent to the platform. */
class TwoStepStepsOnlyOnTheirScreenTest {
    private fun signedAfterSignIn(): Pair<AppModel, FakeServices> {
        val fake = FakeServices()
        val m = AppModel(fake, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        fake.transport.answer("/auth/native/sign-in", status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}"""))
        fake.transport.answer("/auth/native/second-step",
            ok("""{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Demo Person","role":"GUARDIAN","schoolName":"River School","schoolId":"river"}}"""))
        m.chooseSignIn(); m.signIn("a", "b"); m.submitCode("123456")
        assertEquals(true, m.screen.value is Screen.Signed)
        return m to fake
    }

    private fun refused(step: (AppModel) -> Unit) {
        val (m, fake) = signedAfterSignIn()
        val before = m.screen.value
        val sent = fake.transport.sent.size
        val events = fake.events.toList()
        step(m)
        assertEquals(before, m.screen.value, "the signed-in screen stays")
        assertEquals(sent, fake.transport.sent.size, "nothing is sent")
        assertEquals(events, fake.events, "nothing is saved, wiped or told (D-317)")
    }

    @Test fun aCodeOffTheTwoStepScreen() = refused { it.submitCode("123456") }
    @Test fun aSetUpKeyOffTheSetUpScreen() = refused { it.setUpTwoStep(null) }
    @Test fun aSetUpCodeOffTheSetUpScreen() = refused { it.setUpTwoStep("123456") }
    @Test fun aNewPasswordOffItsScreen() = refused { it.submitNewPassword("long-enough-1") }
    // D-317: "codes kept" on Signed after a sign-in saved the session again and put up an equal new screen.
    @Test fun codesKeptOffTheCodesScreen() = refused { it.codesKept() }

    /**
     * D-317 (review H1): after any sign-in the flow stays signed in, so on main a stray "codes kept" saved the session
     * again and entered Signed from any screen: from Locked it skipped the unlock. Each screen a person can reach after a
     * sign-in stays as it is, with no call to the app graph and nothing sent.
     */
    @Test
    fun codesKeptAfterASignInChangesNoOtherScreen() {
        val screens: Map<String, (AppModel, FakeServices) -> Unit> = linkedMapOf(
            "Locked" to { m, f -> f.lock.sealed = true; f.lock.session = f.stored; m.locking.lockNow() },
            "UpdateRequired" to { m, _ -> m.updateRequired() },
            "DemoPicker" to { m, _ -> m.openDemo() },
            "Demo" to { m, _ -> m.startDemo("river-principal") },
            "Welcome" to { m, _ -> m.backToWelcome() },
            "Refused" to { m, _ -> m.sessionEnded(null, Refusal.SCHOOL_CLOSED, "T2") },
            "SignIn" to { m, _ -> m.chooseSignIn() },
        )
        for ((name, show) in screens) {
            val (m, fake) = signedAfterSignIn()
            show(m, fake)
            val before = m.screen.value
            assertEquals(name, before::class.simpleName, "the step put up $name")
            val events = fake.events.toList()
            val sent = fake.transport.sent.size
            m.codesKept()
            assertEquals(before, m.screen.value, "$name stays")
            assertEquals(events, fake.events, "$name: nothing is saved, wiped or told")
            assertEquals(sent, fake.transport.sent.size, "$name: nothing is sent")
        }
    }

    @Test
    fun aNewPasswordOnTheRecoveryCodesScreenIsNotSent() {
        // The one off-screen step that reached the platform before (round 2): a set-up that ends in a password change
        // shows the codes first; a new password sent there went to the platform and skipped "codes kept".
        val fake = FakeServices()
        val m = AppModel(fake, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        fake.transport.answer("/auth/native/sign-in",
            status(401, """{"error":"x","code":"two_step_setup","setupRequired":"two_step","challenge":"setup-challenge","expiresAt":"z"}"""))
        fake.transport.answer("/two-step/enrol", ok("""{"otpauthUri":"otpauth://totp/x?secret=K","manualKey":"KEYKEY","expiresAt":"z"}"""))
        fake.transport.answer("/two-step/confirm", ok("""{"recoveryCodes":["r1","r2"],"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z"}"""))
        fake.transport.answer("/auth/native/password",
            ok("""{"token":"T3","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Demo Person","role":"GUARDIAN","schoolName":"River School","schoolId":"river"}}"""))
        m.chooseSignIn(); m.signIn("a", "b"); m.setUpTwoStep(null); m.setUpTwoStep("123456")
        val codes = m.screen.value
        assertEquals(true, codes is Screen.RecoveryCodes)
        val sent = fake.transport.sent.size
        m.submitNewPassword("long-enough-1")
        assertEquals(codes, m.screen.value, "the codes stay until they are kept")
        assertEquals(sent, fake.transport.sent.size, "no password goes to the platform")
    }

    @Test
    fun eachStepStillWorksOnItsOwnScreen() {
        val fake = FakeServices()
        val m = AppModel(fake, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        fake.transport.answer("/auth/native/sign-in", status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}"""))
        fake.transport.answer("/auth/native/second-step", status(401, """{"error":"bad code"}"""))
        m.chooseSignIn(); m.signIn("a", "b")
        m.submitCode("000000")
        assertEquals(Screen.TwoStep(4, wrong = true), m.screen.value, "the code is sent and answered on its screen")
    }
}

/**
 * The order in which a session's end saves, clears, wipes and tells (I3i, D-314): pinned call by call, so the move to the
 * shared core changed none of it. The reviewer compares the same sequences with Android's code before I3i.
 */
class AppModelOrderTest {
    private fun signedApp(): Pair<AppModel, FakeServices> {
        val fake = FakeServices(demoSession()).also { it.lock.sealed = true; it.lock.session = it.stored }
        val model = AppModel(fake, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        assertEquals(true, model.screen.value is Screen.Signed)
        fake.screenNow = { model.screen.value::class.simpleName.orEmpty() }
        fake.events.clear()
        fake.screens.clear()
        return model to fake
    }

    @Test
    fun aSignOutWipesThenShowsWelcomeThenTells() {
        val (m, fake) = signedApp()
        m.signOut((m.screen.value as Screen.Signed).session)
        assertEquals(listOf("signOut", "tell:SIGNED_OUT"), fake.events)
        assertEquals(listOf("Signed", "Welcome"), fake.screens, "the wipe while still shown, Welcome before the tell")
        assertEquals(Screen.Welcome, m.screen.value)
    }

    @Test
    fun aFirst401ClearsItsOwnTokenThenTellsOnce() {
        val (m, fake) = signedApp()
        m.sessionEnded(null, token = "T")
        m.sessionEnded(null, token = "T")
        assertEquals(listOf("clear", "tell:ENDED"), fake.events, "only the first ends it; the other windows are told after the clear (D-230)")
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun aRefusalMarksThenDropsTheAccount() {
        val (m, fake) = signedApp()
        m.sessionEnded(null, Refusal.SCHOOL_CLOSED, "T")
        assertEquals(listOf("mark", "drop", "tell:REFUSED"), fake.events)
        assertEquals(listOf("Signed", "Refused", "Refused"), fake.screens, "marked while shown; the screen moves before the drop (D-208)")
        assertEquals(Screen.Refused(Refusal.SCHOOL_CLOSED), m.screen.value)
    }

    @Test
    fun aLockClosesTheKeyAndAnUnlockReadsAgain() {
        val (m, fake) = signedApp()
        m.locking.lockNow()
        assertEquals(listOf("closeLock"), fake.events)
        fake.lock.keyOpen = true
        m.locking.unlocked()
        assertEquals(true, m.screen.value is Screen.Signed)
    }

    @Test
    fun theKeyGoneForgetsTheLockedAccount() {
        val fake = FakeServices(demoSession()).also { it.lock.sealed = true; it.lock.keyOpen = false; it.lock.session = it.stored }
        val m = AppModel(fake, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        fake.events.clear()
        m.locking.keyGone()
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        // The lock's own account goes, then its token's end is told to the other windows (D-230 review H1 (b)).
        assertEquals(listOf("forgetLockedAccount", "tell:ENDED"), fake.events.filter { it.startsWith("forget") || it.startsWith("tell") })
    }
}
