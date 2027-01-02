package com.vaultx.explorer.ui.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.NameProblem
import com.vaultx.explorer.core.NameResult
import com.vaultx.explorer.core.SortOrder
import com.vaultx.explorer.core.checkName
import com.vaultx.explorer.core.comparator
import com.vaultx.explorer.core.remote.Connection
import com.vaultx.explorer.core.remote.RemoteException
import com.vaultx.explorer.core.remote.RemoteItem
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.core.remote.RemoteStorage
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.remote.RemotePick
import com.vaultx.explorer.ui.BarTitle
import com.vaultx.explorer.ui.BusyState
import com.vaultx.explorer.ui.ConfirmDialog
import com.vaultx.explorer.ui.ConnectionFormRoute
import com.vaultx.explorer.ui.ConnectionsRoute
import com.vaultx.explorer.ui.EmptyState
import com.vaultx.explorer.ui.FileActions
import com.vaultx.explorer.ui.Glyph
import com.vaultx.explorer.ui.ItemRow
import com.vaultx.explorer.ui.ListPadding
import com.vaultx.explorer.ui.MoreMenu
import com.vaultx.explorer.ui.NameDialog
import com.vaultx.explorer.ui.PanelAction
import com.vaultx.explorer.ui.PanelActions
import com.vaultx.explorer.ui.PasteBar
import com.vaultx.explorer.ui.Place
import com.vaultx.explorer.ui.RemoteRoute
import com.vaultx.explorer.ui.RowGap
import com.vaultx.explorer.ui.ScreenBar
import com.vaultx.explorer.ui.SelectionBar
import com.vaultx.explorer.ui.SlidingPanel
import com.vaultx.explorer.ui.Snackbars
import com.vaultx.explorer.ui.SortMenu
import com.vaultx.explorer.ui.SwappingBar
import com.vaultx.explorer.ui.appear
import com.vaultx.explorer.ui.bytes
import com.vaultx.explorer.ui.collectWhenStill
import com.vaultx.explorer.ui.date
import com.vaultx.explorer.ui.icon
import com.vaultx.explorer.ui.iconColor
import com.vaultx.explorer.ui.isTextLarge
import com.vaultx.explorer.ui.rememberSelection
import com.vaultx.explorer.ui.screen
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One folder on the way from the top of a connection to the one on screen. */
@Serializable
data class Crumb(val ref: String, val name: String)

private fun trail(text: String): List<Crumb> = Json.decodeFromString(text)
private fun remoteRoute(id: String, trail: List<Crumb>) = RemoteRoute(id, Json.encodeToString(trail))

/** Adding places, and looking around in them. */
internal fun NavGraphBuilder.remoteScreens(nav: NavHostController, container: AppContainer, actions: FileActions, back: () -> Unit, pickDestination: () -> Unit) {
    screen<ConnectionsRoute> {
        ConnectionsScreen(
            container,
            actions,
            onOpen = { id -> nav.navigate(RemoteRoute(id)) { launchSingleTop = true } },
            onForm = { kind, id -> nav.navigate(ConnectionFormRoute(kind.name, id)) },
            back,
        )
    }
    screen<ConnectionFormRoute> { entry ->
        val route = entry.toRoute<ConnectionFormRoute>()
        ConnectionFormScreen(
            container,
            RemoteKind.valueOf(route.kind),
            route.id,
            onSaved = { id -> nav.navigate(RemoteRoute(id)) { popUpTo<ConnectionsRoute>() } },
            back,
        )
    }
    screen<RemoteRoute> { entry ->
        val route = entry.toRoute<RemoteRoute>()
        RemoteScreen(
            container,
            actions,
            route.id,
            remember(route) { trail(route.trail) },
            onTrail = { trail ->
                val target = remoteRoute(route.id, trail)
                if (!nav.popBackStack(target, inclusive = false)) nav.navigate(target)
            },
            onEdit = { nav.navigate(ConnectionFormRoute(it.kind.name, it.id)) },
            onPickedUp = pickDestination,
            back,
        )
    }
}

