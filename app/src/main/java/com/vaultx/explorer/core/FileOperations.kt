package com.vaultx.explorer.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

enum class ConflictChoice { KEEP_BOTH, REPLACE, SKIP }

enum class FailureReason { MISSING, NO_SPACE, INTO_ITSELF, NOT_REMOVED, OTHER }

data class Failure(val file: File, val reason: FailureReason)

data class TransferResult(val done: List<File>, val skipped: List<File>, val failed: List<Failure>)

data class TransferProgress(val bytesDone: Long, val totalBytes: Long, val currentName: String)

enum class NameProblem { EMPTY, BAD_CHARACTER, TOO_LONG, TAKEN, REFUSED }

sealed interface NameResult {
    data class Ok(val file: File) : NameResult
    data class Rejected(val problem: NameProblem) : NameResult
}

internal const val PARTIAL_COPY = ".filepitara-part-"
private const val MOVING = ".filepitara-moving-"

/** Characters that FAT and exFAT memory cards refuse, so names stay valid when files are copied to one. */
internal const val BAD_CHARACTERS = "\"*/:<>?\\|"

fun checkName(name: String): NameProblem? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> NameProblem.EMPTY
        trimmed == "." || trimmed == ".." -> NameProblem.BAD_CHARACTER
        trimmed.any { it in BAD_CHARACTERS || it.isISOControl() } -> NameProblem.BAD_CHARACTER
        trimmed.toByteArray().size > 255 -> NameProblem.TOO_LONG
        else -> null
    }
}

/** Folders Android relies on. Renaming, moving or deleting them breaks other apps. */
fun isProtected(file: File, volumeRoots: List<File>): Boolean = volumeRoots.any { root ->
    listOf(root, File(root, "Android"), File(root, "Android/data"), File(root, "Android/obb"), File(root, "Android/media"))
        .any { it.path.equals(file.path, ignoreCase = true) }
}

/** Names that [sources] share with files already in [destination]. */
fun findConflicts(sources: List<File>, destination: File): List<String> =
    sources.filter { !it.parentFile.isSameAs(destination) && File(destination, it.name).exists() }.map { it.name }

