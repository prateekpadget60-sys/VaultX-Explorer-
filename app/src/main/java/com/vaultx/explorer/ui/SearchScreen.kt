package com.vaultx.explorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileAge
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.FileKind
import com.vaultx.explorer.core.FileSize
import com.vaultx.explorer.core.NameWords
import com.vaultx.explorer.core.SearchFilter
import com.vaultx.explorer.core.SearchOrder
import com.vaultx.explorer.data.AppContainer
import java.io.File
import java.text.NumberFormat
import kotlinx.coroutines.flow.first

/** Looks like a text field, so nobody has to know what a magnifying glass means. Opens the search screen. */
@Composable
fun SearchBox(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val touch = remember { MutableInteractionSource() }
    Surface(
        onClick,
        modifier.padding(horizontal = 12.dp).fillMaxWidth().pressScale(touch).semantics { role = Role.Button },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        interactionSource = touch,
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_search, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.search_hint_all), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
fun SearchScreen(container: AppContainer, actions: FileActions, start: SearchScope, onPickedUp: () -> Unit, onBack: () -> Unit) {
    val model = viewModel { SearchViewModel(container, start) }
    val request by model.request.collectAsStateWithLifecycle()
    val results by model.results.collectWhenStill()
    val scope by model.scope.collectAsStateWithLifecycle()
    val recent by container.recentSearches.list.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val startLabel = scopeLabel(container, start)
    val limited = scope != SearchScope.Everywhere
    val hint = if (limited && startLabel != null) stringResource(R.string.search_hint, startLabel) else stringResource(R.string.search_hint_all)
    val setText = { text: String -> model.request.value = model.request.value.copy(text = text) }
    val setFilter = { filter: SearchFilter -> model.request.value = model.request.value.copy(filter = filter) }

    FileScreen(
        items = results.items,
        actions = actions,
        inFolder = false,
        onPickedUp = onPickedUp,
        topBar = { selection ->
            ScreenBar(
                title = {
                    SearchField(request.text, hint, setText) {
                        keyboard?.hide()
                        container.recentSearches.add(request.text)
                    }
                },
                onBack = onBack,
            ) {
                if (results.items.isNotEmpty()) {
                    OrderMenu(request.order) { model.request.value = request.copy(order = it) }
                    MoreMenu { entry ->
                        entry(R.string.select) {
                            keyboard?.hide()
                            selection.start()
                        }
                    }
                }
            }
        },
        belowBar = {
            FilterRow(
                request.filter,
                setFilter,
                showKinds = scope !is SearchScope.Category,
                only = startLabel?.let { stringResource(R.string.search_only_in, it) },
                limited = limited,
            ) {
                // A type picked elsewhere would find nothing in a list of another type.
                if (!limited && start is SearchScope.Category) setFilter(request.filter.copy(kind = null))
                model.searchEverywhere(limited)
            }
        },
    ) { modifier, selection ->
        val current = results.request == request
        Column(modifier.consumeWindowInsets(WindowInsets.navigationBars).imePadding()) {
            when {
                request.isEmpty -> StartPanel(
                    recent,
                    showApps = scope !is SearchScope.Category,
                    onRecent = { keyboard?.hide(); setText(it); container.recentSearches.add(it) },
                    onRemove = container.recentSearches::remove,
                    onClear = container.recentSearches::clear,
                    onQuick = { keyboard?.hide(); setFilter(it) },
                )
                results.items.isEmpty() && !results.busy && current -> NothingFound(
                    request.text.trim(),
                    filtered = !request.filter.isEmpty,
                    place = startLabel.takeIf { limited },
                    onClearFilters = { setFilter(SearchFilter()) },
                    onEverywhere = { model.searchEverywhere(true) },
                )
                else -> {
                    Text(
                        resultText(results),
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ResultList(container, results, selection, onScroll = { keyboard?.hide() }, onFolder = actions::showFolderOf) {
                        keyboard?.hide()
                        container.recentSearches.add(request.text)
                        actions.open(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun scopeLabel(container: AppContainer, scope: SearchScope): String? = when (scope) {
    SearchScope.Everywhere -> null
    is SearchScope.Folder -> remember(scope) {
        val root = container.volumes.rootOf(scope.folder)
        if (scope.folder == root) container.volumes.labelFor(root) else scope.folder.name
    }
    is SearchScope.Category -> stringResource(scope.category.label)
    is SearchScope.Social -> stringResource(scope.app.label)
}

@Composable
private fun resultText(results: SearchResults): String {
    val number = NumberFormat.getIntegerInstance()
    val found = pluralStringResource(R.plurals.search_found, results.total, number.format(results.total))
    return when {
        results.busy && results.items.isEmpty() -> stringResource(R.string.search_busy)
        results.busy -> stringResource(R.string.search_busy_found, found)
        results.total > results.items.size -> stringResource(R.string.search_limit, number.format(results.items.size), number.format(results.total))
        else -> found
    }
}

@Composable
private fun SearchField(text: String, hint: String, onText: (String) -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    var asked by rememberSaveable { mutableStateOf(false) }
    TextField(
        value = text,
        onValueChange = onText,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onDone() }),
        trailingIcon = {
            if (text.isNotEmpty()) GlyphButton(R.drawable.ic_close, R.string.clear) {
                onText("")
                focus.requestFocus()
            }
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
    val screen = LocalScreen.current
    LaunchedEffect(Unit) {
        // Opening the keyboard while the screen slides in makes the slide stutter.
        snapshotFlow { screen?.isMoving == true }.first { !it }
        // Not again when coming back from a result.
        if (!asked) focus.requestFocus()
        asked = true
    }
}

@Composable
private fun OrderMenu(order: SearchOrder, onOrder: (SearchOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    GlyphButton(R.drawable.ic_sort, R.string.sort) { open = true }
    Choices(open, { open = false }, SearchOrder.entries, order, {
        when (it) {
            SearchOrder.BEST -> R.string.search_sort_best
            SearchOrder.NEWEST -> R.string.search_sort_newest
            SearchOrder.LARGEST -> R.string.search_sort_largest
            SearchOrder.NAME -> R.string.sort_name
        }
    }, onPick = onOrder)
}

@Composable
private fun <T> Choices(open: Boolean, onClose: () -> Unit, all: List<T>, current: T, label: (T) -> Int, icon: ((T) -> Int?)? = null, onPick: (T) -> Unit) {
    DropdownMenu(open, onClose) {
        for (choice in all) {
            DropdownMenuItem(
                text = { Text(stringResource(label(choice))) },
                leadingIcon = icon?.let { of -> { Box(Modifier.size(24.dp)) { of(choice)?.let { Glyph(it) } } } },
                trailingIcon = { if (choice == current) Glyph(R.drawable.ic_check, Modifier.size(20.dp)) },
                onClick = {
                    onClose()
                    onPick(choice)
                },
                modifier = Modifier.semantics { selected = choice == current },
            )
        }
    }
}

/** Type, date and size, which add up. [only] is the place the search was opened from, and turns off and on with a tap. */
@Composable
private fun FilterRow(filter: SearchFilter, onFilter: (SearchFilter) -> Unit, showKinds: Boolean, only: String?, limited: Boolean, onOnly: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        if (only != null) {
            FilterChip(limited, onOnly, { Text(only) }, leadingIcon = if (limited) ({ Glyph(R.drawable.ic_check, Modifier.size(18.dp)) }) else null)
        }
        if (showKinds) {
            FilterMenu(filter.kind, FileKind.entries, R.string.filter_type, R.string.filter_any_type, { it.label }, { it?.icon }) { onFilter(filter.copy(kind = it)) }
        }
        FilterMenu(filter.age, FileAge.entries, R.string.filter_date, R.string.filter_any_date, { it.label }) { onFilter(filter.copy(age = it)) }
        FilterMenu(filter.size, FileSize.entries, R.string.filter_size, R.string.filter_any_size, { it.label }) { onFilter(filter.copy(size = it)) }
        if (!filter.isEmpty) TextButton({ onFilter(SearchFilter()) }) { Text(stringResource(R.string.search_clear_filters)) }
    }
}

@Composable
private fun <T : Any> FilterMenu(value: T?, all: List<T>, name: Int, any: Int, label: (T) -> Int, icon: ((T?) -> Int?)? = null, onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(name)
    Box {
        FilterChip(
            selected = value != null,
            onClick = { open = true },
            label = { Text(if (value == null) title else stringResource(label(value))) },
            modifier = Modifier.semantics { if (value != null) contentDescription = title },
            trailingIcon = { Glyph(R.drawable.ic_arrow_drop_down, Modifier.size(20.dp)) },
        )
        Choices(open, { open = false }, listOf<T?>(null) + all, value, { if (it == null) any else label(it) }, icon, onPick)
    }
}

/** Before anything is typed: what was searched for last, and searches that need no typing. */
@Composable
private fun StartPanel(
    recent: List<String>,
    showApps: Boolean,
    onRecent: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onQuick: (SearchFilter) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp).appear()) {
        if (recent.isNotEmpty()) {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.search_recent), Modifier.weight(1f))
                TextButton(onClear) { Text(stringResource(R.string.search_recent_clear)) }
            }
            Column(Modifier.padding(horizontal = 12.dp), RowGap) {
                recent.forEachIndexed { index, text ->
                    PanelRow(R.drawable.ic_history, text, Place(index, recent.size), { onRecent(text) }) {
                        IconButton({ onRemove(text) }) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.search_recent_remove, text), Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        SectionTitle(stringResource(R.string.search_quick))
        val quick = buildList {
            add(Triple(R.drawable.ic_history, R.string.search_quick_week, SearchFilter(age = FileAge.WEEK)))
            add(Triple(R.drawable.ic_sd_card, R.string.search_quick_large, SearchFilter(size = FileSize.LARGE)))
            if (showApps) add(Triple(R.drawable.ic_apk_document, R.string.search_quick_apps, SearchFilter(FileKind.APP)))
        }
        Column(Modifier.padding(horizontal = 12.dp), RowGap) {
            quick.forEachIndexed { index, (icon, label, filter) ->
                PanelRow(icon, stringResource(label), Place(index, quick.size), { onQuick(filter) }) {
                    Glyph(R.drawable.ic_chevron_right, Modifier.padding(end = 12.dp).size(20.dp), MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun PanelRow(icon: Int, text: String, place: Place, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape(place))
            .background(rowColor(selected = false))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

/** Says why there may be nothing, and offers the one step most likely to help. */
@Composable
private fun NothingFound(text: String, filtered: Boolean, place: String?, onClearFilters: () -> Unit, onEverywhere: () -> Unit) {
    EmptyState(
        R.drawable.ic_search_off,
        if (text.isEmpty()) stringResource(R.string.search_none_filtered) else stringResource(R.string.search_none, text),
        body = when {
            filtered && text.isNotEmpty() -> stringResource(R.string.search_none_filters_on)
            place != null -> stringResource(R.string.search_none_scope, place)
            filtered -> null
            else -> stringResource(R.string.search_none_body)
        },
    ) {
        when {
            filtered && text.isNotEmpty() -> Button(onClearFilters) { Text(stringResource(R.string.search_clear_filters)) }
            place != null -> Button(onEverywhere) { Text(stringResource(R.string.search_everywhere)) }
            filtered -> Button(onClearFilters) { Text(stringResource(R.string.search_clear_filters)) }
        }
    }
}

@Composable
private fun ResultList(
    container: AppContainer,
    results: SearchResults,
    selection: Selection,
    onScroll: () -> Unit,
    onFolder: (File) -> Unit,
    onOpen: (FileItem) -> Unit,
) {
    val list = rememberLazyListState()
    val words = remember(results.request.text) { NameWords(results.request.text) }
    val context = LocalContext.current
    // The best result is on top, so a new search starts there again. Coming back from a file keeps the place.
    var shownFor by rememberSaveable { mutableStateOf(results.request.toString()) }
    LaunchedEffect(results.request) {
        if (shownFor != results.request.toString()) list.scrollToItem(0)
        shownFor = results.request.toString()
    }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) onScroll() }
    LazyColumn(Modifier.fillMaxSize(), list, ListPadding, verticalArrangement = RowGap) {
        itemsIndexed(results.items, key = { _, it -> it.file.path }) { index, item ->
            val place = remember(item) { placeOf(item.file, container) }
            val facts = if (item.isDirectory) context.date(item.modifiedAt) else stringResource(R.string.count_and_size, context.bytes(item.size), context.date(item.modifiedAt))
            ItemRow(
                title = item.name,
                subtitle = "$facts\n$place",
                selected = item.file.path in selection,
                place = Place(index, results.items.size),
                onClick = { if (selection.active) selection.toggle(item.file.path) else onOpen(item) },
                onLongClick = { selection.toggle(item.file.path) },
                trailing = {
                    if (!selection.active) IconButton({ onFolder(item.file) }) {
                        Icon(painterResource(R.drawable.ic_folder_open), stringResource(R.string.search_show_folder, item.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                subtitleLines = if (isTextLarge()) 3 else 2,
                marks = remember(words, item) { words.placesIn(item.name) },
            ) { FileThumb(item, Modifier.size(48.dp)) }
        }
    }
}

/** The folder a file is in. Only the end of a long path, because that is what tells files apart. */
private fun placeOf(file: File, container: AppContainer): String {
    val root = container.volumes.rootOf(file) ?: return file.parent.orEmpty()
    val folders = file.parentFile!!.relativeTo(root).path.split('/').filter { it.isNotEmpty() }
    return when {
        folders.isEmpty() -> container.volumes.labelFor(root)
        folders.size > 2 -> folders.takeLast(2).joinToString("/", prefix = "…/")
        else -> folders.joinToString("/")
    }
}
