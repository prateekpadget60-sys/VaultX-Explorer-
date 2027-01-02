package com.vaultx.explorer.core

import kotlinx.coroutines.CancellationException
import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** An ordinary, visible folder, so archived files can be reached from a computer or after FilePitara is uninstalled. */
const val ARCHIVE_FOLDER = "FilePitara Archive"

/** The part of a memory card's archive that holds files from the phone. */
private const val FROM_PHONE = "From phone"

/** Marks what FilePitara compressed. The user's own zip files are archived too, and must come back as zip files. */
private const val PACKED = ".filepitara.zip"

/** From before the app was called FilePitara. */
private const val OLD_PACKED = ".vaultx.zip"

/** Files that reached the phone this recently stay. A copied or downloaded file can carry a date from years ago. */
const val ARRIVAL_DAYS = 7

/** Compressing has to free at least this much. Storage hands out space in blocks of about this size anyway. */
private const val WORTH_SAVING = 4096L

val ARCHIVE_AGES = listOf(30, 90, 180, 365, 730)

/** [card] is the memory card that takes the phone's old files. Null keeps every file on the storage it is on. */
data class ArchivePlan(
    val on: Boolean = false,
    val folders: Set<File> = emptySet(),
    val days: Int = 180,
    val compress: Boolean = true,
    val card: File? = null,
)

/** [size] is what it takes up in the archive. */
data class ArchivedFile(val stored: File, val original: File, val size: Long, val modifiedAt: Long, val packed: Boolean)

data class ArchiveRun(val originals: List<File>, val stored: List<File>, val failed: Int, val freed: Long, val noSpace: Boolean = false, val stopped: Boolean = false)

/** Remembers one version of a file. If the file changes later, it counts as a new one. */
fun keepMark(file: File) = "${file.lastModified()}|${file.path}"

/**
 * Moves old files out of the way and back. An archived file keeps its path below [ARCHIVE_FOLDER], and that path is
 * the only record of where it came from, so there is no list that could be lost.
 *
 * The phone's own storage comes first in [volumeRoots]. [arrivedAt] says when a file got its present place.
 */
