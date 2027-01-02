package com.vaultx.explorer.core

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A storage volume that others may look into. */
data class SharedVolume(val root: File, val label: String, val totalBytes: Long, val freeBytes: Long)

/** A browser that entered the code. */
data class Guest(val id: Int, val device: String, val address: String)

/** What [FileShare] needs from the phone. */
interface SharedPhone {
    val name: String
    fun volumes(): List<SharedVolume>
    /** Every photo, video, song and document on the phone. */
    fun media(): List<FileItem>
    /** A file of the web page, by name. */
    fun page(name: String): ByteArray?
    /** A small JPEG, or null if there is no picture of this file. */
    fun thumbnail(file: File): ByteArray?
    /** A JPEG for the screen of a PC or TV, of a photo that browsers may not know. */
    fun preview(file: File): ByteArray?
}

const val CODE_LENGTH = 6

/**
 * The phone's files as a web page. It can only read: there is no request that changes anything on the phone.
 *
 * Nothing but the page itself is sent before the code is entered. The vault lives outside the shared volumes, and
 * hidden files, the trash bin among them, are left out whatever the app's own settings say.
 */
class FileShare(
    private val phone: SharedPhone,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val onChange: () -> Unit = {},
) {
    private class Session(val token: String, val guest: Guest)

    private val lock = Any()
    private var sessions = emptyList<Session>()
    private var nextGuest = 1
    private var wrongTries = 0
    private var closedUntil = 0L

    @Volatile var code: String = newCode()
        private set
    @Volatile var lastUsedAt: Long = now()
        private set
    val guests: List<Guest> get() = synchronized(lock) { sessions.map { it.guest } }

    @Volatile private var media: Pair<Long, List<FileItem>>? = null

    private fun newCode() = buildString { repeat(CODE_LENGTH) { append(random.nextInt(10)) } }

    fun touch() {
        lastUsedAt = now()
    }

    /** The guest knows the code, so it changes too. */
    fun disconnect(guest: Guest) {
        synchronized(lock) {
            sessions = sessions.filter { it.guest.id != guest.id }
            code = newCode()
        }
        onChange()
    }

    fun answer(request: WebRequest): WebResponse {
        PAGE_FILES[request.path]?.let { (name, type) ->
            val bytes = phone.page(name) ?: return status(404)
            return WebResponse(200, type, WebBody.Bytes(bytes), mapOf("Content-Security-Policy" to PAGE_POLICY))
        }
        if (request.path == "/login") return if (request.method == "POST") login(request) else status(405)
        val session = session(request) ?: return status(401)
        touch()
        return when (request.path) {
            "/api/home" -> json(home())
            "/api/files" -> files(request)
            "/file" -> file(request)
            "/thumb" -> picture(request, phone::thumbnail)
            "/view" -> picture(request, phone::preview)
            "/zip" -> zip(request)
            "/logout" -> if (request.method == "POST") logout(session) else status(405)
            else -> status(404)
        }
    }

    // Getting in

    private fun session(request: WebRequest): Session? {
        val token = request.cookie(COOKIE) ?: return null
        return synchronized(lock) { sessions.firstOrNull { sameText(it.token, token) } }
    }

    private fun login(request: WebRequest): WebResponse {
        val typed = request.form["code"]?.firstOrNull().orEmpty().filter { it in '0'..'9' }
        val answer = synchronized(lock) {
            val wait = closedUntil - now()
            when {
                wait > 0 -> json("""{"wait":${(wait + 999) / 1000}}""", 429)
                !sameText(typed, code) -> {
                    // A new code and a pause leave no point in trying them all.
                    if (++wrongTries >= MAX_TRIES) {
                        wrongTries = 0
                        closedUntil = now() + PAUSE_MILLIS
                        code = newCode()
                        json("""{"wait":${PAUSE_MILLIS / 1000}}""", 429)
                    } else {
                        json("""{"left":${MAX_TRIES - wrongTries}}""", 403)
                    }
                }
                else -> {
                    wrongTries = 0
                    touch()
                    val token = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }
                    val guest = Guest(nextGuest++, describeBrowser(request.headers["user-agent"].orEmpty()), request.remoteAddress)
                    sessions = (sessions + Session(token, guest)).takeLast(MAX_GUESTS)
                    json("{}", headers = mapOf("Set-Cookie" to "$COOKIE=$token; HttpOnly; SameSite=Strict; Path=/"))
                }
            }
        }
        onChange()
        return answer
    }

    private fun logout(session: Session): WebResponse {
        synchronized(lock) { sessions = sessions - session }
        onChange()
        return json("{}", headers = mapOf("Set-Cookie" to "$COOKIE=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0"))
    }

    // Files

    /** "0/DCIM/a.jpg" for a file in the volume whose folder is called 0. Null if it is not there or not for others. */
    internal fun find(id: String): File? {
        val parts = id.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || '\u0000' in id || parts.any { it.startsWith('.') }) return null
        val root = phone.volumes().firstOrNull { it.root.name == parts[0] }?.root ?: return null
        return try {
            val base = root.canonicalFile
            val file = File(base, parts.drop(1).joinToString("/")).canonicalFile
            // Checked again on the real path, in case a link leads somewhere else.
            file.takeIf { it.startsWith(base) && it.exists() && it.relativeTo(base).path.split('/').none { part -> part.startsWith('.') } }
        } catch (_: IOException) {
            null
        }
    }

    private fun home() = buildString {
        append("""{"phone":${quote(phone.name)},"volumes":[""")
        phone.volumes().joinTo(this, ",") {
            """{"id":${quote(it.root.name)},"label":${quote(it.label)},"total":${it.totalBytes},"free":${it.freeBytes}}"""
        }
        append("]}")
    }

    /** One page of a folder or of a kind of file, or of what a search in it finds. */
    private fun files(request: WebRequest): WebResponse {
        val from = request.query("from")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val text = request.query("q").orEmpty().trim()
        // The same rules as in the app: words in any order, whatever the case and accents.
        val words = NameWords(text)
        val kind = request.query("kind")
        val all: Sequence<FileItem> = if (kind != null) {
            val category = HOME_CATEGORIES.firstOrNull { it.name == kind } ?: return status(404)
            mediaFiles().asSequence().filter { it.category == category && words.rank(it.name) != null }
        } else {
            val folder = find(request.query("path").orEmpty())?.takeIf { it.isDirectory } ?: return status(404)
            if (text.isNotEmpty()) filesUnder(folder, showHidden = false).filter { words.rank(it.name) != null }.take(SEARCH_LIMIT)
            else listFolder(folder, SortOrder(), showHidden = false).asSequence()
        }
        val roots = phone.volumes().map { it.root to it.root.canonicalFile }
        val page = all.drop(from).take(PAGE_SIZE + 1).toList()
        val rows = page.take(PAGE_SIZE).mapNotNull { item -> idOf(item.file, roots)?.let { row(item, it) } }
        return json("""{"items":[${rows.joinToString(",")}],"next":${if (page.size > PAGE_SIZE) from + PAGE_SIZE else null}}""")
    }

    /** Newest first. Kept for a while, because each page of a long list would read them all again. */
    private fun mediaFiles(): List<FileItem> {
        media?.let { (at, files) -> if (now() - at in 0 until MEDIA_FRESH_MILLIS) return files }
        return phone.media().sortedByDescending { it.modifiedAt }.also { media = now() to it }
    }

    private fun idOf(file: File, roots: List<Pair<File, File>>): String? = roots.firstNotNullOfOrNull { (root, real) ->
        listOf(root, real).firstOrNull { file.startsWith(it) }?.let { "${root.name}/${file.relativeTo(it).path}" }
    }

    private fun row(item: FileItem, id: String) =
        """{"id":${quote(id)},"name":${quote(item.name)},"kind":"${if (item.isDirectory) "FOLDER" else item.category.name}","size":${item.size},"date":${item.modifiedAt}}"""

    private fun file(request: WebRequest): WebResponse {
        val file = find(request.query("id").orEmpty())?.takeIf { it.isFile } ?: return status(404)
        val type = webType(file)
        val headers = HashMap<String, String>()
        if (request.query("save") != null || type == UNKNOWN_TYPE) headers["Content-Disposition"] = attachment(file.name)
        // A file must never run as a part of this page. Browsers can't show a PDF under this rule, and it has no need for it.
        if (type != "application/pdf") headers["Content-Security-Policy"] = "sandbox; default-src 'none'; style-src 'unsafe-inline'; media-src 'self'; img-src 'self'"
        return WebResponse(200, type, WebBody.OfFile(file), headers)
    }

    private fun picture(request: WebRequest, make: (File) -> ByteArray?): WebResponse {
        val file = find(request.query("id").orEmpty())?.takeIf { it.isFile } ?: return status(404)
        return WebResponse(200, "image/jpeg", WebBody.Bytes(make(file) ?: return status(404)))
    }

    /** The chosen files and folders in one download. It is made while it is sent, so its size does not matter. */
    private fun zip(request: WebRequest): WebResponse {
        val chosen = (request.form["id"] ?: request.query["id"]).orEmpty().mapNotNull(::find).distinct()
        if (chosen.isEmpty()) return status(404)
        val name = if (chosen.size == 1) chosen[0].name else "Files from ${phone.name}"
        return WebResponse(200, "application/zip", WebBody.Stream { writeZip(chosen, it) }, mapOf("Content-Disposition" to attachment("$name.zip")))
    }

    private fun writeZip(chosen: List<File>, output: OutputStream) {
        val used = HashSet<String>()
        ZipOutputStream(output).apply {
            // Photos and videos are compressed already. Trying again would only slow the download down.
            setLevel(Deflater.NO_COMPRESSION)
            for (top in chosen) {
                val name = freeEntryName(top.name, used)
                walk(top, showHidden = false).forEach { file ->
                    // A link could lead out of the shared storage.
                    if (!file.isDirectory && !isShared(file)) return@forEach
                    val inside = file.relativeTo(top).path
                    val path = if (inside.isEmpty()) name else "$name/$inside"
                    putNextEntry(ZipEntry(if (file.isDirectory) "$path/" else path).apply { time = file.lastModified() })
                    if (!file.isDirectory) file.inputStream().use { it.copyTo(this, 64 * 1024) }
                    closeEntry()
                }
            }
            finish()
        }
    }

    private fun isShared(file: File): Boolean = file.canRead() && phone.volumes().any { file.canonicalFile.startsWith(it.root.canonicalFile) }

    private fun status(code: Int) = WebResponse(code, "text/plain", WebBody.Bytes(ByteArray(0)))

    private fun json(text: String, status: Int = 200, headers: Map<String, String> = emptyMap()) =
        WebResponse(status, "application/json", WebBody.Bytes(text.toByteArray()), headers)

    companion object {
        const val MAX_TRIES = 5
        const val PAUSE_MILLIS = 30_000L
        const val PAGE_SIZE = 200
        private const val SEARCH_LIMIT = 500
        private const val MAX_GUESTS = 10
        private const val MEDIA_FRESH_MILLIS = 30_000L
        private const val COOKIE = "filepitara"

        private const val PAGE_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; " +
            "media-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"

        private val PAGE_FILES = mapOf(
            "/" to ("index.html" to "text/html; charset=utf-8"),
            "/app.css" to ("app.css" to "text/css; charset=utf-8"),
            "/app.js" to ("app.js" to "text/javascript; charset=utf-8"),
            "/figtree-400.ttf" to ("figtree-400.ttf" to "font/ttf"),
            "/figtree-600.ttf" to ("figtree-600.ttf" to "font/ttf"),
            "/figtree-700.ttf" to ("figtree-700.ttf" to "font/ttf"),
        )
    }
}