class FileOperations(
    private val moveToTrash: (File) -> Unit,
    private val usableSpace: (File) -> Long = File::getUsableSpace,
    private val rename: (File, File) -> Boolean = File::renameTo,
) {
    /**
     * Copies or moves [sources] into [destination]. A file that fails is reported and the rest go on.
     * To cancel, throw a CancellationException from [onProgress]; the file being copied is cleaned up.
     */
    fun transfer(
        sources: List<File>,
        destination: File,
        move: Boolean,
        onConflict: ConflictChoice,
        onProgress: (TransferProgress) -> Unit = {},
    ): TransferResult {
        // Left behind if the phone switched off or the app was killed during an earlier copy.
        destination.listFiles { f -> f.name.startsWith(PARTIAL_COPY) }?.forEach { it.deleteRecursively() }

        val sizes = if (move) emptyMap() else sources.associateWith { measure(listOf(it)).bytes }
        var total = sizes.values.sum()
        var bytesDone = 0L
        val done = mutableListOf<File>()
        val skipped = mutableListOf<File>()
        val failed = mutableListOf<Failure>()

        for (source in sources) {
            onProgress(TransferProgress(bytesDone, total, source.name))
            if (!source.exists()) {
                failed += Failure(source, FailureReason.MISSING)
                continue
            }
            val sameFolder = source.parentFile.isSameAs(destination)
            if (sameFolder && move) {
                skipped += source
                continue
            }
            val wanted = File(destination, source.name)
            val taken = wanted.exists()
            if (taken && !sameFolder && onConflict == ConflictChoice.SKIP) {
                skipped += source
                continue
            }
            val replace = taken && !sameFolder && onConflict == ConflictChoice.REPLACE
            if (destination.isInside(source) || (replace && source.isInside(wanted))) {
                failed += Failure(source, FailureReason.INTO_ITSELF)
                continue
            }
            val target = if (taken && !replace) freeName(destination, source.name) else wanted

            try {
                if (!move || !moveByRename(source, target, replace)) {
                    val size = sizes[source] ?: measure(listOf(source)).bytes.also { total += it }
                    if (size > usableSpace(destination)) {
                        failed += Failure(source, FailureReason.NO_SPACE)
                        continue
                    }
                    copyThenCommit(source, target, replace) { copied ->
                        bytesDone += copied
                        onProgress(TransferProgress(bytesDone, total, source.name))
                    }
                    if (move && !source.deleteRecursively()) {
                        failed += Failure(source, FailureReason.NOT_REMOVED)
                        continue
                    }
                }
                done += target
            } catch (_: IOException) {
                failed += Failure(source, FailureReason.OTHER)
            } catch (_: SecurityException) {
                failed += Failure(source, FailureReason.OTHER)
            }
        }
        return TransferResult(done, skipped, failed)
    }

    fun rename(file: File, newName: String): NameResult {
        checkName(newName)?.let { return NameResult.Rejected(it) }
        val target = File(file.parentFile, newName.trim())
        // Changing only the case finds the file itself on Android's case-insensitive storage.
        if (target.exists() && !target.isSameAs(file)) return NameResult.Rejected(NameProblem.TAKEN)
        return if (rename.invoke(file, target)) NameResult.Ok(target) else NameResult.Rejected(NameProblem.REFUSED)
    }

    fun createFolder(parent: File, name: String): NameResult {
        checkName(name)?.let { return NameResult.Rejected(it) }
        val folder = File(parent, name.trim())
        return when {
            folder.exists() -> NameResult.Rejected(NameProblem.TAKEN)
            folder.mkdir() -> NameResult.Ok(folder)
            else -> NameResult.Rejected(NameProblem.REFUSED)
        }
    }

    /** False if the two places are on different volumes and the file has to be copied. */
    private fun moveByRename(source: File, target: File, replace: Boolean): Boolean {
        if (!replace) return rename.invoke(source, target)
        val staged = File(target.parentFile, MOVING + UUID.randomUUID())
        if (!rename.invoke(source, staged)) return false
        try {
            moveToTrash(target)
            if (!rename.invoke(staged, target)) throw IOException("Cannot move to $target")
        } catch (e: IOException) {
            rename.invoke(staged, source)
            throw e
        }
        return true
    }

    /** The target only appears, and a replaced file only goes to the trash, once the copy is complete. */
    private fun copyThenCommit(source: File, target: File, replace: Boolean, onBytes: (Long) -> Unit) {
        val partial = File(target.parentFile, PARTIAL_COPY + UUID.randomUUID())
        try {
            copyTree(source, partial, onBytes)
            if (replace) moveToTrash(target)
            if (!rename.invoke(partial, target)) throw IOException("Cannot write $target")
        } finally {
            if (partial.exists()) partial.deleteRecursively()
        }
    }
}

internal fun copyTree(source: File, target: File, onBytes: (Long) -> Unit = {}) {
    if (source.isDirectory) {
        if (!target.mkdirs()) throw IOException("Cannot create $target")
        val children = source.listFiles() ?: throw UnreadableFolderException(source)
        for (child in children) copyTree(child, File(target, child.name), onBytes)
    } else {
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    onBytes(read.toLong())
                }
            }
        }
    }
    target.setLastModified(source.lastModified())
}

/** [name], or "name (1)", "name (2)" and so on if it is taken. */
internal fun freeName(folder: File, name: String): File {
    val first = File(folder, name)
    if (!first.exists()) return first
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(1) { it + 1 }
        .map { File(folder, "${name.substring(0, dot)} ($it)${name.substring(dot)}") }
        .first { !it.exists() }
}

internal fun File?.isSameAs(other: File): Boolean = this != null && (this == other || try {
    Files.isSameFile(toPath(), other.toPath())
} catch (_: IOException) {
    false
})

/** True for [ancestor] itself and everything below it. */
internal fun File.isInside(ancestor: File): Boolean =
    generateSequence(absoluteFile) { it.parentFile }.any { it.isSameAs(ancestor) }
