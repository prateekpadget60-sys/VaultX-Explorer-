package com.vaultx.explorer.core.remote

import com.vaultx.explorer.core.BAD_CHARACTERS
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import kotlinx.serialization.Serializable

@Serializable
enum class RemoteKind { FTP, SMB, GOOGLE_DRIVE, ONEDRIVE }

/** A place the user added. Holds sign-ins, so it is only ever written through [ConnectionStore]. */
@Serializable
data class Connection(
    val id: String,
    val kind: RemoteKind,
    val name: String,
    val host: String = "",
    /** 0 is the usual port. */
    val port: Int = 0,
    /** Empty to connect as a guest. The account's email address for cloud storage. */
    val user: String = "",
    val password: String = "",
    /** Where browsing starts. For shared folders the first part is the name of the share. */
    val folder: String = "",
    /** FTP only. */
    val encrypted: Boolean = true,
    /** Fingerprint of a certificate that only the user vouches for. FTP only. */
    val certificate: String? = null,
    /** OneDrive only. Google Drive's sign-in is kept by Google Play services. */
    val refreshToken: String = "",
) {
    /** Without this, a password could end up in a log. */
    override fun toString() = "Connection($id, $kind)"
}

/** [REFUSED] is a server that does not say whether something is missing or not allowed. */
enum class RemoteProblem {
    OFFLINE, UNKNOWN_HOST, UNREACHABLE, TIMEOUT, BAD_LOGIN, SIGN_IN_AGAIN, NOT_SET_UP,
    NO_ENCRYPTION, CERTIFICATE, NO_PERMISSION, REFUSED, MISSING, TAKEN, NO_SPACE, TOO_MANY_REQUESTS, OTHER;

    /** Problems of one file. After any other, the rest of a job would fail too. */
    val isAboutOneFile get() = this == NO_PERMISSION || this == REFUSED || this == MISSING || this == TAKEN
}

/** [certificate] is the fingerprint the user can compare, for [RemoteProblem.CERTIFICATE]. */
class RemoteException(val problem: RemoteProblem, cause: Throwable? = null, val certificate: String? = null) :
    IOException("$problem", cause)

/** [ref] is how the server knows the item: a path, or an id for cloud storage. */
data class RemoteItem(
    val ref: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long = 0,
    /** 0 if the server does not say. */
    val modifiedAt: Long = 0,
    /** For files that only exist online, such as a Google Doc: the kind of file to download instead. */
    val exportAs: String? = null,
    /** For a shortcut, the shortcut itself. Renaming or deleting must not touch what it points to. */
    val shortcut: String? = null,
)

/** One open connection. Not thread-safe. Everything here blocks, and throws [RemoteException] when it fails. */
interface RemoteStorage : Closeable {
    val root: String

    /** True if deleted items wait in the service's own bin. */
    val hasBin: Boolean get() = false

    /** False where only the server can add folders, like the list of shares. */
    fun canWrite(folder: String): Boolean = true
    fun list(folder: String): List<RemoteItem>
    fun read(item: RemoteItem, target: OutputStream, onBytes: (Long) -> Unit)

    /** The file only appears under [name] once it is complete. [name] must be free. */
    fun write(folder: String, name: String, source: InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit)
    fun createFolder(folder: String, name: String): RemoteItem

    /** [folder] is the one [item] is in. */
    fun rename(folder: String, item: RemoteItem, name: String)

    /** Folders go with everything in them. */
    fun delete(item: RemoteItem)
}

/**
 * A name that is safe to create on the phone. Servers can send any name, and one like "../../Download/x" must not
 * reach a folder other than the chosen one.
 */
fun safeName(name: String): String {
    val clean = name.map { if (it in BAD_CHARACTERS || it.isISOControl()) '_' else it }.joinToString("").trim()
    if (clean.isEmpty() || clean.all { it == '.' }) return "_"
    if (clean.toByteArray().size <= MAX_NAME_BYTES) return clean
    val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" }.orEmpty()
    var stem = clean.removeSuffix(extension)
    while ((stem + extension).toByteArray().size > MAX_NAME_BYTES) {
        stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
    }
    return stem + extension
}

/** Leaves room for " (1)" within the 255 bytes that Android allows. */
private const val MAX_NAME_BYTES = 240

/** [name], or "name (1)", "name (2)" and so on if it is taken. */
internal fun freeName(name: String, isTaken: (String) -> Boolean): String {
    if (!isTaken(name)) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(1) { it + 1 }.map { "${name.substring(0, dot)} ($it)${name.substring(dot)}" }.first { !isTaken(it) }
}

internal fun joinPath(folder: String, name: String) = if (folder.isEmpty() || folder.endsWith("/")) folder + name else "$folder/$name"

/** What can be read out of an address the way people type or paste it. */
data class Address(val host: String, val port: Int = 0, val user: String = "", val folder: String = "")

/** Understands "192.168.1.5", "nas.local:2121", "ftp://me@host/music" and "\\PC\Shared". Null if there is no host in it. */
fun parseAddress(text: String): Address? {
    var rest = text.trim().replace('\\', '/').substringAfter("://").trimStart('/')
    val folder = rest.substringAfter('/', "").trim('/')
    rest = rest.substringBefore('/')
    val user = rest.substringBeforeLast('@', "").substringBefore(':')
    rest = rest.substringAfterLast('@')
    val v6 = Regex("""\[([0-9a-fA-F:.%\w]+)](?::(\d+))?""").matchEntire(rest)
    val bare = rest.count { it == ':' } > 1
    val host = v6?.groupValues?.get(1) ?: if (bare) rest else rest.substringBefore(':')
    val portText = v6?.groupValues?.get(2) ?: if (bare) "" else rest.substringAfter(':', "")
    val port = if (portText.isEmpty()) 0 else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    if (host.isEmpty() || host.any { it.isWhitespace() || it.isISOControl() || it in "\"<>?*|" }) return null
    // A plus sign is an ordinary character here, unlike in a web form.
    val decode = { s: String -> runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s) }
    val isUrl = "://" in text
    return Address(host, port, if (isUrl) decode(user) else user, if (isUrl) decode(folder) else folder)
}
