package com.vaultx.explorer.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.file.Files
import java.util.zip.ZipInputStream

/** Talks to a running server over real connections, the way a browser does. */
class FileShareTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var share: FileShare
    private lateinit var server: WebServer
    private var port = 0
    private var now = 1_000_000L
    private var changes = 0
    private val here = InetAddress.getByName("127.0.0.1")

    private class Reply(val status: Int, val headers: Map<String, String>, val body: ByteArray) {
        val text get() = body.toString(Charsets.UTF_8)
    }

    @Before fun setUp() {
        root = tmp.newFolder("0")
        file("DCIM/a.jpg", "picture"); file("DCIM/clip.mp4", "0123456789"); file("Docs/ä \"x\".txt", "umlaut")
        file("page.html", "<script>alert(1)</script>"); file(".hidden/secret.txt"); file("$TRASH_FOLDER/files/1/deleted.txt"); file(".secret.txt")
        File(tmp.root, "vault/files/1").mkdirs(); File(tmp.root, "vault/files/1/private.jpg").writeText("private")
        val phone = object : SharedPhone {
            override val name = "Test phone"
            override fun volumes() = listOf(SharedVolume(root, "Phone storage", 100, 40))
            override fun media() = root.walk().filter { it.isFile && !it.isInHiddenPlace }.mapNotNull { it.toItem() }.toList()
            override fun page(name: String) = "page $name".toByteArray()
            override fun thumbnail(file: File) = if (file.extension == "jpg") "small".toByteArray() else null
            override fun preview(file: File) = null
        }
        share = FileShare(phone, { now }) { changes++ }
        server = WebServer(share::touch, share::answer)
        port = server.listen(here, listOf(0))
    }

    @After fun tearDown() = server.close()

    private fun file(path: String, text: String = path) = File(root, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(1_600_000_000_000) }

    private fun send(start: String, headers: List<String> = emptyList(), body: String = "", host: String = "127.0.0.1:$port"): Reply =
        Socket(here, port).use { socket ->
            val all = listOf(start, "Host: $host", "Connection: close", "Content-Length: ${body.length}") + headers
            socket.getOutputStream().write((all.joinToString("\r\n") + "\r\n\r\n" + body).toByteArray())
            parse(socket.getInputStream().readBytes())
        }

    private fun parse(bytes: ByteArray): Reply {
        val text = bytes.toString(Charsets.ISO_8859_1)
        val end = text.indexOf("\r\n\r\n")
        val lines = text.substring(0, end).split("\r\n")
        val headers = lines.drop(1).associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
        var body = bytes.copyOfRange(end + 4, bytes.size)
        if (headers["transfer-encoding"] == "chunked") body = joinChunks(body)
        return Reply(lines[0].split(' ')[1].toInt(), headers, body)
    }

    private fun joinChunks(bytes: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var at = 0
        while (true) {
            val end = (at until bytes.size).first { bytes[it] == '\r'.code.toByte() }
            val size = String(bytes, at, end - at).toInt(16)
            if (size == 0) return out.toByteArray()
            out.write(bytes, end + 2, size)
            at = end + 2 + size + 2
        }
    }

    private fun tryCode(code: String) = send("POST /login HTTP/1.1", body = "code=$code")
    private fun wrong() = if (share.code == "000000") "111111" else "000000"
    private fun cookie() = "Cookie: " + tryCode(share.code).headers["set-cookie"]!!.substringBefore(';')
    private fun String.encoded() = URLEncoder.encode(this, "UTF-8")

    @Test fun `nothing is given away before the code is entered`() {
        for (path in listOf("/api/home", "/api/files?path=0", "/file?id=0/DCIM/a.jpg", "/thumb?id=0/DCIM/a.jpg", "/view?id=0/DCIM/a.jpg", "/zip?id=0/DCIM", "/nothing")) {
            val reply = send("GET $path HTTP/1.1")
            assertEquals(path, 401, reply.status); assertEquals(path, 0, reply.body.size)
        }
        assertEquals(401, send("GET /api/home HTTP/1.1", listOf("Cookie: filepitara=")).status)
        assertEquals(200, send("GET / HTTP/1.1").status)
    }

    @Test fun `the code opens the phone, and the guest is listed`() {
        val reply = send("POST /login HTTP/1.1", listOf("User-Agent: Mozilla/5.0 (Windows NT 10.0) Chrome/140.0 Safari/537"), "code=${share.code.take(3)}+${share.code.drop(3)}")
        assertEquals(200, reply.status)
        assertTrue("HttpOnly" in reply.headers["set-cookie"]!!); assertTrue("SameSite=Strict" in reply.headers["set-cookie"]!!)
        assertEquals("Chrome on Windows", share.guests.single().device); assertTrue(changes > 0)
    }

    @Test fun `wrong codes lead to a pause and a new code`() {
        val old = share.code
        repeat(FileShare.MAX_TRIES - 1) { assertEquals(403, tryCode(wrong()).status) }
        assertEquals(429, tryCode(wrong()).status)
        assertEquals("even the right one has to wait", 429, tryCode(share.code).status)
        now += FileShare.PAUSE_MILLIS
        if (old != share.code) assertEquals(403, tryCode(old).status)
        assertEquals(200, tryCode(share.code).status)
    }

    @Test fun `a disconnected guest is out and needs a new code`() {
        val cookie = cookie()
        assertEquals(200, send("GET /api/home HTTP/1.1", listOf(cookie)).status)
        share.disconnect(share.guests.single())
        assertEquals(401, send("GET /api/home HTTP/1.1", listOf(cookie)).status)
        assertTrue(share.guests.isEmpty())
    }

    @Test fun `logging out ends the session`() {
        val cookie = cookie()
        send("POST /logout HTTP/1.1", listOf(cookie))
        assertEquals(401, send("GET /api/home HTTP/1.1", listOf(cookie)).status)
    }

    @Test fun `hidden files, the trash and everything outside stay closed`() {
        Files.createSymbolicLink(File(root, "link").toPath(), File(tmp.root, "vault").toPath())
        Files.createSymbolicLink(File(root, "bin").toPath(), File(root, TRASH_FOLDER).toPath())
        val cookie = cookie()
        val closed = listOf(
            "0/../vault/files/1/private.jpg", "../vault/files/1/private.jpg", "vault/files/1/private.jpg", "0/link/files/1/private.jpg", "0/bin/files/1/deleted.txt",
            File(tmp.root, "vault/files/1/private.jpg").path, "0/.secret.txt", "0/.hidden/secret.txt", "0/$TRASH_FOLDER/files/1/deleted.txt", "0/DCIM/../.secret.txt", "0/a\u0000", "",
        )
        for (id in closed) for (what in listOf("file", "thumb", "view", "zip")) {
            assertEquals("$what $id", 404, send("GET /$what?id=${id.encoded()} HTTP/1.1", listOf(cookie)).status)
        }
        val list = send("GET /api/files?path=0 HTTP/1.1", listOf(cookie)).text
        assertTrue("DCIM" in list); assertFalse("secret" in list || TRASH_FOLDER in list || ".hidden" in list)
        assertFalse("secret" in send("GET /api/files?path=0&q=secret HTTP/1.1", listOf(cookie)).text)
        val zipped = zipNames(send("GET /zip?id=0 HTTP/1.1", listOf(cookie)).body)
        assertTrue("0/DCIM/a.jpg" in zipped); assertTrue(zipped.toString(), zipped.none { "private" in it || "secret" in it })
    }

    @Test fun `a page elsewhere cannot reach the phone under another name`() {
        assertEquals(421, send("GET /api/home HTTP/1.1", listOf(cookie()), host = "evil.example:$port").status)
    }

    @Test fun `nothing can be changed`() {
        val cookie = cookie()
        for (method in listOf("PUT", "DELETE", "PATCH", "MKCOL")) assertEquals(405, send("$method /file?id=0/DCIM/a.jpg HTTP/1.1", listOf(cookie)).status)
        assertTrue(File(root, "DCIM/a.jpg").exists())
    }

    @Test fun `lists folders, kinds and search results`() {
        val cookie = cookie()
        val folder = send("GET /api/files?path=0/DCIM HTTP/1.1", listOf(cookie)).text
        assertTrue(folder, """{"id":"0/DCIM/a.jpg","name":"a.jpg","kind":"PHOTO","size":7,"date":1600000000000}""" in folder)
        val videos = send("GET /api/files?kind=VIDEO HTTP/1.1", listOf(cookie)).text
        assertTrue("clip.mp4" in videos); assertFalse("a.jpg" in videos)
        assertTrue("clip.mp4" in send("GET /api/files?path=0&q=CLIP HTTP/1.1", listOf(cookie)).text)
        assertTrue("""\u0022x\u0022""" in send("GET /api/files?path=0/Docs HTTP/1.1", listOf(cookie)).text)
        assertEquals(404, send("GET /api/files?path=0/Nowhere HTTP/1.1", listOf(cookie)).status)
    }

    @Test fun `long lists come in pages`() {
        repeat(FileShare.PAGE_SIZE + 5) { file("Many/$it.txt", "x") }
        val cookie = cookie()
        val first = send("GET /api/files?path=0/Many HTTP/1.1", listOf(cookie)).text
        assertTrue(first.endsWith(""""next":${FileShare.PAGE_SIZE}}""")); assertEquals(FileShare.PAGE_SIZE, first.split("\"id\"").size - 1)
        val second = send("GET /api/files?path=0/Many&from=${FileShare.PAGE_SIZE} HTTP/1.1", listOf(cookie)).text
        assertTrue(second.endsWith(""""next":null}""")); assertEquals(5, second.split("\"id\"").size - 1)
    }

    @Test fun `a film can be moved to any point`() {
        val cookie = cookie()
        fun part(range: String) = send("GET /file?id=0/DCIM/clip.mp4 HTTP/1.1", listOf(cookie, "Range: $range"))
        assertEquals("0123456789", send("GET /file?id=0/DCIM/clip.mp4 HTTP/1.1", listOf(cookie)).text)
        part("bytes=2-4").run { assertEquals(206, status); assertEquals("234", text); assertEquals("bytes 2-4/10", headers["content-range"]) }
        assertEquals("789", part("bytes=7-").text); assertEquals("89", part("bytes=-2").text); assertEquals("56789", part("bytes=5-99").text)
        assertEquals(416, part("bytes=10-").status); assertEquals(200, part("bytes=0-1,4-5").status)
        assertEquals(200, send("GET /file?id=0/DCIM/clip.mp4 HTTP/1.1", listOf(cookie, "Range: bytes=2-4", "If-Range: older")).status)
        assertEquals(0, send("HEAD /file?id=0/DCIM/clip.mp4 HTTP/1.1", listOf(cookie)).body.size)
    }

    @Test fun `files cannot run code in the page`() {
        val reply = send("GET /file?id=0/page.html HTTP/1.1", listOf(cookie()))
        assertTrue(reply.headers["content-type"]!!.startsWith("text/plain")); assertTrue(reply.headers["content-security-policy"]!!.startsWith("sandbox"))
        assertEquals("nosniff", reply.headers["x-content-type-options"]); assertEquals("no-store", reply.headers["cache-control"])
    }

    @Test fun `a download keeps its name`() {
        val name = send("GET /file?id=${"0/Docs/ä \"x\".txt".encoded()}&save=1 HTTP/1.1", listOf(cookie())).headers["content-disposition"]!!
        assertEquals("attachment; filename=\"_ _x_.txt\"; filename*=UTF-8''%C3%A4%20%22x%22.txt", name)
    }

    @Test fun `several files become one zip with their dates`() {
        file("Other/a.jpg", "another")
        val reply = send("POST /zip HTTP/1.1", listOf(cookie()), "id=0%2FDCIM%2Fa.jpg&id=0%2FOther%2Fa.jpg&id=0%2FDocs")
        assertEquals(listOf("a.jpg", "a (1).jpg", "Docs/", "Docs/ä \"x\".txt"), zipNames(reply.body))
        ZipInputStream(ByteArrayInputStream(reply.body)).use { assertEquals(1_600_000_000_000, it.nextEntry!!.time); assertEquals("picture", it.readBytes().toString(Charsets.UTF_8)) }
    }

    private fun zipNames(bytes: ByteArray) = ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }

    @Test fun `broken and oversized requests are refused`() {
        assertEquals(400, send("HELLO").status)
        assertEquals(431, send("GET /${"a".repeat(40_000)} HTTP/1.1").status)
        assertEquals(413, Socket(here, port).use { it.getOutputStream().write("POST /login HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n".toByteArray()); parse(it.getInputStream().readBytes()).status })
    }

    @Test fun `pausing hangs up, and the same address works afterwards`() {
        val cookie = cookie()
        val open = Socket(here, port)
        server.pause()
        assertEquals(-1, runCatching { open.getInputStream().read() }.getOrDefault(-1)); assertFalse(server.isListening)
        assertEquals(port, server.listen(here, listOf(port)))
        assertEquals(200, send("GET /api/home HTTP/1.1", listOf(cookie)).status)
    }

    @Test fun `only entering the code and looking at files count as use`() {
        val start = share.lastUsedAt; now += 5
        tryCode(wrong()); send("GET / HTTP/1.1"); send("GET /api/home HTTP/1.1")
        assertEquals(start, share.lastUsedAt)
        cookie(); assertEquals(now, share.lastUsedAt)
    }
}
