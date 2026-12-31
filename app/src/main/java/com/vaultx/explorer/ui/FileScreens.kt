@file:OptIn(ExperimentalMaterial3Api::class)

package com.vaultx.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.HOME_CATEGORIES
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.SocialApp
import com.vaultx.explorer.core.SortBy
import com.vaultx.explorer.core.SortOrder
import com.vaultx.explorer.core.listFolder
import com.vaultx.explorer.core.summarize
import com.vaultx.explorer.data.AppContainer
import java.io.File

/** A screen of files with the selection bars that all of them share. */
@Composable
private fun FileScreen(
    items: List<FileItem>,
    actions: FileActions,
    inFolder: Boolean,
    onPickedUp: () -> Unit,
    topBar: @Composable (Selection) -> Unit,
    belowBar: @Composable () -> Unit = {},
    bottomBar: @Composable (visible: Boolean) -> Unit = {},
    content: @Composable (Modifier, Selection) -> Unit,
) {
    val selection = rememberSelection(remember(items) { items.map { it.file.path } })
    BackHandler(selection.active) { selection.clear() }
    val chosen = remember(items, selection) { items.filter { it.file.path in selection } }
    Scaffold(
        topBar = {
            Column {
                SwappingBar(
                    selection.active,
                    { SelectionBar(chosen.size, selection::clear) { selection.replace(items.map { it.file.path }) } },
                ) { topBar(selection) }
                // Stays while selecting, so the list does not jump under the user's finger.
                belowBar()
            }
        },
        bottomBar = {
            Column {
                SlidingPanel(chosen.ifEmpty { null }) { SelectionActions(it, actions, inFolder, onPickedUp, selection::clear) }
                bottomBar(!selection.active)
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding -> content(Modifier.padding(padding), selection) }
}

private val NoFiles = emptyList<FileItem>()

@Composable
fun BrowseScreen(
    container: AppContainer,
    actions: FileActions,
    folder: File,
    onFolder: (File) -> Unit,
    onSearch: (File) -> Unit,
    onBack: () -> Unit,
) {
    val load by viewModel { LoadViewModel(container) { listFolder(folder, it.sort, it.showHidden) } }.state.collectAsStateWithLifecycle()
    val settings by container.settings.browse.collectAsStateWithLifecycle()
    val clipboard by container.clipboard.collectAsStateWithLifecycle()
    val picked by container.remote.picked.collectAsStateWithLifecycle()
    val root = remember(folder) { container.volumes.rootOf(folder) ?: folder }
    val rootLabel = remember(root) { container.volumes.labelFor(root) }

    FileScreen(
        items = (load as? Load.Ready)?.value ?: NoFiles,
        actions = actions,
        inFolder = true,
        onPickedUp = {},
        topBar = { selection ->
            ScreenBar({ BarTitle(if (folder == root) rootLabel else folder.name) }, onBack) {
                GlyphButton(R.drawable.ic_search, R.string.search) { onSearch(folder) }
                SortMenu(settings.sort) { container.settings.setBrowse(settings.copy(sort = it)) }
                MoreMenu { entry ->
                    if (!(load as? Load.Ready)?.value.isNullOrEmpty()) entry(R.string.select) { selection.start() }
                    entry(R.string.new_folder) { actions.newFolder(folder) }
                    entry(if (settings.showHidden) R.string.hide_hidden else R.string.show_hidden) {
                        container.settings.setBrowse(settings.copy(showHidden = !settings.showHidden))
                    }
                }
            }
        },
        belowBar = { if (folder != root) Breadcrumbs(root, rootLabel, folder, onFolder) },
        bottomBar = { visible ->
            SlidingPanel(clipboard.takeIf { visible }) { PasteBar(it.files.size, it.move, onCancel = { container.clipboard.value = null }) { actions.paste(folder) } }
            SlidingPanel(picked.takeIf { visible }) { pick -> PasteBar(pick.items.size, false, { container.remote.picked.value = null }) { actions.download(pick, folder) } }
        },
    ) { modifier, selection ->
        when (val state = load) {
            Load.Busy -> BusyState(modifier)
            Load.Failed -> UnreadableFolder(folder, root, modifier)
            is Load.Ready -> when {
                state.value.isEmpty() && isLocked(folder, root) -> UnreadableFolder(folder, root, modifier)
                state.value.isEmpty() -> EmptyState(R.drawable.ic_folder, stringResource(R.string.folder_empty), modifier = modifier) {
                    if (clipboard == null) OutlinedButton({ actions.newFolder(folder) }) { Text(stringResource(R.string.new_folder)) }
                }
                else -> FileCollection(state.value, grid = false, selection, actions::open, modifier)
            }
        }
    }
}

private fun isLocked(folder: File, root: File) =
    listOf("Android/data", "Android/obb").any { folder.startsWith(File(root, it)) }

@Composable
private fun UnreadableFolder(folder: File, root: File, modifier: Modifier) {
    if (isLocked(folder, root)) {
        EmptyState(R.drawable.ic_lock, stringResource(R.string.folder_locked_title), modifier, stringResource(R.string.folder_locked_body))
    } else {
        EmptyState(R.drawable.ic_folder_off, stringResource(R.string.folder_unreadable_title), modifier, stringResource(R.string.folder_unreadable_body))
    }
}

@Composable
private fun Breadcrumbs(root: File, rootLabel: String, folder: File, onFolder: (File) -> Unit) {
    val scroll = rememberScrollState()
    val parents = remember(folder) {
        generateSequence(folder.parentFile) { if (it == root) null else it.parentFile }.toList().reversed()
    }
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        parents.forEach { parent ->
            TextButton({ onFolder(parent) }) { Text(if (parent == root) rootLabel else parent.name, maxLines = 1) }
            Glyph(R.drawable.ic_chevron_right, Modifier.size(16.dp), MaterialTheme.colorScheme.outline)
        }
        Text(
            folder.name,
            Modifier.padding(horizontal = 12.dp),
            maxLines = 1,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SortMenu(sort: SortOrder, onSort: (SortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    GlyphButton(R.drawable.ic_sort, R.string.sort) { open = true }
    DropdownMenu(open, { open = false }) {
        for (by in SortBy.entries) {
            val label = stringResource(
                when (by) {
                    SortBy.NAME -> R.string.sort_name
                    SortBy.DATE -> R.string.sort_date
                    SortBy.SIZE -> R.string.sort_size
                    SortBy.TYPE -> R.string.sort_type
                },
            )
            val current = sort.by == by
            val direction = stringResource(if (sort.descending) R.string.sort_descending else R.string.sort_ascending)
            DropdownMenuItem(
                text = { Text(if (current) "$label, $direction" else label) },
                trailingIcon = { if (current) Glyph(R.drawable.ic_check, Modifier.size(20.dp)) },
                onClick = {
                    open = false
                    // Picking the current order again turns it around. New dates and sizes start with the largest.
                    onSort(if (current) sort.copy(descending = !sort.descending) else SortOrder(by, by == SortBy.DATE || by == SortBy.SIZE))
                },
            )
        }
    }
}

@Composable
internal fun PasteBar(count: Int, move: Boolean, onCancel: () -> Unit, onPaste: () -> Unit) = BottomPanel {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            pluralStringResource(if (move) R.plurals.paste_move else R.plurals.paste_copy, count, count),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(stringResource(R.string.paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            Button(onPaste) { Text(stringResource(if (move) R.string.move_here else R.string.copy_here)) }
        }
    }
}

@Composable
fun SearchScreen(container: AppContainer, actions: FileActions, scope: SearchScope, onPickedUp: () -> Unit, onBack: () -> Unit) {
    val model = viewModel { SearchViewModel(container, scope) }
    val query by model.query.collectAsStateWithLifecycle()
    val results by model.results.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var asked by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val place = when (scope) {
        SearchScope.Everywhere -> null
        is SearchScope.Folder -> remember(scope) {
            val root = container.volumes.rootOf(scope.folder)
            if (scope.folder == root) container.volumes.labelFor(root) else scope.folder.name
        }
        is SearchScope.Category -> stringResource(scope.category.label)
        is SearchScope.Social -> stringResource(scope.app.label)
    }
    val hint = if (place == null) stringResource(R.string.search_hint_all) else stringResource(R.string.search_hint, place)

    FileScreen(
        items = results.items,
        actions = actions,
        inFolder = false,
        onPickedUp = onPickedUp,
        topBar = { selection ->
            ScreenBar(
                title = {
                    TextField(
                        value = query,
                        onValueChange = { model.query.value = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                        placeholder = { Text(hint, maxLines = 1) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        trailingIcon = {
                            if (query.isNotEmpty()) GlyphButton(R.drawable.ic_close, R.string.clear) { model.query.value = "" }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    LaunchedEffect(Unit) {
                        // Not again when coming back from a result.
                        if (!asked) focus.requestFocus()
                        asked = true
                    }
                },
                onBack = onBack,
            ) {
                if (results.items.isNotEmpty()) MoreMenu { entry ->
                    entry(R.string.select) {
                        keyboard?.hide()
                        selection.start()
                    }
                }
            }
        },
    ) { modifier, selection ->
        Column(modifier) {
            if (query.isBlank()) {
                EmptyState(R.drawable.ic_search, stringResource(R.string.search_start))
                return@Column
            }
            if (results.items.isEmpty() && !results.busy && results.query == query.trim()) {
                EmptyState(R.drawable.ic_search_off, stringResource(R.string.search_none, results.query))
                return@Column
            }
            val count = results.items.size
            Text(
                when {
                    results.busy || results.query != query.trim() -> stringResource(R.string.search_busy)
                    count == SEARCH_LIMIT -> stringResource(R.string.search_limit, SEARCH_LIMIT)
                    else -> pluralStringResource(R.plurals.search_found, count, count)
                },
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FileCollection(results.items, grid = false, selection, { keyboard?.hide(); actions.open(it) }) { item ->
                // Where a file is says more here than its size.
                val root = container.volumes.rootOf(item.file)
                val place = root?.let { item.file.parentFile?.relativeTo(it)?.path }.orEmpty()
                place.ifEmpty { root?.let(container.volumes::labelFor).orEmpty() }
            }
        }
    }
}

@Composable
fun CategoryScreen(container: AppContainer, actions: FileActions, category: FileCategory, onSearch: () -> Unit, onPickedUp: () -> Unit, onBack: () -> Unit) {
    val load by viewModel {
        LoadViewModel(container) { container.filesOf(category, it.mediaSort) }
    }.state.collectAsStateWithLifecycle()
    FileScreen(
        items = (load as? Load.Ready)?.value ?: NoFiles,
        actions = actions,
        inFolder = false,
        onPickedUp = onPickedUp,
        topBar = { ListBar(container, stringResource(category.label), { CategoryIcon(category, 32.dp, Modifier.travels(category.name)) }, (load as? Load.Ready)?.value, it, onSearch, onBack) },
    ) { modifier, selection ->
        val items = (load as? Load.Ready)?.value
        when {
            items == null -> BusyState(modifier)
            items.isEmpty() -> EmptyState(category.icon, stringResource(R.string.category_empty), modifier = modifier)
            else -> FileCollection(items, category.isVisual, selection, actions::open, modifier, header = {
                val total = remember(items) { Measure(items.size, items.sumOf { it.size }) }
                SummaryCard(LocalContext.current.bytes(total.bytes), fileCount(total.fileCount))
            })
        }
    }
}

/** The top bar of the lists that Home opens. */
@Composable
private fun ListBar(container: AppContainer, title: String, icon: @Composable () -> Unit, items: List<FileItem>?, selection: Selection, onSearch: () -> Unit, onBack: () -> Unit) {
    val settings by container.settings.browse.collectAsStateWithLifecycle()
    ScreenBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Large text needs the room.
                if (!isTextLarge()) icon()
                BarTitle(title)
            }
        },
        onBack = onBack,
    ) {
        if (!items.isNullOrEmpty()) {
            GlyphButton(R.drawable.ic_search, R.string.search, onClick = onSearch)
            SortMenu(settings.mediaSort) { container.settings.setBrowse(settings.copy(mediaSort = it)) }
            MoreMenu { entry -> entry(R.string.select) { selection.start() } }
        }
    }
}

private val FileCategory.isVisual get() = this == FileCategory.PHOTO || this == FileCategory.VIDEO

@Composable
fun SocialScreen(container: AppContainer, actions: FileActions, app: SocialApp, onSearch: () -> Unit, onPickedUp: () -> Unit, onBack: () -> Unit) {
    val load by viewModel { LoadViewModel(container) { container.filesOf(app, it.mediaSort) } }.state.collectAsStateWithLifecycle()
    var filterName by rememberSaveable { mutableStateOf<String?>(null) }
    val filter = filterName?.let(FileCategory::valueOf)
    val all = (load as? Load.Ready)?.value
    val shown = remember(all, filter) { all.orEmpty().filter { filter == null || it.category == filter } }
    val name = stringResource(app.label)
    FileScreen(
        items = shown,
        actions = actions,
        inFolder = false,
        onPickedUp = onPickedUp,
        topBar = { ListBar(container, name, { SocialIcon(app, 32.dp, Modifier.travels(app.id)) }, shown, it, onSearch, onBack) },
        belowBar = {
            if (!all.isNullOrEmpty()) {
                val counts = remember(all) { all.groupingBy { it.category }.eachCount() }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == null, { filterName = null }, { Text("${stringResource(R.string.category_all)} ${all.size}") })
                    for (category in HOME_CATEGORIES) {
                        val count = counts[category] ?: 0
                        if (count > 0 || filter == category) {
                            FilterChip(filter == category, { filterName = category.name }, { Text("${stringResource(category.label)} $count") })
                        }
                    }
                }
            }
        },
    ) { modifier, selection ->
        when {
            all == null -> BusyState(modifier)
            all.isEmpty() -> EmptyState(
                R.drawable.ic_folder,
                stringResource(R.string.social_empty_title, name),
                modifier,
                stringResource(R.string.social_empty_body, name),
            )
            shown.isEmpty() -> EmptyState(R.drawable.ic_folder, stringResource(R.string.category_empty), modifier = modifier)
            else -> FileCollection(
                shown,
                filter?.isVisual == true,
                selection,
                actions::open,
                modifier,
                header = if (filter != null) null else {
                    {
                        val summary = remember(all) { summarize(all) }
                        SummaryCard(LocalContext.current.bytes(summary.values.sumOf { it.bytes }), stringResource(R.string.social_total, name)) {
                            TypeBreakdown(summary)
                        }
                    }
                },
            )
        }
    }
}
