package com.vaultx.explorer.core

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: File
    private lateinit var home: File
    private lateinit var vault: Vault
    private var now = 1000L

    @Before fun setUp() {
        phone = tmp.newFolder("phone"); home = File(tmp.root, "private/vault")
        home.parentFile!!.mkdirs()
        vault = Vault(home) { now }
    }

    private fun file(path: String, text: String = path) =
        File(phone, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(1_600_000_000_000) }

    private fun takeOut(entry: VaultEntry, roots: List<File> = listOf(phone)) =
        vault.takeOut(entry, roots, File(phone, RESTORED_FOLDER))

    @Test fun `a file leaves its folder and comes back unchanged`() {
        val photo = file("DCIM/a.jpg", "pixels")
        vault.add(photo)
        assertFalse(photo.exists())
        val entry = vault.entries().single()
        assertEquals("a.jpg", entry.name); assertEquals(6L, entry.size)
        assertEquals(photo, takeOut(entry))
        assertEquals("pixels", photo.readText())
        assertEquals(1_600_000_000_000, photo.lastModified())
        assertTrue(vault.entries().isEmpty())
    }

    @Test fun `files with the same name do not overwrite each other`() {
        vault.add(file("a.txt", "one")); now++
        vault.add(file("a.txt", "two"))
        assertEquals(listOf("two", "one"), vault.entries().map { it.stored.readText() })
    }

    @Test fun `taking out keeps a new file that has the old name`() {
        val a = file("a.txt", "old"); vault.add(a); file("a.txt", "new")
        val back = takeOut(vault.entries().single())
        assertEquals("a (1).txt", back.name); assertEquals("new", a.readText())
    }

    @Test fun `a missing folder is created again`() {
        val a = file("x/y/a.txt"); vault.add(a); File(phone, "x").deleteRecursively()
        assertEquals(a, takeOut(vault.entries().single()))
    }

    @Test fun `a file from a memory card that is gone goes to the phone`() {
        vault.add(file("a.txt"))
        val other = tmp.newFolder("other")
        val back = vault.takeOut(vault.entries().single(), listOf(other), File(other, RESTORED_FOLDER))
        assertEquals(File(other, "Restored/a.txt"), back)
    }

    @Test fun `a damaged record does not lose the file`() {
        vault.add(file("a.txt")); File(home, "info").deleteRecursively()
        assertEquals(File(phone, "Restored/a.txt"), takeOut(vault.entries().single()))
    }

    @Test fun `cancelling while adding leaves the original and nothing in the vault`() {
        val a = file("a.txt")
        assertThrows(CancellationException::class.java) { vault.add(a) { throw CancellationException() } }
        assertTrue(a.exists()); assertTrue(vault.entries().isEmpty())
        assertTrue(File(home, "incoming").list()!!.isEmpty())
    }

    @Test fun `cancelling while taking out keeps the file in the vault`() {
        vault.add(file("d/a.txt"))
        val entry = vault.entries().single()
        assertThrows(CancellationException::class.java) {
            vault.takeOut(entry, listOf(phone), phone) { throw CancellationException() }
        }
        assertEquals(1, vault.entries().size); assertTrue(File(phone, "d").list()!!.isEmpty())
    }

    @Test fun `if the original cannot be deleted the vault does not claim to hide it`() {
        val a = file("a.txt")
        assertThrows(IOException::class.java) { Vault(home, deleteOriginal = { false }).add(a) }
        assertTrue(a.exists()); assertTrue(vault.entries().isEmpty())
    }

    @Test fun `folders are refused`() {
        file("d/a.txt")
        assertThrows(IOException::class.java) { vault.add(File(phone, "d")) }
    }
}
