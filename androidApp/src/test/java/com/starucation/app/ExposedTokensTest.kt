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
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-139 (MASVS-GAP-5): an exposed token is kept as a pending sign-out first, then ended, never trusted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ExposedTokensTest {
    private val app = RuntimeEnvironment.getApplication()
    private val dir get() = File(app.noBackupFilesDir, "secure")
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun files(name: String) = dir.listFiles().orEmpty().filter { it.name.startsWith("$name-") }

    private fun wrapped(name: String) = SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }

    /** The tokens a refused store hands over (the only way an ExposedToken is made). */
    private fun exposed(name: String, vararg tokens: String): List<ExposedToken> {
        wrapped(name).write(PendingStore.ENTRY, PendingSignOuts.encode(tokens.toList()))
        val out = mutableListOf<ExposedToken>()
        SecureStore(app, name, ExposedEntry(PendingStore.ENTRY, PendingSignOuts::decode) { out += it; {} }) {
            SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key)
        }.read(PendingStore.ENTRY)
        return out
    }

    private class Calls {
        val sent = mutableListOf<String>()
        val kept = mutableListOf<String>()
        val droppedFromPending = mutableListOf<String>()
    }

    private fun flow(calls: Calls, answer: ApiResult<Unit>?, keeps: Boolean = true) = ExposedTokens(
        endSessions = { token -> calls.sent += token; answer ?: throw IOException("no network") },
        keepPending = { token -> calls.kept += token; keeps },
        dropPending = { token -> calls.droppedFromPending += token },
    )

    private suspend fun ExposedTokens.keepThenEnd(tokens: List<ExposedToken>) = end(keepFirst(tokens))

    @Test
    fun theOutcomeIsEndedOnOkOrA401AndRetryLaterOtherwise() {
        assertEquals(ExposedTokenOutcome.ENDED, exposedTokenOutcome(ApiResult.Ok(Unit)))
        assertEquals(ExposedTokenOutcome.ENDED, exposedTokenOutcome(ApiResult.Failed(ApiError.SignInAgain)))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Offline)))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Server(503))))
        assertEquals(ExposedTokenOutcome.RETRY_LATER, exposedTokenOutcome(ApiResult.Failed(ApiError.Forbidden(null))))
    }

    @Test
    fun anExposedTokenIsKeptFirstThenEndedThenDroppedFromPending() = runBlocking {
        val calls = Calls()
        val f = flow(calls, ApiResult.Ok(Unit))
        val tokens = exposed("t-ended", "tok-a", "tok-b")
        val held = f.keepFirst(tokens)
        assertEquals(listOf("tok-a", "tok-b"), calls.kept, "sealed as pending before any call")
        assertTrue(calls.sent.isEmpty())
        assertTrue(tokens.all { it.take() == null }, "taken from the refusal once")
        assertFalse(held.toString().contains("tok-"), "never printed")
        f.end(held)
        assertEquals(listOf("tok-a", "tok-b"), calls.sent, "the sign-out call, once each")
        assertEquals(listOf("tok-a", "tok-b"), calls.droppedFromPending, "dropped once ended")
        assertTrue(held.all { it.take() == null }, "forgotten after the call")
    }

    @Test
    fun a401CountsAsAlreadyEnded() = runBlocking {
        val calls = Calls()
        flow(calls, ApiResult.Failed(ApiError.SignInAgain)).keepThenEnd(exposed("t-401", "tok-a"))
        assertEquals(listOf("tok-a"), calls.sent)
        assertEquals(listOf("tok-a"), calls.droppedFromPending)
    }

    @Test
    fun offlineOrAnyOtherAnswerLeavesTheKeptTokenPendingForTheRetry() = runBlocking {
        val offline = Calls()
        flow(offline, null).keepThenEnd(exposed("t-offline", "tok-a"))
        assertEquals(listOf("tok-a"), offline.kept, "kept once, before the call")
        assertTrue(offline.droppedFromPending.isEmpty())
        val busy = Calls()
        flow(busy, ApiResult.Failed(ApiError.Server(503))).keepThenEnd(exposed("t-busy", "tok-b"))
        assertEquals(listOf("tok-b"), busy.kept)
        assertTrue(busy.droppedFromPending.isEmpty())
    }

    @Test
    fun aTokenNoStoreCanKeepIsEndedAllTheSameAndSealedAgainOnlyIfThatFails() = runBlocking {
        val ended = Calls()
        flow(ended, ApiResult.Ok(Unit), keeps = false).keepThenEnd(exposed("t-nokeep-ok", "tok-a"))
        assertEquals(listOf("tok-a"), ended.sent)
        assertEquals(listOf("tok-a"), ended.kept, "tried once, first")
        assertTrue(ended.droppedFromPending.isEmpty(), "nothing pending to drop")

        val failed = Calls()
        val tokens = exposed("t-nokeep-offline", "tok-b")
        val held = flow(failed, ApiResult.Failed(ApiError.Offline), keeps = false).keepFirst(tokens)
        flow(failed, ApiResult.Failed(ApiError.Offline), keeps = false).end(held)
        assertEquals(listOf("tok-b", "tok-b"), failed.kept, "tried first, and again after the failed call; then dropped")
        assertNull(held.single().take(), "forgotten all the same")
    }

    @Test
    fun theTokenGoesOnlyToThePendingStoreAndTheSignOutCall() = runBlocking {
        val seenBy = mutableMapOf<String, MutableList<String>>()
        ExposedTokens(
            endSessions = { seenBy.getOrPut("sign-out") { mutableListOf() } += it; ApiResult.Ok(Unit) },
            keepPending = { seenBy.getOrPut("keep") { mutableListOf() } += it; true },
            dropPending = { seenBy.getOrPut("drop") { mutableListOf() } += it },
        ).keepThenEnd(exposed("t-only", "tok-a"))
        assertEquals(mapOf("keep" to listOf("tok-a"), "sign-out" to listOf("tok-a"), "drop" to listOf("tok-a")), seenBy)
    }

    // ---- the order with real stores: kept as pending, then refused, then ended (D-139) ----

    private fun pendingOf(prefix: String, works: (String) -> Boolean = { true }) = PendingStore { slot ->
        SecureStore(app, "$prefix-$slot") {
            if (works(slot)) SecureStore.OpenedKeyset(key, usingKeystore = true) else SecureStore.OpenedKeyset(null, usingKeystore = false)
        }
    }

    @Test
    fun aRefusedSessionStoresTokenIsPendingBeforeItsFilesAreDeletedAndDroppedOnceEnded() = runBlocking {
        val pending = pendingOf("t-order")
        val sent = mutableListOf<String>()
        val f = ExposedTokens({ sent += it; ApiResult.Ok(Unit) }, pending::keep, pending::drop)
        wrapped("t-order-session").write("sessions", """{"token":"tok-s"}""")
        var pendingAtKeep: List<String> = emptyList()
        var filesAtKeep = -1
        var filesAtEnd = -1
        var pendingAtEnd: List<String> = emptyList()
        var end: () -> Unit = {}
        val entry = ExposedEntry("sessions", { listOf("tok-s") }) { tokens ->
            val held = f.keepFirst(tokens)
            pendingAtKeep = pending.tokens(); filesAtKeep = files("t-order-session").size
            end = { filesAtEnd = files("t-order-session").size; pendingAtEnd = pending.tokens(); runBlocking { f.end(held) } }
            ({ end() })
        }
        SecureStore(app, "t-order-session", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) }.read("sessions")
        assertEquals(listOf("tok-s"), pendingAtKeep, "sealed as a pending sign-out first")
        assertEquals(1, filesAtKeep, "while the refused store's entry was still there")
        assertEquals(0, filesAtEnd, "the end runs once the refused store's entries are gone")
        assertEquals(listOf("tok-s"), pendingAtEnd, "still pending until the platform confirms")
        assertEquals(listOf("tok-s"), sent)
        assertTrue(pending.tokens().isEmpty(), "dropped once ended")
    }

    @Test
    fun aStopBeforeTheEndLeavesTheTokenPendingForTheNextStart() {
        val pending = pendingOf("t-stop")
        val f = ExposedTokens({ error("never called: the process stops first") }, pending::keep, pending::drop)
        wrapped("t-stop-session").write("sessions", "{}")
        val entry = ExposedEntry("sessions", { listOf("tok-s") }) { tokens -> f.keepFirst(tokens); {} }
        SecureStore(app, "t-stop-session", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) }.read("sessions")
        assertTrue(files("t-stop-session").isEmpty())
        assertEquals(listOf("tok-s"), pendingOf("t-stop").tokens(), "the next start's retry sends it")
    }

    @Test
    fun aRefusingPendingSlotHandsItsTokensToTheOtherSlotBeforeItsFilesGo() = runBlocking {
        val prefix = "t-slot"
        // The main slot was written under a key that is now found in the clear; the spare slot's key works.
        wrapped("$prefix-${PendingStore.MAIN}").write(PendingStore.ENTRY, PendingSignOuts.encode(listOf("tok-a", "tok-b")))
        lateinit var pending: PendingStore
        lateinit var f: ExposedTokens
        val sent = mutableListOf<String>()
        var spareAtKeep: List<String> = emptyList()
        var mainFilesAtKeep = -1
        pending = PendingStore { slot ->
            val entry = ExposedEntry(PendingStore.ENTRY, PendingSignOuts::decode) { tokens ->
                val held = pending.whileRefusing(slot) { f.keepFirst(tokens) }
                spareAtKeep = PendingSignOuts.decode(wrapped("$prefix-${PendingStore.SPARE}").read(PendingStore.ENTRY))
                mainFilesAtKeep = files("$prefix-${PendingStore.MAIN}").size
                ({ runBlocking { f.end(held) } })
            }
            SecureStore(app, "$prefix-$slot", entry) {
                if (slot == PendingStore.MAIN) SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key)
                else SecureStore.OpenedKeyset(key, usingKeystore = true)
            }
        }
        f = ExposedTokens({ sent += it; ApiResult.Ok(Unit) }, pending::keep, pending::drop)
        pending.tokens()
        assertEquals(listOf("tok-a", "tok-b"), spareAtKeep, "in the spare slot first")
        assertEquals(1, mainFilesAtKeep, "while the refused slot's entry was still there")
        assertTrue(files("$prefix-${PendingStore.MAIN}").isEmpty(), "then the refused slot is emptied")
        assertEquals(listOf("tok-a", "tok-b"), sent, "then ended")
        assertTrue(pending.tokens().isEmpty(), "and dropped")
    }

    // ---- the fresh pending store (D-139) ----

    @Test
    fun aRefusedPendingSlotIsReplacedByTheOtherSlotThatKeepsTheToken() {
        val pending = pendingOf("t-fresh") { it == PendingStore.SPARE }
        val refused = pending.store
        assertTrue(pending.keep("tok-a"), "the first write finds the key in the clear; the other slot keeps it")
        assertTrue(refused.refused)
        assertTrue(pending.store !== refused, "another store")
        assertEquals(listOf("tok-a"), pending.tokens(), "the retry sends it later")
    }

    @Test
    fun aSlotThatRefusedIsMadeAgainWithANewKeyWhenWritten() {
        var opens = 0
        val keystoreWorks = mutableListOf(false, true)
        val pending = PendingStore { slot ->
            opens++
            val works = if (slot == PendingStore.MAIN) keystoreWorks.removeAt(0) else false
            SecureStore(app, "t-again-$slot") {
                if (works) SecureStore.OpenedKeyset(key, usingKeystore = true) else SecureStore.OpenedKeyset(null, usingKeystore = false)
            }
        }
        assertFalse(pending.keep("tok-a"), "both slots refuse: the Keystore fails")
        assertTrue(pending.keep("tok-b"), "the main slot made again, its new key wrapped")
        assertEquals(listOf("tok-b"), pending.tokens())
        assertEquals(3, opens, "two slots, then the main one once more")
    }

    @Test
    fun bothSlotsRefusedKeepNothing() {
        val pending = pendingOf("t-fresh-refused") { false }
        assertFalse(pending.keep("tok-a"), "the Keystore still fails: dropped")
        assertTrue(pending.store.refused)
    }

    @Test
    fun aWorkingPendingStoreKeepsItsOtherSignOutsAndDropsOne() {
        val pending = pendingOf("t-working")
        assertTrue(pending.keep("tok-a"))
        assertTrue(pending.keep("tok-b"))
        assertEquals(listOf("tok-a", "tok-b"), pending.tokens())
        pending.drop("tok-a")
        assertEquals(listOf("tok-b"), pending.tokens())
        pending.drop("tok-b")
        assertTrue(files("t-working-${PendingStore.MAIN}").isEmpty())
    }

    @Test
    fun theGateSettlesOnceEveryCallIsDone() = runBlocking {
        val gate = SignOutGate()
        gate.awaitSettled() // none running
        gate.begin(); gate.begin()
        gate.done()
        assertNull(kotlinx.coroutines.withTimeoutOrNull(50) { gate.awaitSettled() }, "one still running")
        gate.done()
        gate.awaitSettled()
        gate.done() // an extra done never goes below none
        gate.awaitSettled()
    }
}
