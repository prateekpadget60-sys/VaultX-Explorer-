package com.vaultx.explorer.data.remote

import android.content.Context
import android.net.ConnectivityManager
import com.vaultx.explorer.BuildConfig
import com.vaultx.explorer.core.JobKind
import com.vaultx.explorer.core.OperationRunner
import com.vaultx.explorer.core.Outcome
import com.vaultx.explorer.core.TransferProgress
import com.vaultx.explorer.core.remote.Connection
import com.vaultx.explorer.core.remote.ConnectionStore
import com.vaultx.explorer.core.remote.FtpStorage
import com.vaultx.explorer.core.remote.GoogleDrive
import com.vaultx.explorer.core.remote.MicrosoftSignIn
import com.vaultx.explorer.core.remote.OneDrive
import com.vaultx.explorer.core.remote.PendingSignIn
import com.vaultx.explorer.core.remote.RemoteException
import com.vaultx.explorer.core.remote.RemoteItem
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.core.remote.RemoteResult
import com.vaultx.explorer.core.remote.RemoteStorage
import com.vaultx.explorer.core.remote.SecretBox
import com.vaultx.explorer.core.remote.SmbStorage
import com.vaultx.explorer.core.remote.TokenSource
import com.vaultx.explorer.core.remote.download
import com.vaultx.explorer.core.remote.upload
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Items on a server, waiting for the user to pick a folder on the phone. */
data class RemotePick(val connectionId: String, val items: List<RemoteItem>)

/** Also named in res/xml/file_paths.xml. */
private const val OPENED_FOLDER = "remote"
private const val IDLE_MILLIS = 45_000L

