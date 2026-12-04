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
    private val keys = PinnedKeys("dev", mapOf("k1" to rawPublic))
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
        assertEquals(setOf(com.starucation.core.capability.Module.FEES), c.config.killSwitches)
        assertEquals("#1E3A8A", c.config.brand["--star-brand-blue"])
    }

    @Test
    fun refusesEveryBadCase() {
        assertEquals(Rejection.BAD_SIGNATURE, reason(signed(bundle(), signer = stranger.private)))
        assertEquals(Rejection.UNKNOWN_KEY, reason(signed(bundle(), kid = "k9")))
        assertEquals(Rejection.WRONG_TYPE_OR_ENV, reason(signed(bundle(env = "production"))))
        assertEquals(Rejection.WRONG_TYPE_OR_ENV, reason(signed(bundle(typ = "starucation.audit"))))
        assertEquals(Rejection.KID_MISMATCH, reason(signed(bundle(kid = "k2"))))
        assertEquals(Rejection.EXPIRED, reason(signed(bundle(expires = "2026-12-03T00:00:00Z"))))
        assertEquals(Rejection.MALFORMED, reason("not json"))
        assertEquals(Rejection.BAD_PAYLOAD, reason(signed(bundle().replace("\"0.1.0\"", "\"one\""))))
        // Raised seq in a payload changed after signing: the signature no longer matches.
        val good = signed(bundle(seq = 1))
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(bundle(seq = 1).toByteArray())
        val forged = Base64.getUrlEncoder().withoutPadding().encodeToString(bundle(seq = 999).toByteArray())
        assertEquals(Rejection.BAD_SIGNATURE, reason(good.replace(payload, forged)))
    }

    @Test
    fun orderingAcrossEpochs() {
        assertEquals(Rejection.OLDER, reason(signed(bundle(epoch = 1, seq = 999)), held = ConfigVersion(2, 1)))
        assertIs<Checked.Accepted>(checker.check(signed(bundle(epoch = 3, seq = 1)), ConfigVersion(2, 50), emptySet(), now))
        assertIs<Checked.Unchanged>(checker.check(signed(bundle(epoch = 2, seq = 5)), ConfigVersion(2, 5), emptySet(), now))
        assertEquals(Rejection.ROLLED_BACK, reason(signed(bundle(epoch = 2, seq = 6)), ConfigVersion(2, 5), setOf(ConfigVersion(2, 6))))
    }

    @Test
    fun weakKeysCannotBePinned() {
        assertTrue(runCatching { PinnedKeys("dev", mapOf("z" to ByteArray(32))) }.isFailure)
        assertTrue(runCatching { PinnedKeys("dev", mapOf("one" to ByteArray(32).also { it[0] = 1 })) }.isFailure)
        assertTrue(PinnedKeys.isWeakKey(ByteArray(32).also { it[31] = 0x80.toByte() }))
        assertFalse(PinnedKeys.isWeakKey(rawPublic))
    }

    private class Fetcher(var config: FetchResult, var demo: String?) : ConfigFetcher {
        val demoPaths = mutableListOf<String>()
        override suspend fun fetchConfig(etag: String?) = config
        override suspend fun fetchDemo(path: String): String? { demoPaths += path; return demo }
    }

    private class Memory : ConfigStore {
        var cur: StoredConfig? = null
        var prev: StoredConfig? = null
        override fun current() = cur
        override fun commit(config: StoredConfig) { prev = cur; cur = config }
        override fun rollback(): ConfigVersion? { val removed = cur?.version ?: return null; cur = prev; prev = null; return removed }
        override var state = UpdaterState()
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
        val u = updater(Fetcher(FetchResult.NotModified, null), store)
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
