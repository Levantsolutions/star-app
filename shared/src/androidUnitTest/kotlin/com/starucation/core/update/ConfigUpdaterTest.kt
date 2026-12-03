package com.starucation.core.update

import com.starucation.core.runSuspend
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.EdECPoint
import java.security.spec.EdECPublicKeySpec
import java.security.spec.NamedParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** JVM tests with real Ed25519 (JDK 15+). Android uses Tink; iOS uses CryptoKit; both behind [SignatureVerifier]. */
class ConfigUpdaterTest {
    private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val rawPublic = pair.public.encoded.takeLast(32).toByteArray()
    private val keys = PinnedKeys(mapOf("k1" to rawPublic))
    private val jdkVerifier = SignatureVerifier { publicKey, message, signature ->
        // Raw 32-byte key -> JDK key: little-endian y with the x-parity bit in the top bit.
        val bytes = publicKey.copyOf()
        val xOdd = (bytes[31].toInt() and 0x80) != 0
        bytes[31] = (bytes[31].toInt() and 0x7F).toByte()
        val y = java.math.BigInteger(1, bytes.reversedArray())
        val key = KeyFactory.getInstance("Ed25519").generatePublic(EdECPublicKeySpec(NamedParameterSpec.ED25519, EdECPoint(xOdd, y)))
        Signature.getInstance("Ed25519").run { initVerify(key); update(message); verify(signature) }
    }

    private val appConfig = """{"minAppVersion":"1.0.0","contractVersions":["1"],"killSwitches":["fees"],"maintenance":[],"future":{}}"""
    private val strings = """{"en":{"today.title":"Today"},"ar":{"today.title":"اليوم"}}"""
    private val brand = """{"themes":{"classic":{"brand":"#1E3A8A","brandHover":"#172554","brandSoft":"#EEF2FF","onDarkMuted":"#BFDBFE"}}}"""

    private fun envelope(kind: BundleKind, payload: String, version: Long, signer: java.security.PrivateKey = pair.private, keyId: String = "k1", schema: Int = 1): String {
        val bytes = payload.toByteArray()
        val message = SignedEnvelope.signedMessage(kind, schema, version, keyId, bytes)
        val sig = Signature.getInstance("Ed25519").run { initSign(signer); update(message); sign() }
        val b64 = Base64.getEncoder()
        return """{"kind":"${kind.key}","schema":$schema,"version":$version,"keyId":"$keyId","payload":"${b64.encodeToString(bytes)}","signature":"${b64.encodeToString(sig)}"}"""
    }

    private val checker = BundleChecker(keys, jdkVerifier)

    @Test
    fun acceptsAValidBundle() {
        val c = checker.check(BundleKind.APP_CONFIG, envelope(BundleKind.APP_CONFIG, appConfig, 3), currentVersion = 2)
        assertIs<Checked.Accepted>(c)
    }

    @Test
    fun rejectsEveryBadCase() {
        fun reason(raw: String, kind: BundleKind = BundleKind.APP_CONFIG, current: Long? = null) =
            (checker.check(kind, raw, current) as? Checked.Rejected)?.reason
        assertEquals(Rejection.BAD_SIGNATURE, reason(envelope(BundleKind.APP_CONFIG, appConfig, 3, signer = other.private)))
        assertEquals(Rejection.UNKNOWN_KEY, reason(envelope(BundleKind.APP_CONFIG, appConfig, 3, keyId = "k9")))
        assertEquals(Rejection.UNKNOWN_SCHEMA, reason(envelope(BundleKind.APP_CONFIG, appConfig, 3, schema = 2)))
        assertEquals(Rejection.WRONG_KIND, reason(envelope(BundleKind.STRINGS, strings, 3)))
        assertEquals(Rejection.OLDER_VERSION, reason(envelope(BundleKind.APP_CONFIG, appConfig, 3), current = 4))
        assertEquals(Rejection.BAD_PAYLOAD, reason(envelope(BundleKind.APP_CONFIG, """{"minAppVersion":"one"}""", 3)))
        assertEquals(Rejection.MALFORMED, reason("not json"))
        // Payload swapped after signing.
        val good = envelope(BundleKind.APP_CONFIG, appConfig, 3)
        val swapped = good.replace(Base64.getEncoder().encodeToString(appConfig.toByteArray()),
            Base64.getEncoder().encodeToString(appConfig.replace("1.0.0", "9.9.9").toByteArray()))
        assertEquals(Rejection.BAD_SIGNATURE, reason(swapped))
        // A brand theme that fails contrast is refused even when signed.
        val lowContrast = brand.replace("#1E3A8A", "#93C5FD")
        assertEquals(Rejection.BAD_PAYLOAD, reason(envelope(BundleKind.BRAND, lowContrast, 2), BundleKind.BRAND))
        // A strings value cannot smuggle a non-text value.
        assertEquals(Rejection.BAD_PAYLOAD, reason(envelope(BundleKind.STRINGS, """{"en":{"a":{"b":1}}}""", 2), BundleKind.STRINGS))
    }

