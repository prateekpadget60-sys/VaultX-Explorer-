package com.vaultx.explorer.core.remote

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Encrypts and decrypts with a key that never leaves the phone. */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/** The places the user added, sign-ins included, as one encrypted file. */
class ConnectionStore(private val file: File, private val box: SecretBox) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _connections = MutableStateFlow<List<Connection>?>(null)

    /** Null until [load] has run. */
    val connections: StateFlow<List<Connection>?> = _connections

    @Synchronized
    fun load(): List<Connection> = _connections.value ?: read().also { _connections.value = it }

    private fun read(): List<Connection> {
        if (!file.exists()) return emptyList()
        // Without its key the file is of no use to anyone. The user signs in again.
        return try {
            json.decodeFromString<List<Connection>>(box.open(file.readBytes()).decodeToString())
        } catch (_: GeneralSecurityException) {
            emptyList()
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IOException) {
            emptyList()
        }
    }

    fun get(id: String): Connection? = load().firstOrNull { it.id == id }

    /** Adds [connection], or replaces the one with the same id. */
    @Synchronized
    fun save(connection: Connection) {
        val all = load()
        write(if (all.any { it.id == connection.id }) all.map { if (it.id == connection.id) connection else it } else all + connection)
    }

    /** Changes a connection only if it has not been removed in the meantime. */
    @Synchronized
    fun update(id: String, change: (Connection) -> Connection) {
        get(id)?.let { save(change(it)) }
    }

    @Synchronized
    fun remove(id: String) = write(load().filter { it.id != id })

    private fun write(all: List<Connection>) {
        file.parentFile?.mkdirs()
        val fresh = File(file.path + ".new")
        try {
            fresh.writeBytes(box.seal(json.encodeToString(all).encodeToByteArray()))
        } catch (e: GeneralSecurityException) {
            throw IOException("Cannot encrypt the connections", e)
        }
        if (!fresh.renameTo(file)) throw IOException("Cannot save the connections")
        _connections.value = all
    }
}
