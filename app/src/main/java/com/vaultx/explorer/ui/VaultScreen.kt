package com.vaultx.explorer.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.VaultEntry
import com.vaultx.explorer.data.AppContainer

/** Without a fingerprint, PIN, pattern or password on the phone there is nothing to lock the vault with. */
fun hasScreenLock(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

/** Locked until the user proves who they are, and again as soon as they leave this screen or the app. */
@Composable
fun VaultScreen(container: AppContainer, actions: FileActions, onBack: () -> Unit) {
    val context = LocalContext.current
    var unlocked by remember { mutableStateOf(false) }
    var hasLock by remember { mutableStateOf(hasScreenLock(context)) }
    // Ask by itself once each time the vault is locked. After a cancel, wait for the button.
    var asked by remember { mutableStateOf(false) }
    val cancel = remember { mutableStateOf<CancellationSignal?>(null) }
    val ask = {
        asked = true
        cancel.value?.cancel()
        cancel.value = askToUnlock(context) { unlocked = true }
    }

    LifecycleResumeEffect(Unit) {
        hasLock = hasScreenLock(context)
        if (hasLock && !unlocked && !asked) ask()
        onPauseOrDispose {}
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (unlocked) asked = false
        unlocked = false
    }
    DisposableEffect(Unit) { onDispose { cancel.value?.cancel() } }
    HideFromScreenshots()

    if (unlocked && hasLock) {
        UnlockedVault(container, actions, onBack)
    } else {
        Scaffold(
            topBar = { ScreenBar({ BarTitle(stringResource(R.string.vault_title)) }, onBack) },
            snackbarHost = { Snackbars() },
        ) { padding ->
            if (hasLock) {
                EmptyState(R.drawable.ic_lock, stringResource(R.string.vault_locked_title), Modifier.padding(padding), stringResource(R.string.vault_locked_body)) {
                    Button(ask) { Text(stringResource(R.string.vault_unlock)) }
                }
            } else {
                EmptyState(R.drawable.ic_lock, stringResource(R.string.vault_no_lock_title), Modifier.padding(padding), stringResource(R.string.vault_no_lock_body)) {
                    Button({ context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) { Text(stringResource(R.string.vault_open_settings)) }
                }
            }
        }
    }
}

private fun askToUnlock(context: Context, onUnlocked: () -> Unit): CancellationSignal {
    val signal = CancellationSignal()
    BiometricPrompt.Builder(context)
        .setTitle(context.getString(R.string.vault_prompt))
        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        .build()
        .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (!signal.isCanceled) onUnlocked()
            }
        })
    return signal
}

/** Also keeps the vault out of the list of recent apps. */
@Composable
private fun HideFromScreenshots() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private val VaultEntry.asItem get() = FileItem(stored, false, size, addedAt)

/** Kinds Coil can draw. Others open in another app. */
private val FileItem.isViewable get() = category == FileCategory.PHOTO && file.extension.lowercase() !in setOf("svg", "dng")

@Composable
private fun UnlockedVault(container: AppContainer, actions: FileActions, onBack: () -> Unit) {
    val load by viewModel { LoadViewModel(container) { container.vault.entries() } }.state.collectAsStateWithLifecycle()
    val entries = (load as? Load.Ready)?.value.orEmpty()
    val items = remember(entries) { entries.map { it.asItem } }
    val selection = rememberSelection(remember(items) { items.map { it.file.path } })
    val chosen = entries.filter { it.stored.path in selection }
    var viewing by remember { mutableStateOf<FileItem?>(null) }
    BackHandler(selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            SwappingBar(
                selection.active,
                { SelectionBar(chosen.size, selection::clear) { selection.replace(items.map { it.file.path }) } },
            ) {
                ScreenBar({ BarTitle(stringResource(R.string.vault_title)) }, onBack) {
                    if (entries.isNotEmpty()) MoreMenu { entry -> entry(R.string.select) { selection.start() } }
                }
            }
        },
        bottomBar = {
            SlidingPanel(chosen.ifEmpty { null }) { chosen ->
                PanelActions(3) { each ->
                    PanelAction(R.drawable.ic_drive_file_move, R.string.vault_take_out, each) {
                        actions.takeOutOfVault(chosen)
                        selection.clear()
                    }
                    PanelAction(R.drawable.ic_share, R.string.share, each) { actions.share(chosen.map { it.stored }) }
                    PanelAction(R.drawable.ic_delete_forever, R.string.trash_delete_forever, each) { actions.deleteFromVault(chosen) }
                }
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        when {
            load is Load.Busy -> BusyState(Modifier.padding(padding))
            entries.isEmpty() -> EmptyState(
                R.drawable.ic_lock, stringResource(R.string.vault_empty_title), Modifier.padding(padding), stringResource(R.string.vault_empty_body),
            )
            else -> FileCollection(
                items,
                grid = false,
                selection,
                onOpen = { if (it.isViewable) viewing = it else actions.openReadOnly(it.file) },
                Modifier.padding(padding),
                header = {
                    SummaryCard(
                        LocalContext.current.bytes(items.sumOf { it.size }),
                        pluralStringResource(R.plurals.vault_total, items.size, items.size),
                        note = stringResource(R.string.vault_note),
                    )
                },
            )
        }
    }
    val photos = remember(items) { items.filter { it.isViewable } }
    val start = photos.indexOf(viewing)
    // What the viewer keeps showing while it closes.
    val shown = remember { arrayOfNulls<Pair<List<FileItem>, Int>>(1) }
    if (start >= 0) shown[0] = photos to start
    AnimatedVisibility(
        start >= 0,
        enter = fadeIn(tween(Motion.STANDARD)) + scaleIn(tween(Motion.STANDARD, easing = Motion.Arrive), 0.92f),
        exit = fadeOut(tween(Motion.QUICK)) + scaleOut(tween(Motion.QUICK, easing = Motion.Leave), 0.92f),
    ) { shown[0]?.let { (list, first) -> PhotoViewer(list, first) { viewing = null } } }
}

/** Shows photos inside FilePitara, so that no gallery app gets to see them. */
@Composable
private fun PhotoViewer(photos: List<FileItem>, start: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val pager = rememberPagerState(start) { photos.size }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(pager.currentPage) {
        scale = 1f
        offset = Offset.Zero
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val zoom = rememberTransformableState { centroid, zoomBy, pan, _ ->
        val before = scale
        scale = (scale * zoomBy).coerceIn(1f, 6f)
        // Keeps the point between the fingers in place, and the photo on the screen.
        val point = if (centroid.isSpecified) centroid - size.center.toOffset() else Offset.Zero
        val moved = (offset - point) * (scale / before) + point + pan
        val limitX = size.width * (scale - 1) / 2
        val limitY = size.height * (scale - 1) / 2
        offset = Offset(moved.x.coerceIn(-limitX, limitX), moved.y.coerceIn(-limitY, limitY))
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = scale == 1f) { page ->
            val current = page == pager.currentPage
            AsyncImage(
                photos[page].file,
                contentDescription = photos[page].name,
                modifier = Modifier
                    .fillMaxSize()
                    .transformable(zoom, canPan = { scale > 1f }, enabled = current)
                    .graphicsLayer {
                        if (current) {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                    },
                contentScale = ContentScale.Fit,
            )
        }
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp)) {
                GlyphButton(R.drawable.ic_close, R.string.close, onClick = onClose)
            }
        }
    }
}
