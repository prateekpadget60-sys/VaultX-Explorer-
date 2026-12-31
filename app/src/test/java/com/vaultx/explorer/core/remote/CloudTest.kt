package com.vaultx.explorer.core.remote

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Checks the requests against what Google and Microsoft document. The answers here are made up in that shape. */
class CloudTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Seen(val line: String, val auth: String?, val range: String?, val body: ByteArray) {
        val text get() = body.decodeToString()
    }

    private val seen = mutableListOf<Seen>()
    private var answer: (Seen) -> Pair<Int, String> = { 200 to "{}" }
    private val redirects = mutableMapOf<String, String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { it.handle() }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val renewals = mutableListOf<Boolean>()
    private val tokens = TokenSource { renew -> renewals += renew; if (renew) "new" else "old" }

    private fun HttpExchange.handle() {
        val request = Seen("$requestMethod $requestURI", requestHeaders.getFirst("Authorization"), requestHeaders.getFirst("Content-Range"), requestBody.readBytes())
        synchronized(seen) { seen += request }
        val (code, text) = answer(request)
        redirects[requestURI.path]?.let { responseHeaders.add("Location", it) }
        val bytes = text.toByteArray()
        sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @After fun tearDown() = server.stop(0)

    @Test fun `Google Drive lists all pages, Google Docs and shortcuts`() {
        answer = { r ->
            if ("pageToken=p2" in r.line) 200 to """{"files":[{"id":"4","name":"z.jpg","mimeType":"image/jpeg","size":"12","modifiedTime":"2026-01-02T03:04:05.000Z"}]}"""
            else 200 to """{"nextPageToken":"p2","files":[
                {"id":"1","name":"Trips","mimeType":"application/vnd.google-apps.folder"},
                {"id":"2","name":"Plan","mimeType":"application/vnd.google-apps.document"},
                {"id":"3","name":"Form","mimeType":"application/vnd.google-apps.form"},
                {"id":"5","name":"Link","mimeType":"application/vnd.google-apps.shortcut","shortcutDetails":{"targetId":"9","targetMimeType":"application/vnd.google-apps.folder"}}]}"""
        }
        val items = GoogleDrive(tokens, base).list("root")
        assertEquals(listOf("Trips", "Plan.docx", "Link", "z.jpg"), items.map { it.name })
        assertEquals(1767323045000, items.last().modifiedAt)
        assertEquals(12, items.last().size)
        assertTrue("q=%27root%27%20in%20parents" in seen[0].line)
        val link = items[2]
        assertEquals("9", link.ref)
        // Deleting a shortcut leaves its target alone.
        GoogleDrive(tokens, base).delete(link)
        assertEquals("PATCH /drive/v3/files/5", seen.last().line)
        assertEquals("""{"trashed":true}""", seen.last().text)
        GoogleDrive(tokens, base).read(items[1], ByteArrayOutputStream()) {}
        assertTrue(seen.last().line.startsWith("GET /drive/v3/files/2/export?mimeType="))
    }

    @Test fun `Google Drive uploads in two steps`() {
        redirects["/upload/drive/v3/files"] = "$base/session/1"
        val file = File(tmp.root, "a.bin").apply { writeBytes(ByteArray(300_000) { it.toByte() }) }
        answer = { r -> 200 to if (r.line.startsWith("GET")) """{"files":[{"id":"1","name":"A.bin","mimeType":"x/y"}]}""" else "{}" }
        var bytes = 0L
        val result = GoogleDrive(tokens, base).upload(listOf(file), "F") { bytes = it.bytesDone }
        assertNull(result.problem)
        assertTrue(""""name":"a (1).bin","parents":["F"]""" in seen[1].text)
        assertEquals("PUT /session/1", seen[2].line)
        assertTrue(file.readBytes().contentEquals(seen[2].body))
        assertEquals(300_000, bytes)
    }

    @Test fun `OneDrive lists, and downloads without passing its token on`() {
        answer = { r ->
            when {
                r.line.endsWith("/content") -> 302 to ""
                "page2" in r.line -> 200 to """{"value":[{"id":"C!3","name":"n","package":{}}]}"""
                "/children" in r.line -> 200 to """{"@odata.nextLink":"$base/page2","value":[{"id":"A!1","name":"Docs","folder":{},"size":5},{"id":"B!2","name":"b.txt","file":{},"size":2,"lastModifiedDateTime":"2026-01-02T03:04:05Z"}]}"""
                else -> 200 to "hi"
            }
        }
        redirects["/me/drive/items/B!2/content"] = "http://localhost:${server.address.port}/download"
        val drive = OneDrive(tokens, base)
        val items = drive.list(drive.root)
        assertEquals(listOf("items/A!1", "items/B!2"), items.map { it.ref })
        assertTrue(seen[0].line.startsWith("GET /me/drive/root/children?"))
        val out = ByteArrayOutputStream()
        drive.read(items[1], out) {}
        assertEquals("hi", out.toString())
        assertEquals("Bearer old", seen[2].auth)
        assertNull(seen.last().auth)
    }

    @Test fun `OneDrive uploads large files in pieces`() {
        val size = 11_000_000
        answer = { r ->
            when {
                "createUploadSession" in r.line -> 200 to """{"uploadUrl":"$base/up"}"""
                r.line == "PUT /up" -> 202 to "{}"
                else -> 200 to """{"value":[]}"""
            }
        }
        val file = File(tmp.root, "50% #1.bin").apply { writeBytes(ByteArray(size)) }
        assertNull(OneDrive(tokens, base).upload(listOf(file), "items/A!1").problem)
        assertEquals("POST /me/drive/items/A!1:/50%25%20%231.bin:/createUploadSession", seen[1].line)
        assertEquals(listOf("bytes 0-10485759/$size", "bytes 10485760-10999999/$size"), seen.drop(2).map { it.range })
        assertTrue(seen.drop(2).all { it.auth == null })
    }

    @Test fun `renews a refused sign-in once, then asks the user`() {
        answer = { r -> if (r.auth == "Bearer new") 200 to """{"files":[]}""" else 401 to "" }
        GoogleDrive(tokens, base).list("root")
        assertEquals(listOf(false, true), renewals)
        answer = { 401 to "" }
        assertEquals(RemoteProblem.SIGN_IN_AGAIN, problemOf { GoogleDrive(tokens, base).list("root") }.problem)
        answer = { 403 to """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""" }
        assertEquals(RemoteProblem.NO_SPACE, problemOf { GoogleDrive(tokens, base).list("root") }.problem)
        answer = { 503 to "" }
        assertEquals(RemoteProblem.TOO_MANY_REQUESTS, problemOf { GoogleDrive(tokens, base).list("root") }.problem)
    }

    @Test fun `Microsoft sign-in proves who started it`() {
        val signIn = MicrosoftSignIn("client", base)
        val pending = signIn.begin()
        val address = signIn.address(pending)
        assertEquals("S256", address.queryParameter("code_challenge_method"))
        assertFalse(pending.verifier in address.toString())
        assertEquals(RemoteProblem.BAD_LOGIN, problemOf { signIn.finish(pending, "forged", "code") }.problem)
        assertTrue(seen.isEmpty())
        answer = { 200 to """{"access_token":"a","refresh_token":"r","expires_in":3600}""" }
        assertEquals(MicrosoftTokens("a", "r", 3600), signIn.finish(pending, pending.state, "code"))
        assertTrue("code_verifier=${pending.verifier}" in seen.single().text && "client_secret" !in seen.single().text)
        answer = { 400 to """{"error":"invalid_grant"}""" }
        assertEquals(RemoteProblem.SIGN_IN_AGAIN, problemOf { signIn.renew("old") }.problem)
    }
}
