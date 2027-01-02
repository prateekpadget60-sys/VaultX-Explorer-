package com.vaultx.explorer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultx.explorer.BuildConfig
import com.vaultx.explorer.R
import com.vaultx.explorer.data.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(container: AppContainer, onPrivacy: () -> Unit, onLicenses: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val browse by container.settings.browse.collectAsStateWithLifecycle()
    Page(R.string.settings, onBack) {
        SectionTitle(stringResource(R.string.settings_files))
        Column(Modifier.padding(horizontal = 12.dp), RowGap) {
            SettingRow(
                stringResource(R.string.settings_hidden),
                stringResource(R.string.settings_hidden_about),
                Place(0, 2),
                Modifier.toggleable(browse.showHidden, role = Role.Switch) { container.settings.setBrowse(browse.copy(showHidden = it)) },
            ) { Switch(browse.showHidden, onCheckedChange = null) }
            SettingRow(
                stringResource(R.string.settings_access),
                stringResource(R.string.settings_access_about),
                Place(1, 2),
                Modifier.clickable { openFileAccess(context) },
            )
        }
        SectionTitle(stringResource(R.string.settings_about), Modifier.padding(top = 12.dp))
        Column(Modifier.padding(horizontal = 12.dp), RowGap) {
            val contact = BuildConfig.CONTACT_EMAIL
            val rows = if (contact.isEmpty()) 2 else 3
            SettingRow(stringResource(R.string.settings_privacy), stringResource(R.string.settings_privacy_about), Place(0, rows), Modifier.clickable(onClick = onPrivacy))
            SettingRow(stringResource(R.string.settings_licenses), stringResource(R.string.settings_licenses_about), Place(1, rows), Modifier.clickable(onClick = onLicenses))
            if (contact.isNotEmpty()) {
                SettingRow(stringResource(R.string.settings_contact), contact, Place(2, rows), Modifier.clickable { writeTo(context, contact) })
            }
        }
        Text(
            stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun writeTo(context: Context, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)))
    } catch (_: ActivityNotFoundException) {
        // No email app. The address is on the screen.
    }
}

/** The whole text is part of the app, so it can be read offline. A version for the web has to say the same. */
@Composable
fun PrivacyScreen(cloud: Boolean, onBack: () -> Unit) = Page(R.string.privacy_title, onBack) {
    SelectionContainer {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(stringResource(R.string.privacy_date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Part(R.string.privacy_short_title, stringResource(R.string.privacy_short))
            Part(R.string.privacy_files_title, stringResource(R.string.privacy_files))
            Part(R.string.privacy_apps_title, stringResource(R.string.privacy_apps))
            Part(R.string.privacy_vault_title, stringResource(R.string.privacy_vault))
            Part(R.string.privacy_network_title, stringResource(R.string.privacy_network))
            if (cloud) Part(R.string.privacy_cloud_title, stringResource(R.string.privacy_cloud))
            Part(R.string.privacy_share_title, stringResource(R.string.privacy_share))
            Part(R.string.privacy_keep_title, stringResource(R.string.privacy_keep))
            Part(R.string.privacy_children_title, stringResource(R.string.privacy_children))
            Part(R.string.privacy_changes_title, stringResource(R.string.privacy_changes))
            if (BuildConfig.CONTACT_EMAIL.isNotEmpty()) Part(R.string.privacy_contact_title, stringResource(R.string.privacy_contact, BuildConfig.CONTACT_EMAIL))
        }
    }
}

@Composable
private fun Part(title: Int, body: String) {
    Text(
        stringResource(title),
        Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** [file] is in assets/licenses. */
class Licensed(val name: String, val license: String, val file: String)

/** Everything in the release build. To check after adding a library: ./gradlew :app:dependencies --configuration releaseRuntimeClasspath */
val LICENSED = listOf(
    Licensed("Android Jetpack and Jetpack Compose", "Apache 2.0", "apache-2.0"),
    Licensed("Apache Commons IO, Commons Lang", "Apache 2.0", "apache-2.0"),
    Licensed("Apache Commons Net", "Apache 2.0", "commons-net"),
    Licensed("asn-one and smbj", "Apache 2.0", "apache-2.0"),
    Licensed("Bouncy Castle", "MIT", "bouncy-castle"),
    Licensed("Coil", "Apache 2.0", "apache-2.0"),
    Licensed("dcerpc", "BSD 3-Clause", "dcerpc"),
    Licensed("Figtree typeface", "SIL Open Font License 1.1", "figtree"),
    Licensed("Guava", "Apache 2.0", "apache-2.0"),
    Licensed("Kotlin and its libraries", "Apache 2.0", "apache-2.0"),
    Licensed("Material Symbols", "Apache 2.0", "apache-2.0"),
    Licensed("MBassador", "MIT", "mbassador"),
    Licensed("OkHttp and Okio", "Apache 2.0", "apache-2.0"),
    Licensed("SLF4J", "MIT", "slf4j"),
    Licensed("Zip4j", "Apache 2.0", "apache-2.0"),
)

@Composable
fun LicensesScreen(onOpen: (Int) -> Unit, onBack: () -> Unit) = Page(R.string.settings_licenses, onBack) {
    Column(Modifier.padding(horizontal = 12.dp), RowGap) {
        LICENSED.forEachIndexed { index, it -> SettingRow(it.name, it.license, Place(index, LICENSED.size), Modifier.clickable { onOpen(index) }) }
    }
}

@Composable
fun LicenseScreen(licensed: Licensed, onBack: () -> Unit) {
    val context = LocalContext.current
    val text by produceState("", licensed) {
        value = withContext(Dispatchers.IO) { context.assets.open("licenses/${licensed.file}.txt").bufferedReader().use { it.readText() } }
    }
    Page(licensed.name, onBack) {
        SelectionContainer { Text(text, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Page(title: Int, onBack: () -> Unit, content: @Composable () -> Unit) = Page(stringResource(title), onBack, content)

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) = Scaffold(
    topBar = { ScreenBar({ BarTitle(title) }, onBack) },
    snackbarHost = { Snackbars() },
) { padding ->
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp)) { content() }
}

/** [action] makes the row clickable or a switch. Without a [control] of its own, the row leads somewhere. */
@Composable
private fun SettingRow(title: String, detail: String, place: Place, action: Modifier, control: (@Composable () -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape(place))
            .background(rowColor(selected = false))
            .then(action)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (control != null) control() else Glyph(R.drawable.ic_chevron_right, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
    }
}
