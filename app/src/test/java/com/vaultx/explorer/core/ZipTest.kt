package com.vaultx.explorer.core

import kotlinx.coroutines.CancellationException
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ZipTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    private lateinit var out: File

    @Before fun setUp() { dir = tmp.newFolder("in"); out = tmp.newFolder("out") }

    private fun file(path: String, text: String = path) =
        File(dir, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(1_600_000_000_000) }

    private fun tree(root: File) = root.walk().filter { it != root }
        .associate { it.relativeTo(root).path to if (it.isDirectory) null else it.readText() }

    private fun foreignZip(vararg names: String) = File(dir, "x.zip").also { zip ->
        ZipOutputStream(zip.outputStream()).use { z ->
            names.forEach { z.putNextEntry(ZipParameters().apply { fileNameInZip = it }); z.write(1); z.closeEntry() }
        }
    }

    @Test fun `a folder survives a round trip with dates, empty folders and other alphabets`() {
        file("Trip/नमस्ते.txt", "hello".repeat(5000)); file("Trip/sub/b.jpg"); File(dir, "Trip/empty").mkdir()
        val before = tree(File(dir, "Trip"))
        val zip = createZip(listOf(File(dir, "Trip")), dir, "Trip.zip", null)
        assertEquals(ZipSummary(2, 25_000L + "Trip/sub/b.jpg".length, false), readZip(zip))
        val result = extractZip(zip, out, null)
        // A single folder is not wrapped in another one.
        assertEquals(File(out, "Trip"), result)
        assertEquals(before, tree(result))
        assertEquals(1_600_000_000_000, File(result, "sub/b.jpg").lastModified())
    }

    @Test fun `several files are unpacked into one new folder`() {
        val zip = createZip(listOf(file("a.txt"), file("b.txt")), dir, "Papers.zip", null)
        File(out, "Papers").mkdir()
        assertEquals(File(out, "Papers (1)"), extractZip(zip, out, null))
    }

    @Test fun `files that share a name are all kept`() {
        val zip = createZip(listOf(file("1/a.txt", "one"), file("2/a.txt", "two")), dir, "z.zip", null)
        assertEquals(mapOf("a.txt" to "one", "a (1).txt" to "two"), tree(extractZip(zip, out, null)))
    }

    @Test fun `an existing zip is not overwritten`() {
        file("z.zip", "mine")
        assertEquals("z (1).zip", createZip(listOf(file("a.txt")), dir, "z.zip", null).name)
        assertEquals("mine", File(dir, "z.zip").readText())
    }

    @Test fun `a password protects the contents`() {
        val zip = createZip(listOf(file("a.txt", "secret words")), dir, "z.zip", "pässword".toCharArray())
        assertTrue(readZip(zip).encrypted)
        assertFalse(zip.readBytes().toString(Charsets.ISO_8859_1).contains("secret words"))
        assertThrows(WrongPasswordException::class.java) { extractZip(zip, out, "wrong".toCharArray()) }
        assertTrue(out.list()!!.isEmpty())
        assertEquals("secret words", extractZip(zip, out, "pässword".toCharArray()).readText())
    }

    @Test fun `cancelling leaves nothing behind`() {
        val a = file("a.txt")
        assertThrows(CancellationException::class.java) { createZip(listOf(a), out, "z.zip", null) { n, _ -> if (n > 0) throw CancellationException() } }
        assertTrue(out.list()!!.isEmpty())
        val zip = createZip(listOf(a), dir, "z.zip", "p".toCharArray())
        assertThrows(CancellationException::class.java) { extractZip(zip, out, "p".toCharArray()) { n, _ -> if (n > 0) throw CancellationException() } }
        assertTrue(out.list()!!.isEmpty())
    }

    @Test fun `names that point outside the folder are refused`() {
        for (name in listOf("../evil.txt", "a/../../evil.txt", "..\\evil.txt")) {
            assertThrows(name, IOException::class.java) { extractZip(foreignZip("ok.txt", name), out, null) }
            assertTrue(out.list()!!.isEmpty()); assertFalse(File(tmp.root, "evil.txt").exists())
        }
    }

    @Test fun `absolute names and forbidden characters are made safe`() {
        assertEquals(File(out, "etc/a_b.txt"), safeTarget(out, "/etc/a:b.txt"))
    }

    @Test fun `a file that is not a zip is reported and not a crash`() {
        assertThrows(IOException::class.java) { readZip(file("fake.zip", "not a zip")) }
        val zip = createZip(listOf(file("a.txt", "x".repeat(9000)), file("b.txt")), dir, "z.zip", null)
        // Damage every part of the file in turn.
        val good = zip.readBytes()
        for (i in good.indices) {
            zip.writeBytes(good.copyOf().also { it[i] = (it[i] + 77).toByte() })
            try { extractZip(zip, out, null) } catch (_: IOException) {}
            out.listFiles()!!.forEach { it.deleteRecursively() }
        }
    }

    @Test fun `unpacking stops before it fills up the phone`() {
        val zip = createZip(listOf(file("a.txt")), dir, "z.zip", null)
        assertThrows(NoSpaceException::class.java) { extractZip(zip, out, null, usableSpace = { 3 }) }
        assertTrue(out.list()!!.isEmpty())
    }
}
