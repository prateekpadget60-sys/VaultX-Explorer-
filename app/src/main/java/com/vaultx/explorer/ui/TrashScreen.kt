package com.vaultx.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.TrashEntry
import com.vaultx.explorer.data.AppContainer

@Composable
fun TrashScreen(container: AppContainer, actions: FileActions, onBack: () -> Unit) {
    val load by viewModel { LoadViewModel(container) { container.trash.entries() } }.state.collectAsStateWithLifecycle()
    val entries = (load as? Load.Ready)?.value.orEmpty()
    val selection = rememberSelection(remember(entries) { entries.map { it.id } })
    val chosen = entries.filter { it.id in selection }
    BackHandler(selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            if (selection.active) {
                SelectionBar(chosen.size, selection::clear) { selection.replace(entries.map { it.id }) }
            } else {
                ScreenBar({ BarTitle(stringResource(R.string.trash_title)) }, onBack) {
                    if (entries.isNotEmpty()) {
                        TextButton({ actions.deleteForever(entries) }) { Text(stringResource(R.string.trash_empty_action)) }
                    }
                }
            }
        },
        bottomBar = {
            if (selection.active) {
                BottomPanel {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        PanelAction(R.drawable.ic_restore_from_trash, R.string.trash_restore, Modifier.weight(1f)) {
                            actions.restore(chosen)
                            selection.clear()
                        }
                        PanelAction(R.drawable.ic_delete_forever, R.string.trash_delete_forever, Modifier.weight(1f)) {
                            actions.deleteForever(chosen)
                        }
                    }
                }
            }
        },
    ) { padding ->
        when {
            load is Load.Busy -> BusyState(Modifier.padding(padding))
            entries.isEmpty() -> EmptyState(
                R.drawable.ic_delete,
                stringResource(R.string.trash_empty_title),
                stringResource(R.string.trash_empty_body),
                Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.padding(padding)) {
                item {
                    Text(
                        stringResource(R.string.trash_note),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(entries, key = { it.id }) { entry ->
                    ItemRow(
                        title = entry.name,
                        subtitle = entry.subtitle(),
                        selected = entry.id in selection,
                        onClick = { selection.toggle(entry.id) },
                        onLongClick = { selection.toggle(entry.id) },
                    ) { FileThumb(FileItem(entry.stored, entry.isDirectory, entry.size, 0), Modifier.size(44.dp)) }
                }
            }
        }
    }
}

@Composable
private fun TrashEntry.subtitle(): String {
    val left = daysLeft(System.currentTimeMillis())
    return stringResource(
        R.string.count_and_size,
        LocalContext.current.bytes(size),
        if (left == null) stringResource(R.string.trash_no_date) else pluralStringResource(R.plurals.trash_days_left, left, left),
    )
}