/** Everything about network and cloud storage. Functions block unless they say otherwise. */
class RemoteCenter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val runner: OperationRunner,
    private val secrets: SecretBox,
    private val moveToTrash: (File) -> Unit,
    private val onFilesChanged: (List<File>) -> Unit,
) {
    val store = ConnectionStore(File(context.filesDir, "connections"), secrets)
    val picked = MutableStateFlow<RemotePick?>(null)
    val google = GoogleAccess(context)
    private val microsoft = MicrosoftSignIn(BuildConfig.ONEDRIVE_CLIENT_ID)
    private val pendingFile = File(context.filesDir, "microsoft-sign-in")

    /** The outcome of a sign-in in the browser: the id of the connection, or the problem. Taken by the screen that shows it. */
    val signedIn = MutableStateFlow<Result<String>?>(null)

    init {
        scope.launch(Dispatchers.IO) {
            store.load()
            clearOpened()
        }
    }

    fun isAvailable(kind: RemoteKind) = when (kind) {
        RemoteKind.FTP, RemoteKind.SMB -> true
        RemoteKind.GOOGLE_DRIVE -> BuildConfig.GOOGLE_DRIVE
        RemoteKind.ONEDRIVE -> BuildConfig.ONEDRIVE_CLIENT_ID.isNotEmpty()
    }

    val hasCloud get() = isAvailable(RemoteKind.GOOGLE_DRIVE) || isAvailable(RemoteKind.ONEDRIVE)

    // --- Opening connections

    fun open(connection: Connection): RemoteStorage = explained {
        when (connection.kind) {
            RemoteKind.FTP -> FtpStorage(connection)
            RemoteKind.SMB -> SmbStorage(connection)
            RemoteKind.GOOGLE_DRIVE -> GoogleDrive({ google.token(connection.user, it) })
            RemoteKind.ONEDRIVE -> OneDrive(microsoftTokens(connection.id))
        }
    }

    /** Servers can't be told apart from no signal by the error alone. */
    private inline fun <T> explained(action: () -> T): T = try {
        action()
    } catch (e: RemoteException) {
        val noNetwork = context.getSystemService(ConnectivityManager::class.java)?.activeNetwork == null
        val couldBe = e.problem == RemoteProblem.UNKNOWN_HOST || e.problem == RemoteProblem.UNREACHABLE || e.problem == RemoteProblem.TIMEOUT
        throw if (noNetwork && couldBe) RemoteException(RemoteProblem.OFFLINE, e) else e
    }

    private fun connection(id: String) = store.get(id) ?: throw RemoteException(RemoteProblem.MISSING)

    private class Session(val connection: Connection, val storage: RemoteStorage) {
        var usedAt = System.nanoTime()
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val locks = ConcurrentHashMap<String, Any>()

    /** Keeps the connection open for a while, so that walking through folders is quick. */
    fun <T> browse(id: String, action: (RemoteStorage) -> T): T = synchronized(locks.getOrPut(id) { Any() }) {
        val connection = connection(id)
        val open = sessions.remove(id)
        val usable = open?.takeIf { it.connection == connection }
        if (open != null && usable == null) open.storage.close()
        if (usable != null) {
            try {
                return@synchronized explained { action(usable.storage) }.also { keep(id, usable) }
            } catch (e: RemoteException) {
                if (e.problem.isAboutOneFile) {
                    keep(id, usable)
                    throw e
                }
                // The server may have hung up while the user was reading. A new connection tells.
                usable.storage.close()
            }
        }
        val fresh = Session(connection, open(connection))
        var kept = false
        try {
            explained { action(fresh.storage) }.also {
                keep(id, fresh)
                kept = true
            }
        } finally {
            if (!kept) fresh.storage.close()
        }
    }

    private fun keep(id: String, session: Session) {
        session.usedAt = System.nanoTime()
        sessions[id] = session
        scope.launch(Dispatchers.IO) {
            delay(IDLE_MILLIS)
            synchronized(locks.getOrPut(id) { Any() }) {
                val idle = System.nanoTime() - session.usedAt >= TimeUnit.MILLISECONDS.toNanos(IDLE_MILLIS)
                if (idle && sessions.remove(id, session)) session.storage.close()
            }
        }
    }

    /** For anything that must not run twice, on a connection of its own. */
    fun <T> change(id: String, action: (RemoteStorage) -> T): T = open(connection(id)).use { storage -> explained { action(storage) } }

    fun remove(id: String) {
        store.remove(id)
        synchronized(locks.getOrPut(id) { Any() }) { sessions.remove(id)?.storage?.close() }
        picked.value?.let { if (it.connectionId == id) picked.value = null }
    }

    // --- Jobs. These return at once, and false if another job is running.

    fun startDownload(pick: RemotePick, destination: File): Boolean = runner.run(JobKind.DOWNLOAD) { report ->
        val result = attempt(pick.items.size) { change(pick.connectionId) { it.download(pick.items, destination, onProgress = report) } }
        onFilesChanged(result.done)
        Outcome.Downloaded(result.done, result.failed, result.problem)
    }

    fun startUpload(id: String, folder: String, files: List<File>, move: Boolean): Boolean = runner.run(JobKind.UPLOAD) { report ->
        val result = attempt(files.size) { change(id) { it.upload(files, folder, report) } }
        var kept = 0
        if (move) {
            // To the trash bin rather than gone, in case the server loses them.
            result.done.forEach {
                try {
                    moveToTrash(it)
                } catch (_: IOException) {
                    kept++
                }
            }
            onFilesChanged(result.done)
        }
        Outcome.Uploaded(move, result.done.size, result.failed, result.problem, kept)
    }

    fun startDelete(id: String, items: List<RemoteItem>): Boolean = runner.run(JobKind.REMOTE_DELETE) { report ->
        var count = 0
        var problem: RemoteProblem? = null
        var toBin = false
        try {
            change(id) { storage ->
                toBin = storage.hasBin
                for ((index, item) in items.withIndex()) {
                    report(TransferProgress(index.toLong(), items.size.toLong(), item.name))
                    try {
                        storage.delete(item)
                        count++
                    } catch (e: RemoteException) {
                        problem = e.problem
                        if (!e.problem.isAboutOneFile) break
                    }
                }
            }
        } catch (e: RemoteException) {
            problem = e.problem
        }
        Outcome.RemoteDeleted(count, items.size - count, problem, toBin)
    }

    /** Fetches a copy that another app can show. Changes made there stay in the copy. */
    fun startOpen(id: String, item: RemoteItem): Boolean = runner.run(JobKind.DOWNLOAD) { report ->
        clearOpened()
        val folder = File(context.cacheDir, "$OPENED_FOLDER/${UUID.randomUUID()}").apply { mkdirs() }
        val result = attempt(1) { change(id) { it.download(listOf(item), folder, onProgress = report) } }
        result.done.singleOrNull()?.let { Outcome.ReadyToOpen(it) } ?: Outcome.Downloaded(emptyList(), 1, result.problem)
    }

    private inline fun attempt(count: Int, work: () -> RemoteResult) = try {
        work()
    } catch (e: RemoteException) {
        RemoteResult(emptyList(), count, e.problem)
    }

    /** Opened copies stay for a day, in case the other app still shows them. */
    private fun clearOpened() {
        val limit = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        File(context.cacheDir, OPENED_FOLDER).listFiles()?.filter { it.lastModified() < limit }?.forEach { it.deleteRecursively() }
    }

    // --- Google Drive

    /** Adds the account that [token] belongs to, or renews it. Returns the id of the connection. */
    fun addGoogle(token: String, name: String): String {
        val email = explained { GoogleDrive({ token }).account() }
        return saveAccount(RemoteKind.GOOGLE_DRIVE, email, name) { it }
    }

    private fun saveAccount(kind: RemoteKind, email: String, name: String, id: String? = null, change: (Connection) -> Connection): String {
        val known = store.load().firstOrNull { it.kind == kind && (it.id == id || it.user.equals(email, ignoreCase = true)) }
        val connection = change((known ?: Connection(UUID.randomUUID().toString(), kind, name)).copy(user = email))
        store.save(connection)
        return connection.id
    }

    // --- OneDrive

    private class Access(val token: String, val until: Long)

    private val access = ConcurrentHashMap<String, Access>()

    private fun microsoftTokens(id: String) = TokenSource { renew ->
        synchronized(access) {
            access[id]?.takeIf { !renew && it.until > System.nanoTime() }?.token ?: run {
                val tokens = microsoft.renew(connection(id).refreshToken)
                // Microsoft sends a new refresh token each time, and the old one runs out.
                if (tokens.refresh.isNotEmpty()) store.update(id) { it.copy(refreshToken = tokens.refresh) }
                remember(id, tokens.access, tokens.validSeconds)
                tokens.access
            }
        }
    }

    private fun remember(id: String, token: String, validSeconds: Long) {
        access[id] = Access(token, System.nanoTime() + TimeUnit.SECONDS.toNanos(validSeconds - 60))
    }

    /** The address to open in the browser. */
    fun beginMicrosoft(connectionId: String? = null): String {
        val pending = microsoft.begin(connectionId)
        // Android may close FilePitara while the browser is in front.
        pendingFile.writeBytes(secrets.seal(Json.encodeToString(pending).encodeToByteArray()))
        return microsoft.address(pending).toString()
    }

    /** Does not block. The outcome arrives in [signedIn]. */
    fun finishMicrosoft(state: String?, code: String?, name: String) {
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                if (code == null || !pendingFile.exists()) throw RemoteException(RemoteProblem.BAD_LOGIN)
                val pending = Json.decodeFromString<PendingSignIn>(secrets.open(pendingFile.readBytes()).decodeToString())
                explained {
                    val tokens = microsoft.finish(pending, state, code)
                    pendingFile.delete()
                    val email = OneDrive({ tokens.access }).account()
                    saveAccount(RemoteKind.ONEDRIVE, email, name, pending.connectionId) { it.copy(refreshToken = tokens.refresh) }
                        .also { remember(it, tokens.access, tokens.validSeconds) }
                }
            }
            signedIn.value = result
        }
    }
}
