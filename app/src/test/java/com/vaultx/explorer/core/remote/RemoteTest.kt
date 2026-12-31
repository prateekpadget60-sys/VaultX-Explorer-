package com.vaultx.explorer.core.remote

import java.io.File
import java.security.GeneralSecurityException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Stands in for Android's keystore. */
class TestBox(private val key: Int = 7) : SecretBox {
    override fun seal(plain: ByteArray) = byteArrayOf(key.toByte()) + plain.map { (it.toInt() xor key).toByte() }
    override fun open(sealed: ByteArray): ByteArray {
        if (sealed[0].toInt() != key) throw GeneralSecurityException()
        return sealed.drop(1).map { (it.toInt() xor key).toByte() }.toByteArray()
    }
}

class RemoteTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `reads addresses the way people type them`() {
        assertEquals(Address("192.168.1.5"), parseAddress(" 192.168.1.5 "))
        assertEquals(Address("nas.local", 2121), parseAddress("nas.local:2121"))
        assertEquals(Address("PC", folder = "Shared Files/2026"), parseAddress("""\\PC\Shared Files\2026\"""))
        assertEquals(Address("host", 21, "me", "my music/a+b"), parseAddress("ftp://me:pw@host:21/my%20music/a+b"))
        assertEquals(Address("a@b.c".substringAfter('@'), user = "a"), parseAddress("a@b.c"))
        assertEquals(Address("fe80::1", 445), parseAddress("[fe80::1]:445"))
        assertEquals(Address("fe80::1"), parseAddress("fe80::1"))
        listOf("", "  ", "ftp://", "host:99999", "host:x", "two words").forEach { assertNull(it, parseAddress(it)) }
    }

    @Test fun `names from a server can't leave the folder`() {
        assertEquals(".._.._Download_x", safeName("../../Download/x"))
        assertEquals("_", safeName(".."))
        assertEquals("_", safeName(" "))
        assertEquals("a_b", safeName("a\nb"))
        val long = safeName("写".repeat(200) + ".jpeg")
        assertTrue(long.toByteArray().size <= 240 && long.endsWith("写.jpeg"))
        assertTrue(safeName("😀".repeat(100)).all { it.isSurrogate() } && safeName("😀".repeat(100)).length % 2 == 0)
    }

    @Test fun `a download from a hostile server stays in its folder`() {
        val target = File(tmp.root, "phone/Download").apply { mkdirs() }
        val server = object : RemoteStorage {
            override val root = ""
            override fun list(folder: String) = listOf(RemoteItem("x", "../../x.txt", false), RemoteItem("y", "../../x.txt", false))
            override fun read(item: RemoteItem, target: java.io.OutputStream, onBytes: (Long) -> Unit) = target.write(1)
            override fun write(folder: String, name: String, source: java.io.InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit) = Unit
            override fun createFolder(folder: String, name: String) = error("")
            override fun rename(folder: String, item: RemoteItem, name: String) = Unit
            override fun delete(item: RemoteItem) = Unit
            override fun close() = Unit
        }
        val result = server.download(listOf(RemoteItem("d", "../up", true)), target)
        assertEquals(".._up", result.done.single().name)
        assertEquals(setOf(".._.._x.txt", ".._.._x (1).txt"), File(target, ".._up").list()!!.toSet())
        assertEquals(listOf("phone"), tmp.root.list()!!.toList())
        // Without room for it, nothing is fetched.
        val full = server.download(listOf(RemoteItem("f", "big", false, size = 10)), target, usableSpace = { 9 })
        assertEquals(RemoteProblem.NO_SPACE, full.problem)
    }

    @Test fun `connections are stored encrypted and survive a restart`() {
        val file = File(tmp.root, "store/connections")
        val c = Connection("1", RemoteKind.FTP, "NAS", "host", user = "me", password = "hunter2")
        ConnectionStore(file, TestBox()).apply {
            save(c)
            save(c.copy(id = "2"))
            update("2") { it.copy(refreshToken = "t") }
            update("gone") { error("must not run") }
            remove("1")
        }
        assertFalse("hunter2" in file.readText() || "hunter2" in c.toString())
        assertEquals(listOf(c.copy(id = "2", refreshToken = "t")), ConnectionStore(file, TestBox()).load())
        assertEquals("another phone's key", emptyList<Connection>(), ConnectionStore(file, TestBox(9)).load())
    }

    @Test fun `reads the name of a Windows computer`() {
        fun name(text: String, type: Int, flags: Int) = text.padEnd(15).toByteArray() + byteArrayOf(type.toByte(), flags.toByte(), 0)
        val answer = ByteArray(56) + byteArrayOf(3) + name("WORKGROUP", 0, 0x84) + name("OFFICE-PC", 0x20, 4) + name("OFFICE-PC", 0, 4)
        assertEquals("OFFICE-PC", readName(answer))
        assertNull(readName(answer.copyOf(80)))
        assertNull(readName(ByteArray(0)))
    }
}
