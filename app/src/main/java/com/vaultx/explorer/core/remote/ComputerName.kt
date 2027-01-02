package com.vaultx.explorer.core.remote

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

private const val NAME_PORT = 137
private const val NAME_LENGTH = 18

/** Asks a Windows computer or NAS for its name (NetBIOS node status). Null if it does not answer, as Macs don't. */
fun computerName(address: InetAddress, timeoutMillis: Int = 700): String? = try {
    DatagramSocket().use { socket ->
        socket.soTimeout = timeoutMillis
        val question = nameQuestion()
        socket.send(DatagramPacket(question, question.size, address, NAME_PORT))
        val answer = DatagramPacket(ByteArray(1024), 1024)
        socket.receive(answer)
        readName(answer.data.copyOf(answer.length))
    }
} catch (_: IOException) {
    null
}

/** Asks for all names ("*") of one computer. */
private fun nameQuestion(): ByteArray {
    val header = byteArrayOf(0x56, 0x58, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)
    // The name, padded to 16 bytes, with each half byte written as a letter from A on.
    val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
    val letters = name.flatMap { listOf(('A' + (it.toInt() shr 4)).code.toByte(), ('A' + (it.toInt() and 15)).code.toByte()) }.toByteArray()
    return header + byteArrayOf(32) + letters + byteArrayOf(0, 0, 0x21, 0, 1)
}

internal fun readName(answer: ByteArray): String? {
    // Header 12, name 34, type, class, time and length 10.
    val count = answer.getOrNull(56)?.toInt()?.and(0xFF) ?: return null
    for (i in 0 until count) {
        val start = 57 + i * NAME_LENGTH
        if (start + NAME_LENGTH > answer.size) return null
        val isGroup = answer[start + 16].toInt() and 0x80 != 0
        // Type 0 is the computer itself.
        if (answer[start + 15].toInt() == 0 && !isGroup) {
            return String(answer, start, 15, Charsets.ISO_8859_1).filter { !it.isISOControl() }.trim().ifEmpty { null }
        }
    }
    return null
}
