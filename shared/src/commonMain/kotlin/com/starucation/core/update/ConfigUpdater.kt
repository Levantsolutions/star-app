package com.starucation.core.update

import com.starucation.core.json.JsonShapeException

/** Why a bundle was discarded. The last good bundle stays in use in every case. */
enum class Rejection { MALFORMED, WRONG_KIND, TOO_LARGE, UNKNOWN_KEY, BAD_SIGNATURE, UNKNOWN_SCHEMA, OLDER_VERSION, ROLLED_BACK, BAD_PAYLOAD }

sealed interface Checked {
    data class Accepted(val envelope: SignedEnvelope, val payloadText: String) : Checked
    data class Rejected(val kind: BundleKind, val reason: Rejection) : Checked
    data class Unchanged(val kind: BundleKind) : Checked
}

/**
 * Checks one fetched bundle: shape, kind, size, pinned key, Ed25519 signature,
 * known schema, no downgrade, and a payload that parses under its schema.
 * Order matters: the signature is checked before the payload is parsed, so
 * unsigned data is never interpreted.
 */
class BundleChecker(
    private val keys: PinnedKeys,
    private val verifier: SignatureVerifier,
    private val payloadCheck: (BundleKind, String) -> Unit = ::checkPayload,
) {
    fun check(expected: BundleKind, raw: String, currentVersion: Long?, blockedVersions: Set<Long> = emptySet()): Checked {
        if (raw.length > expected.maxBytes * 2 + 4096) return Checked.Rejected(expected, Rejection.TOO_LARGE)
        val envelope = try { SignedEnvelope.parse(raw) } catch (e: JsonShapeException) {
            return Checked.Rejected(expected, Rejection.MALFORMED)
        }
        if (envelope.kind != expected) return Checked.Rejected(expected, Rejection.WRONG_KIND)
        if (envelope.payload.size > expected.maxBytes) return Checked.Rejected(expected, Rejection.TOO_LARGE)
        val key = keys.key(envelope.keyId) ?: return Checked.Rejected(expected, Rejection.UNKNOWN_KEY)
        val signed = try { verifier.verifyEd25519(key, envelope.signedMessage(), envelope.signature) } catch (e: Exception) { false }
        if (!signed) return Checked.Rejected(expected, Rejection.BAD_SIGNATURE)
        if (envelope.schema !in expected.supportedSchemas) return Checked.Rejected(expected, Rejection.UNKNOWN_SCHEMA)
        if (currentVersion != null) {
            if (envelope.version == currentVersion) return Checked.Unchanged(expected)
            if (envelope.version < currentVersion) return Checked.Rejected(expected, Rejection.OLDER_VERSION)
        }
        if (envelope.version in blockedVersions) return Checked.Rejected(expected, Rejection.ROLLED_BACK)
        val text = try { envelope.payload.decodeToString(throwOnInvalidSequence = true) } catch (e: Exception) {
            return Checked.Rejected(expected, Rejection.BAD_PAYLOAD)
        }
        try { payloadCheck(expected, text) } catch (e: Exception) {
            return Checked.Rejected(expected, Rejection.BAD_PAYLOAD)
        }
        return Checked.Accepted(envelope, text)
    }

    companion object {
        /** Demo payloads are checked by the demo module; it registers itself through [payloadCheck] in the app. */
        fun checkPayload(kind: BundleKind, text: String) {
            when (kind) {
                BundleKind.APP_CONFIG -> AppConfig.parse(text)
                BundleKind.STRINGS -> StringsBundle.parse(text)
                BundleKind.BRAND -> BrandBundle.parse(text)
                BundleKind.DEMO -> com.starucation.core.demo.DemoDataset.parse(text)
            }
        }
    }
}

/** One stored bundle. */
data class StoredBundle(val kind: BundleKind, val version: Long, val schema: Int, val payloadText: String)

/**
 * Persistent bundle storage. Implementations must make [commit] atomic
 * (write to a staging area, then swap in one rename/transaction) and keep the
 * previous set for [rollback].
 */
interface BundleStore {
    fun current(kind: BundleKind): StoredBundle?
    /** Replace the given bundles all at once, keeping the previous set as the rollback point. */
    fun commit(bundles: List<StoredBundle>)
    /**
     * Restore the set that was current before the last commit and return the bundles that
     * were removed, so their versions are never applied again. Empty if there was nothing to undo.
     */
    fun rollback(): List<StoredBundle>
    var state: UpdaterState
}

data class UpdaterState(
    val lastSuccessMillis: Long? = null,
    /** True after a commit until the app has started cleanly once. */
    val awaitingCleanStart: Boolean = false,
    val failedStarts: Int = 0,
    /** Versions removed by a rollback, per bundle kind. They are refused if offered again. */
    val blocked: Map<BundleKind, Set<Long>> = emptyMap(),
    val lastResult: UpdateSummary? = null,
)