private class Listing(val ref: String, val items: List<RemoteItem>, val canWrite: Boolean, val hasBin: Boolean)

private sealed interface RemoteState {
    data object Busy : RemoteState
    data class Failed(val problem: RemoteProblem) : RemoteState
    data class Ready(val ref: String, val items: List<RemoteItem>, val canWrite: Boolean, val hasBin: Boolean) : RemoteState
}

/** [folder] is null for the top of the connection. */
private class RemoteModel(private val container: AppContainer, private val id: String, private val folder: String?) : ViewModel() {
    private val retries = MutableStateFlow(0)
    private var last: Listing? = null

    /** The list is only fetched again when files may have changed. Sorting it does not need the server. */
    val state: StateFlow<RemoteState> = combine(
        combine(container.runner.changes, retries) { _, _ -> }.conflate().map { fetch() }.flowOn(Dispatchers.IO),
        container.settings.browse,
    ) { result, settings ->
        when (result) {
            is Listing -> RemoteState.Ready(
                result.ref,
                result.items.filter { settings.showHidden || !it.name.startsWith(".") }.sortedLike(settings.sort),
                result.canWrite,
                result.hasBin,
            )
            is RemoteProblem -> RemoteState.Failed(result)
            else -> RemoteState.Busy
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RemoteState.Busy)

    private fun fetch(): Any = try {
        container.remote.browse(id) { storage: RemoteStorage ->
            val ref = folder ?: storage.root
            Listing(ref, storage.list(ref), storage.canWrite(ref), storage.hasBin)
        }.also { last = it }
    } catch (e: RemoteException) {
        // Returning to FilePitara with the Wi-Fi still waking up should not wipe the list.
        last?.takeIf { e.problem == RemoteProblem.OFFLINE } ?: e.problem
    }

    fun retry() = retries.update { it + 1 }
}

private fun List<RemoteItem>.sortedLike(sort: SortOrder): List<RemoteItem> {
    val byFile = sort.comparator()
    return map { it to FileItem(File(it.name), it.isDirectory, it.size, it.modifiedAt) }.sortedWith { a, b -> byFile.compare(a.second, b.second) }.map { it.first }
}

private sealed interface RemoteDialog {
    data class Delete(val items: List<RemoteItem>) : RemoteDialog
    data class Rename(val item: RemoteItem) : RemoteDialog
    data object NewFolder : RemoteDialog
}

@Composable
fun RemoteScreen(
    container: AppContainer,
    actions: FileActions,
    id: String,
    trail: List<Crumb>,
    onTrail: (List<Crumb>) -> Unit,
    onEdit: (Connection) -> Unit,
    onPickedUp: () -> Unit,
    onBack: () -> Unit,
) {
    val model = viewModel { RemoteModel(container, id, trail.lastOrNull()?.ref) }
    val state by model.state.collectWhenStill()
    val connections by container.remote.store.connections.collectAsStateWithLifecycle()
    val settings by container.settings.browse.collectAsStateWithLifecycle()
    val clipboard by container.clipboard.collectAsStateWithLifecycle()
    val connection = connections?.firstOrNull { it.id == id }
    val signIn = rememberCloudSignIn(container, actions) { model.retry() }
    var dialog by remember { mutableStateOf<RemoteDialog?>(null) }

    val ready = state as? RemoteState.Ready
    val items = ready?.items.orEmpty()
    val canWrite = ready?.canWrite == true
    val selection = rememberSelection(remember(items) { items.map { it.key } })
    val chosen = remember(items, selection) { items.filter { it.key in selection } }
    val busy = { started: Boolean -> if (!started) actions.say(R.string.busy) }
    BackHandler(selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            Column {
                SwappingBar(
                    selection.active,
                    { SelectionBar(chosen.size, selection::clear) { selection.replace(items.map { it.key }) } },
                ) {
                    ScreenBar(
                        {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (trail.isEmpty() && connection != null && !isTextLarge()) KindTile(connection.kind, 32.dp)
                                BarTitle(trail.lastOrNull()?.name ?: connection?.name.orEmpty())
                            }
                        },
                        onBack,
                    ) {
                        SortMenu(settings.sort) { container.settings.setBrowse(settings.copy(sort = it)) }
                        MoreMenu { entry ->
                            if (items.isNotEmpty() && canWrite) entry(R.string.select) { selection.start() }
                            if (canWrite) entry(R.string.new_folder) { dialog = RemoteDialog.NewFolder }
                            entry(R.string.remote_refresh) { model.retry() }
                            entry(if (settings.showHidden) R.string.hide_hidden else R.string.show_hidden) {
                                container.settings.setBrowse(settings.copy(showHidden = !settings.showHidden))
                            }
                        }
                    }
                }
                if (trail.isNotEmpty()) RemoteCrumbs(connection?.name.orEmpty(), trail, onTrail)
            }
        },
        bottomBar = {
            Column {
                SlidingPanel(chosen.ifEmpty { null }) { picked ->
                    PanelActions(if (picked.size == 1) 3 else 2) { each ->
                        PanelAction(R.drawable.ic_content_copy, R.string.remote_copy_phone, each) {
                            container.clipboard.value = null
                            container.remote.picked.value = RemotePick(id, picked)
                            selection.clear()
                            onPickedUp()
                        }
                        PanelAction(R.drawable.ic_delete, R.string.delete, each) { dialog = RemoteDialog.Delete(picked) }
                        picked.singleOrNull()?.let { only -> RenameMenu(each) { dialog = RemoteDialog.Rename(only) } }
                    }
                }
                SlidingPanel(clipboard.takeIf { !selection.active && canWrite }) { files ->
                    PasteBar(files.files.size, files.move, { container.clipboard.value = null }) {
                        val folder = ready?.ref ?: return@PasteBar
                        val started = container.remote.startUpload(id, folder, files.files, files.move)
                        if (started) container.clipboard.value = null
                        busy(started)
                    }
                }
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        val inside = Modifier.padding(padding)
        when (val shown = state) {
            RemoteState.Busy -> BusyState(inside)
            is RemoteState.Failed -> ConnectionProblem(shown.problem, connection, inside, model::retry) {
                if (it.kind.isCloud) signIn.start(it.kind, it.id) else onEdit(it)
            }
            is RemoteState.Ready -> when {
                items.isEmpty() && !canWrite -> EmptyState(R.drawable.ic_folder_off, stringResource(R.string.remote_no_shares), inside, stringResource(R.string.remote_no_shares_body))
                items.isEmpty() -> EmptyState(R.drawable.ic_folder, stringResource(R.string.folder_empty), inside) {
                    if (clipboard == null) OutlinedButton({ dialog = RemoteDialog.NewFolder }) { Text(stringResource(R.string.new_folder)) }
                }
                else -> LazyColumn(inside.fillMaxSize().appear(), contentPadding = ListPadding, verticalArrangement = RowGap) {
                    itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
                        val toggle = { if (canWrite) selection.toggle(item.key) }
                        ItemRow(
                            title = item.name,
                            subtitle = item.about(),
                            selected = item.key in selection,
                            place = Place(index, items.size),
                            onClick = {
                                when {
                                    selection.active -> toggle()
                                    item.isDirectory -> onTrail(trail + Crumb(item.ref, item.name))
                                    else -> busy(container.remote.startOpen(id, item))
                                }
                            },
                            onLongClick = toggle,
                            modifier = Modifier.animateItem(),
                        ) { RemoteThumb(item) }
                    }
                }
            }
        }
    }

