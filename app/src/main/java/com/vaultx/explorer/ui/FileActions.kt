@file:OptIn(ExperimentalMaterial3Api::class)

package com.vaultx.explorer.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.vaultx.explorer.R
import com.vaultx.explorer.core.ArchivedFile
import com.vaultx.explorer.core.ConflictChoice
import com.vaultx.explorer.core.DuplicateGroup
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.NameResult
import com.vaultx.explorer.core.NoSpaceException
import com.vaultx.explorer.core.TrashEntry
import com.vaultx.explorer.core.VaultEntry
import com.vaultx.explorer.core.findConflicts
import com.vaultx.explorer.core.isProtected
import com.vaultx.explorer.core.measure
import com.vaultx.explorer.core.safeToDelete
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.Clipboard
import com.vaultx.explorer.data.remote.RemotePick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.ArrayList

private const val SHARE_LIMIT = 200

private sealed interface FileDialog {
    data class Delete(val files: List<File>) : FileDialog
    data class DeleteForever(val entries: List<TrashEntry>) : FileDialog
    data class Compress(val files: List<File>) : FileDialog
    data class Extract(val zip: File) : FileDialog
    data class AddToVault(val files: List<File>) : FileDialog
    data class DeleteFromVault(val entries: List<VaultEntry>) : FileDialog
    data class Rename(val file: File) : FileDialog
    data class NewFolder(val parent: File) : FileDialog
    data class Details(val item: FileItem) : FileDialog
    data class Conflict(val clipboard: Clipboard, val destination: File, val names: List<String>) : FileDialog
}

