package com.vaultx.explorer.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties
import java.util.UUID

data class VaultEntry(
    val id: String,
    val name: String,
    /** Where the file came from. Null if the record is damaged. */
    val original: File?,
    val addedAt: Long,
    val size: Long,
    val stored: File,
)

/**
 * Files kept in VaultX's own private folder, which Android closes to every other app.
 * Unlocking is the job of the screen that shows them.
 *
 * Layout: files/ID/NAME is the file, info/ID records where it came from, and incoming/ID is an unfinished copy.
 */
class Vault(
    private val folder: File,
    private val deleteOriginal: (File) -> Boolean = File::delete,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val filesFolder = File(folder, "files")
    private val infoFolder = File(folder, "info")
    private val incoming = File(folder, "incoming")

    val usableSpace: Long get() = (folder.takeIf { it.exists() } ?: folder.parentFile!!).usableSpace

    /**
     * Moves [file] in. The original is only deleted once a complete copy is safely on the phone's storage.
     * If the original cannot be deleted, the copy is taken out again, so nobody believes the file is hidden.
     */
    @Throws(IOException::class)
    fun add(file: File, onBytes: (Long) -> Unit = {}): VaultEntry {
        if (!file.isFile) throw IOException("$file is not a file")
        prepareFolders()
        val id = UUID.randomUUID().toString()
        val partial = File(incoming, id)
        val holder = File(filesFolder, id)
        val entry = VaultEntry(id, file.name, file, now(), file.length(), File(holder, file.name))
        var kept = false
        try {
            copyDurably(file, partial, onBytes)
            if (partial.length() != file.length()) throw IOException("$file changed while it was copied")
            writeInfo(entry)
            if (!holder.mkdir() || !partial.renameTo(entry.stored)) throw IOException("Cannot store $file")
            if (!deleteOriginal(file) && file.exists()) throw IOException("Cannot delete $file")
            kept = true
        } finally {
            partial.delete()
            if (!kept) delete(entry)
        }
        return entry
    }

    /** Newest first. */
    fun entries(): List<VaultEntry> = filesFolder.listFiles().orEmpty()
        .mapNotNull { holder -> holder.listFiles()?.firstOrNull()?.let { readEntry(holder.name, it) } }
        .sortedByDescending { it.addedAt }

    /**
     * Moves the file back to where it came from and returns its place there. An existing file with the same name is kept.
     * It goes to [fallback] if its storage volume is not in [volumeRoots], such as a memory card that was taken out.
     */
    @Throws(IOException::class)
    fun takeOut(entry: VaultEntry, volumeRoots: List<File>, fallback: File, onBytes: (Long) -> Unit = {}): File {
        val parent = entry.original?.takeIf { file -> volumeRoots.any { file.startsWith(it) } }?.parentFile ?: fallback
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
        val partial = File(parent, PARTIAL_COPY + UUID.randomUUID())
        try {
            copyDurably(entry.stored, partial, onBytes)
            val target = freeName(parent, entry.name)
            if (partial.length() != entry.stored.length() || !partial.renameTo(target)) throw IOException("Cannot write $target")
            delete(entry)
            return target
        } finally {
            partial.delete()
        }
    }

    /** Deletes for good. */
    fun delete(entry: VaultEntry): Boolean {
        val removed = File(filesFolder, entry.id).deleteRecursively()
        if (removed) File(infoFolder, entry.id).delete()
        return removed
    }

    /** Removes what was left behind if the phone switched off or the app was killed during an earlier copy. */
    fun clearUnfinished() {
        incoming.listFiles()?.forEach { it.delete() }
    }

    private fun prepareFolders() {
        for (f in listOf(filesFolder, infoFolder, incoming)) {
            if (!f.isDirectory && !f.mkdirs()) throw IOException("Cannot create $f")
        }
    }

    private fun writeInfo(entry: VaultEntry) {
        val info = Properties()
        info["path"] = entry.original!!.path
        info["addedAt"] = entry.addedAt.toString()
        File(infoFolder, entry.id).outputStream().use {
            info.store(it, null)
            it.fd.sync()
        }
    }

    private fun readEntry(id: String, stored: File): VaultEntry {
        val info = try {
            Properties().apply { File(infoFolder, id).inputStream().use(::load) }
        } catch (_: IOException) {
            Properties()
        } catch (_: IllegalArgumentException) {
            Properties()
        }
        return VaultEntry(
            id = id,
            name = stored.name,
            original = info.getProperty("path")?.let(::File),
            addedAt = info.getProperty("addedAt")?.toLongOrNull() ?: stored.lastModified(),
            size = stored.length(),
            stored = stored,
        )
    }
}

/** Copies, and waits until the bytes are on the storage and not only in memory. */
private fun copyDurably(source: File, target: File, onBytes: (Long) -> Unit) {
    source.inputStream().use { input ->
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                onBytes(read.toLong())
            }
            output.fd.sync()
        }
    }
    target.setLastModified(source.lastModified())
}
