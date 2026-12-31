package com.vaultx.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.ArchivedFile
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.data.AppContainer

/** What is in the archive, under the names the files had. Tap opens, long press selects, as in any folder. */
@Composable
fun ArchivedFilesScreen(container: AppContainer, actions: FileActions, onBack: () -> Unit) {
    val load by viewModel { LoadViewModel(container) { container.archive.files.entries() } }.state.collectWhenStill()
    val entries = (load as? Load.Ready)?.value.orEmpty()
    val selection = rememberSelection(remember(entries) { entries.map { it.stored.path } })
    val chosen = entries.filter { it.stored.path in selection }
    BackHandler(selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            SwappingBar(
                selection.active,
                { SelectionBar(chosen.size, selection::clear) { selection.replace(entries.map { it.stored.path }) } },
            ) {
                ScreenBar({ BarTitle(stringResource(R.string.archived_title)) }, onBack) {
                    if (entries.isNotEmpty()) MoreMenu { entry -> entry(R.string.select) { selection.start() } }
                }
            }
        },
        bottomBar = {
            SlidingPanel(chosen.ifEmpty { null }) { chosen ->
                PanelActions(2) { each ->
                    PanelAction(R.drawable.ic_restore_from_trash, R.string.trash_restore, each) {
                        actions.restoreArchived(chosen)
                        selection.clear()
                    }
                    PanelAction(R.drawable.ic_delete, R.string.delete, each) { actions.delete(chosen.map { it.stored }) }
                }
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        when {
            load is Load.Busy -> BusyState(Modifier.padding(padding))
            entries.isEmpty() -> EmptyState(
                R.drawable.ic_inventory,
                stringResource(R.string.archived_empty_title),
                Modifier.padding(padding),
                stringResource(R.string.archived_empty_body),
            )
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize().appear(), contentPadding = ListPadding, verticalArrangement = RowGap) {
                item {
                    SummaryCard(
                        LocalContext.current.bytes(entries.sumOf { it.size }),
                        stringResource(R.string.archived_total),
                        note = stringResource(R.string.archived_note),
                    )
                }
                itemsIndexed(entries, key = { _, it -> it.stored.path }) { index, entry ->
                    val key = entry.stored.path
                    ItemRow(
                        title = entry.original.name,
                        subtitle = container.placeOf(entry),
                        selected = key in selection,
                        place = Place(index, entries.size),
                        onClick = { if (selection.active) selection.toggle(key) else actions.openArchived(entry) },
                        onLongClick = { selection.toggle(key) },
                        modifier = Modifier.animateItem(),
                    ) {
                        // A compressed file shows the icon of what is inside, not that of a zip file.
                        FileThumb(FileItem(if (entry.packed) entry.original else entry.stored, false, entry.size, 0), Modifier.size(48.dp))
                    }
                }
            }
        }
    }
}

/** Size, date and the folder the file goes back to. */
@Composable
private fun AppContainer.placeOf(entry: ArchivedFile): String {
    val folder = remember(entry) {
        val root = volumes.rootOf(entry.original)
        val parent = entry.original.parentFile
        if (parent == null || parent == root) root?.let(volumes::labelFor).orEmpty() else parent.name
    }
    val context = LocalContext.current
    return stringResource(
        R.string.count_and_size,
        stringResource(R.string.count_and_size, context.bytes(entry.size), context.date(entry.modifiedAt)),
        folder,
    )
}