/** What the user can do with files, shared by every screen. Its dialogs are drawn by [Dialogs]. */
class FileActions(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val snackbars: SnackbarHostState,
    private val openFolder: (File) -> Unit,
) {
    private var dialog by mutableStateOf<FileDialog?>(null)

    fun say(text: Int, vararg args: Any) = scope.launch {
        snackbars.currentSnackbarData?.dismiss()
        snackbars.showSnackbar(context.getString(text, *args))
    }

    fun open(item: FileItem) {
        if (item.isDirectory) return openFolder(item.file)
        // Android ignores install requests from apps that do not declare that permission.
        if (item.category == FileCategory.APP) return say(R.string.open_apk).let {}
        if (item.file.extension.equals("zip", ignoreCase = true)) {
            // A file that FilePitara compressed itself, found by search or in the explorer, opens like the file it was.
            container.archive.files.entryOf(item)?.takeIf { it.packed }?.let { return openArchived(it) }
            dialog = FileDialog.Extract(item.file)
            return
        }
        openElsewhere(item.file, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    /** Another app gets to read this one file. It cannot see the rest of the vault, or change what is on a server. */
    fun openReadOnly(file: File) = openElsewhere(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun openElsewhere(file: File, access: Int) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), mimeType(file)).addFlags(access)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say(R.string.open_none)
        }
    }

    /** Folders cannot be shared, so the button is only offered for files. */
    fun share(files: List<File>) {
        if (files.size > SHARE_LIMIT) {
            say(R.string.share_limit, SHARE_LIMIT)
            return
        }
        val uris = files.map(::uri)
        val types = files.map(::mimeType)
        val type = types.distinct().singleOrNull()
            ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" }
            ?: "*/*"
        val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).setType(type)
        if (uris.size == 1) {
            intent.putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        // The clip data is what passes read access on to the app the user picks.
        intent.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun delete(files: List<File>) = ifAllowed(files) { dialog = FileDialog.Delete(files) }
    fun rename(file: File) = ifAllowed(listOf(file)) { dialog = FileDialog.Rename(file) }
    fun details(item: FileItem) { dialog = FileDialog.Details(item) }
    fun newFolder(parent: File) { dialog = FileDialog.NewFolder(parent) }
    fun deleteForever(entries: List<TrashEntry>) { dialog = FileDialog.DeleteForever(entries) }
    fun compress(files: List<File>) { dialog = FileDialog.Compress(files) }
    fun deleteFromVault(entries: List<VaultEntry>) { dialog = FileDialog.DeleteFromVault(entries) }
    fun takeOutOfVault(entries: List<VaultEntry>) = orBusy(container.runner.takeOutOfVault(entries))

    fun addToVault(files: List<File>) {
        if (hasScreenLock(context)) dialog = FileDialog.AddToVault(files) else say(R.string.vault_needs_lock)
    }

    /** Checks again first, so that a copy is left even if files have changed since the scan. */
    fun deleteDuplicates(groups: List<DuplicateGroup>, chosen: Set<String>) {
        scope.launch {
            val files = withContext(Dispatchers.IO) { safeToDelete(groups, chosen) }
            if (files.isEmpty()) {
                container.runner.filesChanged()
                say(R.string.duplicates_changed)
            } else {
                delete(files)
            }
        }
    }

    fun restore(entries: List<TrashEntry>) = orBusy(container.runner.restore(entries))
    fun archiveNow() = orBusy(container.archive.runNow())
    fun restoreArchived(entries: List<ArchivedFile>) = orBusy(container.archive.restore(entries))

    fun undoArchive(stored: List<File>) {
        scope.launch {
            val all = withContext(Dispatchers.IO) { container.archive.files.entries() }
            restoreArchived(stored.toSet().let { wanted -> all.filter { it.stored in wanted } })
        }
    }

    /** A compressed file is unpacked to a passing copy first, which the other app can only read. */
    fun openArchived(entry: ArchivedFile) {
        if (!entry.packed) return open(FileItem(entry.stored, false, entry.size, entry.modifiedAt))
        scope.launch {
            try {
                openElsewhere(withContext(Dispatchers.IO) { container.archive.preview(entry) }, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: IOException) {
                say(if (e is NoSpaceException) R.string.why_space else R.string.archive_open_failed)
            }
        }
    }

    fun showFolderOf(file: File) { file.parentFile?.let(openFolder) }

    fun pickUp(files: List<File>, move: Boolean): Boolean {
        if (move && isAnyProtected(files)) {
            say(R.string.protected_items)
            return false
        }
        container.remote.picked.value = null
        container.clipboard.value = Clipboard(files, move)
        return true
    }

    fun download(pick: RemotePick, destination: File) {
        if (container.remote.startDownload(pick, destination)) container.remote.picked.value = null else say(R.string.busy)
    }

    fun paste(destination: File) {
        val clipboard = container.clipboard.value ?: return
        scope.launch {
            val conflicts = withContext(Dispatchers.IO) { findConflicts(clipboard.files, destination) }
            if (conflicts.isEmpty()) {
                transfer(clipboard, destination, ConflictChoice.KEEP_BOTH)
            } else {
                dialog = FileDialog.Conflict(clipboard, destination, conflicts)
            }
        }
    }

    private fun transfer(clipboard: Clipboard, destination: File, choice: ConflictChoice) {
        if (container.runner.transfer(clipboard.files, destination, clipboard.move, choice)) {
            container.clipboard.value = null
        } else {
            say(R.string.busy)
        }
    }

    private fun orBusy(started: Boolean) { if (!started) say(R.string.busy) }

    private fun isAnyProtected(files: List<File>) = container.volumes.roots().let { roots -> files.any { isProtected(it, roots) } }

    private fun ifAllowed(files: List<File>, action: () -> Unit) {
        if (isAnyProtected(files)) say(R.string.protected_items) else action()
    }

    private fun uri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    private fun mimeType(file: File) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"

    @Composable
    fun Dialogs() {
        val close = { dialog = null }
        when (val d = dialog) {
            null -> Unit
            is FileDialog.Delete -> ConfirmDialog(
                title = pluralStringResource(R.plurals.delete_title, d.files.size, d.files.size),
                body = measured(d.files)?.let { stringResource(R.string.delete_body, countAndSize(it)) } ?: stringResource(R.string.counting),
                confirm = R.string.move_to_trash,
                onClose = close,
            ) { orBusy(container.runner.delete(d.files)) }
            is FileDialog.DeleteForever -> ConfirmDialog(
                title = pluralStringResource(R.plurals.forever_title, d.entries.size, d.entries.size),
                body = stringResource(R.string.trash_forever_body, LocalContext.current.bytes(d.entries.sumOf { it.size })),
                confirm = R.string.trash_delete_forever,
                onClose = close,
            ) { orBusy(container.runner.deleteForever(d.entries)) }
            is FileDialog.Compress -> CompressDialog(d.files, close) { name, password ->
                orBusy(container.runner.compress(d.files, d.files.first().parentFile!!, name, password))
            }
            is FileDialog.Extract -> ExtractDialog(d.zip, close, { openElsewhere(d.zip, Intent.FLAG_GRANT_READ_URI_PERMISSION) }) { password ->
                orBusy(container.runner.extract(d.zip, d.zip.parentFile!!, password))
            }
            is FileDialog.AddToVault -> ConfirmDialog(
                title = pluralStringResource(R.plurals.vault_add_title, d.files.size, d.files.size),
                body = stringResource(R.string.vault_add_body),
                confirm = R.string.vault_add,
                onClose = close,
            ) { orBusy(container.runner.addToVault(d.files)) }
            is FileDialog.DeleteFromVault -> ConfirmDialog(
                title = pluralStringResource(R.plurals.forever_title, d.entries.size, d.entries.size),
                body = stringResource(R.string.trash_forever_body, LocalContext.current.bytes(d.entries.sumOf { it.size })),
                confirm = R.string.trash_delete_forever,
                onClose = close,
            ) { orBusy(container.runner.deleteFromVault(d.entries)) }
            is FileDialog.Rename -> NameDialog(
                R.string.rename, R.string.new_name, R.string.rename, d.file.name, selectStem = !d.file.isDirectory, onClose = close,
            ) { name -> container.operations.rename(d.file, name).also { reindex(d.file, it) } }
            is FileDialog.NewFolder -> NameDialog(
                R.string.new_folder, R.string.folder_name, R.string.create, "", selectStem = false, onClose = close,
            ) { name -> container.operations.createFolder(d.parent, name).also { reindex(d.parent, it) } }
            is FileDialog.Details -> DetailsDialog(d.item, close)
            is FileDialog.Conflict -> ConflictDialog(d, close)
        }
    }

    private fun reindex(before: File, result: NameResult) {
        if (result is NameResult.Ok) container.filesTouched(listOf(before, result.file))
    }

    @Composable
    private fun ConflictDialog(d: FileDialog.Conflict, close: () -> Unit) {
        val pick = { choice: ConflictChoice ->
            close()
            transfer(d.clipboard, d.destination, choice)
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(pluralStringResource(R.plurals.conflict_title, d.names.size)) },
            text = { Text(pluralStringResource(R.plurals.conflict_body, d.names.size, d.names.size, d.names.first())) },
            confirmButton = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    TextButton({ pick(ConflictChoice.KEEP_BOTH) }) { Text(stringResource(R.string.keep_both)) }
                    TextButton({ pick(ConflictChoice.REPLACE) }) { Text(stringResource(R.string.replace)) }
                    TextButton({ pick(ConflictChoice.SKIP) }) { Text(stringResource(R.string.skip)) }
                    TextButton(close) { Text(stringResource(R.string.cancel)) }
                }
            },
        )
    }
}

