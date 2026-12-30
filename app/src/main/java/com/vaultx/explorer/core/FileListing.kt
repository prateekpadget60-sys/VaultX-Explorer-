package com.vaultx.explorer.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/** Hidden folder at the top of each storage volume that holds deleted files. */
const val TRASH_FOLDER = ".VaultXTrash"

data class FileItem(
    val file: File,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedAt: Long,
) {
    val name: String get() = file.name
    val category: FileCategory get() = FileCategory.of(file.name)
}

data class Measure(val fileCount: Int, val bytes: Long)

enum class SortBy { NAME, DATE, SIZE, TYPE }

data class SortOrder(val by: SortBy = SortBy.NAME, val descending: Boolean = false)

class UnreadableFolderException(folder: File) : IOException("Cannot read $folder")

/** Reads everything about a file in one system call. Null if the file has gone. */
fun File.toItem(): FileItem? = try {
    val a = Files.readAttributes(toPath(), BasicFileAttributes::class.java)
    FileItem(this, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
} catch (_: IOException) {
    null
}

fun listFolder(folder: File, sort: SortOrder, showHidden: Boolean): List<FileItem> {
    val files = folder.listFiles() ?: throw UnreadableFolderException(folder)
    return files
        .filter { it.name != TRASH_FOLDER && (showHidden || !it.isHiddenName) }
        .mapNotNull { it.toItem() }
        .sortedWith(sort.comparator())
}

/**
 * Finds files and folders whose name contains [query], reading folders only as results are taken.
 * [onVisit] is called for every file looked at, and can throw to stop a long search.
 */
fun searchFiles(root: File, query: String, showHidden: Boolean, onVisit: () -> Unit = {}): Sequence<FileItem> {
    val wanted = query.trim()
    if (wanted.isEmpty()) return emptySequence()
    return walk(root, showHidden)
        .onEach { onVisit() }
        .filter { it != root && it.name.contains(wanted, ignoreCase = true) }
        .mapNotNull { it.toItem() }
}

fun measure(files: List<File>): Measure {
    var count = 0
    var bytes = 0L
    for (file in files) {
        file.walk().filter { it.isFile }.forEach {
            count++
            bytes += it.length()
        }
    }
    return Measure(count, bytes)
}

internal fun walk(root: File, showHidden: Boolean): Sequence<File> =
    root.walk()
        .onEnter { it == root || (it.name != TRASH_FOLDER && (showHidden || !it.isHiddenName)) }
        .filter { showHidden || !it.isHiddenName || it == root }

internal val File.isHiddenName: Boolean get() = name.startsWith(".")

fun SortOrder.comparator(): Comparator<FileItem> {
    val byName = Comparator<FileItem> { a, b -> compareNames(a.name, b.name) }
    val key: Comparator<FileItem> = when (by) {
        SortBy.NAME -> byName
        SortBy.DATE -> compareBy { it.modifiedAt }
        SortBy.SIZE -> compareBy { it.size }
        SortBy.TYPE -> compareBy { if (it.isDirectory) "" else it.file.extension.lowercase() }
    }
    val directed = if (descending) key.reversed() else key
    return compareByDescending<FileItem> { it.isDirectory }.then(directed).then(byName)
}

/** Compares names the way people read them: case is ignored and "9" comes before "10". */
internal fun compareNames(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isAsciiDigit() && b[j].isAsciiDigit()) {
            val x = a.digitsFrom(i)
            val y = b.digitsFrom(j)
            i += x.length
            j += y.length
            val xs = x.trimStart('0')
            val ys = y.trimStart('0')
            val order = if (xs.length != ys.length) xs.length - ys.length else xs.compareTo(ys)
            if (order != 0) return order
        } else {
            val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (order != 0) return order
            i++
            j++
        }
    }
    val rest = (a.length - i) - (b.length - j)
    return if (rest != 0) rest else a.compareTo(b)
}

private fun Char.isAsciiDigit() = this in '0'..'9'

private fun String.digitsFrom(start: Int): String {
    var end = start
    while (end < length && this[end].isAsciiDigit()) end++
    return substring(start, end)
}
