package com.vaultx.explorer.core.remote

import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody

private const val FOLDER = "application/vnd.google-apps.folder"
private const val SHORTCUT = "application/vnd.google-apps.shortcut"
private const val GOOGLE_TYPES = "application/vnd.google-apps."
private const val FIELDS = "id,name,mimeType,size,modifiedTime,shortcutDetails"

/** Google Docs are not files. Each kind is downloaded as the file other apps can open. */
private val EXPORTS = mapOf(
    "document" to ("docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    "spreadsheet" to ("xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    "presentation" to ("pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    "drawing" to ("png" to "image/png"),
)

/** The files in "My Drive". An item's ref is its Drive id. */
class GoogleDrive(tokens: TokenSource, private val server: String = "https://www.googleapis.com") : RemoteStorage {
    private val http = CloudHttp(tokens)
    override val root = "root"
    override val hasBin get() = true

    private fun url(path: String, vararg query: Pair<String, String>): HttpUrl =
        "$server/$path".toHttpUrl().newBuilder().apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()

    /** The address of the signed-in account. */
    fun account(): String =
        http.json(url("drive/v3/about", "fields" to "user(emailAddress)"))["user"]?.jsonObject?.text("emailAddress").orEmpty()

    override fun list(folder: String): List<RemoteItem> {
        val items = mutableListOf<RemoteItem>()
        var page: String? = null
        do {
            val query = arrayOf(
                "q" to "'$folder' in parents and trashed = false",
                "fields" to "nextPageToken,files($FIELDS)",
                "pageSize" to "1000",
            )
            val answer = http.json(url("drive/v3/files", *query, *listOfNotNull(page?.let { "pageToken" to it }).toTypedArray()))
            answer["files"]?.jsonArray?.mapNotNullTo(items) { toItem(it.jsonObject) }
            page = answer.text("nextPageToken")
        } while (page != null)
        return items
    }

    /** Null for forms, maps and the like, which can be neither opened nor downloaded as a file. */
    private fun toItem(file: JsonObject): RemoteItem? {
        val shortcut = file["shortcutDetails"]?.takeIf { file.text("mimeType") == SHORTCUT }?.jsonObject
        val type = shortcut?.text("targetMimeType") ?: file.text("mimeType").orEmpty()
        val id = shortcut?.text("targetId") ?: file.text("id") ?: return null
        val own = file.text("id").takeIf { shortcut != null }
        val name = file.text("name").orEmpty()
        val modified = millis(file.text("modifiedTime"))
        if (type == FOLDER) return RemoteItem(id, name, isDirectory = true, modifiedAt = modified, shortcut = own)
        if (type.startsWith(GOOGLE_TYPES)) {
            val (extension, export) = EXPORTS[type.removePrefix(GOOGLE_TYPES)] ?: return null
            return RemoteItem(id, "$name.$extension", isDirectory = false, modifiedAt = modified, exportAs = export, shortcut = own)
        }
        return RemoteItem(id, name, isDirectory = false, size = file.text("size")?.toLongOrNull() ?: 0, modifiedAt = modified, shortcut = own)
    }

    override fun read(item: RemoteItem, target: OutputStream, onBytes: (Long) -> Unit) {
        val address = if (item.exportAs != null) {
            url("drive/v3/files/${item.ref}/export", "mimeType" to item.exportAs)
        } else {
            url("drive/v3/files/${item.ref}", "alt" to "media")
        }
        http.send(address) { it.copyTo(target, onBytes) }
    }

    override fun write(folder: String, name: String, source: InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit) {
        val about = buildJsonObject {
            put("name", name)
            putJsonArray("parents") { add(folder) }
            if (modifiedAt > 0) put("modifiedTime", Instant.ofEpochMilli(modifiedAt).toString())
        }
        // First the name, which is answered with an address to send the contents to.
        val target = http.send(url("upload/drive/v3/files", "uploadType" to "resumable"), "POST", about.toBody()) { it.header("Location") }
            ?: throw RemoteException(RemoteProblem.OTHER)
        http.send(target.toHttpUrl(), "PUT", if (size == 0L) ByteArray(0).toRequestBody(BINARY_TYPE) else StreamBody(source, size, onBytes)) {}
    }

    override fun createFolder(folder: String, name: String): RemoteItem {
        // Drive would allow a second folder with the same name.
        if (list(folder).any { it.name.equals(name, ignoreCase = true) }) throw RemoteException(RemoteProblem.TAKEN)
        val body = buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER)
            putJsonArray("parents") { add(folder) }
        }
        val id = http.json(url("drive/v3/files", "fields" to "id"), "POST", body.toBody()).text("id") ?: throw RemoteException(RemoteProblem.OTHER)
        return RemoteItem(id, name, isDirectory = true)
    }

    override fun rename(folder: String, item: RemoteItem, name: String) {
        if (list(folder).any { it.ref != item.ref && it.name.equals(name, ignoreCase = true) }) throw RemoteException(RemoteProblem.TAKEN)
        // The extension of a Google Doc is only shown by FilePitara.
        val extension = item.exportAs?.let { type -> EXPORTS.values.first { it.second == type }.first }
        change(item, "name", JsonPrimitive(if (extension == null) name else name.removeSuffix(".$extension")))
    }

    override fun delete(item: RemoteItem) = change(item, "trashed", JsonPrimitive(true))

    private fun change(item: RemoteItem, key: String, value: JsonPrimitive) {
        http.json(url("drive/v3/files/${item.shortcut ?: item.ref}"), "PATCH", JsonObject(mapOf(key to value)).toBody())
    }

    override fun close() = Unit
}
