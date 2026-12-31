package com.vaultx.explorer.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class WebRequest(
    val method: String,
    val path: String,
    val query: Map<String, List<String>>,
    /** Names are in lower case. */
    val headers: Map<String, String>,
    val body: ByteArray,
    val remoteAddress: String,
) {
    /** The fields of a form that was sent with POST. */
    val form: Map<String, List<String>> by lazy { parseFields(body.toString(Charsets.UTF_8)) }

    fun query(name: String): String? = query[name]?.firstOrNull()

    fun cookie(name: String): String? = headers["cookie"].orEmpty().split(';')
        .map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
}

sealed interface WebBody {
    class Bytes(val bytes: ByteArray) : WebBody
    /** Sent in parts if the browser asks for that, so a video can be moved to any point. */
    class OfFile(val file: File) : WebBody
    /** Something whose length is not known before it is written. */
    class Stream(val write: (OutputStream) -> Unit) : WebBody
}

class WebResponse(val status: Int, val type: String, val body: WebBody, val headers: Map<String, String> = emptyMap())

/**
 * A small web server for the browsers in the same home. It listens on one address only, which keeps it off the
 * mobile network. [onSent] is called while files go out, so that a long film counts as use.
 */
class WebServer(private val onSent: () -> Unit = {}, private val handle: (WebRequest) -> WebResponse) {
    private val lock = Any()
    private var listener: ServerSocket? = null
    private val connections = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue()) { job ->
        Thread(job, "web share").apply { isDaemon = true }
    }

    val isListening: Boolean get() = synchronized(lock) { listener?.isClosed == false }

    /** Tries [ports] in turn and returns the one it got. */
    @Throws(IOException::class)
    fun listen(address: InetAddress, ports: List<Int>): Int = synchronized(lock) {
        pause()
        var problem: IOException? = null
        for (port in ports) {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(address, port))
                listener = socket
                Thread({ accept(socket) }, "web share door").apply { isDaemon = true }.start()
                return socket.localPort
            } catch (e: IOException) {
                socket.close()
                problem = e
            }
        }
        throw problem ?: IOException("No port to try")
    }

    /** Hangs up on everyone. [listen] can be called again. */
    fun pause() = synchronized(lock) {
        listener?.close()
        listener = null
        connections.forEach(::hangUp)
    }

    fun close() {
        pause()
        workers.shutdownNow()
    }

    private fun accept(door: ServerSocket) {
        while (!door.isClosed) {
            val socket = try {
                door.accept()
            } catch (_: IOException) {
                door.close()
                return
            }
            connections += socket
            // Closed between accept and the line above: pause() did not see this one.
            if (door.isClosed) return hangUp(socket)
            try {
                workers.execute { serve(socket) }
            } catch (_: RejectedExecutionException) {
                hangUp(socket)
            }
        }
    }

    private fun hangUp(socket: Socket) {
        connections -= socket
        runCatching { socket.close() }
    }

    private fun serve(socket: Socket) {
        try {
            socket.soTimeout = READ_TIMEOUT
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream(), BUFFER)
            while (serveOne(socket, input, output)) output.flush()
            output.flush()
        } catch (_: IOException) {
            // The browser went away, which it does all the time.
        } finally {
            hangUp(socket)
        }
    }

    /** False when the connection has to end. */
    private fun serveOne(socket: Socket, input: InputStream, output: OutputStream): Boolean {
        val request = try {
            readRequest(socket, input) ?: return false
        } catch (e: BadRequest) {
            send(null, WebResponse(e.status, "text/plain", WebBody.Bytes(ByteArray(0))), output, keep = false)
            return false
        }
        val keep = request.headers["connection"]?.lowercase() != "close"
        // A web page elsewhere can point its own name at this phone. Its requests carry that name, so they stop here.
        val host = request.headers["host"].orEmpty().substringBeforeLast(':')
        val response = if (host != socket.localAddress.hostAddress) {
            WebResponse(421, "text/plain", WebBody.Bytes(ByteArray(0)))
        } else {
            try {
                handle(request)
            } catch (_: IOException) {
                WebResponse(404, "text/plain", WebBody.Bytes(ByteArray(0)))
            }
        }
        send(request, response, output, keep)
        return keep
    }

    private class BadRequest(val status: Int) : IOException()

    private fun readRequest(socket: Socket, input: InputStream): WebRequest? {
        var left = MAX_HEAD
        fun line(): String? {
            val bytes = java.io.ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (--left < 0) throw BadRequest(431)
                if (b == '\n'.code) return bytes.toString("UTF-8").removeSuffix("\r")
                bytes.write(b)
            }
        }
        val start = (line() ?: return null).split(' ')
        if (start.size != 3 || start[2] != "HTTP/1.1") throw BadRequest(if (start.size == 3) 505 else 400)
        val headers = HashMap<String, String>()
        while (true) {
            val line = line() ?: return null
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon < 1) throw BadRequest(400)
            headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
        }
        if (start[0] !in setOf("GET", "HEAD", "POST")) throw BadRequest(405)
        if ("transfer-encoding" in headers) throw BadRequest(411)
        val length = headers["content-length"]?.let { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: throw BadRequest(400) } ?: 0
        if (length > MAX_BODY) throw BadRequest(413)
        val body = ByteArray(length.toInt())
        var got = 0
        while (got < body.size) {
            val n = input.read(body, got, body.size - got)
            if (n < 0) throw EOFException()
            got += n
        }
        return WebRequest(
            method = start[0],
            path = start[1].substringBefore('?'),
            query = parseFields(start[1].substringAfter('?', "")),
            headers = headers,
            body = body,
            remoteAddress = socket.inetAddress.hostAddress.orEmpty(),
        )
    }

    private fun send(request: WebRequest?, response: WebResponse, output: OutputStream, keep: Boolean) {
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = response.type
        headers["X-Content-Type-Options"] = "nosniff"
        headers["Referrer-Policy"] = "no-referrer"
        headers["X-Frame-Options"] = "DENY"
        headers["Cross-Origin-Resource-Policy"] = "same-origin"
        // Nothing stays behind in a browser that other people use too.
        headers["Cache-Control"] = "no-store"
        headers += response.headers
        headers["Connection"] = if (keep) "keep-alive" else "close"
        val withBody = request?.method != "HEAD"
        fun head(status: Int) {
            val text = StringBuilder("HTTP/1.1 $status ${REASONS[status] ?: "Status"}\r\n")
            headers.forEach { (name, value) -> text.append("$name: $value\r\n") }
            output.write(text.append("\r\n").toString().toByteArray(Charsets.UTF_8))
        }
        when (val body = response.body) {
            is WebBody.Bytes -> {
                headers["Content-Length"] = body.bytes.size.toString()
                head(response.status)
                if (withBody) output.write(body.bytes)
            }
            is WebBody.Stream -> {
                headers["Transfer-Encoding"] = "chunked"
                head(response.status)
                if (withBody) {
                    val chunks = Chunks(output, onSent)
                    body.write(chunks)
                    // Only reached if all went well. Without it the browser knows that the download is incomplete.
                    chunks.finish()
                }
            }
            is WebBody.OfFile -> RandomAccessFile(body.file, "r").use { file ->
                val size = file.length()
                val changed = httpDate(body.file.lastModified())
                headers["Accept-Ranges"] = "bytes"
                headers["Last-Modified"] = changed
                val wanted = request?.headers?.get("range")?.takeIf { (request.headers["if-range"] ?: changed) == changed }
                val range = wanted?.let { parseRange(it, size) }
                if (range != null && range.isEmpty()) {
                    headers["Content-Range"] = "bytes */$size"
                    headers["Content-Length"] = "0"
                    head(416)
                    return
                }
                val part = range ?: 0 until size
                if (range != null) headers["Content-Range"] = "bytes ${part.first}-${part.last}/$size"
                headers["Content-Length"] = (part.last - part.first + 1).toString()
                head(if (range != null) 206 else response.status)
                if (withBody) copy(file, part, output)
            }
        }
    }

    private fun copy(file: RandomAccessFile, part: LongRange, output: OutputStream) {
        val buffer = ByteArray(BUFFER)
        file.seek(part.first)
        var left = part.last - part.first + 1
        while (left > 0) {
            val n = file.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw EOFException()
            output.write(buffer, 0, n)
            left -= n
            onSent()
        }
    }

    private class Chunks(private val output: OutputStream, private val onSent: () -> Unit) : OutputStream() {
        private val buffer = ByteArray(BUFFER)
        private var filled = 0

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            var from = offset
            var left = length
            while (left > 0) {
                val n = minOf(left, buffer.size - filled)
                bytes.copyInto(buffer, filled, from, from + n)
                filled += n; from += n; left -= n
                if (filled == buffer.size) send()
            }
        }

        private fun send() {
            if (filled == 0) return
            output.write("${filled.toString(16)}\r\n".toByteArray())
            output.write(buffer, 0, filled)
            output.write("\r\n".toByteArray())
            filled = 0
            onSent()
        }

        fun finish() {
            send()
            output.write("0\r\n\r\n".toByteArray())
        }
    }

    private companion object {
        /** Enough for several browsers. Each opens about six. */
        const val MAX_CONNECTIONS = 48
        const val READ_TIMEOUT = 20_000
        const val MAX_HEAD = 32 * 1024
        const val MAX_BODY = 1024 * 1024
        const val BUFFER = 64 * 1024
        val REASONS = mapOf(
            200 to "OK", 206 to "Partial Content", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found",
            405 to "Method Not Allowed", 411 to "Length Required", 413 to "Content Too Large", 416 to "Range Not Satisfiable",
            421 to "Misdirected Request", 429 to "Too Many Requests", 431 to "Request Header Fields Too Large", 505 to "HTTP Version Not Supported",
        )
    }
}

