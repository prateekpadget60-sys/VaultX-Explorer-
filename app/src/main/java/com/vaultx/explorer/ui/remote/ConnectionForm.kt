package com.vaultx.explorer.ui.remote

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.remote.Connection
import com.vaultx.explorer.core.remote.RemoteException
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.core.remote.parseAddress
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.remote.FoundComputer
import com.vaultx.explorer.data.remote.findComputers
import com.vaultx.explorer.ui.BarTitle
import com.vaultx.explorer.ui.Glyph
import com.vaultx.explorer.ui.GlyphButton
import com.vaultx.explorer.ui.Place
import com.vaultx.explorer.ui.RowGap
import com.vaultx.explorer.ui.ScreenBar
import com.vaultx.explorer.ui.SectionTitle
import com.vaultx.explorer.ui.Snackbars
import com.vaultx.explorer.ui.rowColor
import com.vaultx.explorer.ui.rowShape
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface FormState {
    data object Idle : FormState
    data object Busy : FormState
    data class Failed(val message: Int) : FormState
    /** The user decides whether [connection] may use this certificate. */
    data class AskTrust(val connection: Connection, val fingerprint: String) : FormState
    data class Saved(val id: String) : FormState
}

/** Tries a connection before saving it, so a typing mistake shows here and not later. */
internal class ConnectionFormModel(private val container: AppContainer) : ViewModel() {
    val state = MutableStateFlow<FormState>(FormState.Idle)

    fun connect(connection: Connection) {
        if (state.value == FormState.Busy) return
        state.value = FormState.Busy
        viewModelScope.launch {
            state.value = withContext(Dispatchers.IO) { attempt(connection) }
        }
    }

    private fun attempt(connection: Connection): FormState = try {
        container.remote.open(connection).use { it.list(it.root) }
        container.remote.store.save(connection)
        FormState.Saved(connection.id)
    } catch (e: RemoteException) {
        val fingerprint = e.certificate
        when {
            fingerprint != null -> FormState.AskTrust(connection, fingerprint)
            // Signing in worked, but the computer keeps the list of its shares to itself.
            connection.kind == RemoteKind.SMB && connection.folder.isEmpty() &&
                (e.problem == RemoteProblem.NO_PERMISSION || e.problem == RemoteProblem.MISSING || e.problem == RemoteProblem.OTHER) ->
                FormState.Failed(R.string.remote_smb_share_needed)
            else -> FormState.Failed(e.problem.message)
        }
    } catch (_: IOException) {
        FormState.Failed(R.string.remote_other)
    }
}

/** The address as the user would type it. */
private fun Connection.addressText() =
    (if (':' in host) "[$host]" else host) + (if (port > 0) ":$port" else "") + if (folder.isEmpty()) "" else "/" + folder.trimStart('/')

