package com.vaultx.explorer.core.remote

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult.HandshakeStatus
import javax.net.ssl.SSLEngineResult.Status
import javax.net.ssl.SSLException

/**
 * TLS on top of [plain], done by [engine]. An ordinary SSLSocket can only continue a TLS session with the same port,
 * and an FTP server uses another port for every file. An engine can be told which session to continue.
 * For one thread at a time.
 */
internal class TlsDataSocket(private val plain: Socket, private val engine: SSLEngine) : Socket() {
    private val source = plain.getInputStream()
    private val sink = plain.getOutputStream()

    /** What came from the network and is still encrypted, ready to be read. */
    private val incoming = ByteBuffer.allocate(engine.session.packetBufferSize * 2).apply { flip() }
    private var clear = ByteBuffer.allocate(engine.session.applicationBufferSize * 2).apply { flip() }
    private var outgoing = ByteBuffer.allocate(engine.session.packetBufferSize * 2)
    private var closing = false

    /** True once the server has sent something after the handshake. */
    private var heard = false

    fun handshake() {
        engine.useClientMode = true
        engine.beginHandshake()
        while (true) {
            when (engine.handshakeStatus) {
                HandshakeStatus.FINISHED, HandshakeStatus.NOT_HANDSHAKING, null -> return
                HandshakeStatus.NEED_TASK -> runTasks()
                HandshakeStatus.NEED_WRAP -> encrypt(NOTHING.duplicate())
                else -> if (!decrypt()) throw SSLException("The server hung up during the handshake")
            }
        }
    }

    private fun runTasks() {
        while (true) (engine.delegatedTask ?: return).run()
    }

    private fun encrypt(data: ByteBuffer) {
        do {
            outgoing.clear()
            val result = engine.wrap(data, outgoing)
            sink.write(outgoing.array(), 0, outgoing.position())
            when (result.status) {
                Status.BUFFER_OVERFLOW -> outgoing = ByteBuffer.allocate(outgoing.capacity() * 2)
                Status.CLOSED -> if (data.hasRemaining()) throw SSLException("The connection is closed") else return
                else -> if (result.handshakeStatus == HandshakeStatus.NEED_TASK) runTasks()
            }
        } while (data.hasRemaining())
    }

    /** Takes one step towards more [clear] data. False at the end. */
    private fun decrypt(): Boolean {
        clear.compact()
        val result = try {
            engine.unwrap(incoming, clear)
        } finally {
            clear.flip()
        }
        when (result.status) {
            Status.CLOSED -> return false
            Status.BUFFER_OVERFLOW -> clear = ByteBuffer.allocate(clear.capacity() * 2).put(clear).apply { flip() }
            Status.BUFFER_UNDERFLOW -> {
                incoming.compact()
                val count = source.read(incoming.array(), incoming.position(), incoming.remaining())
                if (count > 0) incoming.position(incoming.position() + count)
                incoming.flip()
                return count >= 0
            }
            else -> heard = true
        }
        return true
    }

    /**
     * With TLS 1.3, each session can be continued once, and the server sends the ticket for the next time after the
     * handshake. An upload never reads, so without this the next file would be refused.
     */
    private fun takeTicket() {
        if (engine.session.protocol != "TLSv1.3") return
        heard = false
        plain.soTimeout = TICKET_MILLIS
        try {
            while (!heard || incoming.hasRemaining() || source.available() > 0) if (!decrypt()) return
        } catch (_: IOException) {
            // This server sends none.
        }
    }

    private val input = object : InputStream() {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (!clear.hasRemaining()) {
                if (!decrypt()) return -1
                // After the handshake the server may still ask for an answer, such as new keys.
                when (engine.handshakeStatus) {
                    HandshakeStatus.NEED_TASK -> runTasks()
                    HandshakeStatus.NEED_WRAP -> encrypt(NOTHING.duplicate())
                    else -> Unit
                }
            }
            return minOf(length, clear.remaining()).also { clear.get(target, offset, it) }
        }

        override fun close() = this@TlsDataSocket.close()
    }

    private val output = object : OutputStream() {
        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)
        override fun write(data: ByteArray, offset: Int, length: Int) {
            if (length > 0) encrypt(ByteBuffer.wrap(data, offset, length))
        }
        override fun flush() = sink.flush()
        override fun close() {
            if (!closing && !plain.isClosed) takeTicket()
            this@TlsDataSocket.close()
        }
    }

    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = output
    override fun setSoTimeout(timeout: Int) = plain.setSoTimeout(timeout)
    override fun getSoTimeout() = plain.soTimeout
    override fun isConnected() = plain.isConnected
    override fun isClosed() = plain.isClosed

    override fun close() {
        if (closing) return
        closing = true
        // Says goodbye, so the server knows that nothing is missing.
        runCatching {
            engine.closeOutbound()
            if (!plain.isClosed) encrypt(NOTHING.duplicate())
        }
        plain.close()
    }

    private companion object {
        const val TICKET_MILLIS = 1_000
        val NOTHING: ByteBuffer = ByteBuffer.allocate(0)
    }
}
