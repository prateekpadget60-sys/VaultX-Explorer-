package com.vaultx.explorer.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultx.explorer.R
import com.vaultx.explorer.core.remote.Connection
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.ui.BarTitle
import com.vaultx.explorer.ui.BusyState
import com.vaultx.explorer.ui.ConfirmDialog
import com.vaultx.explorer.ui.FileActions
import com.vaultx.explorer.ui.Glyph
import com.vaultx.explorer.ui.Place
import com.vaultx.explorer.ui.RowGap
import com.vaultx.explorer.ui.ScreenBar
import com.vaultx.explorer.ui.SectionTitle
import com.vaultx.explorer.ui.Snackbars
import com.vaultx.explorer.ui.appear
import com.vaultx.explorer.ui.rowColor
import com.vaultx.explorer.ui.rowShape
import com.vaultx.explorer.ui.travels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val RemoteKind.about: Int
    get() = when (this) {
        RemoteKind.SMB -> R.string.remote_smb_about
        RemoteKind.FTP -> R.string.remote_ftp_about
        RemoteKind.GOOGLE_DRIVE -> R.string.remote_google_about
        RemoteKind.ONEDRIVE -> R.string.remote_onedrive_about
    }

private val AddOrder = listOf(RemoteKind.SMB, RemoteKind.FTP, RemoteKind.GOOGLE_DRIVE, RemoteKind.ONEDRIVE)

/** The places the user added, and every kind that can be added, one tap away. */
@Composable
fun ConnectionsScreen(
    container: AppContainer,
    actions: FileActions,
    onOpen: (String) -> Unit,
    onForm: (RemoteKind, id: String?) -> Unit,
    onBack: () -> Unit,
) {
    val connections by container.remote.store.connections.collectAsStateWithLifecycle()
    val signIn = rememberCloudSignIn(container, actions, onOpen)
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<Connection?>(null) }

    Scaffold(
        topBar = {
            Column {
                ScreenBar({ BarTitle(stringResource(R.string.remote_title)) }, onBack)
                if (signIn.busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        val yours = connections
        if (yours == null) {
            BusyState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp)) {
            if (yours.isNotEmpty()) {
                SectionTitle(stringResource(R.string.remote_yours))
                Column(Modifier.padding(horizontal = 12.dp).appear(0), RowGap) {
                    yours.forEachIndexed { index, place ->
                        PlaceRow(
                            place.kind,
                            place.name,
                            stringResource(R.string.count_and_size, stringResource(place.kind.label), if (place.kind.isCloud) place.user else place.host),
                            Place(index, yours.size),
                            Modifier.travels(place.id),
                            onClick = { onOpen(place.id) },
                        ) {
                            PlaceMenu(
                                place,
                                onEdit = { if (place.kind.isCloud) signIn.start(place.kind, place.id) else onForm(place.kind, place.id) },
                                onRemove = { removing = place },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            SectionTitle(stringResource(R.string.remote_add))
            Column(Modifier.padding(horizontal = 12.dp).appear(1), RowGap) {
                AddOrder.forEachIndexed { index, kind ->
                    val available = container.remote.isAvailable(kind)
                    PlaceRow(
                        kind,
                        stringResource(kind.label),
                        stringResource(if (available) kind.about else R.string.remote_not_yet),
                        Place(index, AddOrder.size),
                        enabled = available,
                        onClick = { if (kind.isCloud) signIn.start(kind, null) else onForm(kind, null) },
                    ) {
                        if (available) Glyph(R.drawable.ic_chevron_right, Modifier.padding(end = 4.dp).size(20.dp), MaterialTheme.colorScheme.outline)
                    }
                }
            }
            Row(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                Glyph(R.drawable.ic_lock, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.remote_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    removing?.let { place ->
        ConfirmDialog(
            stringResource(R.string.remote_remove_title, place.name),
            stringResource(R.string.remote_remove_body),
            R.string.remote_remove,
            onClose = { removing = null },
        ) { scope.launch(Dispatchers.IO) { container.remote.remove(place.id) } }
    }
}

@Composable
private fun PlaceRow(
    kind: RemoteKind,
    title: String,
    detail: String,
    place: Place,
    iconModifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape(place))
            .background(rowColor(selected = false))
            .clickable(enabled, onClick = onClick)
            .heightIn(min = 68.dp)
            .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KindTile(kind, modifier = iconModifier.alpha(if (enabled) 1f else 0.5f))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
private fun PlaceMenu(place: Connection, onEdit: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.remote_options, place.name)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(if (place.kind.isCloud) R.string.remote_sign_in_again else R.string.remote_edit)) }, onClick = {
                open = false
                onEdit()
            })
            DropdownMenuItem({ Text(stringResource(R.string.remote_remove)) }, onClick = {
                open = false
                onRemove()
            })
        }
    }
}
