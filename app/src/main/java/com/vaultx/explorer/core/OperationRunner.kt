package com.vaultx.explorer.core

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

enum class JobKind { COPY, MOVE, DELETE, RESTORE, DELETE_FOREVER }

data class Running(val kind: JobKind, val progress: TransferProgress? = null)

sealed interface Outcome {
    data class Transferred(val move: Boolean, val result: TransferResult) : Outcome
    data class Trashed(val entries: List<TrashEntry>, val failed: Int) : Outcome
    data class Restored(val files: List<File>, val failed: Int) : Outcome
    data class DeletedForever(val count: Int, val failed: Int) : Outcome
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

    fun cancel() {
        cancelRequested = true
    }

    fun filesChanged() = _changes.update { it + 1 }

    private fun start(kind: JobKind, work: ((TransferProgress) -> Unit) -> Outcome): Boolean {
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
            _outcomes.trySend(outcome)
        }
        return true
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