class Archive(
    private val volumeRoots: () -> List<File>,
    private val now: () -> Long = System::currentTimeMillis,
    private val arrivedAt: (File) -> Long,
    private val rename: (File, File) -> Boolean = File::renameTo,
    private val usableSpace: (File) -> Long = File::getUsableSpace,
    private val remove: (File) -> Boolean = File::delete,
) {
    /** Whole volumes and the folders of other apps are off limits. What apps share in Android/media is not. */
    fun canArchive(folder: File): Boolean {
        val roots = volumeRoots()
        val root = roots.rootOf(folder) ?: return false
        return !isProtected(folder, roots) &&
            listOf(ARCHIVE_FOLDER, TRASH_FOLDER, "Android/data", "Android/obb").none { folder.isInside(File(root, it)) }
    }

    /** Files in [folder] and below that have not changed for [days] days. Hidden files and those in [kept] stay out. */
    fun findOld(folder: File, days: Int, kept: Set<String>, onVisit: () -> Unit = {}): List<FileItem> {
        if (!canArchive(folder)) return emptyList()
        val roots = volumeRoots()
        val offLimits = roots.flatMap { listOf(File(it, ARCHIVE_FOLDER), File(it, "Android")) }.filterNot { folder.startsWith(it) }
        val oldest = now() - days * DAY_MILLIS
        val settled = now() - ARRIVAL_DAYS * DAY_MILLIS
        return folder.walk()
            .onEnter { it == folder || (!it.isHiddenName && it !in offLimits) }
            .onEach { onVisit() }
            .filter { !it.isHiddenName }
            .mapNotNull { it.toItem() }
            .filter { !it.isDirectory && it.modifiedAt in 1..oldest && keepMark(it.file) !in kept && arrivedAt(it.file) <= settled }
            .toList()
    }

    fun findOld(plan: ArchivePlan, kept: Set<String>, onVisit: () -> Unit = {}): List<FileItem> =
        plan.folders.flatMap { findOld(it, plan.days, kept, onVisit) }.distinctBy { it.file }

    /** Removes what was left behind if the phone switched off or the app was killed during an earlier copy. */
    fun clearUnfinished() = volumeRoots().forEach { root ->
        File(root, ARCHIVE_FOLDER).walk().filter { it.name.startsWith(PARTIAL_COPY) }.toList().forEach { it.deleteRecursively() }
    }

    /**
     * Moves [file] into the archive and returns its place there. The original goes only once the archived one is complete.
     * To cancel, throw from [onBytes].
     */
    @Throws(IOException::class)
    fun store(file: File, plan: ArchivePlan, onBytes: (Long) -> Unit = {}): File {
        val roots = volumeRoots()
        val own = roots.rootOf(file) ?: throw IOException("$file is not on a storage volume")
        val home = if (own == roots.first() && plan.card != null) plan.card else own
        // Without its card, the phone would create the folder on its own storage and fill that up instead.
        if (home !in roots) throw IOException("$home is not there")
        val path = file.relativeTo(own).path
        val folder = File(File(home, ARCHIVE_FOLDER), if (home == own) path else "$FROM_PHONE/$path").parentFile!!
        makeFolder(folder)
        val target = freePlace(folder, file.name)

        if (plan.compress) pack(file, target, onBytes)?.let { return removeOriginal(file, it) }
        if (home == own && rename(file, target)) return target
        if (usableSpace(folder) < file.length()) throw NoSpaceException()
        writeWhole(target, file) { copyDurably(file, it, onBytes) }
        return removeOriginal(file, target)
    }

    fun entries(): List<ArchivedFile> {
        val roots = volumeRoots()
        return roots.flatMap { root ->
            File(root, ARCHIVE_FOLDER).walk().onEnter { !it.isHiddenName }.filter { !it.isHiddenName }
                .mapNotNull { it.toItem() }.filter { !it.isDirectory }.map { entryOf(it, root, roots) }.toList()
        }.sortedByDescending { it.modifiedAt }
    }

    /** What [item] is in the archive, or null if it is somewhere else. */
    fun entryOf(item: FileItem): ArchivedFile? {
        val roots = volumeRoots()
        val root = roots.rootOf(item.file) ?: return null
        return if (!item.isDirectory && item.file.isInside(File(root, ARCHIVE_FOLDER))) entryOf(item, root, roots) else null
    }

    private fun entryOf(item: FileItem, root: File, roots: List<File>): ArchivedFile {
        val path = item.file.relativeTo(File(root, ARCHIVE_FOLDER)).path
        val plain = path.removeSuffix(PACKED).removeSuffix(OLD_PACKED)
        val fromPhone = root != roots.first() && plain.startsWith("$FROM_PHONE/")
        val original = if (fromPhone) File(roots.first(), plain.removePrefix("$FROM_PHONE/")) else File(root, plain)
        return ArchivedFile(item.file, original, item.size, item.modifiedAt, packed = path != plain)
    }

    /** Puts the file back and returns where it is. An existing file with the same name is kept. */
    @Throws(IOException::class)
    fun restore(entry: ArchivedFile, onBytes: (Long) -> Unit = {}): File {
        val stored = entry.stored
        val parent = entry.original.parentFile!!
        makeFolder(parent)
        val target = freeName(parent, entry.original.name)
        when {
            entry.packed -> writeWhole(target) { unpack(entry, it, onBytes) }
            rename(stored, target) -> Unit
            usableSpace(parent) < stored.length() -> throw NoSpaceException()
            else -> writeWhole(target, stored) { copyDurably(stored, it, onBytes) }
        }
        if (stored.exists() && !remove(stored)) {
            target.delete()
            throw IOException("Cannot remove $stored")
        }
        removeEmptyFolders(stored.parentFile!!)
        return target
    }

    /** Writes the contents of a compressed file to [target], and leaves the archive as it is. */
    @Throws(IOException::class)
    fun unpack(entry: ArchivedFile, target: File, onBytes: (Long) -> Unit = {}) {
        damagedMeansIOException {
            ZipFile(entry.stored).use { zip ->
                val header = zip.fileHeaders.single()
                if (usableSpace(target.parentFile!!) < header.uncompressedSize) throw NoSpaceException()
                // Reading to the end also checks the contents against their checksum.
                zip.getInputStream(header).use { writeDurably(it, target, onBytes) }
                if (target.length() != header.uncompressedSize) throw IOException("${entry.stored} is damaged")
            }
        }
        target.setLastModified(entry.modifiedAt)
    }

    /** Null if compressing [file] is not worth it or does not work out. Then it is archived as it is. */
    private fun pack(file: File, target: File, onBytes: (Long) -> Unit): File? {
        val size = file.length()
        val modified = file.lastModified()
        if (size <= WORTH_SAVING || alreadyCompressed(file.name) || usableSpace(target.parentFile!!) < size) return null
        var zip: File? = null
        var good = false
        try {
            zip = createZip(listOf(file), target.parentFile!!, target.name + PACKED, null) { bytes, _ -> onBytes(bytes) }
            good = size - zip.length() >= WORTH_SAVING && zip.name == target.name + PACKED &&
                holds(zip, size) && file.length() == size && file.lastModified() == modified
            if (!good) return null
            FileInputStream(zip).use { it.fd.sync() }
            zip.setLastModified(modified)
            return zip
        } catch (_: IOException) {
            good = false
            return null
        } finally {
            if (!good) zip?.delete()
        }
    }

    /** Reads the whole zip back, which fails if the contents don't match their checksum. */
    private fun holds(zip: File, size: Long): Boolean = damagedMeansIOException {
        ZipFile(zip).use { opened ->
            val buffer = ByteArray(128 * 1024)
            var read = 0L
            opened.getInputStream(opened.fileHeaders.single()).use { input ->
                while (true) read += input.read(buffer).takeIf { it >= 0 } ?: break
            }
            read == size
        }
    }

    /** [target] appears only once [write] is through. With a [source], it must also not have changed meanwhile. */
    private fun writeWhole(target: File, source: File? = null, write: (File) -> Unit) {
        val partial = File(target.parentFile, PARTIAL_COPY + UUID.randomUUID())
        val before = source?.lastModified()
        try {
            write(partial)
            if (source != null && (source.length() != partial.length() || source.lastModified() != before)) throw IOException("$source has changed")
            if (!rename(partial, target)) throw IOException("Cannot write $target")
        } finally {
            partial.delete()
        }
    }

    private fun removeOriginal(file: File, archived: File): File {
        if (!remove(file) && file.exists()) {
            archived.delete()
            throw IOException("Cannot remove $file")
        }
        return archived
    }

    /** A name that is free both as it is and compressed, because both would come back under the same name. */
    private fun freePlace(folder: File, name: String): File {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        return (sequenceOf(name) + generateSequence(1) { it + 1 }.map { "${name.substring(0, dot)} ($it)${name.substring(dot)}" })
            .map { File(folder, it) }
            .first { !it.exists() && !File(folder, it.name + PACKED).exists() }
    }

    private fun makeFolder(folder: File) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create $folder")
    }

    private fun removeEmptyFolders(from: File) {
        val roots = volumeRoots()
        // Deleting a folder that still holds something does nothing.
        generateSequence(from) { it.parentFile }.takeWhile { it !in roots && it.delete() }.count()
    }

    private fun List<File>.rootOf(file: File) = filter { file.startsWith(it) }.maxByOrNull { it.path.length }
}

