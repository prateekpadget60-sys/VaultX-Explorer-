package com.vaultx.explorer.core

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TrashBinTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private var now = 1_000_000_000_000L
    private lateinit var bin: TrashBin
    private val day = 24 * 60 * 60 * 1000L

    @Before fun setUp() { root = tmp.newFolder("volume"); bin = TrashBin(root, { now }) }

    private fun file(path: String, text: String = path) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun `a trashed file is gone from its folder and listed in the bin`() {
        val f = file("Download/a.pdf", "12345"); bin.put(f)
        assertFalse(f.exists())
        val e = bin.entries().single()
        assertEquals("a.pdf", e.name); assertEquals(f, e.original); assertEquals(5, e.size); assertEquals(now, e.deletedAt)
    }

    @Test fun `the bin is hidden from the gallery`() {
        bin.put(file("a.jpg"))
        assertTrue(File(root, "$TRASH_FOLDER/.nomedia").exists())
    }

    @Test fun `restore puts the file back, making its folder again`() {
        val f = file("Trip/a.jpg", "pic"); val e = bin.put(f); File(root, "Trip").delete()
        assertEquals(f, bin.restore(e))
        assertEquals("pic", f.readText()); assertTrue(bin.entries().isEmpty())
    }

    @Test fun `restore keeps a newer file with the same name`() {
        val f = file("a.txt", "old"); val e = bin.put(f); f.writeText("new")
        val restored = bin.restore(e)
        assertEquals("new", f.readText()); assertEquals("a (1).txt", restored.name); assertEquals("old", restored.readText())
    }

    @Test fun `folders go in and come back whole`() {
        file("d/x/1", "one"); file("d/2", "two")
        val e = bin.put(File(root, "d"))
        assertTrue(e.isDirectory); assertEquals(6, e.size)
        bin.restore(e)
        assertEquals("one", File(root, "d/x/1").readText())
    }

    @Test fun `two files with one name can both be in the bin`() {
        val f = file("a", "1"); bin.put(f); f.writeText("2"); bin.put(f)
        assertEquals(setOf("1", "2"), bin.entries().map { it.stored.readText() }.toSet())
    }

    @Test fun `newest deletions come first`() {
        bin.put(file("old")); now += 1; bin.put(file("new"))
        assertEquals(listOf("new", "old"), bin.entries().map { it.name })
    }

    @Test fun `files expire after 30 days and not before`() {
        bin.put(file("a")); now += 30 * day - 1
        assertEquals(0, bin.purgeExpired())
        now += 1
        assertEquals(1, bin.purgeExpired()); assertTrue(bin.entries().isEmpty())
    }

    @Test(timeout = 10_000) fun `looking for expired files does not read the records of the others`() {
        val e = bin.put(file("a")); blockReading(File(root, "$TRASH_FOLDER/info/${e.id}"))
        now += 29 * day
        assertEquals(0, bin.purgeExpired())
    }

    @Test fun `a clock set back does not expire anything`() {
        bin.put(file("a")); now -= 400 * day
        assertEquals(0, bin.purgeExpired())
    }

    @Test fun `delete removes the file for good`() {
        val e = bin.put(file("a")); bin.delete(e)
        assertTrue(bin.entries().isEmpty()); assertFalse(e.stored.exists())
    }

    @Test fun `a file whose record is damaged can still be restored and never expires`() {
        val e = bin.put(file("a.txt", "x")); File(root, "$TRASH_FOLDER/info/${e.id}").writeText("\\u12")
        now += 400 * day
        assertEquals(0, bin.purgeExpired())
        assertEquals("x", bin.restore(bin.entries().single()).readText())
        assertTrue(File(root, "Restored/a.txt").exists())
    }

    @Test fun `when moving is refused the file is copied into the bin`() {
        val f = file("a", "x")
        val e = TrashBin(root, { now }, rename = { a, b -> a.parentFile == b.parentFile && a.renameTo(b) }).put(f)
        assertFalse(f.exists()); assertEquals("x", e.stored.readText())
    }

    @Test fun `a missing file is an error and leaves nothing behind`() {
        assertThrows(IOException::class.java) { bin.put(File(root, "gone")) }
        assertTrue(bin.entries().isEmpty())
    }

    @Test fun `the bin and the volume itself cannot be trashed`() {
        bin.put(file("a"))
        assertThrows(IOException::class.java) { bin.put(root) }
        assertThrows(IOException::class.java) { bin.put(File(root, TRASH_FOLDER)) }
        assertThrows(IOException::class.java) { bin.put(bin.entries().single().stored) }
        assertThrows(IOException::class.java) { bin.put(tmp.newFile("elsewhere")) }
    }

    @Test fun `names with accents and newlines keep their path`() {
        val f = file("हिन्दी/a = b #1.txt"); bin.put(f)
        assertEquals(f, bin.entries().single().original)
    }
}

/** Replaces [record] with a pipe. Reading it then takes until someone writes to it, like a very slow memory card. */
fun blockReading(record: File) {
    record.delete()
    assertEquals(0, ProcessBuilder("mkfifo", record.path).start().waitFor())
}

class DaysLeftTest {
    private fun entry(deletedAt: Long?) = TrashEntry("1", "a", File("/v/a"), deletedAt, 0, false, File("/v/a"))

    @Test fun `counts down from 30 and never shows zero before it expires`() {
        assertEquals(30, entry(0).daysLeft(0))
        assertEquals(1, entry(0).daysLeft(30 * DAY_MILLIS - 1))
        assertEquals(0, entry(0).daysLeft(31 * DAY_MILLIS))
    }

    @Test fun `stays within 30 when the clock was set back`() = assertEquals(30, entry(100 * DAY_MILLIS).daysLeft(0))

    @Test fun `is unknown without a date`() = assertNull(entry(null).daysLeft(0))
}
