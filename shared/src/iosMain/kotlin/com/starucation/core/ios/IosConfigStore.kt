package com.starucation.core.ios

import com.starucation.core.platform.platformLock
import com.starucation.core.update.ConfigStore
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdaterState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.posix.O_WRONLY
import platform.posix.close
import platform.posix.fsync
import platform.posix.open

/**
 * I6 (D-325): the signed config on disk, as Android's `FileConfigStore` keeps it. A commit writes a new generation
 * folder, then swaps a one-line pointer with an atomic rename, so a crash mid-update leaves the last good generation in
 * place; the previous generation is kept for rollback. A missing or damaged generation reads as none, so the bundled
 * copies are used instead of a crash. The config and the demo data are public (no school or personal data), so they
 * are not encrypted; the folder is excluded from backup, as the app's other files are. Writes are flushed; only the
 * state file is also synced (posix `fsync`, as kotlinx-io offers none): after a power loss a generation may read
 * as damaged, and so as none, but the anti-rollback floor survives (see [readState]).
 */
class IosConfigStore internal constructor(private val root: Path) : ConfigStore {
    private val pointer = Path(root, "current")
    private val previousPointer = Path(root, "previous")
    private val stateFile = Path(root, "state")
    private val lock = platformLock()

    // What the files hold, kept in memory after the first read, as on Android (PERF-5): only this store writes them.
    private var currentRead = false
    private var currentKept: StoredConfig? = null
    private var stateKept: UpdaterState? = null

    init {
        SystemFileSystem.createDirectories(root)
        excludeFromBackup()
    }

    override fun current(): StoredConfig? = lock.withLock {
        if (!currentRead) {
            currentKept = read(generation(pointer))
            currentRead = true
        }
        currentKept
    }

    override fun commit(config: StoredConfig) = lock.withLock {
        val old = generation(pointer)
        val next = freshGeneration()
        SystemFileSystem.createDirectories(next)
        write(Path(next, "config.json"), config.payloadText)
        config.demoText?.let { write(Path(next, "demo.json"), it) }
        write(Path(next, "meta"), "${config.version.epoch}\n${config.version.seq}\n")
        if (old != null) replace(previousPointer, old.name)
        replace(pointer, next.name)
        val keep = setOf(next.name, old?.name)
        SystemFileSystem.list(root).filter { isFolder(it) && it.name !in keep }.forEach(::deleteFolder)
        currentRead = false
    }

    override fun rollback(): ConfigVersion? = lock.withLock {
        val cur = generation(pointer) ?: return@withLock null
        val removed = read(cur)?.version
        val prev = generation(previousPointer)
        if (prev == null) {
            SystemFileSystem.delete(pointer, mustExist = false)
        } else {
            replace(pointer, prev.name)
            SystemFileSystem.delete(previousPointer, mustExist = false)
        }
        deleteFolder(cur)
        currentRead = false
        removed
    }

    /** Lines: last success, etag, awaiting clean start, failed starts, blocked versions (`epoch.seq,...`), highest. */
    override val state: UpdaterState
        get() = lock.withLock { stateKept ?: readState().also { stateKept = it } }

    override fun updateState(change: (UpdaterState) -> UpdaterState) = lock.withLock {
        val value = change(state)
        stateKept = null
        replace(
            stateFile,
            "${value.lastSuccessMillis ?: ""}\n${value.etag.orEmpty().replace("\n", "")}\n${value.awaitingCleanStart}\n" +
                "${value.failedStarts}\n${value.blocked.joinToString(",")}\n${value.highest ?: ""}\n",
            synced = true,
        )
    }

