package com.vaultx.explorer.core

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class FileOperationsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var from: File
    private lateinit var to: File
    private val trashed = mutableListOf<String>()
    private var space = Long.MAX_VALUE
    private var renameWorks = true
    private val ops = FileOperations(
        moveToTrash = { trashed += it.readText(); it.deleteRecursively() },
        usableSpace = { space },
        rename = { a, b -> renameWorks && a.renameTo(b) },
    )

    @Before fun setUp() { from = tmp.newFolder("from"); to = tmp.newFolder("to") }

    private fun src(path: String, text: String = path) =
        File(from, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun copy(vararg f: File, dest: File = to, choice: ConflictChoice = ConflictChoice.KEEP_BOTH) =
        ops.transfer(f.toList(), dest, move = false, onConflict = choice)

    private fun move(vararg f: File, dest: File = to, choice: ConflictChoice = ConflictChoice.KEEP_BOTH) =
        ops.transfer(f.toList(), dest, move = true, onConflict = choice)

    @Test fun `copy keeps the source, contents and date`() {
        val f = src("a.txt", "hello").apply { setLastModified(5_000_000) }
        val result = copy(f)
        assertEquals("hello", File(to, "a.txt").readText())
        assertEquals(5_000_000, File(to, "a.txt").lastModified())
        assertTrue(f.exists())
        assertEquals(listOf(File(to, "a.txt")), result.done)
    }

    @Test fun `copy takes whole folders, including empty ones`() {
        src("d/x/1.txt", "one"); File(from, "d/empty").mkdirs()
        copy(File(from, "d"))
        assertEquals("one", File(to, "d/x/1.txt").readText())
        assertTrue(File(to, "d/empty").isDirectory)
    }

    @Test fun `move removes the source`() {
        val f = src("a.txt"); move(f)
        assertFalse(f.exists()); assertTrue(File(to, "a.txt").exists())
    }

    @Test fun `move between volumes copies and then removes the source`() {
        renameWorks = false
        src("d/a.txt", "x")
        // Only the final rename inside the destination works across volumes.
        val crossVolume = FileOperations({}, { space }, { a, b -> a.parentFile == b.parentFile && a.renameTo(b) })
        crossVolume.transfer(listOf(File(from, "d")), to, true, ConflictChoice.KEEP_BOTH)
        assertEquals("x", File(to, "d/a.txt").readText())
        assertFalse(File(from, "d").exists())
    }

    @Test fun `keep both adds a number before the extension`() {
        File(to, "a.txt").writeText("old"); File(to, "a (1).txt").writeText("older")
        copy(src("a.txt", "new"))
        assertEquals("old", File(to, "a.txt").readText())
        assertEquals("new", File(to, "a (2).txt").readText())
    }

    @Test fun `replace sends the old file to the trash`() {
        File(to, "a.txt").writeText("old")
        copy(src("a.txt", "new"), choice = ConflictChoice.REPLACE)
        assertEquals("new", File(to, "a.txt").readText())
        assertEquals(listOf("old"), trashed)
    }

    @Test fun `skip leaves both files alone`() {
        File(to, "a.txt").writeText("old")
        val f = src("a.txt", "new")
        val result = move(f, choice = ConflictChoice.SKIP)
        assertEquals("old", File(to, "a.txt").readText()); assertTrue(f.exists())
        assertEquals(listOf(f), result.skipped)
    }

    @Test fun `replace never trashes a folder that holds the source`() {
        val inner = src("a/a", "precious")
        val result = move(inner, dest = from, choice = ConflictChoice.REPLACE)
        assertEquals("precious", inner.readText())
        assertEquals(FailureReason.INTO_ITSELF, result.failed.single().reason)
        assertTrue(trashed.isEmpty())
    }

    @Test fun `copying into the same folder makes a second copy whatever the choice`() {
        val f = src("a.txt", "x")
        copy(f, dest = from, choice = ConflictChoice.REPLACE)
        assertEquals("x", f.readText()); assertEquals("x", File(from, "a (1).txt").readText())
        assertTrue(trashed.isEmpty())
    }

    @Test fun `moving into the same folder changes nothing`() {
        val f = src("a.txt")
        val result = move(f, dest = from)
        assertEquals(listOf("a.txt"), from.list()!!.toList())
        assertEquals(listOf(f), result.skipped)
    }

    @Test fun `a folder cannot go inside itself`() {
        src("d/sub/x")
        val result = copy(File(from, "d"), dest = File(from, "d/sub"))
        assertEquals(FailureReason.INTO_ITSELF, result.failed.single().reason)
        assertEquals(listOf("x"), File(from, "d/sub").list()!!.toList())
    }

    @Test fun `not enough space is found before anything is written`() {
        space = 3
        val result = copy(src("a.txt", "12345"))
        assertEquals(FailureReason.NO_SPACE, result.failed.single().reason)
        assertEquals(0, to.list()!!.size)
    }

    @Test fun `one missing file does not stop the rest`() {
        val result = copy(File(from, "gone"), src("a.txt"))
        assertEquals(FailureReason.MISSING, result.failed.single().reason)
        assertTrue(File(to, "a.txt").exists())
    }

    @Test fun `cancel leaves no partial file and keeps the source`() {
        val f = src("a.bin", "x".repeat(300_000))
        assertThrows(CancellationException::class.java) {
            ops.transfer(listOf(f), to, false, ConflictChoice.KEEP_BOTH) {
                if (it.bytesDone > 0) throw CancellationException()
            }
        }
        assertEquals(0, to.list()!!.size); assertTrue(f.exists())
    }

    @Test fun `cancelling a replace leaves the old file in place`() {
        File(to, "a.bin").writeText("old")
        assertThrows(CancellationException::class.java) {
            ops.transfer(listOf(src("a.bin", "x".repeat(300_000))), to, false, ConflictChoice.REPLACE) {
                if (it.bytesDone > 0) throw CancellationException()
            }
        }
        assertEquals("old", File(to, "a.bin").readText())
    }

    @Test fun `progress ends at the total`() {
        val seen = mutableListOf<TransferProgress>()
        ops.transfer(listOf(src("a", "12345"), src("b", "123")), to, false, ConflictChoice.KEEP_BOTH) { seen += it }
        assertEquals(TransferProgress(8, 8, "b"), seen.last())
    }

    @Test fun `conflicts are the names already in the destination`() {
        File(to, "a").writeText(""); 
        assertEquals(listOf("a"), findConflicts(listOf(src("a"), src("b")), to))
        assertEquals("same folder is not a conflict", emptyList<String>(), findConflicts(listOf(src("a")), from))
    }

    @Test fun `rename works and refuses a taken name`() {
        val f = src("a.txt"); src("taken.txt", "keep")
        assertEquals(NameProblem.TAKEN, (ops.rename(f, "taken.txt") as NameResult.Rejected).problem)
        assertEquals("keep", File(from, "taken.txt").readText())
        assertEquals(File(from, "b.txt"), (ops.rename(f, " b.txt ") as NameResult.Ok).file)
    }

    @Test fun `create folder refuses a taken name`() {
        assertTrue((ops.createFolder(to, "New") as NameResult.Ok).file.isDirectory)
        assertEquals(NameProblem.TAKEN, (ops.createFolder(to, "New") as NameResult.Rejected).problem)
    }

    @Test fun `names Android cannot store are refused`() {
        assertEquals(NameProblem.EMPTY, checkName("  "))
        for (bad in listOf("a/b", "a:b", "what?", "a\nb", "..", ".")) assertEquals(bad, NameProblem.BAD_CHARACTER, checkName(bad))
        assertEquals(NameProblem.TOO_LONG, checkName("अ".repeat(86)))
        assertNull(checkName("अ".repeat(85)))
        assertNull(checkName(".nomedia"))
    }

    @Test fun `system folders are protected`() {
        val root = File("/storage/emulated/0")
        for (p in listOf("", "Android", "Android/data", "Android/media")) assertTrue(p, isProtected(File(root, p), listOf(root)))
        assertFalse(isProtected(File(root, "Download"), listOf(root)))
        assertFalse(isProtected(File(root, "Android/media/com.whatsapp"), listOf(root)))
    }
}
