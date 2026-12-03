package com.starucation.app.update

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.starucation.app.StarApplication
import com.starucation.core.update.BundleKind
import com.starucation.core.update.BundleStore
import com.starucation.core.update.StoredBundle
import com.starucation.core.update.UpdateSchedule
import com.starucation.core.update.UpdaterState
import java.io.File
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.sync.withLock

/**
 * Bundle storage on disk. A commit writes a new generation folder, then swaps a
 * one-line pointer file with an atomic rename, so a crash mid-update leaves the
 * last good generation in place. The previous generation is kept for rollback.
 * Bundles are public data (no school or personal data), so they are not encrypted.
 */
class FileBundleStore(context: Context) : BundleStore {
    private val root = File(context.filesDir, "bundles").apply { mkdirs() }
    private val pointer = File(root, "current")
    private val previousPointer = File(root, "previous")
    private val stateFile = File(root, "state")

    private fun generation(p: File): File? = p.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { File(root, it) }

    /** A missing or damaged generation reads as "no bundle", so the bundled copy is used instead of crashing. */
    @Synchronized
    override fun current(kind: BundleKind): StoredBundle? = try {
        val gen = generation(pointer)
        val f = gen?.let { File(it, kind.key) }
        if (f == null || !f.exists()) null else {
            val header = File(gen, kind.key + ".meta").readLines()
            StoredBundle(kind, header[0].toLong(), header[1].toInt(), f.readText())
        }
    } catch (e: Exception) { null }

    @Synchronized
    override fun commit(bundles: List<StoredBundle>) {
        val old = generation(pointer)
        val next = File(root, "g" + System.currentTimeMillis()).apply { mkdirs() }
        // Carry forward bundles that did not change.
        old?.listFiles()?.forEach { it.copyTo(File(next, it.name), overwrite = true) }
        for (b in bundles) {
            writeSynced(File(next, b.kind.key), b.payloadText)
            writeSynced(File(next, b.kind.key + ".meta"), "${b.version}\n${b.schema}\n")
        }
        if (old != null) replace(previousPointer, old.name)
        replace(pointer, next.name)
        // Keep only current and previous generations.
        val keep = setOf(next.name, old?.name)
        root.listFiles()?.filter { it.isDirectory && it.name !in keep }?.forEach { it.deleteRecursively() }
    }

    @Synchronized
    override fun rollback(): List<StoredBundle> {
        val prev = generation(previousPointer)
        val cur = generation(pointer) ?: return emptyList()
        val before = BundleKind.entries.mapNotNull { current(it) }
        if (prev == null) pointer.delete() else { replace(pointer, prev.name); previousPointer.delete() }
        val after = BundleKind.entries.mapNotNull { current(it) }.toSet()
        cur.deleteRecursively()
        return before.filter { it !in after }
    }

    /** Line 4 holds blocked versions: `kind:v1,v2;kind:v3`. */
    override var state: UpdaterState
        @Synchronized get() = try {
            val l = stateFile.readLines()
            val blocked = l.getOrNull(3).orEmpty().split(';').filter { ':' in it }.mapNotNull { part ->
                BundleKind.fromKey(part.substringBefore(':'))?.let { k ->
                    k to part.substringAfter(':').split(',').mapNotNull(String::toLongOrNull).toSet()
                }
            }.toMap()
            UpdaterState(l[0].toLongOrNull(), l[1].toBoolean(), l[2].toInt(), blocked)
        } catch (e: Exception) { UpdaterState() }
        @Synchronized set(value) {
            val blocked = value.blocked.entries.joinToString(";") { (k, v) -> k.key + ":" + v.joinToString(",") }
            replace(stateFile, "${value.lastSuccessMillis ?: ""}\n${value.awaitingCleanStart}\n${value.failedStarts}\n$blocked\n")
        }

    private fun writeSynced(target: File, text: String) {
        java.io.FileOutputStream(target).use { out -> out.write(text.toByteArray()); out.fd.sync() }
    }

    /** Write to a temporary file, flush it to disk, then rename over the target in one step. */
    private fun replace(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        writeSynced(tmp, text)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }
}

/** WorkManager job for the nightly update (section 9.2). */
class NightlyUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as StarApplication).graph
        val metered = graph.isMetered()
        UpdateScheduling.lock.withLock { graph.updater.run(metered = metered) }
        return Result.success()
    }
}

object UpdateScheduling {
    private const val NIGHTLY = "star-nightly-update"
    private const val NOW = "star-update-now"
    /** Every run, nightly or on demand, takes this lock so two updates never commit at once. */
    val lock = kotlinx.coroutines.sync.Mutex()

    /** Once every 24 hours, first run after the next local midnight plus a 0-60 minute per-device delay. */
    fun scheduleNightly(context: Context, random: Random = Random.Default) {
        val now = ZonedDateTime.now()
        val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val runAt = UpdateSchedule.nextNightlyRun(nextMidnight, random.nextDouble())
        val delay = Duration.ofMillis(runAt - System.currentTimeMillis())
        val request = PeriodicWorkRequestBuilder<NightlyUpdateWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NIGHTLY, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** At launch, on return to the foreground, and on a "config changed" push, when the last success is stale or urgent. */
    fun runSoon(context: Context) {
        val request = OneTimeWorkRequestBuilder<NightlyUpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }
}

fun Context.isMeteredNetwork(): Boolean =
    (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
