package com.starucation.core.update

import com.starucation.core.demo.DemoDataset

/** Platform crypto. Android: Tink Ed25519Verify. iOS: CryptoKit. Tests: the JDK. */
fun interface SignatureVerifier {
    fun verifyEd25519(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/** One pinned key and the epoch it signs. Each epoch has exactly one key. */
class PinnedKey(val epoch: Long, val publicKey: ByteArray)

/**
 * Public keys pinned in the build for one environment: the platform's `current` and `next`
 * keys, each bound to its epoch. A bundle is accepted only when its epoch is the epoch of the
 * key that signed it, so a leaked key can never sign a later epoch, and activating `next` always
 * moves every app past anything the old key signed. Keys are build configuration, never secrets;
 * small-order keys are refused because any message can be forged under them.
 */
class PinnedKeys(val env: String, private val keys: Map<String, PinnedKey>) {
    init {
        require(env.isNotBlank()) { "environment is required" }
        require(keys.size in 1..2) { "pin the current key and at most the next key" }
        require(keys.values.all { it.publicKey.size == 32 }) { "Ed25519 public keys are 32 bytes" }
        require(keys.values.none { isWeakKey(it.publicKey) }) { "weak (small-order) public key" }
        require(keys.values.map { it.epoch }.toSet().size == keys.size) { "one key per epoch" }
    }

    fun key(id: String): PinnedKey? = keys[id]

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

enum class Rejection {
    MALFORMED, UNKNOWN_KEY, BAD_SIGNATURE, WRONG_TYPE_OR_ENV, KID_MISMATCH, EPOCH_KEY_MISMATCH, OLDER, ROLLED_BACK, EXPIRED,
    BAD_PAYLOAD, DEMO_HASH, DEMO_INVALID,
}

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
class ConfigChecker(val keys: PinnedKeys, private val verifier: SignatureVerifier) {
    // One early return per failed check, in the design's order: the verifier fails closed at each step.
    @Suppress("ReturnCount")
    fun check(raw: String, held: ConfigVersion?, blocked: Set<ConfigVersion>, nowMillis: Long): Checked {
        if (raw.length > MAX_ANSWER_CHARS) return Checked.Rejected(Rejection.MALFORMED)
        val signed = try { SignedConfig.parse(raw) } catch (ignored: Exception) { return Checked.Rejected(Rejection.MALFORMED) }
        val key = keys.key(signed.kid) ?: return Checked.Rejected(Rejection.UNKNOWN_KEY)
        val ok = try { verifier.verifyEd25519(key.publicKey, signed.payload, signed.sig) } catch (ignored: Exception) { false }
        if (!ok) return Checked.Rejected(Rejection.BAD_SIGNATURE)
        val text = try { signed.payload.decodeToString(throwOnInvalidSequence = true) } catch (ignored: Exception) {
            return Checked.Rejected(Rejection.BAD_PAYLOAD)
        }
        val typ = try { com.starucation.core.json.parseObject(text)["typ"]?.toString()?.trim('"') } catch (ignored: Exception) { null }
        if (typ != AppConfig.TYP) return Checked.Rejected(Rejection.WRONG_TYPE_OR_ENV)
        val config = try { AppConfig.parse(text) } catch (ignored: Exception) { return Checked.Rejected(Rejection.BAD_PAYLOAD) }
        if (config.env != keys.env) return Checked.Rejected(Rejection.WRONG_TYPE_OR_ENV)
        if (config.kid != signed.kid) return Checked.Rejected(Rejection.KID_MISMATCH)
        // A key signs only its own epoch: a leaked key cannot claim a later one and freeze the app.
        if (config.epoch != key.epoch) return Checked.Rejected(Rejection.EPOCH_KEY_MISMATCH)
        val version = ConfigVersion(config.epoch, config.seq)
        if (version in blocked) return Checked.Rejected(Rejection.ROLLED_BACK)
        if (held != null) {
            if (version == held) return Checked.Unchanged
            if (version < held) return Checked.Rejected(Rejection.OLDER)
        }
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
    val state: UpdaterState
    /** Read-modify-write of the state in one step, so concurrent callers never lose each other's changes. */
    fun updateState(change: (UpdaterState) -> UpdaterState)
}

data class UpdaterState(
    val lastSuccessMillis: Long? = null,
    val etag: String? = null,
    val awaitingCleanStart: Boolean = false,
    val failedStarts: Int = 0,
    /** Versions removed by a rollback; refused if offered again. */
    val blocked: Set<ConfigVersion> = emptySet(),
    /** The highest version ever accepted. Rollback never lowers it, so older signed bundles stay refused. */
    val highest: ConfigVersion? = null,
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
 * Runs the update (section 9): fetch the config, check it,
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
        val held = usable(store.current())
        // A held bundle past its expiry is never up to date: no ETag is sent, so the whole answer comes back and is
        // checked, and the same expired bundle again is not a success (the platform has not re-signed it yet).
        val current = held?.takeIf { !isExpired(it) }
        val fetched = fetcher.fetchConfig(state.etag.takeIf { current != null })
        val body = when (fetched) {
            FetchResult.Failed -> return UpdateSummary(UpdateOutcome.FAILED)
            FetchResult.NotModified -> return current?.let { completeDemo(it, metered, allowLargeOnMetered, state.etag) }
                ?: UpdateSummary(UpdateOutcome.FAILED)
            is FetchResult.Body -> fetched
        }
        val floor = listOfNotNull(held?.version, state.highest).maxOrNull()
        val checked = checker.check(body.text, floor, state.blocked, nowMillis())
        val accepted = when (checked) {
            is Checked.Rejected -> return UpdateSummary(UpdateOutcome.REJECTED, checked.reason)
            Checked.Unchanged -> return when {
                current != null -> completeDemo(current, metered, allowLargeOnMetered, body.etag)
                held != null -> UpdateSummary(UpdateOutcome.REJECTED, Rejection.EXPIRED)
                else -> UpdateSummary(UpdateOutcome.REJECTED, Rejection.OLDER)
            }
            is Checked.Accepted -> checked
        }

        // Demo dataset: reuse the held one when the reference has not changed.
        val demoRef = accepted.config.demo
        val heldDemoRef = held?.let { runCatching { AppConfig.parse(it.payloadText).demo }.getOrNull() }
        var demoText: String? = held?.demoText.takeIf { demoRef != null && demoRef == heldDemoRef }
        if (demoRef != null && demoText == null && (!metered || allowLargeOnMetered)) {
            demoText = when (val d = fetchDemo(demoRef)) {
                is DemoFetch.Ok -> d.text
                is DemoFetch.Bad -> return UpdateSummary(d.outcome, d.rejection)
            }
        }
        val demoReset = demoText != null && held?.demoText != null && demoSchema(demoText) != demoSchema(held.demoText)

        val version = ConfigVersion(accepted.config.epoch, accepted.config.seq)
        store.commit(StoredConfig(version, accepted.payloadText, demoText))
        store.updateState {
            it.copy(lastSuccessMillis = nowMillis(), etag = body.etag, awaitingCleanStart = true, failedStarts = 0,
                highest = listOfNotNull(it.highest, version).maxOrNull())
        }
        return UpdateSummary(UpdateOutcome.UPDATED, demoReset = demoReset)
    }

    /**
     * The stored bundle, if it may still be used: its key is pinned for its epoch, its environment
     * matches, and its version was not rolled back. Otherwise the app uses the copies built into it.
     * A bundle past its expiry stays in use, marked stale ([isExpired]), and the update keeps retrying
     * (MOBILE-API-2, D-114): only a newly fetched bundle must be unexpired. Call this wherever the
     * stored config is read.
     */
    fun usable(stored: StoredConfig?): StoredConfig? {
        stored ?: return null
        val config = runCatching { AppConfig.parse(stored.payloadText) }.getOrNull() ?: return null
        val key = checker.keys.key(config.kid) ?: return null
        if (key.epoch != config.epoch || config.env != checker.keys.env) return null
        if (stored.version in store.state.blocked) return null
        return stored
    }

    /** True when [stored] is past its `expiresAt`: still used, but stale until a newer bundle arrives. */
    fun isExpired(stored: StoredConfig?): Boolean {
        stored ?: return false
        val expiresAt = runCatching { AppConfig.parse(stored.payloadText).expiresAtMillis }.getOrNull() ?: return false
        return expiresAt <= nowMillis()
    }

    /** The held bundle is in use and stale: shown in Settings; a start or foreground retries the update (D-114). */
    fun heldIsStale(): Boolean = isExpired(usable(store.current()))

    private sealed interface DemoFetch {
        data class Ok(val text: String) : DemoFetch
        data class Bad(val outcome: UpdateOutcome, val rejection: Rejection?) : DemoFetch
    }

    private suspend fun fetchDemo(ref: DemoRef): DemoFetch {
        val text = fetcher.fetchDemo(ref.path) ?: return DemoFetch.Bad(UpdateOutcome.FAILED, null)
        if (sha256Hex(text.encodeToByteArray()) != ref.sha256) return DemoFetch.Bad(UpdateOutcome.REJECTED, Rejection.DEMO_HASH)
        if (runCatching { DemoDataset.parse(text) }.isFailure) return DemoFetch.Bad(UpdateOutcome.REJECTED, Rejection.DEMO_INVALID)
        return DemoFetch.Ok(text)
    }

    /** The config is current; fetch its demo file if an earlier metered run skipped it. */
    private suspend fun completeDemo(held: StoredConfig, metered: Boolean, allowLarge: Boolean, etag: String?): UpdateSummary {
        val ref = runCatching { AppConfig.parse(held.payloadText).demo }.getOrNull()
        if (ref != null && held.demoText == null && (!metered || allowLarge)) {
            when (val d = fetchDemo(ref)) {
                is DemoFetch.Ok -> store.commit(held.copy(demoText = d.text))
                is DemoFetch.Bad -> return UpdateSummary(d.outcome, d.rejection)
            }
        }
        store.updateState { it.copy(lastSuccessMillis = nowMillis(), etag = etag) }
        return UpdateSummary(UpdateOutcome.UP_TO_DATE)
    }

    /**
     * Call when the user interface starts (an activity, never a background wake-up), before reading
     * the config. Counts a start in advance; [confirmCleanStart] clears it after the first frame.
     * At the third start without a confirmation, rolls back. Returns true when it rolled back.
     */
    fun onAppStart(): Boolean {
        if (!store.state.awaitingCleanStart) return false
        var rollBack = false
        store.updateState { s ->
            val failures = s.failedStarts + 1
            rollBack = s.awaitingCleanStart && failures > MAX_FAILED_STARTS
            if (rollBack) s else s.copy(failedStarts = failures)
        }
        if (!rollBack) return false
        val removed = store.rollback()
        store.updateState { s ->
            s.copy(awaitingCleanStart = false, failedStarts = 0, etag = null, blocked = if (removed != null) s.blocked + removed else s.blocked)
        }
        return removed != null
    }

    fun confirmCleanStart() {
        store.updateState { s -> if (s.awaitingCleanStart) s.copy(awaitingCleanStart = false, failedStarts = 0) else s }
    }

    private fun demoSchema(text: String): Int? = runCatching {
        com.starucation.core.json.parseObject(text)["schema"]?.toString()?.toIntOrNull()
    }.getOrNull()

    companion object { const val MAX_FAILED_STARTS = 2 }
}

/** When the update runs (section 9.2). Pure arithmetic. */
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

    /** How often an expired bundle is retried at a start or a return to the foreground (D-114). */
    const val EXPIRED_RETRY_MILLIS: Long = 30L * 60 * 1000

    /**
     * True when an expired bundle may be retried now: never tried, tried [EXPIRED_RETRY_MILLIS] or more ago, or the
     * clock moved back since. Keeps a broken re-sign on the platform from causing a full download at every foreground.
     */
    fun expiredRetryDue(lastTryMillis: Long?, nowMillis: Long): Boolean =
        lastTryMillis == null || nowMillis - lastTryMillis !in 0 until EXPIRED_RETRY_MILLIS
}
