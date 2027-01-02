package com.vaultx.explorer.core.remote

import com.vaultx.explorer.core.PARTIAL_COPY
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPCmd
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient

private const val IMPLICIT_TLS_PORT = 990
private const val CONNECT_MILLIS = 10_000
private const val ANSWER_MILLIS = 20_000

/** FTP, and FTP inside TLS (FTPS). An item's ref is its full path. */
class FtpStorage(private val connection: Connection) : RemoteStorage {
    private val trust = CertificateCheck(connection.host, connection.certificate)
    private val client = if (connection.encrypted) TlsClient(connection, trust) else FTPClient()
    private var usesMlst = false
    override var root = ""
        private set

    init {
        var ready = false
        try {
            logIn()
            ready = true
        } catch (e: SSLException) {
            throw when {
                trust.rejected != null -> RemoteException(RemoteProblem.CERTIFICATE, e, trust.rejected)
                else -> RemoteException(RemoteProblem.NO_ENCRYPTION, e)
            }
        } catch (e: IOException) {
            throw e.asRemote()
        } finally {
            if (!ready) close()
        }
    }

    private fun logIn() {
        client.connectTimeout = CONNECT_MILLIS
        client.defaultTimeout = ANSWER_MILLIS
        client.dataTimeout = Duration.ofMillis(ANSWER_MILLIS.toLong())
        client.setControlKeepAliveTimeout(Duration.ofSeconds(60))
        client.controlEncoding = "UTF-8"
        client.isUseEPSVwithIPv4 = false
        val implicit = connection.port == IMPLICIT_TLS_PORT && connection.encrypted
        client.connect(connection.host, if (connection.port > 0) connection.port else if (implicit) IMPLICIT_TLS_PORT else FTP.DEFAULT_PORT)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) throw RemoteException(RemoteProblem.UNREACHABLE)
        client.soTimeout = ANSWER_MILLIS
        // "anonymous" with any password is how FTP spells "guest".
        val user = connection.user.ifEmpty { "anonymous" }
        val password = if (connection.user.isEmpty()) "guest" else connection.password
        if (!client.login(user, password)) {
            throw RemoteException(if (client.replyCode == FTPReply.NOT_LOGGED_IN) RemoteProblem.BAD_LOGIN else problem())
        }
        (client as? TlsClient)?.protectFiles()
        client.enterLocalPassiveMode()
        check(client.setFileType(FTP.BINARY_FILE_TYPE))
        usesMlst = client.hasFeature("MLST")
        if (client.hasFeature("UTF8")) client.sendCommand("OPTS UTF8 ON")
        if (connection.folder.isNotEmpty()) check(client.changeWorkingDirectory(connection.folder))
        root = client.printWorkingDirectory() ?: throw RemoteException(problem())
    }

    override fun list(folder: String): List<RemoteItem> = listAll(folder).filter { !it.name.startsWith(PARTIAL_COPY) }

    private fun listAll(folder: String): List<RemoteItem> = remote {
        // Some servers read a path with spaces or a dash as options, so go there first.
        check(client.changeWorkingDirectory(folder))
        val files = if (usesMlst) client.mlistDir() else {
            client.setListHiddenFiles(true)
            client.listFiles()
        }
        check(FTPReply.isPositiveCompletion(client.replyCode))
        files.filterNotNull()
            .filter { it.isValid && it.name != "." && it.name != ".." && '/' !in it.name }
            .map { it.toItem(folder) }
    }

    private fun FTPFile.toItem(folder: String): RemoteItem {
        val path = joinPath(folder, name)
        // A link does not say what it points to. If it can be entered, it is a folder.
        val isFolder = isDirectory || (isSymbolicLink && client.changeWorkingDirectory(path))
        return RemoteItem(path, name, isFolder, if (isFolder) 0 else size.coerceAtLeast(0), timestampInstant?.toEpochMilli() ?: 0)
    }

    override fun read(item: RemoteItem, target: OutputStream, onBytes: (Long) -> Unit) = remote {
        val input = client.retrieveFileStream(item.ref) ?: throw RemoteException(problem())
        input.use { it.pump(target, onBytes) }
        // The server only says here that it sent everything.
        check(client.completePendingCommand())
    }

    override fun write(folder: String, name: String, source: InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit) = remote {
        val partial = joinPath(folder, PARTIAL_COPY + UUID.randomUUID())
        val target = joinPath(folder, name)
        var pending = false
        var finished = false
        try {
            val output = client.storeFileStream(partial) ?: throw RemoteException(problem())
            pending = true
            output.use { source.pump(it, onBytes) }
            pending = false
            check(client.completePendingCommand())
            check(client.rename(partial, target))
            finished = true
        } finally {
            if (!finished) runCatching {
                if (pending) client.completePendingCommand()
                client.deleteFile(partial)
            }
        }
        // Not every server can, and the file is fine without.
        if (modifiedAt > 0 && client.hasFeature(FTPCmd.MFMT)) client.setModificationTime(target, FTP_TIME.format(Instant.ofEpochMilli(modifiedAt)))
    }

    override fun createFolder(folder: String, name: String): RemoteItem = remote {
        val path = joinPath(folder, name)
        check(client.makeDirectory(path))
        RemoteItem(path, name, isDirectory = true)
    }

    override fun rename(folder: String, item: RemoteItem, name: String) = remote {
        // Many servers would silently replace a file that has this name.
        if (list(folder).any { it.name == name }) throw RemoteException(RemoteProblem.TAKEN)
        check(client.rename(item.ref, joinPath(folder, name)))
    }

    override fun delete(item: RemoteItem): Unit = remote {
        // A link is removed as a file, so that what it points to stays.
        if (!item.isDirectory || client.deleteFile(item.ref)) {
            if (!item.isDirectory) check(client.deleteFile(item.ref))
            return@remote
        }
        listAll(item.ref).forEach(::delete)
        check(client.changeWorkingDirectory(root))
        check(client.removeDirectory(item.ref))
    }

    override fun close() {
        runCatching { if (client.isConnected) client.logout() }
        runCatching { if (client.isConnected) client.disconnect() }
    }

    private fun check(succeeded: Boolean) {
        if (!succeeded) throw RemoteException(problem(), IOException(client.replyString.orEmpty().trim()))
    }

    private fun problem(): RemoteProblem = when (client.replyCode) {
        FTPReply.NOT_LOGGED_IN -> RemoteProblem.BAD_LOGIN
        FTPReply.FILE_UNAVAILABLE -> client.replyString.orEmpty().lowercase().let { text ->
            if ("no such" in text || "not found" in text || "exist" in text || "find" in text) RemoteProblem.MISSING
            else if ("permission" in text || "denied" in text || "allowed" in text) RemoteProblem.NO_PERMISSION
            else RemoteProblem.REFUSED
        }
        FTPReply.FILE_NAME_NOT_ALLOWED -> RemoteProblem.NO_PERMISSION
        FTPReply.INSUFFICIENT_STORAGE, FTPReply.STORAGE_ALLOCATION_EXCEEDED -> RemoteProblem.NO_SPACE
        FTPReply.SERVICE_NOT_AVAILABLE -> RemoteProblem.TIMEOUT
        FTPReply.REQUEST_DENIED -> RemoteProblem.NO_ENCRYPTION
        else -> RemoteProblem.OTHER
    }

    private companion object {
        val FTP_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
    }
}

/**
 * Encrypts file data as well as commands. Many servers accept a data connection only if it continues the TLS session of the
 * command connection, as proof that both come from the same phone. Sessions are looked up by host and port, so the data
 * connection is given those of the command connection.
 */
private class TlsClient private constructor(private val connection: Connection, private val tls: SSLContext) :
    FTPSClient(connection.port == IMPLICIT_TLS_PORT, tls) {

    constructor(connection: Connection, trust: CertificateCheck) :
        this(connection, SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) })

    fun protectFiles() {
        execPBSZ(0)
        execPROT("P")
        // Plain sockets, which the function below then encrypts.
        setSocketFactory(SocketFactory.getDefault())
    }

    override fun _openDataConnection_(command: String?, arg: String?): Socket? {
        val plain = super._openDataConnection_(command, arg) ?: return null
        if (plain is SSLSocket) return plain
        val secure = TlsDataSocket(plain, tls.createSSLEngine(connection.host, _socket_.port))
        try {
            secure.handshake()
        } catch (e: IOException) {
            plain.close()
            throw e
        }
        return secure
    }
}

