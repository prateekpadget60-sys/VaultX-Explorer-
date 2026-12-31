package com.vaultx.explorer.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch

class OperationRunnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: File
    private lateinit var card: File
    private lateinit var trash: TrashRepository
    private lateinit var vault: Vault
    private lateinit var runner: OperationRunner
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val touched = mutableListOf<File>()
    private var gate: CountDownLatch? = null

    @Before fun setUp() {
        phone = tmp.newFolder("phone"); card = tmp.newFolder("card")
        trash = TrashRepository({ listOf(phone, card) })
        val operations = FileOperations({ trash.put(it) }, usableSpace = { gate?.await(); Long.MAX_VALUE })
        vault = Vault(File(tmp.newFolder("private"), "vault"))
        runner = OperationRunner(scope, operations, trash, vault, { listOf(phone, card) }) { touched += it }
    }

    @After fun tearDown() = scope.cancel()

    private fun file(root: File, path: String, text: String = path) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun outcome() = runBlocking { withTimeout(5_000) { runner.outcomes.first() } }

    @Test fun `delete moves to the bin of the same volume and undo brings it back`() {
        val a = file(phone, "a"); val b = file(card, "b")
        runner.delete(listOf(a, b))
        val out = outcome() as Outcome.Trashed
        assertFalse(a.exists() || b.exists())
        assertTrue(File(card, TRASH_FOLDER).exists())
        runner.restore(out.entries)
        assertEquals(2, (outcome() as Outcome.Restored).files.size)
        assertTrue(a.exists() && b.exists())
    }

    @Test fun `delete reports what could not be deleted and does the rest`() {
        val a = file(phone, "a")
        runner.delete(listOf(File(phone, "gone"), a))
        val out = outcome() as Outcome.Trashed
        assertEquals(1, out.failed); assertEquals(1, out.entries.size)
    }

    @Test fun `copy reports new files so the gallery can find them`() {
        val a = file(phone, "a")
        runner.transfer(listOf(a), card, move = false, ConflictChoice.KEEP_BOTH)
        val out = outcome() as Outcome.Transferred
        assertEquals(listOf(File(card, "a")), out.result.done)
        assertTrue(File(card, "a") in touched)
    }

    @Test fun `only one job runs at a time`() {
        gate = CountDownLatch(1)
        assertTrue(runner.transfer(listOf(file(phone, "a")), card, false, ConflictChoice.KEEP_BOTH))
        assertFalse(runner.delete(listOf(file(phone, "b"))))
        gate!!.countDown(); outcome()
        assertTrue(File(phone, "b").exists())
    }

    @Test fun `cancel stops the copy and says so`() {
        gate = CountDownLatch(1)
        runner.transfer(listOf(file(phone, "a")), card, false, ConflictChoice.KEEP_BOTH)
        runner.cancel(); gate!!.countDown()
        assertEquals(Outcome.Cancelled, outcome())
        assertTrue(card.list()!!.isEmpty())
        runBlocking { withTimeout(5_000) { runner.running.first { it == null } } }
    }

    @Test fun `screens are told to reload after every job`() {
        val before = runner.changes.value
        runner.delete(listOf(file(phone, "a"))); outcome()
        assertTrue(runner.changes.value > before)
    }

    @Test fun `delete for good empties the bin`() {
        runner.delete(listOf(file(phone, "a"))); outcome()
        runner.deleteForever(trash.entries())
        assertEquals(1, (outcome() as Outcome.DeletedForever).count)
        assertTrue(trash.entries().isEmpty())
    }

    @Test fun `bin entries of all volumes are listed newest first`() {
        var now = 1000L
        val repo = TrashRepository({ listOf(phone, card) }, { now })
        repo.put(file(card, "old")); now++; repo.put(file(phone, "new"))
        assertEquals(listOf("new", "old"), repo.entries().map { it.name })
    }

    @Test fun `files go into the vault and come back, and the gallery hears of both`() {
        val a = file(phone, "a"); val b = file(card, "b")
        runner.addToVault(listOf(a, File(phone, "gone"), b))
        val added = outcome() as Outcome.AddedToVault
        assertEquals(2, added.count); assertEquals(1, added.failed)
        assertEquals(listOf(a, b), touched)
        runner.takeOutOfVault(vault.entries())
        assertEquals(setOf(a, b), (outcome() as Outcome.TakenOutOfVault).files.toSet())
        assertEquals(4, touched.size)
    }

    @Test fun `compress and extract report the result`() {
        runner.compress(listOf(file(phone, "a")), phone, "z.zip", "pw".toCharArray())
        val zip = (outcome() as Outcome.Compressed).zip
        runner.extract(zip, card, "no".toCharArray())
        assertEquals(Outcome.ZipFailed(true, ZipProblem.WRONG_PASSWORD), outcome())
        runner.extract(zip, card, "pw".toCharArray())
        assertEquals(File(card, "a"), (outcome() as Outcome.Extracted).result)
    }
}
