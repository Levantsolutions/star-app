package com.starucation.core.update

import com.starucation.core.runSuspend
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.EdECPoint
import java.security.spec.EdECPublicKeySpec
import java.security.spec.NamedParameterSpec
import java.security.KeyFactory
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real Ed25519 from the JDK. Android uses Tink and iOS CryptoKit, both behind [SignatureVerifier]. */
class ConfigUpdaterTest {
    private val current = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val stranger = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val rawPublic = current.public.encoded.takeLast(32).toByteArray()
    private val next = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val keys = PinnedKeys("dev", mapOf("k1" to PinnedKey(1, rawPublic), "k2" to PinnedKey(2, next.public.encoded.takeLast(32).toByteArray())))
    private val now = isoInstantMillis("2026-12-04T00:00:00Z")

    private val jdk = SignatureVerifier { publicKey, message, signature ->
        val bytes = publicKey.copyOf()
        val xOdd = (bytes[31].toInt() and 0x80) != 0
        bytes[31] = (bytes[31].toInt() and 0x7F).toByte()
        val key = KeyFactory.getInstance("Ed25519")
            .generatePublic(EdECPublicKeySpec(NamedParameterSpec.ED25519, EdECPoint(xOdd, java.math.BigInteger(1, bytes.reversedArray()))))
        Signature.getInstance("Ed25519").run { initVerify(key); update(message); verify(signature) }
    }
    private val checker = ConfigChecker(keys, jdk)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val demoText: String = listOf("demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText()

    private fun bundle(
        epoch: Long = 1, seq: Long = 1, env: String = "dev", kid: String = "k1", typ: String = AppConfig.TYP,
        expires: String = "2026-12-30T00:00:00Z", demo: Boolean = false, kill: String = "",
    ) = """{"v":1,"typ":"$typ","env":"$env","kid":"$kid","epoch":$epoch,"seq":$seq,"issuedAt":"2026-12-01T00:00:00Z","expiresAt":"$expires",""" +
        """"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"contractVersion":"1","strings":{"en":{"today.title":"Today"},"ar":{"today.title":"اليوم"}},""" +
        """"brand":{"--star-brand-blue":"#1E3A8A"},"notices":[],"kill":{$kill}""" +
        (if (demo) ""","demo":{"version":"1","sha256":"${sha(demoText.toByteArray())}","path":"/api/public/app-config/demo"}""" else "") + "}"

    private fun signed(payload: String, signer: java.security.PrivateKey = current.private, kid: String = "k1"): String {
        val bytes = payload.toByteArray()
        val sig = Signature.getInstance("Ed25519").run { initSign(signer); update(bytes); sign() }
        val b64 = Base64.getUrlEncoder().withoutPadding()
        return """{"payload":"${b64.encodeToString(bytes)}","sig":"${b64.encodeToString(sig)}","kid":"$kid"}"""
    }

    private fun reason(raw: String, held: ConfigVersion? = null, blocked: Set<ConfigVersion> = emptySet()) =
        (checker.check(raw, held, blocked, now) as? Checked.Rejected)?.reason

    @Test
    fun acceptsAValidBundle() {
        val c = assertIs<Checked.Accepted>(checker.check(signed(bundle(kill = "\"fees\":false")), null, emptySet(), now))
        assertEquals(com.starucation.core.capability.KillSwitches(setOf("fees")), c.config.killSwitches)
        assertEquals("#1E3A8A", c.config.brand["--star-brand-blue"])
    }

    @Test
    fun refusesEveryBadCase() {
        assertEquals(Rejection.BAD_SIGNATURE, reason(signed(bundle(), signer = stranger.private)))
        assertEquals(Rejection.UNKNOWN_KEY, reason(signed(bundle(), kid = "k9")))
        assertEquals(Rejection.WRONG_TYPE_OR_ENV, reason(signed(bundle(env = "production"))))
        assertEquals(Rejection.WRONG_TYPE_OR_ENV, reason(signed(bundle(typ = "starucation.audit"))))
        assertEquals(Rejection.KID_MISMATCH, reason(signed(bundle(kid = "k2"))))
        // A key signs only its own epoch: k1 (epoch 1) cannot sign epoch 2.
        assertEquals(Rejection.EPOCH_KEY_MISMATCH, reason(signed(bundle(epoch = 2))))
        assertEquals(Rejection.EXPIRED, reason(signed(bundle(expires = "2026-12-03T00:00:00Z"))))
        assertEquals(Rejection.MALFORMED, reason("not json"))
        assertEquals(Rejection.BAD_PAYLOAD, reason(signed(bundle().replace("\"0.1.0\"", "\"one\""))))
        // Raised seq in a payload changed after signing: the signature no longer matches.
        val good = signed(bundle(seq = 1))
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(bundle(seq = 1).toByteArray())
        val forged = Base64.getUrlEncoder().withoutPadding().encodeToString(bundle(seq = 999).toByteArray())
        assertEquals(Rejection.BAD_SIGNATURE, reason(good.replace(payload, forged)))
    }

    private fun signedNext(epoch: Long, seq: Long) = signed(bundle(epoch = epoch, seq = seq, kid = "k2"), signer = next.private, kid = "k2")

    @Test
    fun orderingAcrossEpochs() {
        assertEquals(Rejection.OLDER, reason(signed(bundle(epoch = 1, seq = 999)), held = ConfigVersion(2, 1)))
        assertIs<Checked.Accepted>(checker.check(signedNext(2, 1), ConfigVersion(1, 50), emptySet(), now))
        assertIs<Checked.Unchanged>(checker.check(signedNext(2, 5), ConfigVersion(2, 5), emptySet(), now))
        assertEquals(Rejection.ROLLED_BACK, reason(signedNext(2, 6), ConfigVersion(2, 5), setOf(ConfigVersion(2, 6))))
    }

    @Test
    fun leakedOldKeyCannotFreezeTheApp() = runSuspend {
        // The attacker signs the highest possible seq with k1; the platform then activates k2 (epoch 2).
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(epoch = 1, seq = Long.MAX_VALUE)), null), null)
        val u = updater(f, store)
        assertEquals(UpdateOutcome.UPDATED, u.run(metered = false).outcome)
        f.config = FetchResult.Body(signedNext(2, 1), null)
        assertEquals(UpdateOutcome.UPDATED, u.run(metered = false).outcome)
        assertEquals(ConfigVersion(2, 1), store.cur!!.version)
        // And k1 can no longer sign anything newer: epoch 2 is k2's alone.
        f.config = FetchResult.Body(signed(bundle(epoch = 2, seq = 99)), null)
        assertEquals(Rejection.EPOCH_KEY_MISMATCH, u.run(metered = false).rejection)
    }

    @Test
    fun unpinnedStoredBundleIsNotUsedButAnExpiredOneStaysInUseMarkedStale() {
        val store = Memory()
        val u = updater(Fetcher(FetchResult.Failed, null), store)
        val expired = StoredConfig(ConfigVersion(1, 1), bundle(expires = "2026-12-03T00:00:00Z"), null)
        assertIs<StoredConfig>(u.usable(expired))
        assertTrue(u.isExpired(expired))
        val unpinned = StoredConfig(ConfigVersion(1, 1), bundle(kid = "old"), null)
        assertNull(u.usable(unpinned))
        assertIs<StoredConfig>(u.usable(StoredConfig(ConfigVersion(1, 1), bundle(), null)))
        assertFalse(u.isExpired(StoredConfig(ConfigVersion(1, 1), bundle(), null)))
        assertFalse(u.isExpired(null))
        assertFalse(u.heldIsStale(), "nothing held")
    }

    @Test
    fun anExpiredHeldBundleStaysInUseAndTheUpdateKeepsRetrying() = runSuspend {
        val store = Memory()
        var clock = now
        val f = Fetcher(FetchResult.Body(signed(bundle(seq = 5, expires = "2026-12-05T00:00:00Z", kill = "\"fees\":false")), "\"e5\""), null)
        val u = ConfigUpdater(f, checker, store, ::sha, nowMillis = { clock })
        assertEquals(UpdateOutcome.UPDATED, u.run(metered = false).outcome)
        val firstSuccess = store.state.lastSuccessMillis
        // A day later the bundle has expired and the platform has not re-signed it.
        clock = isoInstantMillis("2026-12-06T00:00:00Z")
        assertTrue(u.heldIsStale())
        assertEquals(ConfigVersion(1, 5), u.usable(store.current())!!.version, "the expired bundle stays in use")
        // The same expired bundle again is not a success, and no ETag is sent for it.
        f.etags.clear()
        assertEquals(Rejection.EXPIRED, u.run(metered = false).rejection)
        assertEquals(listOf<String?>(null), f.etags)
        assertEquals(firstSuccess, store.state.lastSuccessMillis)
        // A 304 cannot make it current either.
        f.config = FetchResult.NotModified
        assertEquals(UpdateOutcome.FAILED, u.run(metered = false).outcome)
        // A newer bundle that is itself expired is refused; the held one stays.
        f.config = FetchResult.Body(signed(bundle(seq = 6, expires = "2026-12-05T12:00:00Z")), null)
        assertEquals(Rejection.EXPIRED, u.run(metered = false).rejection)
        assertEquals(ConfigVersion(1, 5), store.cur!!.version)
        // An older signed bundle is still refused: the expired bundle keeps the floor.
        f.config = FetchResult.Body(signed(bundle(seq = 4, expires = "2026-12-30T00:00:00Z")), null)
        assertEquals(Rejection.OLDER, u.run(metered = false).rejection)
        // The re-signed bundle (same data, new seq) ends the stale state.
        f.config = FetchResult.Body(signed(bundle(seq = 7, expires = "2027-01-05T00:00:00Z")), "\"e7\"")
        assertEquals(UpdateOutcome.UPDATED, u.run(metered = false).outcome)
        assertFalse(u.heldIsStale())
        assertEquals(clock, store.state.lastSuccessMillis)
    }

    @Test
    fun aRollbackOntoAnExpiredBundleKeepsItInUseMarkedStale() = runSuspend {
        val store = Memory()
        var clock = now
        val f = Fetcher(FetchResult.Body(signed(bundle(seq = 3, expires = "2026-12-05T00:00:00Z")), null), null)
        val u = ConfigUpdater(f, checker, store, ::sha, nowMillis = { clock })
        u.run(metered = false)
        f.config = FetchResult.Body(signed(bundle(seq = 4, expires = "2027-01-05T00:00:00Z")), null)
        u.run(metered = false)
        clock = isoInstantMillis("2026-12-06T00:00:00Z")
        repeat(3) { u.onAppStart() }
        assertEquals(ConfigVersion(1, 3), u.usable(store.current())!!.version)
        assertTrue(u.heldIsStale())
    }

    @Test
    fun anUnreadableBundleIsNeverCalledExpired() {
        val u = updater(Fetcher(FetchResult.Failed, null), Memory())
        assertFalse(u.isExpired(StoredConfig(ConfigVersion(1, 1), "not json", null)))
        assertFalse(u.isExpired(null))
        assertFalse(u.heldIsStale())
    }

    @Test
    fun rollbackNeverLowersTheFloor() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(seq = 3)), null), null)
        val u = updater(f, store)
        u.run(metered = false)
        f.config = FetchResult.Body(signed(bundle(seq = 4)), null)
        u.run(metered = false)
        repeat(3) { u.onAppStart() }
        assertEquals(ConfigVersion(1, 3), store.cur!!.version)
        f.config = FetchResult.Body(signed(bundle(seq = 2)), null)
        assertEquals(Rejection.OLDER, u.run(metered = false).rejection)
    }

    @Test
    fun demoSkippedOnMeteredIsFetchedLater() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(demo = true)), "\"e\""), demoText)
        val u = updater(f, store)
        u.run(metered = true)
        assertNull(store.cur!!.demoText)
        f.config = FetchResult.NotModified
        assertEquals(UpdateOutcome.UP_TO_DATE, u.run(metered = false).outcome)
        assertEquals(demoText, store.cur!!.demoText)
    }

    @Test
    fun weakKeysCannotBePinned() {
        assertTrue(runCatching { PinnedKeys("dev", mapOf("z" to PinnedKey(1, ByteArray(32)))) }.isFailure)
        assertTrue(runCatching { PinnedKeys("dev", mapOf("one" to PinnedKey(1, ByteArray(32).also { it[0] = 1 }))) }.isFailure)
        assertTrue(runCatching { PinnedKeys("", mapOf("k" to PinnedKey(1, rawPublic))) }.isFailure)
        assertTrue(PinnedKeys.isWeakKey(ByteArray(32).also { it[31] = 0x80.toByte() }))
        assertFalse(PinnedKeys.isWeakKey(rawPublic))
    }

    private class Fetcher(var config: FetchResult, var demo: String?) : ConfigFetcher {
        val demoPaths = mutableListOf<String>()
        val etags = mutableListOf<String?>()
        override suspend fun fetchConfig(etag: String?): FetchResult { etags += etag; return config }
        override suspend fun fetchDemo(path: String): String? { demoPaths += path; return demo }
    }

    private class Memory : ConfigStore {
        var cur: StoredConfig? = null
        var prev: StoredConfig? = null
        override fun current() = cur
        override fun commit(config: StoredConfig) { prev = cur; cur = config }
        override fun rollback(): ConfigVersion? { val removed = cur?.version ?: return null; cur = prev; prev = null; return removed }
        override var state = UpdaterState()
        override fun updateState(change: (UpdaterState) -> UpdaterState) { state = change(state) }
    }

    private fun updater(f: Fetcher, store: Memory) = ConfigUpdater(f, checker, store, ::sha, nowMillis = { now })

    @Test
    fun appliesConfigAndVerifiedDemoTogether() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(demo = true)), "\"e1\""), demoText)
        assertEquals(UpdateOutcome.UPDATED, updater(f, store).run(metered = false).outcome)
        assertEquals(demoText, store.cur!!.demoText)
        assertEquals("\"e1\"", store.state.etag)
        assertEquals(listOf("/api/public/app-config/demo"), f.demoPaths)
    }

    @Test
    fun demoWithWrongHashIsRefusedAndNothingApplies() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(demo = true)), null), demoText + " ")
        assertEquals(Rejection.DEMO_HASH, updater(f, store).run(metered = false).rejection)
        assertNull(store.cur)
    }

    @Test
    fun meteredSkipsTheDemoDownload() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(demo = true)), null), demoText)
        assertEquals(UpdateOutcome.UPDATED, updater(f, store).run(metered = true).outcome)
        assertTrue(f.demoPaths.isEmpty())
        assertNull(store.cur!!.demoText)
    }

    @Test
    fun notModifiedCountsAsSuccess() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.NotModified, null)
        val u = updater(f, store)
        assertEquals(UpdateOutcome.FAILED, u.run(metered = false).outcome, "304 with nothing stored is not success")
        f.config = FetchResult.Body(signed(bundle()), "\"e\"")
        u.run(metered = false)
        f.config = FetchResult.NotModified
        assertEquals(UpdateOutcome.UP_TO_DATE, u.run(metered = false).outcome)
        assertEquals(now, store.state.lastSuccessMillis)
    }

    @Test
    fun rollsBackAfterTwoFailedStartsAndNeverReapplies() = runSuspend {
        val store = Memory()
        val f = Fetcher(FetchResult.Body(signed(bundle(epoch = 1, seq = 4)), null), null)
        val u = updater(f, store)
        u.run(metered = false)
        assertFalse(u.onAppStart())
        assertFalse(u.onAppStart())
        assertTrue(u.onAppStart())
        assertNull(store.cur)
        assertEquals(Rejection.ROLLED_BACK, u.run(metered = false).rejection)
        assertNull(store.cur)
    }

    @Test
    fun cleanStartKeepsTheUpdate() = runSuspend {
        val store = Memory()
        val u = updater(Fetcher(FetchResult.Body(signed(bundle()), null), null), store)
        u.run(metered = false)
        u.onAppStart(); u.confirmCleanStart()
        assertFalse(u.onAppStart())
        assertEquals(ConfigVersion(1, 1), store.cur!!.version)
    }

    @Test
    fun schedule() {
        assertEquals(1_000L + 1_800_000L, UpdateSchedule.nextNightlyRun(1_000L, 0.5))
        assertEquals(600_000L, UpdateSchedule.pushDelay(1.0))
        assertTrue(UpdateSchedule.isStale(null, 0))
        assertFalse(UpdateSchedule.isStale(0, UpdateSchedule.DAY_MILLIS))
    }

    @Test
    fun isoInstants() {
        assertEquals(0L, isoInstantMillis("1970-01-01T00:00:00Z"))
        assertEquals(86_400_123L, isoInstantMillis("1970-01-02T00:00:00.123Z"))
        assertTrue(runCatching { isoInstantMillis("2026-12-04T00:00:00+01:00") }.isFailure)
    }
}
