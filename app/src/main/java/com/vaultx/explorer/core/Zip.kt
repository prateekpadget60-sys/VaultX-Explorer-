package com.vaultx.explorer.core

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.util.UUID

data class ZipSummary(val fileCount: Int, val bytes: Long, val encrypted: Boolean)

class WrongPasswordException : IOException()
class NoSpaceException : IOException()

/** The zip format needs its large-file form from here. It has to be chosen before the file is written. */
private const val LARGE_ENTRY = 4_000_000_000L

/** Files of these kinds are compressed already. Trying hard again costs time and saves nothing. */
private val COMPRESSED = setOf(FileCategory.PHOTO, FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.APP, FileCategory.ARCHIVE)
private val NOT_COMPRESSED = setOf("bmp", "wav", "tar", "svg", "dng")

internal fun alreadyCompressed(name: String) =
    FileCategory.of(name) in COMPRESSED && name.substringAfterLast('.').lowercase() !in NOT_COMPRESSED

/** Reads the list of contents. Throws an IOException if this is not a zip file FilePitara can read. */
fun readZip(file: File): ZipSummary = damagedMeansIOException {
    ZipFile(file).use { zip ->
        val files = zip.fileHeaders.filterNot { it.isDirectory }
        ZipSummary(files.size, files.sumOf { it.uncompressedSize }, zip.isEncrypted)
    }
}

/** The zip library can trip over a damaged file in ways it does not expect. */
internal fun <T> damagedMeansIOException(work: () -> T): T = try {
    work()
} catch (e: CancellationException) {
    throw e
} catch (e: RuntimeException) {
    throw IOException("Damaged zip", e)
}

/**
 * Packs [sources] into [folder]/[name], or a free name next to it, and returns the zip file.
 * With a [password], contents are encrypted with AES-256. File names stay readable, as in every zip.
 * To cancel, throw from [onBytes]; nothing is left behind.
 */
@Throws(IOException::class)
fun createZip(sources: List<File>, folder: File, name: String, password: CharArray?, onBytes: (Long, String) -> Unit = { _, _ -> }): File {
    val partial = File(folder, PARTIAL_COPY + UUID.randomUUID())
    try {
        ZipOutputStream(partial.outputStream().buffered(128 * 1024), password).use { zip ->
            val used = mutableSetOf<String>()
            for (source in sources) {
                // Files picked from a search can share a name without sharing a folder.
                val top = freeEntryName(source.name, used)
                addToZip(zip, source, top, password != null, onBytes)
            }
        }
        val target = freeName(folder, name)
        if (!partial.renameTo(target)) throw IOException("Cannot write $target")
        return target
    } catch (e: IOException) {
        // Android reports a full disk as an ordinary write error.
        if (folder.usableSpace < 1024 * 1024) throw NoSpaceException()
        throw e
    } finally {
        partial.delete()
    }
}

private fun freeEntryName(name: String, used: MutableSet<String>): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return (sequenceOf(name) + generateSequence(1) { it + 1 }.map { "${name.substring(0, dot)} ($it)${name.substring(dot)}" })
        .first { used.add(it.lowercase()) }
}

private fun addToZip(zip: ZipOutputStream, source: File, path: String, encrypt: Boolean, onBytes: (Long, String) -> Unit) {
    onBytes(0, source.name)
    val folder = source.isDirectory
    val parameters = ZipParameters().apply {
        fileNameInZip = if (folder) "$path/" else path
        lastModifiedFileTime = source.lastModified()
        if (!folder) {
            if (source.length() >= LARGE_ENTRY) entrySize = source.length()
            compressionLevel = if (alreadyCompressed(source.name)) {
                CompressionLevel.FASTEST
            } else {
                CompressionLevel.NORMAL
            }
            if (encrypt) {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
        }
    }
    if (folder) {
        zip.putNextEntry(parameters)
        zip.closeEntry()
        val children = source.listFiles() ?: throw UnreadableFolderException(source)
        for (child in children) {
            if (child.name != TRASH_FOLDER && !child.name.startsWith(PARTIAL_COPY)) addToZip(zip, child, "$path/${child.name}", encrypt, onBytes)
        }
        return
    }
    source.inputStream().use { input ->
        zip.putNextEntry(parameters)
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            zip.write(buffer, 0, read)
            onBytes(read.toLong(), source.name)
        }
        zip.closeEntry()
    }
}

/**
 * Unpacks [file] into a new folder in [folder] and returns it. A zip that holds a single file or folder
 * gives just that, without a folder around it. Nothing appears until everything is unpacked.
 */
@Throws(IOException::class)
fun extractZip(
    file: File,
    folder: File,
    password: CharArray?,
    usableSpace: (File) -> Long = File::getUsableSpace,
    onBytes: (Long, String) -> Unit = { _, _ -> },
): File = damagedMeansIOException {
    val partial = File(folder, PARTIAL_COPY + UUID.randomUUID())
    try {
        ZipFile(file, password).use { zip ->
            val headers = zip.fileHeaders
            if (headers.sumOf { it.uncompressedSize.coerceAtLeast(0) } > usableSpace(folder)) throw NoSpaceException()
            if (!partial.mkdir()) throw IOException("Cannot create $partial")
            for (header in headers) extractEntry(zip, header, partial, onBytes)
        }
        val only = partial.listFiles()?.singleOrNull()
        val result = only ?: partial
        val target = freeName(folder, only?.name ?: file.nameWithoutExtension.ifBlank { "zip" })
        if (!result.renameTo(target)) throw IOException("Cannot write $target")
        target
    } catch (e: ZipException) {
        throw if (e.type == ZipException.Type.WRONG_PASSWORD) WrongPasswordException() else e
    } finally {
        partial.deleteRecursively()
    }
}

private fun extractEntry(zip: ZipFile, header: FileHeader, into: File, onBytes: (Long, String) -> Unit) {
    val target = safeTarget(into, header.fileName)
    onBytes(0, target.name)
    if (header.isDirectory) {
        if (!target.isDirectory && !target.mkdirs()) throw IOException("Cannot create $target")
        return
    }
    val parent = target.parentFile!!
    if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
    // Two entries can end up with one name on storage that ignores case.
    val free = freeName(parent, target.name)
    var written = 0L
    zip.getInputStream(header).use { input ->
        free.outputStream().use { output ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                // A zip can lie about its sizes to fill up the phone.
                if (written > header.uncompressedSize) throw IOException("${header.fileName} is larger than it says")
                output.write(buffer, 0, read)
                onBytes(read.toLong(), target.name)
            }
        }
    }
    if (header.lastModifiedTime > 0) free.setLastModified(header.lastModifiedTimeEpoch)
}

/** Refuses names such as "../../DCIM/photo.jpg" that would write outside [into]. */
internal fun safeTarget(into: File, name: String): File {
    val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.isEmpty() || parts.any { it == ".." }) throw IOException("Unsafe name in zip: $name")
    return parts.fold(into) { folder, part ->
        // Names from computers can hold characters that phone storage and memory cards refuse.
        File(folder, part.map { if (it in BAD_CHARACTERS || it.isISOControl()) '_' else it }.joinToString(""))
    }
}