@Composable
fun ConnectionFormScreen(container: AppContainer, kind: RemoteKind, id: String?, onSaved: (String) -> Unit, onBack: () -> Unit) {
    val model = viewModel { ConnectionFormModel(container) }
    val state by model.state.collectAsState()
    val old = remember(id) { id?.let { wanted -> container.remote.store.connections.value?.firstOrNull { it.id == wanted } } }

    var address by rememberSaveable { mutableStateOf(old?.addressText().orEmpty()) }
    var guest by rememberSaveable { mutableStateOf(old != null && old.user.isEmpty()) }
    var user by rememberSaveable { mutableStateOf(old?.user.orEmpty()) }
    // Not saveable: Android would write it to storage unencrypted.
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var encrypted by rememberSaveable { mutableStateOf(old?.encrypted ?: true) }
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var foundName by rememberSaveable { mutableStateOf<String?>(null) }
    var checked by rememberSaveable { mutableStateOf(false) }
    val parsed = remember(address) { parseAddress(address) }
    val busy = state == FormState.Busy

    LaunchedEffect(state) { (state as? FormState.Saved)?.let { onSaved(it.id) } }

    fun submit() {
        checked = true
        val target = parsed ?: return
        val account = if (guest) "" else user.trim()
        if (!guest && account.isEmpty()) return
        val sameServer = old != null && old.host == target.host && old.port == target.port
        model.connect(
            Connection(
                id = old?.id ?: UUID.randomUUID().toString(),
                kind = kind,
                name = name.trim().ifEmpty { foundName ?: target.host },
                host = target.host,
                port = target.port,
                user = account,
                password = if (guest) "" else password.ifEmpty { old?.password.orEmpty() },
                folder = target.folder,
                encrypted = encrypted,
                certificate = old?.certificate.takeIf { sameServer },
            ),
        )
    }

    Scaffold(
        topBar = { ScreenBar({ BarTitle(stringResource(kind.label)) }, onBack) },
        snackbarHost = { Snackbars() },
        modifier = Modifier.imePadding(),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (kind == RemoteKind.SMB && old == null) {
                Nearby(address) {
                    address = it.address
                    foundName = it.name
                }
                Spacer(Modifier.height(12.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    address,
                    {
                        address = it
                        foundName = null
                        // A pasted link can bring the user name along.
                        if ("://" in it) parseAddress(it)?.user?.takeIf(String::isNotEmpty)?.let { found -> user = found }
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.remote_address)) },
                    supportingText = {
                        val hint = if (kind == RemoteKind.SMB) R.string.remote_address_smb_hint else R.string.remote_address_ftp_hint
                        Text(stringResource(if (checked && parsed == null) R.string.remote_address_bad else hint))
                    },
                    isError = checked && parsed == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri),
                )
                SwitchRow(stringResource(R.string.remote_guest), null, guest, !busy) { guest = it }
                if (!guest) {
                    val missing = checked && user.isBlank()
                    OutlinedTextField(
                        user,
                        { user = it },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.remote_user)) },
                        supportingText = if (missing) { { Text(stringResource(R.string.remote_user_missing)) } } else null,
                        isError = missing,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
                    )
                    OutlinedTextField(
                        password,
                        { password = it },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.remote_password)) },
                        supportingText = if (!old?.password.isNullOrEmpty()) { { Text(stringResource(R.string.remote_password_kept)) } } else null,
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            GlyphButton(
                                if (showPassword) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                if (showPassword) R.string.remote_password_hide else R.string.remote_password_show,
                            ) { showPassword = !showPassword }
                        },
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Password),
                    )
                }
                if (kind == RemoteKind.FTP) {
                    SwitchRow(
                        stringResource(R.string.remote_encrypt),
                        stringResource(if (encrypted) R.string.remote_encrypt_on else R.string.remote_encrypt_off),
                        encrypted,
                        !busy,
                    ) { encrypted = it }
                }
                OutlinedTextField(
                    name,
                    { name = it },
                    Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.remote_name)) },
                    singleLine = true,
                )
                (state as? FormState.Failed)?.let {
                    Text(
                        stringResource(it.message),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Button(::submit, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(stringResource(if (busy) R.string.remote_connecting else R.string.remote_connect))
                }
            }
        }
    }
    (state as? FormState.AskTrust)?.let { ask ->
        TrustDialog(ask, onClose = { model.state.value = FormState.Idle }) { model.connect(ask.connection.copy(certificate = ask.fingerprint)) }
    }
}

@Composable
private fun TrustDialog(ask: FormState.AskTrust, onClose: () -> Unit, onTrust: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.remote_cert_title)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.remote_cert_body, ask.connection.host))
            SelectionContainer {
                Text(ask.fingerprint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    },
    confirmButton = { TextButton(onTrust) { Text(stringResource(R.string.remote_cert_trust)) } },
    dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
)

@Composable
private fun SwitchRow(title: String, detail: String?, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Switch(on, onCheckedChange = null, enabled = enabled)
        }
    }
}

private const val SMB_PORT = 445

/** Computers that share folders, found without typing anything. */
@Composable
private fun Nearby(address: String, onPick: (FoundComputer) -> Unit) {
    val context: Context = LocalContext.current.applicationContext
    val found = remember { mutableStateListOf<FoundComputer>() }
    var round by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    LaunchedEffect(round) {
        found.clear()
        busy = true
        findComputers(context, SMB_PORT).collect { found += it }
        busy = false
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(stringResource(R.string.remote_nearby), Modifier.weight(1f))
        if (!busy) TextButton({ round++ }, Modifier.padding(end = 8.dp)) { Text(stringResource(R.string.remote_nearby_again)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
    if (found.isEmpty()) {
        Text(
            stringResource(if (busy) R.string.remote_nearby_busy else R.string.remote_nearby_none),
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), RowGap) {
        found.forEachIndexed { index, computer ->
            val chosen = computer.address == address.trim()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(rowShape(Place(index, found.size), chosen))
                    .background(rowColor(chosen))
                    .clickable { onPick(computer) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KindTile(RemoteKind.SMB, 40.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(computer.name ?: computer.address, style = MaterialTheme.typography.titleSmall)
                    if (computer.name != null) {
                        Text(computer.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (chosen) Glyph(R.drawable.ic_check, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
            }
        }
    }
}
