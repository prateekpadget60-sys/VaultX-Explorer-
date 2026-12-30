package com.vaultx.explorer.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class StorageSummaryTest {
    private fun item(path: String, size: Long) = FileItem(File(path), false, size, 0)

    @Test fun `counts and sizes are added up per category`() {
        val s = summarize(listOf(item("/s/a.jpg", 10), item("/s/b.png", 5), item("/s/c.pdf", 1)))
        assertEquals(Measure(2, 15), s[FileCategory.PHOTO])
        assertEquals(Measure(1, 1), s[FileCategory.DOCUMENT])
    }

    @Test fun `hidden folders and the bin are left out of the index`() {
        val items = listOf(item("/s/.thumbs/a.jpg", 1), item("/s/$TRASH_FOLDER/files/1/a.jpg", 1), item("/s/v1.2/a.jpg", 1))
        assertEquals(listOf("/s/v1.2/a.jpg"), items.filterNot { it.file.isInHiddenPlace }.map { it.file.path })
    }

    @Test fun `bar segments cover the used space exactly`() {
        val s = summarize(listOf(item("/s/a.jpg", 30), item("/s/b.mp4", 20)))
        val segments = storageSegments(s, usedBytes = 100)
        assertEquals(listOf(FileCategory.PHOTO to 30L, FileCategory.VIDEO to 20L, FileCategory.OTHER to 50L), segments)
    }

    @Test fun `media larger than the used space never makes a negative segment`() {
        val s = summarize(listOf(item("/s/a.jpg", 30)))
        assertEquals(listOf(FileCategory.PHOTO to 30L), storageSegments(s, usedBytes = 10))
    }
}