/** What the on-demand update tells the person. */
data class UpdateSummary(
    val applied: List<BundleKind>,
    val rejected: Map<BundleKind, Rejection>,
    val failedToFetch: List<BundleKind>,
) {
    val upToDate: Boolean get() = applied.isEmpty() && rejected.isEmpty() && failedToFetch.isEmpty()
}

/** Fetches one bundle's envelope text. Returns null when it could not be fetched (offline, timeout, 404). */
fun interface BundleFetcher {
    suspend fun fetch(kind: BundleKind): String?
}

/**
 * Runs the update (section 9): fetch what the network allows, check each bundle,
 * then apply every accepted bundle at once or none. Rolls back automatically
 * when the app fails to start twice after an update.
 */
class ConfigUpdater(
    private val fetcher: BundleFetcher,
    private val checker: BundleChecker,
    private val store: BundleStore,
    private val nowMillis: () -> Long,
) {
    suspend fun run(metered: Boolean, allowLargeOnMetered: Boolean = false): UpdateSummary {
        val kinds = BundleKind.entries.filter { !metered || it.smallItem || allowLargeOnMetered }
        val accepted = mutableListOf<StoredBundle>()
        val rejected = linkedMapOf<BundleKind, Rejection>()
        val failed = mutableListOf<BundleKind>()

        for (kind in kinds) {
            val raw = fetcher.fetch(kind)
            if (raw == null) { failed += kind; continue }
            val blocked = store.state.blocked[kind].orEmpty()
            when (val result = checker.check(kind, raw, store.current(kind)?.version, blocked)) {
                is Checked.Accepted -> accepted += StoredBundle(kind, result.envelope.version, result.envelope.schema, result.payloadText)
                is Checked.Rejected -> rejected[kind] = result.reason
                is Checked.Unchanged -> Unit
            }
        }

        if (accepted.isNotEmpty()) store.commit(accepted)
        val summary = UpdateSummary(accepted.map { it.kind }, rejected, failed)
        val previous = store.state
        store.state = previous.copy(
            lastSuccessMillis = if (failed.isEmpty() && rejected.isEmpty()) nowMillis() else previous.lastSuccessMillis,
            awaitingCleanStart = previous.awaitingCleanStart || accepted.isNotEmpty(),
            failedStarts = if (accepted.isNotEmpty()) 0 else previous.failedStarts,
            lastResult = summary,
        )
        return summary
    }

    /**
     * Call when the user interface starts (an activity, not a background wake-up),
     * before reading any bundle. If the previous
     * start after an update never reached [confirmCleanStart], count it; at two
     * failed starts, roll back to the last good set.
     * Returns true when a rollback happened.
     */
    fun onAppStart(): Boolean {
        val s = store.state
        if (!s.awaitingCleanStart) return false
        // A start is "in progress" from here until confirmCleanStart(); count it as failed in advance.
        val failures = s.failedStarts + 1
        if (failures > MAX_FAILED_STARTS) {
            val removed = store.rollback()
            val blocked = s.blocked.toMutableMap()
            removed.forEach { blocked[it.kind] = blocked[it.kind].orEmpty() + it.version }
            store.state = s.copy(awaitingCleanStart = false, failedStarts = 0, blocked = blocked)
            return removed.isNotEmpty()
        }
        store.state = s.copy(failedStarts = failures)
        return false
    }

    /** Call once the first frame has been drawn with the new bundles. */
    fun confirmCleanStart() {
        val s = store.state
        if (s.awaitingCleanStart) store.state = s.copy(awaitingCleanStart = false, failedStarts = 0)
    }

    companion object {
        const val MAX_FAILED_STARTS = 2
    }
}

/** When the update runs (section 9.2). Pure arithmetic; the platform schedulers call it. */
object UpdateSchedule {
    const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    const val MAX_JITTER_MILLIS = 60 * 60 * 1000L

    /** Next run: the next local midnight plus a per-device random delay of 0 to 60 minutes. */
    fun nextNightlyRun(nextLocalMidnightMillis: Long, jitterFraction: Double): Long {
        require(jitterFraction in 0.0..1.0)
        return nextLocalMidnightMillis + (MAX_JITTER_MILLIS * jitterFraction).toLong()
    }

    /** Run at launch or foreground when the last success is more than 24 hours old (or never happened). */
    fun isStale(lastSuccessMillis: Long?, nowMillis: Long): Boolean =
        lastSuccessMillis == null || nowMillis - lastSuccessMillis > DAY_MILLIS
}
