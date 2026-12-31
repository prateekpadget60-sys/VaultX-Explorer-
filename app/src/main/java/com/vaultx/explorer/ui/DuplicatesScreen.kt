package com.vaultx.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.DuplicateGroup
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.ScanProgress
import com.vaultx.explorer.core.findDuplicates
import com.vaultx.explorer.core.stillDuplicates
import com.vaultx.explorer.data.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface DuplicateState {
    data class Scanning(val progress: ScanProgress) : DuplicateState
    data class Ready(val groups: List<DuplicateGroup>) : DuplicateState
}

/** Scans once. Later changes only remove files from the result, or bring them back after an undo. */
class DuplicatesViewModel(container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow<DuplicateState>(DuplicateState.Scanning(ScanProgress(0, 0)))
    val state: StateFlow<DuplicateState> = _state

    init {
        viewModelScope.launch(Dispatchers.IO) {
            var shownAt = 0L
            val found = findDuplicates(container.volumes.roots()) { progress ->
                ensureActive()
                val now = System.currentTimeMillis()
                if (now - shownAt > 100) {
                    shownAt = now
                    _state.value = DuplicateState.Scanning(progress)
                }
            }
            container.runner.changes.collect { _state.value = DuplicateState.Ready(stillDuplicates(found)) }
        }
    }
}

@Composable
fun DuplicatesScreen(container: AppContainer, actions: FileActions, onBack: () -> Unit) {
    val state by viewModel { DuplicatesViewModel(container) }.state.collectAsStateWithLifecycle()
    val groups = (state as? DuplicateState.Ready)?.groups.orEmpty()
    val selection = rememberSelection(remember(groups) { groups.flatMap { g -> g.files.map { it.file.path } } })
    val chosen = remember(groups, selection) { groups.flatMap { it.files }.filter { it.file.path in selection } }
    val selectExtras = { selection.replace(groups.flatMap { g -> g.files.drop(1).map { it.file.path } }) }
    // Not a snackbar, so that it stays next to the delete button until the choice changes.
    var refused by remember { mutableStateOf(false) }
    BackHandler(selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            if (selection.active) {
                SelectionBar(chosen.size, selection::clear, R.string.duplicates_select, selectExtras)
            } else {
                ScreenBar({ BarTitle(stringResource(R.string.duplicates_title)) }, onBack) {
                    if (groups.isNotEmpty()) TextButton(selectExtras) { Text(stringResource(R.string.duplicates_select)) }
                }
            }
        },
        bottomBar = {
            if (selection.active) {
                BottomPanel {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (refused) {
                            Text(
                                stringResource(R.string.duplicates_keep_one),
                                Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Button({ actions.deleteDuplicates(groups, chosen.map { it.file.path }.toSet()) }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.duplicates_delete, countAndSize(Measure(chosen.size, chosen.sumOf { it.size }))))
                        }
                    }
                }
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (val s = state) {
            is DuplicateState.Scanning -> Scanning(s.progress, modifier)
            is DuplicateState.Ready -> if (s.groups.isEmpty()) {
                EmptyState(R.drawable.ic_check_circle, stringResource(R.string.duplicates_none_title), modifier, stringResource(R.string.duplicates_none_body))
            } else {
                DuplicateList(container, s.groups, selection, actions, onRefused = { refused = it }, modifier)
            }
        }
    }
}

@Composable
private fun Scanning(progress: ScanProgress, modifier: Modifier) {
    EmptyState(
        R.drawable.ic_content_copy,
        stringResource(R.string.duplicates_scanning),
        modifier,
        if (progress.total == 0) stringResource(R.string.duplicates_listing)
        else stringResource(R.string.job_progress, progress.done.toString(), fileCount(progress.total)),
    ) {
        if (progress.total == 0) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator({ progress.done.toFloat() / progress.total }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DuplicateList(container: AppContainer, groups: List<DuplicateGroup>, selection: Selection, actions: FileActions, onRefused: (Boolean) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    LazyColumn(modifier) {
        item {
            Text(
                stringResource(R.string.duplicates_note, context.bytes(groups.sumOf { it.wasted })),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (group in groups) {
            val key = group.files.first().file.path
            item(key = "group $key") {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    pluralStringResource(R.plurals.duplicates_group, group.files.size, group.files.size, context.bytes(group.size)),
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(group.files, key = { it.file.path }) { item ->
                val path = item.file.path
                DuplicateRow(item, container.placeOf(item), path in selection, onOpen = { actions.open(item) }) {
                    val last = path !in selection && group.files.all { it.file.path == path || it.file.path in selection }
                    onRefused(last)
                    if (!last) selection.toggle(path)
                }
            }
        }
    }
}

/** Folder and date, because the names and sizes of copies are often the same. */
@Composable
private fun AppContainer.placeOf(item: FileItem): String {
    val place = remember(item) {
        val root = volumes.rootOf(item.file)
        root?.let { item.file.parentFile?.relativeTo(it)?.path }?.ifEmpty { null } ?: root?.let(volumes::labelFor).orEmpty()
    }
    return stringResource(R.string.count_and_size, LocalContext.current.date(item.modifiedAt), place)
}

@Composable
private fun DuplicateRow(item: FileItem, place: String, selected: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(selected, role = Role.Checkbox) { onToggle() }
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(item, Modifier.size(48.dp).clickable(onClickLabel = stringResource(R.string.open), onClick = onOpen))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                place,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Checkbox(selected, onCheckedChange = null, Modifier.padding(12.dp))
    }
}
