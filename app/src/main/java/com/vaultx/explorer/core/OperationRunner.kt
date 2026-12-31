package com.vaultx.explorer.core

import com.vaultx.explorer.core.remote.RemoteProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** The trash bins of all storage volumes, seen as one. */
class TrashRepository(
    private val volumeRoots: () -> List<File>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun bins() = volumeRoots().map { TrashBin(it, now) }

    private fun binFor(file: File): TrashBin = bins()
        .filter { file.startsWith(it.volumeRoot) }
        .maxByOrNull { it.volumeRoot.path.length }
        ?: throw IOException("$file is not on a storage volume")

    fun put(file: File): TrashEntry = binFor(file).put(file)
    fun entries(): List<TrashEntry> =
        bins().flatMap { it.entries() }.sortedByDescending { it.deletedAt ?: Long.MIN_VALUE }
    fun restore(entry: TrashEntry): File = binFor(entry.stored).restore(entry)
    fun delete(entry: TrashEntry): Boolean = binFor(entry.stored).delete(entry)
    fun purgeExpired(): Int = bins().sumOf { it.purgeExpired() }
}

enum class JobKind(val countsBytes: Boolean) {
    COPY(true), MOVE(true), DELETE(false), RESTORE(false), DELETE_FOREVER(false),
    COMPRESS(true), EXTRACT(true), VAULT_ADD(true), VAULT_TAKE_OUT(true), VAULT_DELETE(false),
    DOWNLOAD(true), UPLOAD(true), REMOTE_DELETE(false),
    ARCHIVE(true), ARCHIVE_RESTORE(true),
}

enum class ZipProblem { WRONG_PASSWORD, NO_SPACE, OTHER }

data class Running(val kind: JobKind, val progress: TransferProgress? = null)

sealed interface Outcome {
    data class Transferred(val move: Boolean, val result: TransferResult) : Outcome
    data class Trashed(val entries: List<TrashEntry>, val failed: Int) : Outcome
    data class Restored(val files: List<File>, val failed: Int) : Outcome
    data class DeletedForever(val count: Int, val failed: Int) : Outcome
    data class Compressed(val zip: File) : Outcome
    data class Extracted(val result: File) : Outcome
    data class ZipFailed(val extracting: Boolean, val problem: ZipProblem) : Outcome
    data class AddedToVault(val count: Int, val failed: Int, val noSpace: Boolean) : Outcome
    data class TakenOutOfVault(val files: List<File>, val failed: Int, val noSpace: Boolean) : Outcome
    data class Downloaded(val files: List<File>, val failed: Int, val problem: RemoteProblem?) : Outcome
    /** [kept] originals should have moved to the trash bin after the upload, and could not. */
    data class Uploaded(val move: Boolean, val count: Int, val failed: Int, val problem: RemoteProblem?, val kept: Int = 0) : Outcome
    data class RemoteDeleted(val count: Int, val failed: Int, val problem: RemoteProblem?, val toBin: Boolean) : Outcome
    /** A copy of a file on a server, for another app to show. */
    data class ReadyToOpen(val copy: File) : Outcome
    data class Archived(val run: ArchiveRun) : Outcome
    data object Cancelled : Outcome
}

/**
 * Runs file jobs one at a time, outside any screen, so that leaving a screen does not stop a copy.
 * Each start function returns false, and does nothing, if a job is already running.
 */