    val close = { dialog = null }
    val changed = { work: (RemoteStorage, String) -> Unit, name: String ->
        val problem = checkName(name) ?: try {
            container.remote.change(id) { work(it, name.trim()) }
            null
        } catch (e: RemoteException) {
            if (e.problem == RemoteProblem.TAKEN) NameProblem.TAKEN else NameProblem.REFUSED
        }
        if (problem == null) NameResult.Ok(File(name)).also { model.retry() } else NameResult.Rejected(problem)
    }
    when (val d = dialog) {
        null -> Unit
        is RemoteDialog.Delete -> ConfirmDialog(
            title = pluralStringResource(R.plurals.remote_delete_title, d.items.size, d.items.size),
            body = if (ready?.hasBin == true) stringResource(R.string.remote_delete_bin, connection?.name.orEmpty()) else stringResource(R.string.remote_delete_forever),
            confirm = R.string.delete,
            onClose = close,
        ) { busy(container.remote.startDelete(id, d.items)) }
        is RemoteDialog.Rename -> NameDialog(R.string.rename, R.string.new_name, R.string.rename, d.item.name, selectStem = !d.item.isDirectory, onClose = close) { name ->
            changed({ storage, clean -> storage.rename(ready!!.ref, d.item, clean) }, name)
        }
        RemoteDialog.NewFolder -> NameDialog(R.string.new_folder, R.string.folder_name, R.string.create, "", selectStem = false, onClose = close) { name ->
            changed({ storage, clean -> storage.createFolder(ready!!.ref, clean) }, name)
        }
    }
}

