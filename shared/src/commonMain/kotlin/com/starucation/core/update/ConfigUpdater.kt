package com.starucation.core.update

import com.starucation.core.demo.DemoDataset

/** Platform crypto. Android: Tink Ed25519Verify. iOS: CryptoKit. Tests: the JDK. */
fun interface SignatureVerifier {
    fun verifyEd25519(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/**
 * Public keys pinned in the build for one environment: the platform's `current` and `next`
 * keys (MOBILE-API-2 decision 16, "Rotation and compromise"). Keys are build configuration,
 * never secrets; small-order keys are refused because any message can be forged under them.
 */
class PinnedKeys(val env: String, private val keys: Map<String, ByteArray>) {
    init {
        require(env.isNotBlank()) { "environment is required" }
        require(keys.size in 1..2) { "pin the current key and at most the next key" }
        require(keys.values.all { it.size == 32 }) { "Ed25519 public keys are 32 bytes" }
        require(keys.values.none(::isWeakKey)) { "weak (small-order) public key" }
    }

    fun key(id: String): ByteArray? = keys[id]

    companion object {
        /** Small-order Ed25519 points (libsodium's blocklist), compared with the sign bit cleared. */
        private val SMALL_ORDER = listOf(
            "0000000000000000000000000000000000000000000000000000000000000000",
            "0100000000000000000000000000000000000000000000000000000000000000",
            "26e8958fc2b227b045c3f489f2ef98f0d5dfac05d3c63339b13802886d53fc05",
            "c7176a703d4dd84fba3c0b760d10670f2a2053fa2c39ccc64ec7fd7792ac037a",
            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
            "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
            "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
        )

        fun isWeakKey(key: ByteArray): Boolean {
            val masked = key.copyOf().also { it[31] = (it[31].toInt() and 0x7F).toByte() }
            return masked.joinToString("") { ((it.toInt() and 0xFF) or 0x100).toString(16).substring(1) } in SMALL_ORDER
        }
    }
}

enum class Rejection { MALFORMED, UNKNOWN_KEY, BAD_SIGNATURE, WRONG_TYPE_OR_ENV, KID_MISMATCH, OLDER, ROLLED_BACK, EXPIRED, BAD_PAYLOAD, DEMO_HASH, DEMO_INVALID }

sealed interface Checked {
    data class Accepted(val config: AppConfig, val payloadText: String) : Checked
    data class Rejected(val reason: Rejection) : Checked
    data object Unchanged : Checked
}

/** The (epoch, seq) the app holds. Ordered: a higher epoch wins; within an epoch, a higher seq. */
data class ConfigVersion(val epoch: Long, val seq: Long) : Comparable<ConfigVersion> {
    override fun compareTo(other: ConfigVersion) = compareValuesBy(this, other, { it.epoch }, { it.seq })
    override fun toString() = "$epoch.$seq"
}

/**
 * Checks a fetched config in the order the design sets: pinned key, signature over the exact
 * payload bytes, then (only on verified bytes) `typ`, `env`, `kid`, the (epoch, seq) order,
 * rolled-back versions, and expiry. Unverified bytes are never parsed as a bundle.
 */
class ConfigChecker(private val keys: PinnedKeys, private val verifier: SignatureVerifier) {
    fun check(raw: String, held: ConfigVersion?, blocked: Set<ConfigVersion>, nowMillis: Long): Checked {
        if (raw.length > MAX_ANSWER_CHARS) return Checked.Rejected(Rejection.MALFORMED)
        val signed = try { SignedConfig.parse(raw) } catch (e: Exception) { return Checked.Rejected(Rejection.MALFORMED) }
        val key = keys.key(signed.kid) ?: return Checked.Rejected(Rejection.UNKNOWN_KEY)
        val ok = try { verifier.verifyEd25519(key, signed.payload, signed.sig) } catch (e: Exception) { false }
        if (!ok) return Checked.Rejected(Rejection.BAD_SIGNATURE)
        val text = try { signed.payload.decodeToString(throwOnInvalidSequence = true) } catch (e: Exception) {
            return Checked.Rejected(Rejection.BAD_PAYLOAD)
        }
        val typ = try { com.starucation.core.json.parseObject(text)["typ"]?.toString()?.trim('"') } catch (e: Exception) { null }
        if (typ != AppConfig.TYP) return Checked.Rejected(Rejection.WRONG_TYPE_OR_ENV)
        val config = try { AppConfig.parse(text) } catch (e: Exception) { return Checked.Rejected(Rejection.BAD_PAYLOAD) }
        if (config.env != keys.env) return Checked.Rejected(Rejection.WRONG_TYPE_OR_ENV)
        if (config.kid != signed.kid) return Checked.Rejected(Rejection.KID_MISMATCH)
        val version = ConfigVersion(config.epoch, config.seq)
        if (held != null) {
            if (version == held) return Checked.Unchanged
            // Once epoch N is accepted, keys of a lower epoch are no longer trusted (a leaked old key cannot freeze the app).
            if (version < held) return Checked.Rejected(Rejection.OLDER)
        }
        if (version in blocked) return Checked.Rejected(Rejection.ROLLED_BACK)
        if (config.expiresAtMillis <= nowMillis) return Checked.Rejected(Rejection.EXPIRED)
        return Checked.Accepted(config, text)
    }

    companion object { const val MAX_ANSWER_CHARS = 512 * 1024 }
}

/** What is stored: the verified bundle text and, when it names one, the verified demo dataset. */
data class StoredConfig(val version: ConfigVersion, val payloadText: String, val demoText: String?)

/**
 * Persistent storage. [commit] must be atomic (write aside, flush, then swap in one rename) and
 * keep the previous set for [rollback].
 */
interface ConfigStore {
    fun current(): StoredConfig?
    fun commit(config: StoredConfig)
    /** Restores the previous set and returns the version it removed, or null if nothing was undone. */
    fun rollback(): ConfigVersion?
    var state: UpdaterState
}

data class UpdaterState(
    val lastSuccessMillis: Long? = null,
    val etag: String? = null,
    val awaitingCleanStart: Boolean = false,
    val failedStarts: Int = 0,
    /** Versions removed by a rollback; refused if offered again. */
    val blocked: Set<ConfigVersion> = emptySet(),
)

sealed interface FetchResult {
    data class Body(val text: String, val etag: String?) : FetchResult
    data object NotModified : FetchResult
    data object Failed : FetchResult
}

/** Network access for the updater. Both calls go to the build's fixed host only. */
interface ConfigFetcher {
    suspend fun fetchConfig(etag: String?): FetchResult
    /** Fetches a same-host path; null when it could not be fetched. */
    suspend fun fetchDemo(path: String): String?
}

enum class UpdateOutcome { UPDATED, UP_TO_DATE, REJECTED, FAILED }

data class UpdateSummary(val outcome: UpdateOutcome, val rejection: Rejection? = null, val demoReset: Boolean = false)

/**
 * Runs the update (section 9; MOBILE-API-2 decision 16 "Sync"): fetch the config, check it,
 * fetch and check the demo dataset it names (skipped on a metered network unless allowed),
 * then apply both at once or neither. Rolls back when the app fails to start twice after an
 * update, and never applies that version again.
 */
class ConfigUpdater(
    private val fetcher: ConfigFetcher,
    private val checker: ConfigChecker,
    private val store: ConfigStore,
    private val sha256Hex: (ByteArray) -> String,
    private val nowMillis: () -> Long,
) {
    suspend fun run(metered: Boolean, allowLargeOnMetered: Boolean = false): UpdateSummary {
        val state = store.state
        val held = store.current()
        val fetched = fetcher.fetchConfig(state.etag.takeIf { held != null })
        val body = when (fetched) {
            FetchResult.Failed -> return UpdateSummary(UpdateOutcome.FAILED)
            FetchResult.NotModified -> { succeed(state.etag); return UpdateSummary(UpdateOutcome.UP_TO_DATE) }
            is FetchResult.Body -> fetched
        }
        val checked = checker.check(body.text, held?.version, state.blocked, nowMillis())
        val accepted = when (checked) {
            is Checked.Rejected -> return UpdateSummary(UpdateOutcome.REJECTED, checked.reason)
            Checked.Unchanged -> { succeed(body.etag); return UpdateSummary(UpdateOutcome.UP_TO_DATE) }
            is Checked.Accepted -> checked
        }

        // Demo dataset: reuse the held one when the reference has not changed.
        val demoRef = accepted.config.demo
        val heldDemoRef = held?.let { runCatching { AppConfig.parse(it.payloadText).demo }.getOrNull() }
        var demoText: String? = held?.demoText.takeIf { demoRef != null && demoRef == heldDemoRef }
        if (demoRef != null && demoText == null && (!metered || allowLargeOnMetered)) {
            val text = fetcher.fetchDemo(demoRef.path) ?: return UpdateSummary(UpdateOutcome.FAILED)
            if (sha256Hex(text.encodeToByteArray()) != demoRef.sha256) return UpdateSummary(UpdateOutcome.REJECTED, Rejection.DEMO_HASH)
            try { DemoDataset.parse(text) } catch (e: Exception) { return UpdateSummary(UpdateOutcome.REJECTED, Rejection.DEMO_INVALID) }
            demoText = text
        }
        val demoReset = demoText != null && held?.demoText != null && demoSchema(demoText) != demoSchema(held.demoText)

        store.commit(StoredConfig(ConfigVersion(accepted.config.epoch, accepted.config.seq), accepted.payloadText, demoText))
        store.state = store.state.copy(lastSuccessMillis = nowMillis(), etag = body.etag, awaitingCleanStart = true, failedStarts = 0)
        return UpdateSummary(UpdateOutcome.UPDATED, demoReset = demoReset)
    }

    private fun succeed(etag: String?) {
        store.state = store.state.copy(lastSuccessMillis = nowMillis(), etag = etag)
    }

    /**
     * Call when the user interface starts (an activity, never a background wake-up), before reading
     * the config. Counts a start in advance; [confirmCleanStart] clears it after the first frame.
     * At the third start without a confirmation, rolls back. Returns true when it rolled back.
     */
    fun onAppStart(): Boolean {
        val s = store.state
        if (!s.awaitingCleanStart) return false
        val failures = s.failedStarts + 1
        if (failures > MAX_FAILED_STARTS) {
            val removed = store.rollback()
            store.state = s.copy(awaitingCleanStart = false, failedStarts = 0, etag = null,
                blocked = if (removed != null) s.blocked + removed else s.blocked)
            return removed != null
        }
        store.state = s.copy(failedStarts = failures)
        return false
    }

    fun confirmCleanStart() {
        val s = store.state
        if (s.awaitingCleanStart) store.state = s.copy(awaitingCleanStart = false, failedStarts = 0)
    }

    private fun demoSchema(text: String): Int? = runCatching {
        com.starucation.core.json.parseObject(text)["schema"]?.toString()?.toIntOrNull()
    }.getOrNull()

    companion object { const val MAX_FAILED_STARTS = 2 }
}

/** When the update runs (section 9.2; MOBILE-API-2 decisions 16 and 17). Pure arithmetic. */
object UpdateSchedule {
    const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    const val MAX_JITTER_MILLIS = 60 * 60 * 1000L
    const val MAX_PUSH_DELAY_MILLIS = 10 * 60 * 1000L

    /**
     * Next run: the next local midnight plus a spread of 0 to 60 minutes drawn from a random
     * install value (never the account or device id), so each device keeps its own minute.
     */
    fun nextNightlyRun(nextLocalMidnightMillis: Long, installFraction: Double): Long {
        require(installFraction in 0.0..1.0)
        return nextLocalMidnightMillis + (MAX_JITTER_MILLIS * installFraction).toLong()
    }

    /** After a "config changed" push the app waits 0 to 10 minutes, from the same install value. */
    fun pushDelay(installFraction: Double): Long = (MAX_PUSH_DELAY_MILLIS * installFraction.coerceIn(0.0, 1.0)).toLong()

    fun isStale(lastSuccessMillis: Long?, nowMillis: Long): Boolean =
        lastSuccessMillis == null || nowMillis - lastSuccessMillis > DAY_MILLIS
}