class OperationRunner(
    private val scope: CoroutineScope,
    private val operations: FileOperations,
    private val trash: TrashRepository,
    private val vault: Vault,
    private val volumeRoots: () -> List<File>,
    private val onFilesChanged: (List<File>) -> Unit,
) {
    private val _running = MutableStateFlow<Running?>(null)
    val running: StateFlow<Running?> = _running

    private val _outcomes = Channel<Outcome>(Channel.UNLIMITED)
    val outcomes: Flow<Outcome> = _outcomes.receiveAsFlow()

    private val _changes = MutableStateFlow(0)

    /** Goes up whenever files may have changed, so screens know to reload. */
    val changes: StateFlow<Int> = _changes

    @Volatile private var cancelRequested = false

    fun transfer(sources: List<File>, destination: File, move: Boolean, onConflict: ConflictChoice): Boolean =
        start(if (move) JobKind.MOVE else JobKind.COPY) { report ->
            val result = operations.transfer(sources, destination, move, onConflict, report)
            onFilesChanged(result.done + if (move) sources else emptyList())
            Outcome.Transferred(move, result)
        }

    fun delete(files: List<File>): Boolean = start(JobKind.DELETE) { report ->
        val entries = files.attemptEach(report, File::getName, trash::put)
        onFilesChanged(entries.map { it.original })
        Outcome.Trashed(entries, files.size - entries.size)
    }

    fun restore(entries: List<TrashEntry>): Boolean = start(JobKind.RESTORE) { report ->
        val files = entries.attemptEach(report, TrashEntry::name, trash::restore)
        onFilesChanged(files)
        Outcome.Restored(files, entries.size - files.size)
    }

    fun deleteForever(entries: List<TrashEntry>): Boolean = start(JobKind.DELETE_FOREVER) { report ->
        val count = entries.attemptEach(report, TrashEntry::name, trash::delete).count { it }
        Outcome.DeletedForever(count, entries.size - count)
    }

    fun compress(files: List<File>, folder: File, name: String, password: CharArray?): Boolean = start(JobKind.COMPRESS) { report ->
        zipJob(extracting = false) {
            val bytes = ByteCounter(report, measure(files).bytes)
            val zip = createZip(files, folder, name, password, bytes::add)
            onFilesChanged(listOf(zip))
            Outcome.Compressed(zip)
        }
    }

    fun extract(zip: File, folder: File, password: CharArray?): Boolean = start(JobKind.EXTRACT) { report ->
        zipJob(extracting = true) {
            val bytes = ByteCounter(report, readZip(zip).bytes)
            val result = extractZip(zip, folder, password, onBytes = bytes::add)
            onFilesChanged(listOf(result))
            Outcome.Extracted(result)
        }
    }

    /** Files only. The vault has no folders. */
    fun addToVault(files: List<File>): Boolean = start(JobKind.VAULT_ADD) { report ->
        val bytes = ByteCounter(report, files.sumOf { it.length() })
        val gone = mutableListOf<File>()
        var noSpace = false
        try {
            vault.clearUnfinished()
            files.forEach { file ->
                bytes.add(0, file.name)
                try {
                    vault.add(file) { bytes.add(it, file.name) }
                    gone += file
                } catch (_: IOException) {
                    noSpace = noSpace || file.exists() && vault.usableSpace < file.length()
                }
            }
        } finally {
            // Also after a cancel, or the gallery would go on showing files that are gone.
            onFilesChanged(gone)
        }
        Outcome.AddedToVault(gone.size, files.size - gone.size, noSpace)
    }

    fun takeOutOfVault(entries: List<VaultEntry>): Boolean = start(JobKind.VAULT_TAKE_OUT) { report ->
        val bytes = ByteCounter(report, entries.sumOf { it.size })
        val back = mutableListOf<File>()
        var noSpace = false
        val roots = volumeRoots()
        val fallback = File(roots.firstOrNull() ?: throw CancellationException(), RESTORED_FOLDER)
        try {
            entries.forEach { entry ->
                bytes.add(0, entry.name)
                try {
                    back += vault.takeOut(entry, roots, fallback) { bytes.add(it, entry.name) }
                } catch (_: IOException) {
                    noSpace = noSpace || roots.first().usableSpace < entry.size
                }
            }
        } finally {
            onFilesChanged(back)
        }
        Outcome.TakenOutOfVault(back, entries.size - back.size, noSpace)
    }

    fun deleteFromVault(entries: List<VaultEntry>): Boolean = start(JobKind.VAULT_DELETE) { report ->
        val count = entries.attemptEach(report, VaultEntry::name, vault::delete).count { it }
        Outcome.DeletedForever(count, entries.size - count)
    }

    /** [quiet] leaves out the message if there was nothing to do. [onEnd] also runs after a cancel. */
    fun archive(archive: Archive, plan: ArchivePlan, kept: Set<String>, quiet: Boolean, onEnd: (ArchiveRun) -> Unit): Boolean =
        start(JobKind.ARCHIVE) { report ->
            val run = archive.run(plan, kept, report)
            onFilesChanged(run.originals + run.stored)
            onEnd(run)
            Outcome.Archived(run).takeUnless { quiet && run.stored.isEmpty() && run.failed == 0 }
        }

    fun restoreArchived(archive: Archive, entries: List<ArchivedFile>, onEnd: (List<File>) -> Unit): Boolean =
        start(JobKind.ARCHIVE_RESTORE) { report ->
            val total = entries.sumOf { it.size }
            var before = 0L
            val back = mutableListOf<File>()
            try {
                entries.forEach { entry ->
                    var within = 0L
                    report(TransferProgress(before, total, entry.original.name))
                    try {
                        back += archive.restore(entry) { bytes ->
                            within = (within + bytes).coerceAtMost(entry.size)
                            report(TransferProgress(before + within, total, entry.original.name))
                        }
                    } catch (_: IOException) {
                        // Counted below. The file stays in the archive.
                    }
                    before += entry.size
                }
            } finally {
                onEnd(back)
                onFilesChanged(back + entries.map { it.stored })
            }
            Outcome.Restored(back, entries.size - back.size)
        }

    private fun zipJob(extracting: Boolean, work: () -> Outcome): Outcome = try {
        work()
    } catch (e: IOException) {
        val problem = when (e) {
            is WrongPasswordException -> ZipProblem.WRONG_PASSWORD
            is NoSpaceException -> ZipProblem.NO_SPACE
            else -> ZipProblem.OTHER
        }
        Outcome.ZipFailed(extracting, problem)
    }

    /** For jobs that are put together elsewhere. [work] calls its argument often, because that is where a cancel gets through. */
    fun run(kind: JobKind, work: ((TransferProgress) -> Unit) -> Outcome): Boolean = start(kind, work)

    fun cancel() {
        cancelRequested = true
    }

    fun filesChanged() = _changes.update { it + 1 }

    private fun start(kind: JobKind, work: ((TransferProgress) -> Unit) -> Outcome?): Boolean {
        if (!_running.compareAndSet(null, Running(kind))) return false
        cancelRequested = false
        scope.launch(Dispatchers.IO) {
            val outcome = try {
                work { progress ->
                    if (cancelRequested) throw CancellationException()
                    _running.value = Running(kind, progress)
                }
            } catch (_: CancellationException) {
                Outcome.Cancelled
            }
            filesChanged()
            _running.value = null
            if (outcome != null) _outcomes.trySend(outcome)
        }
        return true
    }

    private class ByteCounter(private val report: (TransferProgress) -> Unit, private val total: Long) {
        private var done = 0L
        fun add(bytes: Long, name: String) {
            done += bytes
            report(TransferProgress(done, total, name))
        }
    }

    /** Progress counts files here, because these jobs are renames that take the same time whatever the size. */
    private fun <T, R> List<T>.attemptEach(
        report: (TransferProgress) -> Unit,
        name: (T) -> String,
        action: (T) -> R,
    ): List<R> = mapIndexedNotNull { index, item ->
        report(TransferProgress(index.toLong(), size.toLong(), name(item)))
        try {
            action(item)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