    /** Whether the folder is marked to stay out of iCloud and computer backups (read by the iOS tests). */
    @OptIn(ExperimentalForeignApi::class)
    internal fun excludedFromBackup(): Boolean =
        (NSURL.fileURLWithPath(root.toString()).resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), error = null)
            ?.get(NSURLIsExcludedFromBackupKey) as? NSNumber)?.boolValue == true

    @OptIn(ExperimentalForeignApi::class)
    private fun excludeFromBackup() {
        NSURL.fileURLWithPath(root.toString()).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    }

    /** The generation a pointer names: one of the three fixed slots, or none (an unknown name is a damaged pointer). */
    private fun generation(p: Path): Path? = try {
        if (!SystemFileSystem.exists(p)) null else slot(readText(p).trim())
    } catch (ignored: Exception) {
        null
    }

    private fun slot(name: String): Path? = when (name) {
        "a" -> Path(root, "a")
        "b" -> Path(root, "b")
        "c" -> Path(root, "c")
        else -> null
    }

    private fun read(gen: Path?): StoredConfig? = try {
        if (gen == null) {
            null
        } else {
            val meta = readText(Path(gen, "meta")).lines()
            val demoFile = Path(gen, "demo.json")
            val demo = if (SystemFileSystem.exists(demoFile)) readText(demoFile) else null
            StoredConfig(ConfigVersion(meta[0].toLong(), meta[1].toLong()), readText(Path(gen, "config.json")), demo)
        }
    } catch (ignored: Exception) {
        null
    }

    /**
     * The state, with its anti-rollback floor kept through a power loss (the #270 review's C-L2): the highest version
     * is the state file's or that of any generation still readable, whichever is higher, so a damaged state file never
     * lets an older signed config back in. `blocked` has no such second copy: lost with the file, a version that kept
     * the app from starting may be applied once more, and is then rolled back again (D-325).
     */
    private fun readState(): UpdaterState {
        val kept = try {
            val l = readText(stateFile).lines()
            UpdaterState(
                lastSuccessMillis = l[0].toLongOrNull(),
                etag = l[1].ifEmpty { null },
                awaitingCleanStart = l[2].toBoolean(),
                failedStarts = l[3].toInt(),
                blocked = l.getOrNull(4).orEmpty().split(',').filter { '.' in it }.map(::version).toSet(),
                highest = l.getOrNull(5)?.takeIf { '.' in it }?.let(::version),
            )
        } catch (ignored: Exception) {
            UpdaterState()
        }
        val slots = listOf("a", "b", "c").mapNotNull { name -> read(slot(name))?.version }
        return kept.copy(highest = (slots + listOfNotNull(kept.highest)).maxOrNull())
    }

    private fun version(text: String) = ConfigVersion(text.substringBefore('.').toLong(), text.substringAfter('.').toLong())

    /**
     * The slot for a new generation: one the pointers do not name. Only the current and the previous generation are
     * kept, so three fixed names suffice, and no file name is built from anything read or counted. A leftover folder
     * in the slot (a commit cut short) is cleared first.
     */
    private fun freshGeneration(): Path {
        val held = setOf(generation(pointer)?.name, generation(previousPointer)?.name)
        val next = listOf("a", "b", "c").first { it !in held }.let { checkNotNull(slot(it)) }
        if (SystemFileSystem.exists(next)) deleteFolder(next)
        return next
    }

    private fun isFolder(p: Path) = SystemFileSystem.metadataOrNull(p)?.isDirectory == true

    private fun deleteFolder(folder: Path) {
        SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it, mustExist = false) }
        SystemFileSystem.delete(folder, mustExist = false)
    }

    private fun readText(p: Path): String {
        val source = SystemFileSystem.source(p).buffered()
        try {
            return source.readString()
        } finally {
            source.close()
        }
    }

    private fun write(target: Path, text: String) {
        val sink = SystemFileSystem.sink(target).buffered()
        try {
            sink.writeString(text)
            sink.flush()
        } finally {
            sink.close()
        }
    }

    /** fsync [file] by its path, as kotlinx-io offers none; a file that cannot be opened is left as flushed. */
    @OptIn(ExperimentalForeignApi::class)
    private fun sync(file: Path) {
        val fd = open(file.toString(), O_WRONLY)
        if (fd < 0) return
        fsync(fd)
        close(fd)
    }

    /**
     * Write a temporary file, flush it, then rename over the target in one step. The state file is also synced to the
     * disk before the rename ([synced]), so its floor and its blocked versions outlive a power loss.
     */
    private fun replace(target: Path, text: String, synced: Boolean = false) {
        val tmp = Path(root, target.name + ".tmp")
        write(tmp, text)
        if (synced) sync(tmp)
        SystemFileSystem.atomicMove(tmp, target)
    }

    companion object {
        /** The one place the app keeps it: `Library/Application Support/config` in the app's own container. */
        fun inApplicationSupport(): IosConfigStore = IosConfigStore(Path(NSHomeDirectory(), "Library", "Application Support", "config"))
    }
}
