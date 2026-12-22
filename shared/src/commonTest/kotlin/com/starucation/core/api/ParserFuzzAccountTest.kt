package com.starucation.core.api

import com.starucation.core.capability.capabilities
import kotlin.test.Test

/** Robustness of the sign-in, account, notification and capability answers (F2). Bodies from MobileApiTest and AccountSecurityTest. */
class ParserFuzzAccountTest {
    private val user = """{"id":"u","name":"N","role":"TEACHER","schoolName":"S"}"""
    private val session = """"token":"T2","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}"""

    private val me = """{"user":{"id":"u1","name":"Alex Example","role":"GUARDIAN","schoolName":"Sample"},"expiresAt":"2026-12-03T20:00:00Z","extra":1}"""
    private val signedIn = """{"token":"T","expiresAt":"2026-12-03T20:00:00Z","user":$user,"recoveryCodesLeft":2}"""
    private val passwordChange = """{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z","recoveryCodesLeft":2}"""
    private val notifications = """{"items":[{"id":"n1","type":"fee.due","body":"T","link":null,"readAt":null,"createdAt":"2026-12-03T10:00:00Z",
        "route":{"screen":"form","id":"f_1-2"}}],"unread":4,"next":"n1"}"""
    private val marked = """{"ok":true,"marked":2,"unread":3}"""

    private val stepUp = """{"ok":true,"method":"recovery","until":"2026-12-03T20:05:00Z"}"""
    private val enrol = """{"otpauthUri":"otpauth://totp/x?secret=SECRETKEY","manualKey":"SECRETKEY","expiresAt":"z"}"""
    private val confirmed = """{"recoveryCodes":["a1","b2"],$session}"""
    private val confirmedTicket = """{"recoveryCodes":["a1"],"passwordChangeRequired":true,"changeTicket":"ticket-1","expiresAt":"z"}"""
    private val newSession = "{$session}"
    private val recoveryCodes = """{"recoveryCodes":["r1","r2"]}"""

    private val capabilities = """{"contract":{"version":1,"steps":["1.7"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"STAFF",
        "features":{"account.password":{"read":true,"write":true}},"stepUp":{"proofs":["code"],"windowSeconds":300},
        "uploads":{"maxBytes":1,"maxFiles":1,"types":[]},"school":{"name":"S","timeZone":"Asia/Qatar","locale":"en","currency":"QAR"}}"""

    // ---- MobileApi -----------------------------------------------------------------------------

    @Test fun secondStepSignedIn() = fuzz("native/second-step", signedIn) { answered(it.secondStep("c", "123456")) }

    @Test fun secondStepPasswordChange() =
        fuzz("native/second-step (password change)", passwordChange) { answered(it.secondStep("c", "123456", accept = true)) }

    @Test fun me() = fuzz("me", me) { it.me("tok") }

    @Test fun notifications() = fuzz("notifications", notifications) { it.notifications("tok") }

    @Test fun markRead() = fuzz("notifications/read (ids)", marked) { it.markRead("tok", listOf("n1")) }

    @Test fun markAllRead() = fuzz("notifications/read (all)", marked) { it.markAllRead("tok") }

    @Test fun capabilities() = fuzz("capabilities", capabilities) { it.capabilities("tok") }

    // ---- AccountSecurityApi --------------------------------------------------------------------

    @Test fun stepUp() = fuzz("step-up", stepUp) { answered(AccountSecurityApi(it).stepUp("tok", "123456")) }

    @Test fun enrol() = fuzz("two-step/enrol", enrol) { answered(AccountSecurityApi(it).enrol("c")) }

    @Test fun confirm() = fuzz("two-step/confirm", confirmed) { answered(AccountSecurityApi(it).confirm("c", "123456")) }

    @Test fun confirmPasswordChange() =
        fuzz("two-step/confirm (password change)", confirmedTicket) { answered(AccountSecurityApi(it).confirm("c", "123456")) }

    @Test fun changeTemporaryPassword() =
        fuzz("native/password", newSession) { answered(AccountSecurityApi(it).changeTemporaryPassword("ticket", "new-password-1")) }

    @Test fun changePassword() =
        fuzz("account/password", newSession) { answered(AccountSecurityApi(it).changePassword("tok", "old", "new-password-1")) }

    @Test fun newRecoveryCodes() =
        fuzz("account/recovery-codes", recoveryCodes) { answered(AccountSecurityApi(it).newRecoveryCodes("tok", "123456")) }
}
