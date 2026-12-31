@file:OptIn(ExperimentalCoroutinesApi::class)

package com.vaultx.explorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.ARCHIVE_AGES
import com.vaultx.explorer.core.ArchivePlan
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.SortOrder
import com.vaultx.explorer.core.UnreadableFolderException
import com.vaultx.explorer.core.listFolder
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.Volume
import com.vaultx.explorer.data.isChatFolder
import java.io.File
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** What the rules would do now. [old] has the old files of each folder on offer, for files not changed in [days] days. */
class ArchiveScan(val days: Int, val old: Map<File, List<FileItem>>, val archived: Measure, val volumes: List<Volume>) {
    fun ready(plan: ArchivePlan): Measure? {
        if (days != plan.days || !old.keys.containsAll(plan.folders)) return null
        // A folder and one inside it can both be chosen.
        val files = plan.folders.flatMap { old.getValue(it) }.distinctBy { it.file }
        return Measure(files.size, files.sumOf { it.size })
    }
}

class ArchiveViewModel(container: AppContainer) : ViewModel() {
    val scan: StateFlow<ArchiveScan?> =
        combine(container.runner.changes, container.archive.plan.map { it.days to it.folders }.distinctUntilChanged()) { _, rules -> rules }
            .mapLatest { (days, chosen) ->
                val job = currentCoroutineContext()
                val volumes = container.volumes.list()
                val suggested = volumes.firstOrNull { it.isPhone }?.let { container.archive.suggestions(it.root) }.orEmpty()
                val old = (suggested + chosen.sorted()).distinct().associateWith { container.archive.findOld(it, days) { job.ensureActive() } }
                val archived = container.archive.files.entries()
                ArchiveScan(
                    days,
                    // Chat apps have a dozen folders, and most hold next to nothing.
                    old.filter { (folder, files) -> folder in chosen || files.isNotEmpty() || !isChatFolder(folder) },
                    Measure(archived.size, archived.sumOf { it.size }),
                    volumes,
                )
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun ArchiveScreen(container: AppContainer, actions: FileActions, onFiles: () -> Unit, onBack: () -> Unit) {
    val scan by viewModel { ArchiveViewModel(container) }.scan.collectWhenStill()
    val plan by container.archive.plan.collectAsStateWithLifecycle()
    val last by container.archive.lastRun.collectAsStateWithLifecycle()
    var turningOn by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val set = container.archive::setPlan

    Scaffold(
        topBar = { ScreenBar({ BarTitle(stringResource(R.string.archive_title)) }, onBack) },
        snackbarHost = { Snackbars() },
    ) { padding ->
        val now = scan
        if (now == null) {
            BusyState(Modifier.padding(padding))
            return@Scaffold
        }
        val ready = now.ready(plan)
        val cardMissing = plan.card != null && now.volumes.none { it.root == plan.card }
        LazyColumn(Modifier.padding(padding).fillMaxSize().appear(), contentPadding = ListPadding, verticalArrangement = RowGap) {
            item {
                val note = when {
                    cardMissing -> stringResource(R.string.archive_card_missing)
                    else -> last?.let { pluralStringResource(R.plurals.archive_last, it.count, it.count, context.date(it.at)) }
                }
                if (plan.folders.isEmpty()) {
                    SummaryCard(stringResource(R.string.archive_pick_title), stringResource(R.string.archive_pick_body), note = note)
                } else {
                    val age = ageLabel(plan.days)
                    SummaryCard(
                        when {
                            ready == null -> stringResource(R.string.counting)
                            ready.fileCount == 0 -> stringResource(R.string.archive_done_title)
                            else -> context.bytes(ready.bytes)
                        },
                        when {
                            ready == null -> ""
                            ready.fileCount == 0 -> stringResource(R.string.archive_done_body, age)
                            else -> pluralStringResource(R.plurals.archive_ready, ready.fileCount, NumberFormat.getIntegerInstance().format(ready.fileCount), age)
                        },
                        note = note,
                    ) {
                        Button({ actions.archiveNow() }, Modifier.fillMaxWidth(), enabled = !cardMissing && (ready?.fileCount ?: 0) > 0) {
                            Text(stringResource(R.string.archive_now))
                        }
                    }
                }
            }
            item {
                SettingRow(
                    stringResource(R.string.archive_auto),
                    stringResource(if (plan.on) R.string.archive_auto_on else R.string.archive_auto_off),
                    Place(0, 2),
                    action = Modifier.toggleable(plan.on, role = Role.Switch) { on ->
                        when {
                            !on -> set(plan.copy(on = false))
                            plan.folders.isEmpty() -> actions.say(R.string.archive_pick_first)
                            else -> turningOn = true
                        }
                    },
                ) { Switch(plan.on, onCheckedChange = null) }
            }
            item {
                SettingRow(
                    stringResource(R.string.archived_title),
                    if (now.archived.fileCount == 0) stringResource(R.string.archived_none) else countAndSize(now.archived),
                    Place(1, 2),
                    action = Modifier.clickable(onClick = onFiles),
                ) { Glyph(R.drawable.ic_chevron_right, Modifier.size(20.dp), MaterialTheme.colorScheme.outline) }
            }

            item { SectionTitle(stringResource(R.string.archive_age), Modifier.padding(top = 12.dp)) }
            item {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (days in ARCHIVE_AGES) {
                            FilterChip(
                                plan.days == days,
                                { set(plan.copy(days = days)) },
                                { Text(ageLabel(days)) },
                                leadingIcon = if (plan.days == days) ({ Glyph(R.drawable.ic_check, Modifier.size(18.dp)) }) else null,
                            )
                        }
                    }
                    Note(R.string.archive_age_note)
                }
            }

            item { SectionTitle(stringResource(R.string.archive_folders), Modifier.padding(top = 12.dp)) }
            val folders = (now.old.keys + plan.folders).toList()
            itemsIndexed(folders, key = { _, it -> it.path }) { index, folder ->
                val chosen = folder in plan.folders
                SettingRow(
                    folder.name,
                    container.folderDetail(folder, now.old[folder].takeIf { now.days == plan.days }),
                    Place(index == 0, false),
                    action = Modifier.toggleable(chosen, role = Role.Checkbox) { set(plan.withFolder(folder, it)) },
                    modifier = Modifier.animateItem(),
                ) { Checkbox(chosen, onCheckedChange = null) }
            }
            item("add folder") {
                SettingRow(stringResource(R.string.archive_folder_add), null, Place(folders.isEmpty(), true), action = Modifier.clickable { picking = true }) {
                    Glyph(R.drawable.ic_add, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
                }
            }
            if (plan.folders.any(::isChatFolder)) item("chat note") { Box(Modifier.padding(horizontal = 8.dp)) { Note(R.string.archive_chat_note) } }

            val cards = now.volumes.filterNot { it.isPhone }
            if (cards.isNotEmpty() || plan.card != null) {
                item { SectionTitle(stringResource(R.string.archive_place), Modifier.padding(top = 12.dp)) }
                item {
                    PlaceRow(R.string.archive_place_same_note, stringResource(R.string.archive_place_same), plan.card == null, Place(true, cards.isEmpty())) {
                        set(plan.copy(card = null))
                    }
                }
                itemsIndexed(cards, key = { _, it -> "card ${it.root.path}" }) { index, card ->
                    PlaceRow(R.string.archive_place_card_note, card.label, plan.card == card.root, Place(false, index == cards.lastIndex)) {
                        set(plan.copy(card = card.root))
                    }
                }
            }

            item {
                SettingRow(
                    stringResource(R.string.archive_compress),
                    stringResource(R.string.archive_compress_note),
                    Place(0, 1),
                    action = Modifier.toggleable(plan.compress, role = Role.Switch) { set(plan.copy(compress = it)) },
                    modifier = Modifier.padding(top = 14.dp),
                ) { Switch(plan.compress, onCheckedChange = null) }
            }
        }
        if (turningOn) {
            ConfirmDialog(
                stringResource(R.string.archive_turn_on_title),
                when {
                    cardMissing -> stringResource(R.string.archive_card_missing)
                    ready == null -> stringResource(R.string.counting)
                    ready.fileCount == 0 -> stringResource(R.string.archive_turn_on_none)
                    else -> stringResource(R.string.archive_turn_on_body, countAndSize(ready))
                },
                R.string.archive_turn_on,
                { turningOn = false },
            ) {
                set(plan.copy(on = true))
                // If another job is running, the next daily check starts it.
                if (!cardMissing && (ready?.fileCount ?: 0) > 0) actions.archiveNow()
            }
        }
        if (picking) FolderPicker(container, now.volumes, { picking = false }) { set(plan.withFolder(it, true)) }
    }
}

/** Without folders there is nothing to do, so the switch goes off with the last one. */
private fun ArchivePlan.withFolder(folder: File, chosen: Boolean): ArchivePlan {
    val now = if (chosen) folders + folder else folders - folder
    return copy(folders = now, on = on && now.isNotEmpty())
}

@Composable
private fun ageLabel(days: Int): String =
    if (days < 365) pluralStringResource(R.plurals.archive_months, days / 30, days / 30)
    else pluralStringResource(R.plurals.archive_years, days / 365, days / 365)

/** Where the folder is, unless its name says it all, and how much in it is old enough. */
@Composable
private fun AppContainer.folderDetail(folder: File, old: List<FileItem>?): String {
    val place = remember(folder) {
        val root = volumes.rootOf(folder)
        val parent = root?.let { folder.parentFile?.relativeTo(it)?.path }.orEmpty()
        when {
            isChatFolder(folder) -> null
            root != null && root != volumes.roots().firstOrNull() -> listOf(volumes.labelFor(root), parent).filter { it.isNotEmpty() }.joinToString("/")
            else -> parent.ifEmpty { null }
        }
    }
    val amount = when {
        old == null -> stringResource(R.string.counting)
        old.isNotEmpty() -> countAndSize(Measure(old.size, old.sumOf { it.size }))
        remember(old) { folder.isDirectory } -> stringResource(R.string.archive_folder_none)
        else -> stringResource(R.string.archive_folder_gone)
    }
    return if (place == null) amount else stringResource(R.string.count_and_size, place, amount)
}

@Composable
private fun Note(text: Int) = Text(
    stringResource(text),
    Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun PlaceRow(note: Int, title: String, selected: Boolean, place: Place, onSelect: () -> Unit) = SettingRow(
    title, stringResource(note), place, action = Modifier.selectable(selected, role = Role.RadioButton, onClick = onSelect),
) { RadioButton(selected, onClick = null) }

/** A row with its control at the end. The whole row reacts to a tap, through [action]. */
@Composable
private fun SettingRow(title: String, detail: String?, place: Place, modifier: Modifier = Modifier, action: Modifier, control: @Composable () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(rowShape(place))
            .background(rowColor(selected = false))
            .then(action)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        control()
    }
}

/** Walks down from the storage volumes to one folder. */
@Composable
private fun FolderPicker(container: AppContainer, volumes: List<Volume>, onClose: () -> Unit, onPick: (File) -> Unit) {
    var path by rememberSaveable { mutableStateOf(volumes.singleOrNull()?.root?.path) }
    val here = path?.let(::File)
    val root = volumes.firstOrNull { it.root == here }
    val inside by produceState<List<File>?>(null, path) {
        value = null
        value = if (here == null) volumes.map { it.root } else withContext(Dispatchers.IO) {
            try {
                listFolder(here, SortOrder(), showHidden = false).filter { it.isDirectory }.map { it.file }
            } catch (_: UnreadableFolderException) {
                emptyList()
            }
        }
    }
    val allowed = remember(path) { here != null && container.archive.files.canArchive(here) }
    val up: (() -> Unit)? = when {
        here == null || (root != null && volumes.size == 1) -> null
        root != null -> ({ path = null })
        else -> ({ path = here.parent })
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(root?.label ?: here?.name ?: stringResource(R.string.archive_folder_add), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                if (here != null && root == null && !allowed) Note(R.string.archive_folder_blocked)
                LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 360.dp)) {
                    if (up != null) item { PickerRow(R.drawable.ic_arrow_back, stringResource(R.string.archive_folder_up), up) }
                    items(inside.orEmpty(), key = { it.path }) { folder ->
                        val volume = volumes.firstOrNull { it.root == folder }
                        PickerRow(if (volume != null) R.drawable.ic_sd_card else R.drawable.ic_folder, volume?.label ?: folder.name) { path = folder.path }
                    }
                    if (inside?.isEmpty() == true) item { Note(R.string.archive_folder_empty) }
                }
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                onPick(here!!)
            }, enabled = allowed) { Text(stringResource(R.string.archive_folder_use)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PickerRow(@DrawableRes icon: Int, name: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
