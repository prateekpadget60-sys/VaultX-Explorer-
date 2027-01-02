package com.vaultx.explorer.core.remote

import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody

/** Microsoft asks for multiples of 320 KiB, and refuses 60 MiB or more at once. */
private const val PIECE = 32L * 320 * 1024
private const val FIELDS = "id,name,size,folder,file,lastModifiedDateTime"

/** OneDrive, through Microsoft Graph. An item's ref is its path in the API: "items/ID", or "root". */
class OneDrive(tokens: TokenSource, private val server: String = "https://graph.microsoft.com/v1.0") : RemoteStorage {
    private val http = CloudHttp(tokens)
    override val root = "root"
    override val hasBin get() = true

    private fun url(path: String): HttpUrl = "$server/me/$path".toHttpUrl()

    /** The address of the signed-in account. */
    fun account(): String = http.json(url("")).let { it.text("mail") ?: it.text("userPrincipalName") }.orEmpty()

    override fun list(folder: String): List<RemoteItem> {
        val items = mutableListOf<RemoteItem>()
        var next: HttpUrl? = url("drive/$folder/children?\$select=$FIELDS&\$top=200")
        while (next != null) {
            val answer = http.json(next)
            answer["value"]?.jsonArray?.mapNotNullTo(items) { toItem(it.jsonObject) }
            next = answer.text("@odata.nextLink")?.toHttpUrl()
        }
        return items
    }

    /** Null for notebooks, and for folders of other people, which live in another drive. */
    private fun toItem(entry: JsonObject): RemoteItem? {
        val isFolder = "folder" in entry
        if (!isFolder && "file" !in entry) return null
        return RemoteItem(
            "items/${entry.text("id") ?: return null}",
            entry.text("name").orEmpty(),
            isFolder,
            if (isFolder) 0 else entry.text("size")?.toLongOrNull() ?: 0,
            millis(entry.text("lastModifiedDateTime")),
        )
    }

    /** Answers with a redirect to a download server. OkHttp follows it without passing the token on. */
    override fun read(item: RemoteItem, target: OutputStream, onBytes: (Long) -> Unit) {
        http.send(url("drive/${item.ref}/content")) { it.copyTo(target, onBytes) }
    }

    /** A child of [folder] by name. Colons mark where the path starts and ends. */
    private fun child(folder: String, name: String, action: String): HttpUrl =
        url("drive/$folder:/").newBuilder().addPathSegment("$name:").addPathSegment(action).build()

    override fun write(folder: String, name: String, source: InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit) {
        if (size == 0L) {
            http.send(child(folder, name, "content"), "PUT", ByteArray(0).toRequestBody(BINARY_TYPE)) {}
            return
        }
        val about = buildJsonObject {
            putJsonObject("item") {
                put("@microsoft.graph.conflictBehavior", "fail")
                if (modifiedAt > 0) putJsonObject("fileSystemInfo") { put("lastModifiedDateTime", Instant.ofEpochMilli(modifiedAt).toString()) }
            }
        }
        val session = http.json(child(folder, name, "createUploadSession"), "POST", about.toBody()).text("uploadUrl")?.toHttpUrl()
            ?: throw RemoteException(RemoteProblem.OTHER)
        var sent = 0L
        var finished = false
        try {
            while (sent < size) {
                val length = minOf(PIECE, size - sent)
                // The address itself is the permission, so the token stays out of it.
                val range = "bytes $sent-${sent + length - 1}/$size"
                http.send(session, "PUT", StreamBody(source, length, onBytes), signed = false, headers = mapOf("Content-Range" to range)) {}
                sent += length
            }
            finished = true
        } finally {
            if (!finished) runCatching { http.send(session, "DELETE", signed = false) {} }
        }
    }

    override fun createFolder(folder: String, name: String): RemoteItem {
        val body = buildJsonObject {
            put("name", name)
            put("folder", JsonObject(emptyMap()))
            put("@microsoft.graph.conflictBehavior", "fail")
        }
        val id = http.json(url("drive/$folder/children"), "POST", body.toBody()).text("id") ?: throw RemoteException(RemoteProblem.OTHER)
        return RemoteItem("items/$id", name, isDirectory = true)
    }

    override fun rename(folder: String, item: RemoteItem, name: String) {
        http.json(url("drive/${item.ref}"), "PATCH", JsonObject(mapOf("name" to JsonPrimitive(name))).toBody())
    }

    /** Moves it to OneDrive's own recycle bin. */
    override fun delete(item: RemoteItem) = http.send(url("drive/${item.ref}"), "DELETE") {}

    override fun close() = Unit
}
