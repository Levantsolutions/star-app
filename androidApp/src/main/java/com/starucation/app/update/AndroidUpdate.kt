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
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdateSchedule
import com.starucation.core.update.UpdaterState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Config storage on disk. A commit writes a new generation folder (files flushed to disk), then
 * swaps a one-line pointer with an atomic rename, so a crash mid-update leaves the last good
 * generation in place. The previous generation is kept for rollback. A missing or damaged
 * generation reads as "none", so the bundled copies are used instead of crashing. The config
 * and demo data are public (no school or personal data), so they are not encrypted.
 */
class FileConfigStore(context: Context) : ConfigStore {
    private val root = File(context.filesDir, "config").apply { mkdirs() }
    private val pointer = File(root, "current")
    private val previousPointer = File(root, "previous")
    private val stateFile = File(root, "state")

    private fun generation(p: File): File? = p.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { File(root, it) }

    // What the files hold, kept in memory after the first read: the screens ask for it on every change, and only
    // this store writes the files (PERF-5). Commit, rollback and a state change replace what is kept.
    private var currentRead = false
    private var currentKept: StoredConfig? = null
    private var stateKept: UpdaterState? = null

    @Synchronized
    override fun current(): StoredConfig? {
        if (!currentRead) { currentKept = read(generation(pointer)); currentRead = true }
        return currentKept
    }

    private fun read(gen: File?): StoredConfig? = try {
        if (gen == null) null else {
            val meta = File(gen, "meta").readLines()
            val demo = File(gen, "demo.json").takeIf { it.exists() }?.readText()
            StoredConfig(ConfigVersion(meta[0].toLong(), meta[1].toLong()), File(gen, "config.json").readText(), demo)
        }
    } catch (ignored: Exception) { null }

    @Synchronized
    override fun commit(config: StoredConfig) {
        val old = generation(pointer)
        val next = File(root, "g" + System.currentTimeMillis()).apply { mkdirs() }
        writeSynced(File(next, "config.json"), config.payloadText)
        config.demoText?.let { writeSynced(File(next, "demo.json"), it) }
        writeSynced(File(next, "meta"), "${config.version.epoch}\n${config.version.seq}\n")
        if (old != null) replace(previousPointer, old.name)
        replace(pointer, next.name)
        val keep = setOf(next.name, old?.name)
        root.listFiles()?.filter { it.isDirectory && it.name !in keep }?.forEach { it.deleteRecursively() }
        currentRead = false
    }

    @Synchronized
    override fun rollback(): ConfigVersion? {
        val cur = generation(pointer) ?: return null
        val removed = read(cur)?.version
        val prev = generation(previousPointer)
        if (prev == null) pointer.delete() else { replace(pointer, prev.name); previousPointer.delete() }
        cur.deleteRecursively()
        currentRead = false
        return removed
    }

    /** Lines: last success, etag, awaiting clean start, failed starts, blocked versions (`epoch.seq,...`), highest. */
    override val state: UpdaterState
        @Synchronized get() = stateKept ?: readState().also { stateKept = it }

    private fun readState(): UpdaterState = try {
            val l = stateFile.readLines()
            UpdaterState(
                lastSuccessMillis = l[0].toLongOrNull(),
                etag = l[1].ifEmpty { null },
                awaitingCleanStart = l[2].toBoolean(),
                failedStarts = l[3].toInt(),
                blocked = l.getOrNull(4).orEmpty().split(',').filter { '.' in it }
                    .map(::version).toSet(),
                highest = l.getOrNull(5)?.takeIf { '.' in it }?.let(::version),
            )
        } catch (ignored: Exception) { UpdaterState() }

    @Synchronized
    override fun updateState(change: (UpdaterState) -> UpdaterState) {
        val value = change(state)
        stateKept = null
        replace(
            stateFile,
            "${value.lastSuccessMillis ?: ""}\n${value.etag.orEmpty().replace("\n", "")}\n${value.awaitingCleanStart}\n" +
                "${value.failedStarts}\n${value.blocked.joinToString(",")}\n${value.highest ?: ""}\n",
        )
    }

    private fun version(text: String) = ConfigVersion(text.substringBefore('.').toLong(), text.substringAfter('.').toLong())

    private fun writeSynced(target: File, text: String) {
        FileOutputStream(target).use { out -> out.write(text.toByteArray()); out.fd.sync() }
    }

    /** Write a temporary file, flush it, then rename over the target in one step. */
    private fun replace(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        writeSynced(tmp, text)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }
}

/** WorkManager job for the nightly and on-demand update (section 9.2). */
class NightlyUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as StarApplication).graph
        val updater = graph.updater ?: return Result.success()
        UpdateScheduling.lock.withLock { updater.run(metered = graph.isMetered()) }
        return Result.success()
    }
}

object UpdateScheduling {
    private const val NIGHTLY = "star-nightly-update"
    private const val NOW = "star-update-now"
    private const val PUSH = "star-update-push"

    /** Every run, nightly or on demand, takes this lock so two updates never commit at once. */
    val lock = Mutex()

    /**
     * A random value drawn once per install, never the account or device id,
     * so each device keeps its own minute in the 0-60 minute spread.
     */
    fun installFraction(context: Context): Double {
        val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        if (!prefs.contains("install")) prefs.edit().putFloat("install", java.security.SecureRandom().nextFloat()).apply()
        return prefs.getFloat("install", 0.5f).toDouble().coerceIn(0.0, 1.0)
    }

    /** Once every 24 hours, first after the next local midnight plus the install's spread. */
    fun scheduleNightly(context: Context) {
        val now = ZonedDateTime.now()
        val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val runAt = UpdateSchedule.nextNightlyRun(nextMidnight, installFraction(context))
        val request = PeriodicWorkRequestBuilder<NightlyUpdateWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(Duration.ofMillis(runAt - System.currentTimeMillis()))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NIGHTLY, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** At launch or foreground when the last success is over 24 hours old. */
    fun runSoon(context: Context, delayMillis: Long = 0) {
        val request = OneTimeWorkRequestBuilder<NightlyUpdateWorker>()
            .setInitialDelay(Duration.ofMillis(delayMillis))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * After a "config changed" push: one update 0 to 10 minutes later, from the install value (D-103). Pushes that
     * arrive while one is waiting join it, so a burst of pushes still makes one request per device.
     */
    fun runAfterPush(context: Context) {
        val request = OneTimeWorkRequestBuilder<NightlyUpdateWorker>()
            .setInitialDelay(Duration.ofMillis(UpdateSchedule.pushDelay(installFraction(context))))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PUSH, ExistingWorkPolicy.KEEP, request)
    }
}

fun Context.isMeteredNetwork(): Boolean =
    (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