/** Two shortcuts can point to the same file. */
private val RemoteItem.key get() = shortcut ?: ref

@Composable
private fun RemoteItem.about(): String {
    val context = LocalContext.current
    val date = if (modifiedAt > 0) context.date(modifiedAt) else null
    // A Google Doc has no size until it is turned into a file.
    val length = if (isDirectory || exportAs != null) null else context.bytes(size)
    return listOfNotNull(length, date).joinToString(" · ")
}

@Composable
private fun RemoteThumb(item: RemoteItem) {
    val colors = MaterialTheme.colorScheme
    val category = FileCategory.of(item.name)
    Box(
        Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(if (item.isDirectory) colors.primaryContainer else colors.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(
            if (item.isDirectory) R.drawable.ic_folder else category.icon,
            Modifier.size(24.dp),
            if (item.isDirectory) colors.onPrimaryContainer else category.iconColor,
        )
    }
}

@Composable
private fun RenameMenu(modifier: Modifier, onRename: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PanelAction(R.drawable.ic_more_vert, R.string.more_short, modifier) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.rename)) }, onClick = {
                open = false
                onRename()
            })
        }
    }
}

/** What went wrong, and the one step that is most likely to help. */
@Composable
private fun ConnectionProblem(problem: RemoteProblem, connection: Connection?, modifier: Modifier, onRetry: () -> Unit, onFix: (Connection) -> Unit) {
    val title = when (problem) {
        RemoteProblem.MISSING, RemoteProblem.NO_PERMISSION, RemoteProblem.REFUSED -> R.string.folder_unreadable_title
        else -> R.string.remote_failed_title
    }
    val isSignIn = problem == RemoteProblem.BAD_LOGIN || problem == RemoteProblem.SIGN_IN_AGAIN
    val needsFix = isSignIn || problem == RemoteProblem.CERTIFICATE || problem == RemoteProblem.NO_ENCRYPTION || problem == RemoteProblem.UNKNOWN_HOST || problem == RemoteProblem.UNREACHABLE
    EmptyState(R.drawable.ic_cloud_off, stringResource(title), modifier, stringResource(problem.message)) {
        if (needsFix && connection != null) {
            Button({ onFix(connection) }) { Text(stringResource(if (isSignIn) R.string.remote_sign_in_again else R.string.remote_edit)) }
        }
        TextButton(onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

@Composable
private fun RemoteCrumbs(place: String, trail: List<Crumb>, onTrail: (List<Crumb>) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(trail, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (index in 0 until trail.size) {
            TextButton({ onTrail(trail.take(index)) }) { Text(if (index == 0) place else trail[index - 1].name, maxLines = 1) }
            Glyph(R.drawable.ic_chevron_right, Modifier.size(16.dp), MaterialTheme.colorScheme.outline)
        }
        Text(
            trail.last().name,
            Modifier.padding(horizontal = 12.dp),
            maxLines = 1,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