@Composable
private fun measured(files: List<File>): Measure? =
    produceState<Measure?>(null, files) { value = withContext(Dispatchers.IO) { measure(files) } }.value

@Composable
fun ConfirmDialog(title: String, body: String, confirm: Int, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton({
                onClose()
                onConfirm()
            }) { Text(stringResource(confirm)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun NameDialog(
    title: Int,
    label: Int,
    confirm: Int,
    initial: String,
    selectStem: Boolean,
    onClose: () -> Unit,
    onConfirm: (String) -> NameResult,
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    // Leave the extension out of the selection, so typing a new name does not remove it.
    val end = if (selectStem) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, end))) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val submit = {
        if (!busy) {
            busy = true
            scope.launch {
                when (val result = withContext(Dispatchers.IO) { onConfirm(field.text) }) {
                    is NameResult.Ok -> onClose()
                    is NameResult.Rejected -> problem = result.problem.message
                }
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = {
                    field = it
                    problem = null
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(label)) },
                isError = problem != null,
                supportingText = problem?.let { { Text(stringResource(it)) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton({ submit() }) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DetailsDialog(item: FileItem, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(item.name) },
        text = {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Detail(R.string.detail_location, item.file.parent.orEmpty())
                    Detail(
                        R.string.detail_size,
                        if (item.isDirectory) measured(listOf(item.file))?.let { countAndSize(it) } ?: stringResource(R.string.counting)
                        else context.bytes(item.size),
                    )
                    Detail(R.string.detail_modified, context.date(item.modifiedAt))
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun Detail(label: Int, value: String) = Column {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium)
}

/** The buttons along the bottom while files are selected. */
@Composable
fun SelectionActions(items: List<FileItem>, actions: FileActions, inFolder: Boolean, onPickedUp: () -> Unit, onDone: () -> Unit) {
    val files = items.map { it.file }
    var menu by remember { mutableStateOf(false) }
    val canShare = items.none { it.isDirectory }
    PanelActions(if (canShare) 5 else 4) { each ->
        PanelAction(R.drawable.ic_content_copy, R.string.copy, each) {
            if (actions.pickUp(files, move = false)) { onDone(); onPickedUp() }
        }
        PanelAction(R.drawable.ic_drive_file_move, R.string.move, each) {
            if (actions.pickUp(files, move = true)) { onDone(); onPickedUp() }
        }
        PanelAction(R.drawable.ic_delete, R.string.delete, each) { actions.delete(files) }
        if (canShare) PanelAction(R.drawable.ic_share, R.string.share, each) { actions.share(files) }
        val single = items.singleOrNull()
        Box {
            PanelAction(R.drawable.ic_more_vert, R.string.more_short, each) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                val entry = @Composable { label: Int, action: () -> Unit ->
                    DropdownMenuItem({ Text(stringResource(label)) }, onClick = {
                        menu = false
                        action()
                    })
                }
                entry(R.string.compress_menu) { onDone(); actions.compress(files) }
                if (canShare) entry(R.string.vault_add) { actions.addToVault(files) }
                if (single != null) {
                    entry(R.string.rename) { actions.rename(single.file) }
                    entry(R.string.details) { actions.details(single) }
                    if (!inFolder) entry(R.string.open_folder) { onDone(); actions.showFolderOf(single.file) }
                }
            }
        }
    }
}
