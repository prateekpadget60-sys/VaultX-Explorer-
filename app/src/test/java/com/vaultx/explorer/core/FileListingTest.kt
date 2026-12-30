package com.vaultx.explorer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileListingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, size: Int = 0, modified: Long = 1_000_000) =
        File(tmp.root, name).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size))
            setLastModified(modified)
        }

    private fun names(sort: SortOrder = SortOrder(), hidden: Boolean = false) =
        listFolder(tmp.root, sort, hidden).map { it.name }

    @Test fun `folders come before files and names ignore case`() {
        file("banana.txt"); file("Apple.txt"); tmp.newFolder("zoo")
        assertEquals(listOf("zoo", "Apple.txt", "banana.txt"), names())
    }

    @Test fun `numbers in names sort by value`() {
        file("IMG 10.jpg"); file("IMG 9.jpg"); file("IMG 100.jpg")
        assertEquals(listOf("IMG 9.jpg", "IMG 10.jpg", "IMG 100.jpg"), names())
    }

    @Test fun `numbers too long for a Long still sort`() {
        file("99999999999999999999999.txt"); file("100000000000000000000000.txt")
        assertEquals(listOf("99999999999999999999999.txt", "100000000000000000000000.txt"), names())
    }

    @Test fun `largest first keeps folders on top`() {
        file("small", 1); file("big", 9); tmp.newFolder("dir")
        assertEquals(listOf("dir", "big", "small"), names(SortOrder(SortBy.SIZE, descending = true)))
    }

    @Test fun `newest first`() {
        file("old", modified = 1_000_000); file("new", modified = 9_000_000)
        assertEquals(listOf("new", "old"), names(SortOrder(SortBy.DATE, descending = true)))
    }

    @Test fun `type groups by extension`() {
        file("a.txt"); file("b.jpg"); file("c.txt")
        assertEquals(listOf("b.jpg", "a.txt", "c.txt"), names(SortOrder(SortBy.TYPE)))
    }

    @Test fun `hidden files show only when asked for`() {
        file(".secret"); file("open")
        assertEquals(listOf("open"), names())
        assertEquals(listOf(".secret", "open"), names(hidden = true))
    }

    @Test fun `the trash folder never shows`() {
        tmp.newFolder(TRASH_FOLDER); file("open")
        assertEquals(listOf("open"), names(hidden = true))
    }

    @Test fun `a folder that cannot be read is an error and not an empty list`() {
        assertThrows(UnreadableFolderException::class.java) {
            listFolder(File(tmp.root, "missing"), SortOrder(), false)
        }
    }

    @Test fun `search looks in subfolders and ignores case`() {
        file("Holiday.JPG"); file("trips/goa holiday.mp4"); file("notes.txt"); tmp.newFolder("holidays")
        val found = searchFiles(tmp.root, "holiday", false).map { it.name }.toSet()
        assertEquals(setOf("Holiday.JPG", "goa holiday.mp4", "holidays"), found)
    }

    @Test fun `search skips hidden folders and trash`() {
        file(".thumbs/pic.jpg"); file("$TRASH_FOLDER/files/1/pic.jpg"); file("pic.jpg")
        assertEquals(1, searchFiles(tmp.root, "pic", false).count())
        assertEquals(2, searchFiles(tmp.root, "pic", true).count())
    }

    @Test fun `search for spaces finds nothing`() {
        file("a b.txt")
        assertEquals(0, searchFiles(tmp.root, "  ", false).count())
    }

    @Test fun `measure adds up everything inside`() {
        file("dir/a", 10); file("dir/sub/b", 5); file("c", 1)
        assertEquals(Measure(3, 16), measure(listOf(File(tmp.root, "dir"), File(tmp.root, "c"))))
    }

    @Test fun `categories come from the extension`() {
        assertEquals(FileCategory.PHOTO, FileCategory.of("a.HEIC"))
        assertEquals(FileCategory.VIDEO, FileCategory.of("a.mp4"))
        assertEquals(FileCategory.AUDIO, FileCategory.of("voice.opus"))
        assertEquals(FileCategory.DOCUMENT, FileCategory.of("bill.pdf"))
        assertEquals(FileCategory.APP, FileCategory.of("x.apk"))
        assertEquals(FileCategory.ARCHIVE, FileCategory.of("x.tar.gz"))
        assertEquals(FileCategory.OTHER, FileCategory.of("README"))
    }
}