    @Test
    fun sameVersionIsUnchanged() {
        assertIs<Checked.Unchanged>(checker.check(BundleKind.APP_CONFIG, envelope(BundleKind.APP_CONFIG, appConfig, 3), 3))
    }

    @Test
    fun appliesAllOrNothingAndKeepsLastGood() = runSuspend {
        val store = MemoryStore()
        val fetched = mutableMapOf(
            BundleKind.APP_CONFIG to envelope(BundleKind.APP_CONFIG, appConfig, 1),
            BundleKind.STRINGS to envelope(BundleKind.STRINGS, strings, 1),
            BundleKind.BRAND to envelope(BundleKind.BRAND, brand, 1),
        )
        val updater = ConfigUpdater({ fetched[it] }, checker, store, nowMillis = { 1000 })
        val first = updater.run(metered = false)
        assertEquals(listOf(BundleKind.APP_CONFIG, BundleKind.STRINGS, BundleKind.BRAND), first.applied)
        assertEquals(listOf(BundleKind.DEMO), first.failedToFetch)
        assertEquals(1, store.commits)

        // A tampered strings bundle is discarded; the good config still applies; strings keep version 1.
        fetched[BundleKind.APP_CONFIG] = envelope(BundleKind.APP_CONFIG, appConfig, 2)
        fetched[BundleKind.STRINGS] = envelope(BundleKind.STRINGS, strings, 2, signer = other.private)
        val second = updater.run(metered = false)
        assertEquals(listOf(BundleKind.APP_CONFIG), second.applied)
        assertEquals(Rejection.BAD_SIGNATURE, second.rejected[BundleKind.STRINGS])
        assertEquals(1L, store.current(BundleKind.STRINGS)!!.version)
        assertEquals(2L, store.current(BundleKind.APP_CONFIG)!!.version)
    }

    @Test
    fun meteredSkipsLargeItems() = runSuspend {
        val asked = mutableListOf<BundleKind>()
        val updater = ConfigUpdater({ asked += it; null }, checker, MemoryStore(), nowMillis = { 0 })
        updater.run(metered = true)
        assertEquals(listOf(BundleKind.APP_CONFIG, BundleKind.STRINGS), asked)
    }

    @Test
    fun rollsBackAfterTwoFailedStarts() = runSuspend {
        val store = MemoryStore()
        val updater = ConfigUpdater({ if (it == BundleKind.APP_CONFIG) envelope(it, appConfig, 5) else null }, checker, store, nowMillis = { 0 })
        updater.run(metered = false)
        assertTrue(store.state.awaitingCleanStart)
        assertFalse(updater.onAppStart()) // start 1 crashes before confirming
        assertFalse(updater.onAppStart()) // start 2 crashes too
        assertTrue(updater.onAppStart())  // start 3 rolls back
        assertNull(store.current(BundleKind.APP_CONFIG))
        assertFalse(store.state.awaitingCleanStart)
    }

    @Test
    fun raisedVersionCannotBeReplayed() {
        // An attacker resends a genuine old payload with a higher version: the signature no longer matches.
        val old = envelope(BundleKind.APP_CONFIG, appConfig, 1)
        val replay = old.replace("\"version\":1,", "\"version\":9223372036854775807,")
        assertEquals(Rejection.BAD_SIGNATURE, (checker.check(BundleKind.APP_CONFIG, replay, 5) as Checked.Rejected).reason)
    }

