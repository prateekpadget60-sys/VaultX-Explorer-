package com.vaultx.explorer.core.remote

import com.vaultx.explorer.core.PARTIAL_COPY
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/** Everything a user can do on a server, against any server. [folder] is an empty one on it, [phone] an empty one here. */
fun exercise(folder: String, phone: File, open: () -> RemoteStorage) {
    val from = File(phone, "from").apply { mkdirs() }
    val to = File(phone, "to").apply { mkdirs() }
    val photo = File(from, "Größe – 写真 1.jpg").apply { writeBytes(ByteArray(3_000_000) { (it * 31).toByte() }) }
    photo.setLastModified(1_600_000_000_000)
    val tree = File(from, "Trip #1").apply { File(this, "deep/er").mkdirs() }
    File(tree, "a.txt").writeText("a")
    File(tree, "deep/er/empty.txt").writeText("")

    fun names(ref: String) = open().use { s -> s.list(ref).map { it.name }.toSet() }
    fun item(ref: String, name: String) = open().use { s -> s.list(ref).single { it.name == name } }

    var seen = 0L
    val sent = open().use { it.upload(listOf(photo, tree, File(from, "gone")), folder) { p -> seen = p.bytesDone } }
    assertEquals(listOf(photo, tree), sent.done)
    assertEquals(1, sent.failed)
    assertEquals(RemoteProblem.MISSING, sent.problem)
    assertEquals(3_000_001, seen)
    assertEquals(setOf(photo.name, "Trip #1"), names(folder))
    assertEquals(3_000_000, item(folder, photo.name).size)

    // A second upload keeps the first.
    open().use { it.upload(listOf(photo), folder) }
    assertEquals(setOf(photo.name, "Größe – 写真 1 (1).jpg", "Trip #1"), names(folder))

    val got = open().use { it.download(it.list(folder), to) }
    assertNull(got.problem)
    assertArrayEquals(photo.readBytes(), File(to, photo.name).readBytes())
    assertEquals("a", File(to, "Trip #1/a.txt").readText())
    assertEquals(0, File(to, "Trip #1/deep/er/empty.txt").length())
    open().use { it.download(listOf(item(folder, photo.name)), to) }
    assertEquals(4, to.list()!!.size)

    // Stopping halfway leaves nothing, here or there.
    val stop = { throw CancellationException() }
    val before = names(folder)
    try {
        open().use { it.upload(listOf(photo), folder) { p -> if (p.bytesDone > 500_000) stop() } }
        fail()
    } catch (_: CancellationException) {
    }
    assertEquals(before, names(folder))
    try {
        open().use { s -> s.download(listOf(s.list(folder).first { it.size > 0 }), to) { p -> if (p.bytesDone > 500_000) stop() } }
        fail()
    } catch (_: CancellationException) {
    }
    assertTrue(to.list()!!.none { it.startsWith(PARTIAL_COPY) })

    open().use { s ->
        val made = s.createFolder(folder, "New")
        assertTrue(made.isDirectory && s.list(made.ref).isEmpty())
        try {
            s.rename(folder, made, "Trip #1")
            fail("replaced a folder")
        } catch (e: RemoteException) {
            assertEquals(RemoteProblem.TAKEN, e.problem)
        }
        s.rename(folder, made, "Newer")
        s.rename(folder, s.list(folder).single { it.name == photo.name }, "b.jpg")
        assertTrue(s.list(folder).map { it.name }.containsAll(listOf("Newer", "b.jpg")))
        s.list(folder).forEach(s::delete)
        assertEquals(emptyList<RemoteItem>(), s.list(folder))
        try {
            s.list("$folder/gone")
            fail("listed a missing folder")
        } catch (e: RemoteException) {
            assertTrue(e.problem == RemoteProblem.MISSING || e.problem == RemoteProblem.REFUSED)
        }
    }
    assertFalse(File(to, "gone").exists())
}

fun problemOf(action: () -> Unit): RemoteException {
    try {
        action()
    } catch (e: RemoteException) {
        return e
    }
    throw AssertionError("Nothing went wrong")
}