private fun sameText(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

private fun freeEntryName(name: String, used: MutableSet<String>): String {
    val stem = name.substringBeforeLast('.', name)
    val end = name.removePrefix(stem)
    return generateSequence(0) { it + 1 }.map { if (it == 0) name else "$stem ($it)$end" }.first { used.add(it.lowercase()) }
}

internal fun quote(text: String): String = buildString {
    append('"')
    for (c in text) if (c == '"' || c == '\\' || c < ' ' || c == '\u2028' || c == '\u2029') append("\\u%04x".format(c.code)) else append(c)
    append('"')
}

/** Browsers that don't know the second form use the first, where letters outside ASCII become underscores. */
internal fun attachment(name: String): String {
    val plain = name.map { if (it in ' '..'~' && it != '"' && it != '\\') it else '_' }.joinToString("")
    val full = name.toByteArray().joinToString("") {
        val c = it.toInt().toChar()
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._") c.toString() else "%%%02X".format(it)
    }
    return "attachment; filename=\"$plain\"; filename*=UTF-8''$full"
}

private const val UNKNOWN_TYPE = "application/octet-stream"

/** Only what a browser can show. Web pages count as plain text, because they could run code. */
internal fun webType(file: File): String = when (file.extension.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "bmp" -> "image/bmp"
    "avif" -> "image/avif"
    "svg" -> "image/svg+xml"
    "mp4", "m4v" -> "video/mp4"
    // Browsers that play these videos do so only under the names of their close relatives.
    "mov" -> "video/mp4"
    "mkv", "webm" -> "video/webm"
    "3gp" -> "video/3gpp"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "aac" -> "audio/aac"
    "ogg", "opus" -> "audio/ogg"
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    "pdf" -> "application/pdf"
    "txt", "log", "md", "csv", "json", "xml", "html", "htm" -> "text/plain; charset=utf-8"
    else -> UNKNOWN_TYPE
}

/** "Chrome on Windows", as far as a browser tells. */
internal fun describeBrowser(agent: String): String {
    val system = when {
        "Tizen" in agent || "SMART-TV" in agent -> return "Samsung TV"
        "Web0S" in agent || "webOS" in agent -> return "LG TV"
        "TV" in agent || "BRAVIA" in agent || "AFT" in agent -> return "TV"
        "Windows" in agent -> "Windows"
        "iPhone" in agent -> "iPhone"
        "iPad" in agent -> "iPad"
        "Mac OS" in agent -> "Mac"
        "Android" in agent -> "Android"
        "CrOS" in agent -> "Chromebook"
        "Linux" in agent -> "Linux"
        else -> return "Browser"
    }
    val browser = when {
        "Edg" in agent -> "Edge"
        "OPR/" in agent -> "Opera"
        "Firefox/" in agent -> "Firefox"
        "Chrome/" in agent -> "Chrome"
        "Safari/" in agent -> "Safari"
        else -> return system
    }
    return "$browser on $system"
}