    @Test
    fun weakKeysCannotBePinned() {
        assertTrue(runCatching { PinnedKeys(mapOf("none" to ByteArray(32))) }.isFailure)
        val one = ByteArray(32).also { it[0] = 1 }
        assertTrue(runCatching { PinnedKeys(mapOf("one" to one)) }.isFailure)
        assertTrue(PinnedKeys.isWeakKey(ByteArray(32).also { it[31] = 0x80.toByte() }))
        assertFalse(PinnedKeys.isWeakKey(rawPublic))
    }

    @Test
    fun rolledBackVersionIsNeverReapplied() = runSuspend {
        val store = MemoryStore()
        val updater = ConfigUpdater({ if (it == BundleKind.APP_CONFIG) envelope(it, appConfig, 5) else null }, checker, store, nowMillis = { 0 })
        updater.run(metered = false)
        repeat(3) { updater.onAppStart() }
        assertNull(store.current(BundleKind.APP_CONFIG))
        val again = updater.run(metered = false)
        assertEquals(Rejection.ROLLED_BACK, again.rejected[BundleKind.APP_CONFIG])
        assertNull(store.current(BundleKind.APP_CONFIG))
    }

    @Test
    fun cleanStartClearsTheWatch() = runSuspend {
        val store = MemoryStore()
        val updater = ConfigUpdater({ if (it == BundleKind.APP_CONFIG) envelope(it, appConfig, 5) else null }, checker, store, nowMillis = { 0 })
        updater.run(metered = false)
        assertFalse(updater.onAppStart())
        updater.confirmCleanStart()
        assertFalse(store.state.awaitingCleanStart)
        assertFalse(updater.onAppStart())
        assertEquals(5L, store.current(BundleKind.APP_CONFIG)!!.version)
    }

    @Test
    fun schedule() {
        assertEquals(1_000L, UpdateSchedule.nextNightlyRun(1_000L, 0.0))
        assertEquals(1_000L + 3_600_000L, UpdateSchedule.nextNightlyRun(1_000L, 1.0))
        assertTrue(UpdateSchedule.isStale(null, 0))
        assertFalse(UpdateSchedule.isStale(0, UpdateSchedule.DAY_MILLIS))
        assertTrue(UpdateSchedule.isStale(0, UpdateSchedule.DAY_MILLIS + 1))
    }

    @Test
    fun appConfigIgnoresUnknownModulesAndFields() {
        val c = AppConfig.parse("""{"minAppVersion":"1.2.3","killSwitches":["fees","hoverboards"],"x":1}""")
        assertEquals(AppVersion(1, 2, 3), c.minAppVersion)
        assertEquals(1, c.killSwitches.size)
        assertTrue(AppVersion.parse("1.10.0") > AppVersion.parse("1.9.9"))
    }

    @Test
    fun brandKitThemesPassContrast() {
        // Every theme in design/tokens/star-tokens.json must pass the same check the app applies to bundles.
        val themes = mapOf(
            "#1E3A8A" to "#BFDBFE", "#0C4A6E" to "#E0F2FE", "#5B21B6" to "#EDE9FE", "#334155" to "#E2E8F0",
        )
        for ((brandColour, muted) in themes) {
            assertTrue(contrastRatio(brandColour, "#F8F9FA") >= 4.5, brandColour)
            assertTrue(contrastRatio(brandColour, muted) >= 4.5, "$brandColour / $muted")
        }
        assertTrue(contrastRatio("#0F172A", "#F8F9FA") > 16.9)
    }

    private class MemoryStore : BundleStore {
        private var current = mapOf<BundleKind, StoredBundle>()
        private var previous: Map<BundleKind, StoredBundle>? = null
        var commits = 0
        override fun current(kind: BundleKind) = current[kind]
        override fun commit(bundles: List<StoredBundle>) {
            previous = current; current = current + bundles.associateBy { it.kind }; commits++
        }
        override fun rollback(): List<StoredBundle> {
            val p = previous ?: return emptyList()
            val removed = current.values.filter { p[it.kind] != it }
            current = p; previous = null; return removed
        }
        override var state = UpdaterState()
    }
}
