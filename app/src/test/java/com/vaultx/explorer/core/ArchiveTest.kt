package com.vaultx.explorer.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: File
    private lateinit var card: File
    private lateinit var roots: List<File>
    private val now = 1_800_000_000_000L
    private var arrived = 0L
    private var renames = true
    private var removes = true
    private var space = Long.MAX_VALUE
    private val archive by lazy {
        Archive({ roots }, { now }, { arrived }, { a, b -> (renames || a.name.startsWith(PARTIAL_COPY)) && a.renameTo(b) }, { space }, { removes && it.delete() })
    }

    @Before fun setUp() {
        phone = tmp.newFolder("phone"); card = tmp.newFolder("card")
        roots = listOf(phone, card)
    }

    private fun file(path: String, days: Int = 400, text: String = path, root: File = phone) = File(root, path).apply {
        parentFile!!.mkdirs(); writeText(text); setLastModified(now - days * DAY_MILLIS)
    }

    private fun plan(vararg folders: String, days: Int = 180, compress: Boolean = false, card: File? = null) =
        ArchivePlan(true, folders.map { File(phone, it) }.toSet(), days, compress, card)

    private fun run(plan: ArchivePlan, kept: Set<String> = emptySet()) = archive.run(plan, kept) {}
    private fun found(plan: ArchivePlan) = archive.findOld(plan, emptySet()).map { it.file.relativeTo(phone).path }.toSet()
    private fun everything() = tmp.root.walk().filter { it.isFile }.map { it.relativeTo(tmp.root).path }.toSet()

    @Test fun `only old files in the chosen folders are found`() {
        file("Download/old.txt", 181); file("Download/new.txt", 179); file("Download/a/deep.txt", 181); file("Other/old.txt")
        file("Download/.hidden"); file("Download/.cache/x.txt")
        assertEquals(setOf("Download/old.txt", "Download/a/deep.txt"), found(plan("Download", "Download/a")))
    }

    @Test fun `a file with an old date that only just arrived stays`() {
        file("Download/old.txt")
        arrived = now - 6 * DAY_MILLIS
        assertTrue(found(plan("Download")).isEmpty())
        arrived = now - 7 * DAY_MILLIS
        assertEquals(1, found(plan("Download")).size)
    }

    @Test fun `a file without a date stays`() {
        file("Download/x.txt").setLastModified(0)
        assertTrue(found(plan("Download")).isEmpty())
    }

    @Test fun `whole volumes, app folders, the trash and the archive are off limits`() {
        for (path in listOf("", "Android", "Android/data/app", "Android/obb/x", "Android/media", ARCHIVE_FOLDER, "$ARCHIVE_FOLDER/Download", "$TRASH_FOLDER/files")) {
            file("$path/f.txt".trimStart('/'))
            assertFalse(path, archive.canArchive(File(phone, path)))
            assertTrue(path, archive.findOld(File(phone, path), 30, emptySet()).isEmpty())
        }
        assertFalse(archive.canArchive(tmp.root))
        assertTrue(archive.canArchive(File(phone, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images")))
    }

    @Test fun `files go to the archive with their folders and dates, and come back`() {
        val a = file("Download/a/x.txt", text = "one"); val b = file("Download/x.txt", text = "two")
        val dates = listOf(a, b).map { it.lastModified() }
        val run = run(plan("Download"))
        assertEquals(2, run.stored.size); assertEquals(0L, run.freed)
        assertEquals("one", File(phone, "$ARCHIVE_FOLDER/Download/a/x.txt").readText())
        assertFalse(a.exists() || b.exists())
        val entries = archive.entries()
        assertEquals(setOf(a, b), entries.map { it.original }.toSet())
        entries.forEach { archive.restore(it) }
        assertEquals(listOf("one", "two"), listOf(a, b).map { it.readText() })
        assertEquals(dates, listOf(a, b).map { it.lastModified() })
        assertFalse(File(phone, ARCHIVE_FOLDER).exists())
    }

    @Test fun `what compresses well takes less space and comes back the same`() {
        val text = "line of a log\n".repeat(5_000)
        val log = file("Download/app.log", text = text); val date = log.lastModified()
        val run = run(plan("Download", compress = true))
        val entry = archive.entries().single()
        assertTrue(entry.packed); assertEquals(log, entry.original); assertEquals(date, entry.modifiedAt)
        assertEquals(text.length - entry.size, run.freed); assertTrue(run.freed > 60_000)
        assertFalse(log.exists())
        archive.restore(entry)
        assertEquals(text, log.readText()); assertEquals(date, log.lastModified())
        assertEquals(setOf("phone/Download/app.log"), everything())
    }

    @Test fun `photos, small files and the user's own zips are archived as they are`() {
        val long = "x".repeat(50_000)
        file("Download/p.jpg", text = long); file("Download/own.zip", text = long); file("Download/s.txt", text = "small")
        val noise = ByteArray(50_000).also { java.util.Random(1).nextBytes(it) }
        file("Download/noise.bin").apply { writeBytes(noise); setLastModified(1_000_000) }
        run(plan("Download", compress = true))
        assertEquals(setOf("p.jpg", "own.zip", "s.txt", "noise.bin"), archive.entries().map { it.stored.name }.toSet())
        assertTrue(archive.entries().none { it.packed })
    }

    @Test fun `a second file with the same path does not replace the first`() {
        val long = "x".repeat(50_000)
        file("Download/a.txt", text = long); run(plan("Download", compress = true))
        file("Download/a.txt", text = "2"); run(plan("Download", compress = true))
        assertEquals(setOf("a.txt", "a (1).txt"), archive.entries().map { it.original.name }.toSet())
    }

    @Test fun `restoring does not replace a newer file`() {
        val a = file("Download/a.txt", text = "old"); run(plan("Download"))
        file("Download/a.txt", text = "new")
        val back = archive.restore(archive.entries().single())
        assertEquals("a (1).txt", back.name); assertEquals("old", back.readText()); assertEquals("new", a.readText())
    }

    @Test fun `the phone's files can go to a memory card and back, those of the card stay on it`() {
        renames = false
        val a = file("Download/a.txt"); val b = file("Pics/b.txt", root = card)
        val run = run(ArchivePlan(true, setOf(File(phone, "Download"), File(card, "Pics")), 180, false, card))
        assertEquals(setOf("card/$ARCHIVE_FOLDER/From phone/Download/a.txt", "card/$ARCHIVE_FOLDER/Pics/b.txt"), everything())
        assertEquals("Download/a.txt".length.toLong(), run.freed)
        assertEquals(setOf(a, b), archive.entries().map { it.original }.toSet())
        archive.entries().forEach { archive.restore(it) }
        assertEquals(setOf("phone/Download/a.txt", "card/Pics/b.txt"), everything())
    }

    @Test fun `nothing moves while the memory card is out`() {
        file("Download/a.txt"); roots = listOf(phone)
        val run = run(plan("Download", card = card))
        assertEquals(1, run.failed); assertEquals(setOf("phone/Download/a.txt"), everything())
    }

    @Test fun `a full card leaves the originals alone`() {
        file("Download/a.txt"); space = 3
        val run = run(plan("Download", card = card, compress = true))
        assertTrue(run.noSpace); assertEquals(1, run.failed); assertEquals(setOf("phone/Download/a.txt"), everything())
    }

    @Test fun `stopping halfway through a file keeps the original and no leftovers`() {
        for (compress in listOf(false, true)) {
            renames = false
            val a = file("Download/a.txt", text = "x".repeat(900_000))
            val run = archive.run(plan("Download", compress = compress, card = card), emptySet()) { if (it.bytesDone > 200_000) throw CancellationException() }
            assertTrue(run.stopped); assertEquals(900_000L, a.length()); assertEquals(setOf("phone/Download/a.txt"), everything())
        }
    }

    @Test fun `if the original can't be removed there is still only one copy`() {
        val a = file("Download/a.txt", text = "x".repeat(50_000)); renames = false; removes = false
        for (compress in listOf(false, true)) {
            assertEquals(1, run(plan("Download", compress = compress)).failed)
            assertEquals(setOf("phone/Download/a.txt"), everything())
        }
        removes = true; run(plan("Download")); removes = false
        try { archive.restore(archive.entries().single()); fail() } catch (_: IOException) {}
        assertFalse(a.exists()); assertEquals(1, archive.entries().size)
    }

    @Test fun `a damaged archive file is not restored and not removed`() {
        file("Download/a.txt", text = (1..20_000).joinToString(" ")); run(plan("Download", compress = true))
        val entry = archive.entries().single()
        val bytes = entry.stored.readBytes().also { b -> for (i in 2_000..2_100) b[i] = 0 }
        entry.stored.writeBytes(bytes)
        try { archive.restore(entry); fail() } catch (_: IOException) {}
        assertEquals(setOf("phone/$ARCHIVE_FOLDER/Download/a.txt.filepitara.zip"), everything())
    }

    @Test fun `a file that changes during the run stays`() {
        val a = file("Download/a.txt")
        val run = archive.run(plan("Download"), emptySet()) { if (it.currentName == "a.txt") a.writeText("changed") }
        assertTrue(run.stored.isEmpty()); assertEquals(0, run.failed); assertEquals("changed", a.readText())
    }

    @Test fun `leftovers of an interrupted run are cleared`() {
        file("$ARCHIVE_FOLDER/Download/${PARTIAL_COPY}1")
        run(plan("Download"))
        assertTrue(everything().isEmpty())
    }

    @Test fun `a restored file stays until it changes and gets old again`() {
        val a = file("Download/a.txt"); run(plan("Download"))
        val kept = setOf(keepMark(archive.restore(archive.entries().single())))
        assertTrue(run(plan("Download"), kept).stored.isEmpty())
        a.setLastModified(now - 200 * DAY_MILLIS)
        assertEquals(1, run(plan("Download"), kept).stored.size)
    }

    @Test fun `the runner reports a run, stays quiet if asked, and undoes it`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val trash = TrashRepository({ roots })
            val touched = mutableListOf<File>()
            val runner = OperationRunner(scope, FileOperations({ trash.put(it) }), trash, Vault(File(phone, "v")), { roots }) { touched += it }
            fun outcome() = runBlocking { withTimeout(5_000) { runner.running.first { it == null }; runner.outcomes.first() } }
            val a = file("Download/a.txt")
            assertTrue(runner.archive(archive, plan("Nothing"), emptySet(), quiet = true) {})
            runBlocking { withTimeout(5_000) { runner.running.first { it == null } } }
            runner.archive(archive, plan("Download"), emptySet(), quiet = true) {}
            val run = (outcome() as Outcome.Archived).run
            assertEquals(listOf(a), run.originals); assertEquals(listOf(a) + run.stored, touched)
            val kept = mutableListOf<File>()
            runner.restoreArchived(archive, archive.entries()) { kept += it }
            assertEquals(listOf(a), (outcome() as Outcome.Restored).files)
            assertEquals(listOf(a), kept)
        } finally {
            scope.cancel()
        }
    }
}
