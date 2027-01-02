package com.vaultx.explorer.core.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskEntry
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import com.vaultx.explorer.core.PARTIAL_COPY
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Shared folders of Windows, Macs, Linux and NAS boxes (SMB 2 and 3). An item's ref is "share/folder/file".
 * The empty ref is the computer itself, and lists its shares.
 */
class SmbStorage(private val connection: Connection) : RemoteStorage {
    private val client = SMBClient(
        SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS).withSoTimeout(0).build(),
    )
    private val session: Session
    private val shares = mutableMapOf<String, DiskShare>()
    override val root = connection.folder.trim('/')

    init {
        var ready = false
        try {
            session = remote {
                client.connect(connection.host, if (connection.port > 0) connection.port else SMBClient.DEFAULT_PORT).authenticate(account())
            }
            ready = true
        } finally {
            if (!ready) client.close()
        }
    }

    /** Windows accounts can be written as DOMAIN\name. */
    private fun account(): AuthenticationContext {
        if (connection.user.isEmpty()) return AuthenticationContext.guest()
        val domain = connection.user.substringBefore('\\', "")
        return AuthenticationContext(connection.user.substringAfter('\\'), connection.password.toCharArray(), domain)
    }

    override fun canWrite(folder: String) = folder.isNotEmpty()

    private fun share(ref: String): DiskShare {
        val name = ref.substringBefore('/')
        return shares.getOrPut(name) { session.connectShare(name) as? DiskShare ?: throw RemoteException(RemoteProblem.MISSING) }
    }

    private fun path(ref: String) = ref.substringAfter('/', "").replace('/', '\\')

    override fun list(folder: String): List<RemoteItem> = remote {
        if (folder.isEmpty()) return@remote listShares()
        share(folder).list(path(folder))
            .filter { it.fileName != "." && it.fileName != ".." && '/' !in it.fileName && '\\' !in it.fileName && !it.fileName.startsWith(PARTIAL_COPY) }
            .map {
                val isFolder = it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                RemoteItem(joinPath(folder, it.fileName), it.fileName, isFolder, if (isFolder) 0 else it.endOfFile, it.lastWriteTime.toEpochMillis())
            }
    }

    /** Printers and hidden system shares, whose names end in a dollar sign, are left out. */
    private fun listShares(): List<RemoteItem> = try {
        ServerService(SMBTransportFactories.SRVSVC.getTransport(session)).shares1
            .filter { it.type and SHARE_TYPE_MASK == DISK_SHARE && !it.netName.endsWith("$") }
            .map { RemoteItem(it.netName, it.netName, isDirectory = true) }
    } catch (e: NoClassDefFoundError) {
        // For an answer it can't read, the library throws exceptions of java.rmi, which Android does not have.
        throw RemoteException(RemoteProblem.OTHER, e)
    }

    override fun read(item: RemoteItem, target: OutputStream, onBytes: (Long) -> Unit) = remote {
        openFile(item.ref, EnumSet.of(AccessMask.GENERIC_READ), SMB2CreateDisposition.FILE_OPEN).use { file ->
            file.inputStream.use { it.pump(target, onBytes) }
        }
    }

    private fun openFile(ref: String, access: EnumSet<AccessMask>, disposition: SMB2CreateDisposition) = share(ref).openFile(
        path(ref), access, null, EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), disposition, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
    )

    override fun write(folder: String, name: String, source: InputStream, size: Long, modifiedAt: Long, onBytes: (Long) -> Unit) = remote {
        val partial = joinPath(folder, PARTIAL_COPY + UUID.randomUUID())
        var finished = false
        try {
            openFile(partial, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), SMB2CreateDisposition.FILE_CREATE).use { file ->
                file.outputStream.use { source.pump(it, onBytes) }
                if (modifiedAt > 0) {
                    val time = FileTime.ofEpochMillis(modifiedAt)
                    val keep = FileBasicInformation.DONT_SET
                    file.setFileInformation(FileBasicInformation(keep, keep, time, keep, FileAttributes.FILE_ATTRIBUTE_NORMAL.value))
                }
                file.rename(path(joinPath(folder, name)))
            }
            finished = true
        } finally {
            if (!finished) runCatching { share(partial).rm(path(partial)) }
        }
    }

    override fun createFolder(folder: String, name: String): RemoteItem = remote {
        val ref = joinPath(folder, name)
        share(ref).mkdir(path(ref))
        RemoteItem(ref, name, isDirectory = true)
    }

    override fun rename(folder: String, item: RemoteItem, name: String) = remote {
        val entry: DiskEntry = share(item.ref).open(
            path(item.ref),
            EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        )
        entry.use { it.rename(path(joinPath(folder, name))) }
    }

    override fun delete(item: RemoteItem) = remote {
        if (item.isDirectory) share(item.ref).rmdir(path(item.ref), true) else share(item.ref).rm(path(item.ref))
    }

    override fun close() {
        shares.values.forEach { runCatching { it.close() } }
        runCatching { session.close() }
        runCatching { client.close() }
    }

    private companion object {
        const val SHARE_TYPE_MASK = 0xFF
        const val DISK_SHARE = 0
    }
}
