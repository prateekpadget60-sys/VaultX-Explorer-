package com.vaultx.explorer.core

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DuplicatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    @Before fun setUp() { root = tmp.newFolder("phone") }

    private fun file(path: String, bytes: ByteArray, modified: Long = 1_600_000_000_000) =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes); setLastModified(modified) }
    private fun file(path: String, text: String, modified: Long = 1_600_000_000_000) = file(path, text.toByteArray(), modified)
    private fun names(groups: List<DuplicateGroup>) = groups.map { g -> g.files.map { it.file.relativeTo(root).path } }
    private fun find() = findDuplicates(listOf(root))

    @Test fun `identical files are grouped with the oldest first and the biggest waste on top`() {
        file("new.jpg", "same", 2_000_000); file("DCIM/old.jpg", "same", 1_000_000)
        file("a.mp4", "larger file"); file("b.mp4", "larger file"); file("other", "diff")
        assertEquals(listOf(listOf("a.mp4", "b.mp4"), listOf("DCIM/old.jpg", "new.jpg")), names(find()))
    }

    @Test fun `a difference in the middle of a large file is noticed`() {
        val data = ByteArray(200_000) { it.toByte() }
        file("a", data); file("b", data.copyOf().also { it[100_000]++ }); file("c", data)
        assertEquals(listOf(listOf("a", "c")), names(find()))
    }

    @Test fun `files around the sample size are compared fully`() {
        for (size in listOf(1, 16_384, 16_385, 32_768, 32_769)) {
            root.listFiles()!!.forEach { it.delete() }
            val data = ByteArray(size)
            file("a", data); file("b", data); file("c", data.copyOf().also { it[size / 2] = 1 })
            assertEquals("$size", listOf(listOf("a", "b")), names(find()))
        }
    }

    @Test fun `empty files, hidden files and the trash are left out`() {
        file("a", ""); file("b", ""); file(".h/a", "x"); file("y", "x"); file("$TRASH_FOLDER/files/1/y", "x")
        assertTrue(find().isEmpty())
    }

    @Test fun `the scan can be cancelled`() {
        file("a", "x"); file("b", "x")
        assertThrows(CancellationException::class.java) { findDuplicates(listOf(root)) { throw CancellationException() } }
    }

    @Test fun `the last copy is never deleted`() {
        val a = file("a", "same"); val b = file("b", "same"); val c = file("c", "same")
        val groups = find()
        assertEquals(listOf(b, c), safeToDelete(groups, setOf(b.path, c.path)))
        assertTrue(safeToDelete(groups, setOf(a.path, b.path, c.path)).isEmpty())
        // The copy that was to stay has changed since the scan.
        a.writeText("edited!")
        assertTrue(safeToDelete(groups, setOf(b.path, c.path)).isEmpty())
        assertEquals(listOf(b), safeToDelete(groups, setOf(b.path)))
    }

    @Test fun `deleted files leave the list`() {
        val a = file("a", "same"); file("b", "same"); file("c", "same")
        val groups = find()
        a.delete()
        assertEquals(listOf(listOf("b", "c")), names(stillDuplicates(groups)))
        File(root, "b").delete()
        assertTrue(stillDuplicates(groups).isEmpty())
    }
}
