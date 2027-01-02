package com.vaultx.explorer.core.remote

import com.vaultx.explorer.core.PARTIAL_COPY
import com.vaultx.explorer.core.TransferProgress
import com.vaultx.explorer.core.freeName
import com.vaultx.explorer.core.measure
import java.io.File
import java.io.IOException
import java.util.UUID

/** [done] are the files on the phone: the new ones after a download, the originals after an upload. */
data class RemoteResult(val done: List<File>, val failed: Int, val problem: RemoteProblem?)

/** Deeper than any real folder. A link on the server that points to a folder above it would never end. */
private const val MAX_DEPTH = 60

private class Node(val item: RemoteItem, val children: List<Node>) {
    val bytes: Long get() = if (item.isDirectory) children.sumOf { it.bytes } else item.size
}

private class Counter(private val report: (TransferProgress) -> Unit) {
    var total = 0L
    private var done = 0L
    fun add(bytes: Long, name: String) {
        done += bytes
        report(TransferProgress(done, maxOf(total, done), name))
    }
}

/**
 * Copies [items] into [destination]. Names already used there are kept, and the new file gets a number.
 * To cancel, throw a CancellationException from [onProgress]. Nothing half finished is left behind.
 */
fun RemoteStorage.download(
    items: List<RemoteItem>,
    destination: File,
    usableSpace: (File) -> Long = File::getUsableSpace,
    onProgress: (TransferProgress) -> Unit = {},
): RemoteResult {
    val counter = Counter(onProgress)
    return forEachItem(items) { item ->
        counter.add(0, item.name)
        val tree = readTree(item, 0) { counter.add(0, it) }
        counter.total += tree.bytes
        if (tree.bytes > usableSpace(destination)) throw RemoteException(RemoteProblem.NO_SPACE)
        val partial = File(destination, PARTIAL_COPY + UUID.randomUUID())
        try {
            fetch(tree, partial, counter)
            val target = freeName(destination, safeName(item.name))
            if (!partial.renameTo(target)) throw IOException("Cannot write $target")
            target
        } finally {
            if (partial.exists()) partial.deleteRecursively()
        }
    }
}

private fun RemoteStorage.readTree(item: RemoteItem, depth: Int, onVisit: (String) -> Unit): Node {
    onVisit(item.name)
    if (!item.isDirectory) return Node(item, emptyList())
    if (depth > MAX_DEPTH) throw RemoteException(RemoteProblem.OTHER)
    return Node(item, list(item.ref).map { readTree(it, depth + 1, onVisit) })
}

private fun RemoteStorage.fetch(node: Node, target: File, counter: Counter) {
    if (node.item.isDirectory) {
        if (!target.mkdirs()) throw IOException("Cannot create $target")
        // Two names can become the same once they are made safe, and cloud storage allows equal names.
        node.children.forEach { fetch(it, freeName(target, safeName(it.item.name)), counter) }
    } else {
        target.outputStream().use { out -> read(node.item, out) { counter.add(it, node.item.name) } }
    }
    if (node.item.modifiedAt > 0) target.setLastModified(node.item.modifiedAt)
}

/** Copies [files] into [folder] on the server, under a new name where one is taken. */
fun RemoteStorage.upload(files: List<File>, folder: String, onProgress: (TransferProgress) -> Unit = {}): RemoteResult {
    val counter = Counter(onProgress)
    counter.total = measure(files).bytes
    val names = try {
        // Many servers ignore case.
        list(folder).mapTo(mutableSetOf()) { it.name.lowercase() }
    } catch (e: RemoteException) {
        return RemoteResult(emptyList(), files.size, e.problem)
    }
    return forEachItem(files) { file ->
        counter.add(0, file.name)
        if (!file.exists()) throw RemoteException(RemoteProblem.MISSING)
        val name = freeName(safeName(file.name)) { it.lowercase() in names }
        send(file, folder, name, counter)
        names += name.lowercase()
        file
    }
}

private fun RemoteStorage.send(file: File, folder: String, name: String, counter: Counter) {
    if (!file.isDirectory) {
        file.inputStream().use { input -> write(folder, name, input, file.length(), file.lastModified()) { counter.add(it, file.name) } }
        return
    }
    val created = createFolder(folder, name)
    var complete = false
    try {
        val names = mutableSetOf<String>()
        for (child in file.listFiles() ?: throw IOException("Cannot read $file")) {
            val childName = freeName(safeName(child.name)) { it.lowercase() in names }
            names += childName.lowercase()
            send(child, created.ref, childName, counter)
        }
        complete = true
    } finally {
        // Half a folder looks just like a whole one.
        if (!complete) runCatching { delete(created) }
    }
}

/** Goes on after a problem with one file, and stops once the connection itself has failed. */
private fun <T> forEachItem(items: List<T>, action: (T) -> File): RemoteResult {
    val done = mutableListOf<File>()
    var problem: RemoteProblem? = null
    for (item in items) {
        val failure = try {
            done += action(item)
            continue
        } catch (e: RemoteException) {
            e.problem
        } catch (_: IOException) {
            RemoteProblem.OTHER
        } catch (_: SecurityException) {
            RemoteProblem.OTHER
        }
        problem = problem ?: failure
        if (!failure.isAboutOneFile) {
            problem = failure
            break
        }
    }
    return RemoteResult(done, items.size - done.size, problem)
}

/** Reads until the end, telling [onBytes] about every step. */
internal fun java.io.InputStream.pump(target: java.io.OutputStream, onBytes: (Long) -> Unit) {
    val buffer = ByteArray(128 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        target.write(buffer, 0, read)
        onBytes(read.toLong())
    }
}
