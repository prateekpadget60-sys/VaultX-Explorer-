package com.vaultx.explorer.core.remote

import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/** Gives an access token. With [renew], the last one was refused and a new one is needed. */
fun interface TokenSource {
    fun token(renew: Boolean): String
}

private val client by lazy {
    OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()
}

private val json = Json { ignoreUnknownKeys = true }
internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
internal val BINARY_TYPE = "application/octet-stream".toMediaType()

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.toBody() = toString().toRequestBody(JSON_TYPE)
internal fun Response.json(): JsonObject = runCatching { json.parseToJsonElement(body.string()).jsonObject }.getOrDefault(JsonObject(emptyMap()))

/** Requests to one cloud service: signs them, renews the sign-in once, and waits when the service asks to slow down. */
internal class CloudHttp(private val tokens: TokenSource) {
    fun <T> send(
        url: HttpUrl,
        method: String = "GET",
        body: RequestBody? = null,
        signed: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        handle: (Response) -> T,
    ): T = remote {
        var renewed = false
        var waits = 0
        while (true) {
            val request = Request.Builder().url(url).method(method, body)
            headers.forEach { (name, value) -> request.header(name, value) }
            if (signed) request.header("Authorization", "Bearer ${tokens.token(renewed)}")
            client.newCall(request.build()).execute().use { response ->
                if (response.isSuccessful) return@remote handle(response)
                val again = body?.isOneShot() != true
                if (response.code == 401 && signed && !renewed && again) {
                    renewed = true
                } else if ((response.code == 429 || response.code == 503) && waits < 2 && again) {
                    val seconds = response.header("Retry-After")?.toLongOrNull() ?: (2L shl waits)
                    if (seconds > 20) throw RemoteException(RemoteProblem.TOO_MANY_REQUESTS)
                    waits++
                    Thread.sleep(seconds * 1000)
                } else {
                    throw RemoteException(problem(response))
                }
            }
        }
        @Suppress("UNREACHABLE_CODE") error("The loop only ends by returning")
    }

    fun json(url: HttpUrl, method: String = "GET", body: RequestBody? = null) = send(url, method, body) { it.json() }

    private fun problem(response: Response): RemoteProblem {
        val text = response.peekBody(8_192).string()
        return when (response.code) {
            401 -> RemoteProblem.SIGN_IN_AGAIN
            403 -> when {
                "storageQuotaExceeded" in text -> RemoteProblem.NO_SPACE
                "ateLimitExceeded" in text -> RemoteProblem.TOO_MANY_REQUESTS
                // The Drive API has not been turned on in the Google project.
                "accessNotConfigured" in text || "SERVICE_DISABLED" in text -> RemoteProblem.NOT_SET_UP
                else -> RemoteProblem.NO_PERMISSION
            }
            404, 410 -> RemoteProblem.MISSING
            409 -> RemoteProblem.TAKEN
            429, 503 -> RemoteProblem.TOO_MANY_REQUESTS
            507 -> RemoteProblem.NO_SPACE
            else -> RemoteProblem.OTHER
        }
    }
}

/** Sends the next [size] bytes of [source]. They can only be read once, so a failed request is not repeated. */
internal class StreamBody(private val source: InputStream, private val size: Long, private val onBytes: (Long) -> Unit) : RequestBody() {
    override fun contentType() = BINARY_TYPE
    override fun contentLength() = size
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
        val buffer = ByteArray(64 * 1024)
        var left = size
        while (left > 0) {
            val read = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            // The file got shorter while it was being sent.
            if (read < 0) throw RemoteException(RemoteProblem.OTHER)
            sink.write(buffer, 0, read)
            left -= read
            onBytes(read.toLong())
        }
    }
}

internal fun Response.copyTo(target: OutputStream, onBytes: (Long) -> Unit) = body.byteStream().use { it.pump(target, onBytes) }

internal fun millis(time: String?): Long = time?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0