/** Archives everything the plan covers. Stops in between if [report] throws, and says what was done until then. */
fun Archive.run(plan: ArchivePlan, kept: Set<String>, report: (TransferProgress) -> Unit): ArchiveRun {
    val originals = mutableListOf<File>()
    val stored = mutableListOf<File>()
    var failed = 0
    var freed = 0L
    var noSpace = false
    try {
        clearUnfinished()
        val old = findOld(plan, kept) { report(TransferProgress(0, 0, "")) }
        val total = old.sumOf { it.size }
        var before = 0L
        for (item in old) {
            var within = 0L
            report(TransferProgress(before, total, item.name))
            // A long run gives the user time to open and change a file that was old when the run began.
            if (item.file.toItem() != item) continue
            try {
                val place = store(item.file, plan) { bytes ->
                    within = (within + bytes).coerceAtMost(item.size)
                    report(TransferProgress(before + within, total, item.name))
                }
                originals += item.file
                stored += place
                val stayed = plan.card == null || !place.startsWith(plan.card) || item.file.startsWith(plan.card)
                freed += if (stayed) item.size - place.length() else item.size
            } catch (e: IOException) {
                failed++
                noSpace = noSpace || e is NoSpaceException
            } catch (_: SecurityException) {
                failed++
            }
            before += item.size
        }
    } catch (_: CancellationException) {
        return ArchiveRun(originals, stored, failed, freed, noSpace, stopped = true)
    }
    return ArchiveRun(originals, stored, failed, freed, noSpace)
}

/** Copies, and waits until the bytes are on the storage and not only in memory. */
internal fun copyDurably(source: File, target: File, onBytes: (Long) -> Unit) {
    source.inputStream().use { writeDurably(it, target, onBytes) }
    target.setLastModified(source.lastModified())
}

private fun writeDurably(input: InputStream, target: File, onBytes: (Long) -> Unit) = FileOutputStream(target).use { output ->
    val buffer = ByteArray(128 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        onBytes(read.toLong())
    }
    output.fd.sync()
}
