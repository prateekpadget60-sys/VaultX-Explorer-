package com.vaultx.explorer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CancellationException

class SearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = Instant.parse("2026-12-31T04:00:00Z").toEpochMilli()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun item(name: String, size: Long = 1, age: Long = 0, folder: Boolean = false) = FileItem(File("/s/$name"), folder, size, now - age)

    private fun find(items: List<FileItem>, text: String = "", filter: SearchFilter = SearchFilter(), order: SearchOrder = SearchOrder.BEST) =
        searchIn(items, SearchRequest(text, filter, order), now, zone).map { it.name }

    private fun names(vararg names: String) = names.map { item(it) }

    @Test fun `words match in any order and any case`() {
        assertEquals(listOf("Holiday_in_GOA.mp4"), find(names("Holiday_in_GOA.mp4", "holiday.jpg", "goa.jpg"), "goa holiday"))
    }

    @Test fun `accents do not matter, in either direction`() {
        assertEquals(listOf("Résumé.pdf"), find(names("Résumé.pdf"), "resume"))
        assertEquals(listOf("resume.pdf"), find(names("resume.pdf"), "résumé"))
    }

    @Test fun `scripts whose letters come apart stay exact`() {
        assertEquals(listOf("한국.txt"), find(names("한국.txt", "하늘.txt"), "한"))
        assertEquals(listOf("बिल.pdf"), find(names("बिल.pdf", "बाल.pdf"), "बिल"))
    }

    @Test fun `an extension is part of the name`() {
        assertEquals(listOf("bill.pdf"), find(names("bill.pdf", "bill.txt"), "bill pdf"))
    }

    @Test fun `the start of a name comes before the start of a word, then the middle of one`() {
        val items = names("handbill.pdf", "my bill.pdf", "bill.pdf")
        assertEquals(listOf("bill.pdf", "my bill.pdf", "handbill.pdf"), find(items, "bill"))
    }

    @Test fun `equal fits come newest first`() {
        assertEquals(listOf("bill 1", "bill 2"), find(listOf(item("bill 2", age = 9), item("bill 1", age = 1)), "bill"))
    }

    @Test fun `results can be put in another order`() {
        val items = listOf(item("a10", size = 5, age = 3), item("a9", size = 9, age = 2), item("ba", size = 7, age = 1))
        assertEquals(listOf("ba", "a9", "a10"), find(items, "a", order = SearchOrder.NEWEST))
        assertEquals(listOf("a9", "ba", "a10"), find(items, "a", order = SearchOrder.LARGEST))
        assertEquals(listOf("a9", "a10", "ba"), find(items, "a", order = SearchOrder.NAME))
    }

    @Test fun `no words and no filter find nothing`() {
        assertEquals(emptyList<String>(), find(names("a b.txt"), "  "))
    }

    @Test fun `types leave out folders with names like files`() {
        val items = listOf(item("a.zip"), item("old.zip", folder = true), item("b.apk"))
        assertEquals(listOf("a.zip"), find(items, filter = SearchFilter(FileKind.ARCHIVE)))
        assertEquals(listOf("old.zip"), find(items, filter = SearchFilter(FileKind.FOLDER)))
        assertEquals(listOf("b.apk"), find(items, filter = SearchFilter(FileKind.APP)))
    }

    @Test fun `today starts at midnight where the phone is`() {
        // It is 9:30 in India.
        val items = listOf(item("morning", age = 9 * hour), item("yesterday", age = 10 * hour))
        assertEquals(listOf("morning"), find(items, filter = SearchFilter(age = FileAge.TODAY)))
    }

    @Test fun `dates cover their days`() {
        val items = listOf(item("d6", age = 6 * day), item("d29", age = 29 * day), item("d300", age = 300 * day), item("d400", age = 400 * day))
        assertEquals(listOf("d6"), find(items, filter = SearchFilter(age = FileAge.WEEK)))
        assertEquals(listOf("d6", "d29"), find(items, filter = SearchFilter(age = FileAge.MONTH)))
        assertEquals(listOf("d6", "d29", "d300"), find(items, filter = SearchFilter(age = FileAge.YEAR)))
        assertEquals(listOf("d400"), find(items, filter = SearchFilter(age = FileAge.OLDER)))
    }

    @Test fun `sizes meet without a gap, start with the largest and leave out folders`() {
        val items = listOf(item("s", 999_999), item("m", 1_000_000), item("l", 100_000_000), item("h", 2_000_000_000), item("dir", 0, folder = true))
        assertEquals(listOf("s"), find(items, filter = SearchFilter(size = FileSize.SMALL)))
        assertEquals(listOf("m"), find(items, filter = SearchFilter(size = FileSize.MEDIUM)))
        assertEquals(listOf("h", "l"), find(items, filter = SearchFilter(size = FileSize.LARGE)))
        assertEquals(listOf("h"), find(items, filter = SearchFilter(size = FileSize.HUGE)))
    }

    @Test fun `words and filters add up`() {
        val items = listOf(item("goa.mp4", 200_000_000), item("goa.jpg", 200_000_000), item("goa small.mp4"))
        assertEquals(listOf("goa.mp4"), find(items, "goa", SearchFilter(FileKind.VIDEO, FileAge.WEEK, FileSize.LARGE)))
    }

    @Test fun `marks sit on the words, at the start of a word if there is a choice`() {
        assertEquals(listOf(9 until 13), NameWords("BILL").placesIn("handbill bill.pdf"))
        assertEquals(listOf(0 until 6), NameWords("resume").placesIn("Résumé.pdf"))
    }

    @Test fun `a search that is out of date can be stopped`() {
        assertThrows(CancellationException::class.java) {
            searchIn(names("a"), SearchRequest("a")) { throw CancellationException() }
        }
    }

    @Test fun `folders are read all the way down, without hidden files and trash`() {
        fun file(path: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText("x") }
        file("a/b/pic.jpg"); file(".thumbs/pic.jpg"); file("$TRASH_FOLDER/files/1/pic.jpg")
        fun found(hidden: Boolean) = filesUnder(tmp.root, hidden).map { it.file.relativeTo(tmp.root).path }.toSet()
        assertEquals(setOf("a", "a/b", "a/b/pic.jpg"), found(false))
        assertEquals(setOf("a", "a/b", "a/b/pic.jpg", ".thumbs", ".thumbs/pic.jpg"), found(true))
    }

    @Test fun `recent searches keep the last few, each once`() {
        assertEquals(listOf("Bill", "goa"), listOf("goa", "bill").withRecent(" Bill "))
        assertEquals(listOf("goa"), listOf("goa").withRecent("b"))
        assertEquals(RECENT_SEARCHES, (1..20).fold(emptyList<String>()) { all, n -> all.withRecent("search $n") }.size)
    }
}
