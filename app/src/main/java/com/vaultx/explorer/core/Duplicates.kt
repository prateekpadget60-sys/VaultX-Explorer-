package com.vaultx.explorer.core

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Files with identical contents. The first one is the original as far as can be told: the oldest. */
data class DuplicateGroup(val files: List<FileItem>) {
    val size: Long get() = files.first().size
    val wasted: Long get() = size * (files.size - 1)
}

/** [done] of [total] files read so far. [total] is 0 while folders are still being listed. */
data class ScanProgress(val done: Int, val total: Int)

private const val SAMPLE = 16 * 1024

/**
 * Finds files under [roots] with identical contents, the most wasted space first.
 * Sizes are compared first, then the start and end of each file, then everything, so most files are never read in full.
 * To cancel, throw from [onProgress].
 */
fun findDuplicates(roots: List<File>, onProgress: (ScanProgress) -> Unit = {}): List<DuplicateGroup> {
    val bySize = roots.asSequence()
        .flatMap { walk(it, showHidden = false) }
        .onEach { onProgress(ScanProgress(0, 0)) }
        .mapNotNull { it.toItem() }
        .filter { !it.isDirectory && it.size > 0 && it.file.isFile }
        .groupBy { it.size }
        .values.filter { it.size > 1 }

    val total = bySize.sumOf { it.size }
    var done = 0
    val groups = mutableListOf<DuplicateGroup>()
    for (sameSize in bySize) {
        val progress = { onProgress(ScanProgress(done, total)) }
        val sameSample = sameSize.groupByHash { sampleHash(it.file, it.size) }
        for (candidates in sameSample) {
            // The sample already covers all of a small file.
            val same = if (candidates.first().size <= 2 * SAMPLE) listOf(candidates) else candidates.groupByHash { fullHash(it.file, progress) }
            same.mapTo(groups) { group -> DuplicateGroup(group.sortedWith(compareBy({ it.modifiedAt }, { it.file.path.length }, { it.file.path }))) }
        }
        done += sameSize.size
        progress()
    }
    return groups.sortedByDescending { it.wasted }
}

/** Groups of two or more. A file that cannot be read is left out, because nothing is known about it. */
private fun List<FileItem>.groupByHash(hash: (FileItem) -> String): List<List<FileItem>> =
    mapNotNull { item ->
        try {
            hash(item) to item
        } catch (_: IOException) {
            null
        }
    }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }

private fun sampleHash(file: File, size: Long): String {
    val digest = MessageDigest.getInstance("SHA-256")
    java.io.RandomAccessFile(file, "r").use { input ->
        val buffer = ByteArray(minOf(SAMPLE.toLong(), size).toInt())
        input.readFully(buffer)
        digest.update(buffer)
        if (size > SAMPLE) {
            val rest = ByteArray(minOf(SAMPLE.toLong(), size - SAMPLE).toInt())
            input.seek(size - rest.size)
            input.readFully(rest)
            digest.update(rest)
        }
    }
    return digest.digest().toHex()
}

private fun fullHash(file: File, onRead: () -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            onRead()
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

/** What is left of [groups] after files were deleted or changed since the scan. */
fun stillDuplicates(groups: List<DuplicateGroup>): List<DuplicateGroup> = groups.mapNotNull { group ->
    val present = group.files.filter { old -> old.file.toItem() == old }
    if (present.size > 1) DuplicateGroup(present) else null
}

/**
 * The files of [chosen] that are safe to delete right now: at least one unchanged copy that is not chosen must remain.
 */
fun safeToDelete(groups: List<DuplicateGroup>, chosen: Set<String>): List<File> = stillDuplicates(groups).flatMap { group ->
    val (go, stay) = group.files.partition { it.file.path in chosen }
    if (stay.isEmpty()) emptyList() else go.map { it.file }
}
