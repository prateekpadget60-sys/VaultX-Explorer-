package com.vaultx.explorer.data

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Environment
import com.vaultx.explorer.core.FileOperations
import com.vaultx.explorer.core.InstalledSocialApp
import com.vaultx.explorer.core.OperationRunner
import com.vaultx.explorer.core.TrashRepository
import com.vaultx.explorer.core.Vault
import com.vaultx.explorer.core.adoptOldFolders
import com.vaultx.explorer.core.installedSocialApps
import com.vaultx.explorer.core.remote.SecretBox
import com.vaultx.explorer.data.remote.KeystoreBox
import com.vaultx.explorer.data.remote.RemoteCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** Files waiting for the user to pick a destination folder. */
data class Clipboard(val files: List<File>, val move: Boolean)

/** Also named in res/xml/file_paths.xml. */
private const val VAULT_FOLDER = "vault"

/** Everything that lives as long as the app does. */
class AppContainer(private val context: Context, secrets: SecretBox = KeystoreBox()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val volumes = Volumes(context)
    val mediaIndex = MediaIndex(context.contentResolver)
    val settings = Settings(context)
    val recentSearches = RecentSearches(context)
    val trash = TrashRepository({ volumes.roots() })
    val operations = FileOperations(moveToTrash = { trash.put(it) })
    val vault = Vault(File(context.filesDir, VAULT_FOLDER))
    val runner = OperationRunner(scope, operations, trash, vault, { volumes.roots() }, ::reindex)
    val share = WifiShare(scope, AndroidPhone(context, volumes, mediaIndex), onStart = { ShareService.start(context) })
    val archive = AutoArchive(context, runner) { volumes.roots() }
    val clipboard = MutableStateFlow<Clipboard?>(null)
    val remote = RemoteCenter(context, scope, runner, secrets, trash::put, ::reindex)

    init {
        scope.launch {
            runner.running.map { it != null }.distinctUntilChanged().collectLatest { busy ->
                if (busy) {
                    // Most jobs end within a second and need no notification.
                    delay(1_000)
                    TransferService.start(context)
                }
            }
        }
    }

    /** Call after changing files outside the runner. */
    fun filesTouched(files: List<File>) {
        reindex(files)
        runner.filesChanged()
    }

    /** Tells Android, and with it the gallery and other apps, which files are new or gone. */
    private fun reindex(files: List<File>) {
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(context, files.map { it.path }.toTypedArray(), null, null)
    }

    /** Empties old trash. Runs each time the app opens until the weekly cleanup exists. */
    fun purgeTrash() {
        scope.launch(Dispatchers.IO) { if (trash.purgeExpired() > 0) runner.filesChanged() }
    }

    /** Whether there is file access. If so, also readies the trash bin and the archive, so ask this before using either. */
    fun openStorage(): Boolean = hasFileAccess().also { if (it) adoptOldFolders(volumes.roots()) }

    fun hasFileAccess(): Boolean = Environment.isExternalStorageManager()

    fun socialApps(): List<InstalledSocialApp> = installedSocialApps { name ->
        try {
            context.packageManager.getApplicationInfo(name, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