internal fun parseFields(text: String): Map<String, List<String>> = text.split('&').filter { it.isNotEmpty() }
    .groupBy({ decode(it.substringBefore('=')) }, { decode(it.substringAfter('=', "")) })

private fun decode(text: String): String = try {
    URLDecoder.decode(text, "UTF-8")
} catch (_: IllegalArgumentException) {
    ""
}

/** Null for anything but one simple range, which means: send it all. Empty if the range lies outside the file. */
internal fun parseRange(header: String, size: Long): LongRange? {
    val (from, to) = Regex("""bytes=(\d*)-(\d*)""").matchEntire(header.trim())?.destructured ?: return null
    if (from.isEmpty()) {
        val last = to.toLongOrNull() ?: return null
        return if (last == 0L) LongRange.EMPTY else (size - last).coerceAtLeast(0) until size
    }
    val start = from.toLongOrNull() ?: return LongRange.EMPTY
    val end = if (to.isEmpty()) size - 1 else (to.toLongOrNull() ?: Long.MAX_VALUE)
    if (end < start && to.isNotEmpty()) return null
    return if (start >= size) LongRange.EMPTY else start..minOf(end, size - 1)
}

private val HTTP_DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC)

internal fun httpDate(millis: Long): String = HTTP_DATE.format(Instant.ofEpochMilli(millis))
