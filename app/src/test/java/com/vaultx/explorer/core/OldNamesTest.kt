package com.vaultx.explorer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OldNamesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root

    private fun file(path: String, text: String = "x") = File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun `deleted files from before the new name can still be restored`() {
        val entry = TrashBin(root).put(file("Download/a.txt", "hello"))
        File(root, TRASH_FOLDER).renameTo(File(root, OLD_TRASH_FOLDER))
        adoptOldFolders(listOf(root))
        assertFalse(File(root, OLD_TRASH_FOLDER).exists())
        val bin = TrashBin(root)
        assertEquals(listOf(entry.id), bin.entries().map { it.id })
        assertEquals("hello", bin.restore(bin.entries().single()).readText())
        assertTrue(File(root, "Download/a.txt").exists())
    }

    @Test fun `archived files from before the new name keep their place and count as compressed`() {
        file("$OLD_ARCHIVE_FOLDER/Download/a.txt.vaultx.zip"); file("$OLD_ARCHIVE_FOLDER/Download/b.zip")
        adoptOldFolders(listOf(root))
        val entries = Archive({ listOf(root) }, arrivedAt = { 0 }).entries().associateBy { it.original.relativeTo(root).path }
        assertEquals(setOf("Download/a.txt", "Download/b.zip"), entries.keys)
        assertTrue(entries.getValue("Download/a.txt").packed); assertFalse(entries.getValue("Download/b.zip").packed)
    }

    @Test fun `a new folder that exists already is left alone`() {
        file("$OLD_TRASH_FOLDER/old"); file("$TRASH_FOLDER/new")
        adoptOldFolders(listOf(root))
        assertTrue(File(root, "$OLD_TRASH_FOLDER/old").exists()); assertTrue(File(root, "$TRASH_FOLDER/new").exists())
    }
}
