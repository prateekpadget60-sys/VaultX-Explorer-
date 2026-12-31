package com.vaultx.explorer.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultx.explorer.R
import com.vaultx.explorer.core.Guest
import com.vaultx.explorer.data.ShareEnd
import com.vaultx.explorer.data.ShareState
import com.vaultx.explorer.data.WifiShare

/** The line under the entry on Home. */
@Composable
fun shareSummary(state: ShareState): String = when (state) {
    is ShareState.Off -> stringResource(R.string.share_home_off)
    is ShareState.On ->
        if (state.guests.isEmpty()) stringResource(R.string.share_home_on)
        else pluralStringResource(R.plurals.share_guests, state.guests.size, state.guests.size)
}

@Composable
fun ShareScreen(share: WifiShare, onBack: () -> Unit) {
    val state by share.state.collectAsStateWithLifecycle()
    // The notification has a button to stop sharing. Sharing works without it too, whatever the answer.
    val askToNotify = rememberLauncherForActivityResult(RequestPermission()) { share.start() }
    val start = { if (Build.VERSION.SDK_INT >= 33) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else share.start() }

    Scaffold(
        topBar = { ScreenBar({ BarTitle(stringResource(R.string.share_title)) }, onBack) },
        bottomBar = {
            SlidingPanel(state as? ShareState.On) {
                BottomPanel {
                    Button(share::stop, Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.share_stop)) }
                }
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        AnimatedContent(
            state,
            Modifier.fillMaxSize().padding(padding),
            transitionSpec = { fadeIn(tween(Motion.STANDARD)) togetherWith fadeOut(tween(Motion.QUICK)) },
            contentKey = { if (it is ShareState.Off) it.reason == ShareEnd.NO_WIFI else null },
            label = "sharing",
        ) { shown ->
            when (shown) {
                is ShareState.Off -> if (shown.reason == ShareEnd.NO_WIFI) NoWifi(share::start) else SharingOff(shown.reason, start)
                is ShareState.On -> SharingOn(shown, share::disconnect)
            }
        }
    }
}

@Composable
private fun NoWifi(onRetry: () -> Unit) {
    val context = LocalContext.current
    EmptyState(R.drawable.ic_wifi_off, stringResource(R.string.share_no_wifi_title), body = stringResource(R.string.share_no_wifi_body)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button({ openWifiSettings(context) }) { Text(stringResource(R.string.share_open_wifi)) }
            TextButton(onRetry) { Text(stringResource(R.string.share_try_again)) }
        }
    }
}

private fun openWifiSettings(context: Context) = try {
    context.startActivity(Intent(Settings.Panel.ACTION_WIFI))
} catch (_: ActivityNotFoundException) {
    context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
}

@Composable
private fun SharingOff(reason: ShareEnd?, onStart: () -> Unit) {
    val notice = when (reason) {
        ShareEnd.LEFT_WIFI -> R.string.share_ended_wifi
        ShareEnd.UNUSED -> R.string.share_ended_unused
        ShareEnd.FAILED -> R.string.share_failed
        else -> null
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 24.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DialBadge(R.drawable.ic_devices, Modifier.appear())
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.share_intro_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.share_intro_body),
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (notice != null) {
            Spacer(Modifier.height(16.dp))
            Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.secondaryContainer) {
                Text(stringResource(notice), Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(20.dp))
        Button(onStart, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.share_start)) }
        Spacer(Modifier.height(20.dp))
        SectionTitle(stringResource(R.string.share_limits_title), Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth(), RowGap) {
            LimitRow(true, R.string.share_limits_can, Place(0, 3))
            LimitRow(false, R.string.share_limits_not, Place(1, 3))
            LimitRow(false, R.string.share_limits_never, Place(2, 3))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.share_trust),
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LimitRow(allowed: Boolean, text: Int, place: Place) {
    val colors = MaterialTheme.colorScheme
    val mark = stringResource(if (allowed) R.string.share_allowed else R.string.share_not_allowed)
    Row(
        Modifier.fillMaxWidth().clip(rowShape(place)).background(rowColor(selected = false)).semantics(mergeDescendants = true) {}.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(
            if (allowed) R.drawable.ic_check else R.drawable.ic_close,
            Modifier.size(22.dp).semantics { contentDescription = mark },
            if (allowed) colors.primary else colors.onSurfaceVariant,
        )
        Spacer(Modifier.width(14.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SharingOn(state: ShareState.On, onDisconnect: (Guest) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 24.dp),
    ) {
        AddressCard(state)
        Spacer(Modifier.height(8.dp))
        SectionTitle(stringResource(R.string.share_connected))
        Column(verticalArrangement = RowGap) {
            if (state.guests.isEmpty()) {
                InfoRow(Place(0, 1)) {
                    Text(stringResource(R.string.share_nobody), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.guests.forEachIndexed { index, guest ->
                InfoRow(Place(index, state.guests.size)) {
                    Column(Modifier.weight(1f)) {
                        Text(guest.device, style = MaterialTheme.typography.titleSmall)
                        Text(guest.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val label = stringResource(R.string.share_disconnect, guest.device)
                    IconButton({ onDisconnect(guest) }, Modifier.semantics { contentDescription = label }) { Glyph(R.drawable.ic_close) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SectionTitle(stringResource(R.string.share_help_title))
        InfoRow(Place(0, 1)) { Text(stringResource(R.string.share_help_body), style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.share_trust),
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InfoRow(place: Place, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(rowShape(place)).background(rowColor(selected = false)).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** What has to be typed on the other device, large enough to read while doing it. */
@Composable
private fun AddressCard(state: ShareState.On) {
    val hero = LocalHero.current
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.extraLarge, hero.container, hero.content) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.share_step_address), style = MaterialTheme.typography.bodyMedium, color = hero.muted)
            Spacer(Modifier.height(4.dp))
            if (state.url != null) {
                SelectionContainer {
                    Text(
                        state.url,
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.headlineMedium.fontSize),
                    )
                }
            } else {
                Text(stringResource(R.string.share_waiting), style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.share_step_code), style = MaterialTheme.typography.bodyMedium, color = hero.muted)
            Spacer(Modifier.height(10.dp))
            // Read out digit by digit.
            val spoken = stringResource(R.string.share_code_spoken, state.code.toList().joinToString(" "))
            Row(
                Modifier.fillMaxWidth().clearAndSetSemantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
                Arrangement.spacedBy(6.dp),
            ) {
                state.code.forEachIndexed { index, digit ->
                    if (index == state.code.length / 2) Spacer(Modifier.width(6.dp))
                    CodeDigit(digit, hero.track, hero.accent, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CodeDigit(digit: Char, container: Color, color: Color, modifier: Modifier) {
    Box(modifier.clip(MaterialTheme.shapes.small).background(container).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            digit.toString(),
            style = MaterialTheme.typography.displaySmall,
            color = color,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.displaySmall.fontSize),
        )
    }
}
