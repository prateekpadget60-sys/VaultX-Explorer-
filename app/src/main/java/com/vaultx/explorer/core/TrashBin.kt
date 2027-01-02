package com.vaultx.explorer.core

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.UUID

const val TRASH_DAYS = 30
/** Where files go back to when their old place is not known or not there. */
const val RESTORED_FOLDER = "Restored"
const val DAY_MILLIS = 24L * 60 * 60 * 1000

/** [deletedAt] is null if the record of the deletion is damaged. Such a file never expires. */
data class TrashEntry(
    val id: String,
    val name: String,
    val original: File,
    val deletedAt: Long?,
    val size: Long,
    val isDirectory: Boolean,
    val stored: File,
) {
    /** Whole days until the file is deleted for good, rounded up. */
    fun daysLeft(now: Long): Int? = deletedAt?.let {
        val left = it + TRASH_DAYS * DAY_MILLIS - now
        ((left + DAY_MILLIS - 1) / DAY_MILLIS).coerceIn(0, TRASH_DAYS.toLong()).toInt()
    }
}

/**
 * The trash bin of one storage volume. Staying on the volume makes deleting and restoring quick renames.
 *
 * Layout: files/ID/NAME is the deleted file, and info/ID records where it came from.
 */
class TrashBin(
    val volumeRoot: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val rename: (File, File) -> Boolean = File::renameTo,
) {
    private val folder = File(volumeRoot, TRASH_FOLDER)
    private val filesFolder = File(folder, "files")
    private val infoFolder = File(folder, "info")

    @Throws(IOException::class)
    fun put(file: File): TrashEntry {
        if (!file.exists()) throw IOException("$file is missing")
        if (!file.isInside(volumeRoot) || volumeRoot.isInside(file) || file.isInside(folder)) {
            throw IOException("$file cannot go in the trash of $volumeRoot")
        }
        prepareFolders()
        val deletedAt = now()
        val id = "$deletedAt-${UUID.randomUUID()}"
        val stored = File(File(filesFolder, id), file.name)
        val entry = TrashEntry(id, file.name, file, deletedAt, measure(listOf(file)).bytes, file.isDirectory, stored)

        // The record comes first, so there is never a file in the bin that cannot be traced.
        writeInfo(entry)
        var kept = false
        try {
            if (!stored.parentFile!!.mkdir()) throw IOException("Cannot create ${stored.parentFile}")
            if (rename(file, stored)) {
                kept = true
            } else {
                copyTree(file, stored)
                kept = true
                if (!file.deleteRecursively()) throw IOException("Cannot delete $file")
            }
        } finally {
            if (!kept) delete(entry)
        }
        return entry
    }

    /** Newest deletions first. */
    fun entries(): List<TrashEntry> = filesFolder.listFiles().orEmpty()
        .mapNotNull(::entryIn)
        .sortedByDescending { it.deletedAt ?: Long.MIN_VALUE }

    private fun entryIn(holder: File): TrashEntry? = holder.listFiles()?.firstOrNull()?.let { readEntry(holder.name, it) }

    /** Puts the file back and returns where it is. An existing file with the same name is kept. */
    @Throws(IOException::class)
    fun restore(entry: TrashEntry): File {
        if (!entry.stored.exists()) throw IOException("${entry.stored} is missing")
        val parent = entry.original.parentFile!!
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
        val target = freeName(parent, entry.name)
        if (!rename(entry.stored, target)) {
            var complete = false
            try {
                copyTree(entry.stored, target)
                complete = true
            } finally {
                if (!complete) target.deleteRecursively()
            }
        }
        delete(entry)
        return target
    }

    /** Deletes for good. */
    fun delete(entry: TrashEntry): Boolean {
        val removed = File(filesFolder, entry.id).deleteRecursively()
        if (removed) File(infoFolder, entry.id).delete()
        return removed
    }

    /**
     * Deletes files that have been in the bin for [TRASH_DAYS] days and returns how many.
     * Runs each time the app opens, so it opens only the records of files whose ID, which starts with the time, is old enough.
     */
    fun purgeExpired(): Int = filesFolder.listFiles().orEmpty()
        .filter { holder -> holder.name.substringBefore('-').toLongOrNull()?.let(::isExpired) != false }
        .mapNotNull(::entryIn)
        .count { it.deletedAt != null && isExpired(it.deletedAt) && delete(it) }

    private fun isExpired(deletedAt: Long) = now() - deletedAt >= TRASH_DAYS * DAY_MILLIS

    private fun prepareFolders() {
        for (f in listOf(filesFolder, infoFolder)) {
            if (!f.isDirectory && !f.mkdirs()) throw IOException("Cannot create $f")
        }
        File(folder, ".nomedia").createNewFile()
    }

    private fun writeInfo(entry: TrashEntry) {
        val info = Properties()
        // Relative, because a memory card can be mounted under another path later.
        info["path"] = entry.original.relativeTo(volumeRoot).path
        info["deletedAt"] = entry.deletedAt.toString()
        info["size"] = entry.size.toString()
        File(infoFolder, entry.id).outputStream().use { info.store(it, null) }
    }

    private fun readEntry(id: String, stored: File): TrashEntry {
        val info = try {
            Properties().apply { File(infoFolder, id).inputStream().use(::load) }
        } catch (_: IOException) {
            Properties()
        } catch (_: IllegalArgumentException) {
            Properties()
        }
        val original = info.getProperty("path")
            ?.let { File(volumeRoot, it).normalize() }
            ?.takeIf { it.startsWith(volumeRoot) && it != volumeRoot }
        return TrashEntry(
            id = id,
            name = stored.name,
            original = original ?: File(volumeRoot, "$RESTORED_FOLDER/${stored.name}"),
            deletedAt = info.getProperty("deletedAt")?.toLongOrNull(),
            size = info.getProperty("size")?.toLongOrNull() ?: measure(listOf(stored)).bytes,
            isDirectory = stored.isDirectory,
            stored = stored,
        )
    }
}
