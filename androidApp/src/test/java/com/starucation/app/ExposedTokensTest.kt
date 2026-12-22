package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.ExposedEntry
import com.starucation.app.platform.ExposedToken
import com.starucation.app.platform.SecureStore
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.session.PendingSignOuts
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-139 (MASVS-GAP-5): an exposed token is ended, not trusted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExposedTokensTest {
    private val app = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    /** The tokens a refused store hands over (the only way an ExposedToken is made). */
    private fun exposed(name: String, vararg tokens: String): List<ExposedToken> {
        SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
            .write(PendingStore.ENTRY, PendingSignOuts.encode(tokens.toList()))
        val out = mutableListOf<ExposedToken>()
        SecureStore(app, name, ExposedEntry(PendingStore.ENTRY, PendingSignOuts::decode) { out += it }) {
            SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key)
        }.read(PendingStore.ENTRY)
        return out
    }

    private class Calls {
        val sent = mutableListOf<String>()
        val kept = mutableListOf<String>()
    }

    private fun flow(calls: Calls, answer: ApiResult<Unit>?, keeps: Boolean = true) = ExposedTokens(
        endSessions = { token -> calls.sent += token; answer ?: throw IOException("no network") },
        keepForRetry = { token -> calls.kept += token; keeps },
    )

    @Test
    fun theOutcomeIsEndedOnOkOrA401AndRetryLaterOtherwise() {
        assertEquals(ExposedTokenOutcome.ENDED, exposedTokenOutcome(ApiResult.Ok(Unit)))
        assertEquals(ExposedTokenOutcome.ENDED, exposedTokenOutcome(ApiResult.Failed(ApiError.SignInAgain)))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Offline)))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Server(503))))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Forbidden(null))))
    }

    @Test
    fun anExposedTokenIsEndedThenForgotten() = runBlocking {
        val calls = Calls()
        val tokens = exposed("t-ended", "tok-a", "tok-b")
        val f = flow(calls, ApiResult.Ok(Unit))
        f.end(tokens)
        assertEquals(listOf("tok-a", "tok-b"), calls.sent, "the sign-out call, once each")
        assertTrue(calls.kept.isEmpty())
        assertTrue(tokens.all { it.take() == null }, "deleted after the call")
        assertEquals(0, f.dropped)
    }

    @Test
    fun a401CountsAsAlreadyEnded() = runBlocking {
        val calls = Calls()
        flow(calls, ApiResult.Failed(ApiError.SignInAgain)).end(exposed("t-401", "tok-a"))
        assertEquals(listOf("tok-a"), calls.sent)
        assertTrue(calls.kept.isEmpty(), "not kept for a retry")
    }

    @Test
    fun offlineOrAnyOtherAnswerSealsTheTokenAgainForTheRetry() = runBlocking {
        val offline = Calls()
        flow(offline, null).end(exposed("t-offline", "tok-a"))
        assertEquals(listOf("tok-a"), offline.kept)
        val busy = Calls()
        flow(busy, ApiResult.Failed(ApiError.Server(503))).end(exposed("t-busy", "tok-b"))
        assertEquals(listOf("tok-b"), busy.kept)
    }

    @Test
    fun aTokenThatCannotBeKeptIsDroppedAndCounted() = runBlocking {
        val calls = Calls()
        val f = flow(calls, ApiResult.Failed(ApiError.Offline), keeps = false)
        val tokens = exposed("t-drop", "tok-a")
        f.end(tokens)
        assertEquals(listOf("tok-a"), calls.kept, "kept was tried")
        assertEquals(1, f.dropped)
        assertNull(tokens.single().take(), "forgotten all the same")
    }

    @Test
    fun theTokenGoesOnlyToTheSignOutCallWhenItWorks() = runBlocking {
        // Nothing but endSessions and keepForRetry can see a token; on success only the sign-out call did.
        val seenBy = mutableMapOf<String, MutableList<String>>()
        ExposedTokens(
            endSessions = { seenBy.getOrPut("sign-out") { mutableListOf() } += it; ApiResult.Ok(Unit) },
            keepForRetry = { seenBy.getOrPut("keep") { mutableListOf() } += it; true },
        ).end(exposed("t-only", "tok-a"))
        assertEquals(mapOf("sign-out" to mutableListOf("tok-a")), seenBy)
    }

    // ---- the fresh pending store (D-139) ----

    private var opens = 0

    @Test
    fun aRefusedPendingStoreIsReplacedByAFreshOneThatKeepsTheToken() {
        opens = 0
        val keystoreWorks = mutableListOf(false, true)
        val pending = PendingStore {
            val works = keystoreWorks.removeAt(0)
            opens++
            SecureStore(app, "t-fresh-$opens") {
                if (works) SecureStore.OpenedKeyset(key, usingKeystore = true) else SecureStore.OpenedKeyset(null, usingKeystore = false)
            }
        }
        val refused = pending.store
        assertTrue(pending.keep("tok-a"), "the first write finds the key in the clear; a fresh store keeps it")
        assertTrue(refused.refused)
        assertTrue(pending.store !== refused, "a fresh store")
        assertEquals(listOf("tok-a"), PendingSignOuts.decode(pending.store.read(PendingStore.ENTRY)), "the retry sends it later")
    }

    @Test
    fun aFreshStoreThatIsRefusedTooKeepsNothing() {
        opens = 0
        val pending = PendingStore { opens++; SecureStore(app, "t-fresh-refused-$opens") { SecureStore.OpenedKeyset(null, usingKeystore = false) } }
        assertFalse(pending.keep("tok-a"), "the Keystore still fails: dropped")
        assertTrue(pending.store.refused)
        assertEquals(2, opens)
    }

    @Test
    fun aWorkingPendingStoreKeepsItsOtherSignOuts() {
        val pending = PendingStore { SecureStore(app, "t-working") { SecureStore.OpenedKeyset(key, usingKeystore = true) }.also { it.clear() } }
        assertTrue(pending.keep("tok-a"))
        assertTrue(pending.keep("tok-b"))
        assertEquals(listOf("tok-a", "tok-b"), PendingSignOuts.decode(pending.store.read(PendingStore.ENTRY)))
    }
}
