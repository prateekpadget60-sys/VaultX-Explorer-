package com.vaultx.explorer.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.HOME_CATEGORIES
import com.vaultx.explorer.core.InstalledSocialApp
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.SocialApp
import com.vaultx.explorer.core.storageSegments
import com.vaultx.explorer.core.summarize
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.Volume
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class HomeState(val social: List<InstalledSocialApp>, val volumes: List<Volume>)

@Composable
fun HomeScreen(
    container: AppContainer,
    onSocial: (SocialApp) -> Unit,
    onCategory: (FileCategory) -> Unit,
    onVolume: (Volume) -> Unit,
    onRemote: () -> Unit,
    onVault: () -> Unit,
    onDuplicates: () -> Unit,
    onShare: () -> Unit,
    onArchive: () -> Unit,
    onTrash: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val home by viewModel(key = "home") {
        LoadViewModel(container) { HomeState(container.socialApps(), container.volumes.list()) }
    }.state.collectWhenStill()
    // Separate, because these take longer the more files there are, and Home must not wait for them.
    val trashLoad by viewModel(key = "trash") {
        LoadViewModel(container) { container.trash.entries().let { trash -> Measure(trash.size, trash.sumOf { it.size }) } }
    }.state.collectWhenStill()
    val media by viewModel(key = "media") {
        LoadViewModel(container) { container.mediaIndex.files().groupBy { container.volumes.rootOf(it.file) }.mapValues { summarize(it.value) } }
    }.state.collectWhenStill()

    Scaffold(
        topBar = {
            ScreenBar({ Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall) }, onBack = null) {
                GlyphButton(R.drawable.ic_settings, R.string.settings, onClick = onSettings)
            }
        },
        snackbarHost = { Snackbars() },
    ) { padding ->
        val state = (home as? Load.Ready)?.value
        if (state == null) {
            BusyState(Modifier.padding(padding))
            return@Scaffold
        }
        val summaries = (media as? Load.Ready)?.value
        val trash = (trashLoad as? Load.Ready)?.value
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SearchBox(onSearch, Modifier.appear(0))
            Column(Modifier.appear(0)) {
                SectionTitle(stringResource(R.string.social_title))
                SocialRow(state.social, onSocial)
            }
            val (phone, others) = state.volumes.partition { it.isPhone }
            phone.forEach { volume -> PhoneCard(volume, summaries?.let { it[volume.root].orEmpty() }, Modifier.appear(1)) { onVolume(volume) } }
            others.forEach { volume -> VolumeCard(volume, summaries?.get(volume.root), Modifier.appear(1)) { onVolume(volume) } }
            CategoryTiles(summaries, onCategory, Modifier.appear(2))
            Column(Modifier.appear(3)) {
                SectionTitle(stringResource(R.string.home_connect))
                Column(Modifier.padding(horizontal = 12.dp), RowGap) {
                    ShareRow(container, Place(0, 2), onShare)
                    ToolRow(R.drawable.ic_cloud, R.string.remote_title, remoteSummary(container), Place(1, 2), onRemote)
                }
            }
            Column(Modifier.appear(4)) {
                SectionTitle(stringResource(R.string.home_tools))
                Column(Modifier.padding(horizontal = 12.dp), RowGap) {
                    ToolRow(R.drawable.ic_lock, R.string.vault_title, stringResource(R.string.vault_home), Place(0, 4), onVault)
                    ToolRow(R.drawable.ic_inventory, R.string.archive_title, stringResource(R.string.archive_home), Place(1, 4), onArchive)
                    ToolRow(R.drawable.ic_content_copy, R.string.duplicates_title, stringResource(R.string.duplicates_home), Place(2, 4), onDuplicates)
                    ToolRow(
                        R.drawable.ic_delete,
                        R.string.trash_title,
                        when {
                            trash == null -> stringResource(R.string.counting)
                            trash.fileCount == 0 -> stringResource(R.string.trash_home_empty)
                            else -> countAndSize(trash)
                        },
                        Place(3, 4),
                        onTrash,
                    )
                }
            }
        }
    }
}

/** Names cloud storage only in versions that are registered for it. */
@Composable
private fun remoteSummary(container: AppContainer): String {
    return stringResource(if (container.remote.hasCloud) R.string.remote_home else R.string.remote_home_no_cloud)
}

/** Reads the state of sharing by itself, so that a device connecting does not redraw all of Home. */
@Composable
private fun ShareRow(container: AppContainer, place: Place, onClick: () -> Unit) {
    val sharing by container.share.state.collectWhenStill()
    ToolRow(R.drawable.ic_devices, R.string.share_title, shareSummary(sharing), place, onClick)
}

@Composable
private fun SocialRow(apps: List<InstalledSocialApp>, onOpen: (SocialApp) -> Unit) {
    if (apps.isEmpty()) {
        Text(
            stringResource(R.string.social_none),
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(apps, key = { it.app.id }) { installed ->
            val touch = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .width(84.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f))
                    .pressScale(touch)
                    .clip(MaterialTheme.shapes.large)
                    .clickable(touch, LocalIndication.current) { onOpen(installed.app) }
                    .padding(vertical = 4.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                        SocialIcon(installed.app, 44.dp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(installed.app.label),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SocialIcon(app: SocialApp, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var missing by remember(app) { mutableStateOf(false) }
    val icon by produceState(loadedIcons[app.id], app) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) { app.packages.firstNotNullOfOrNull { appIcon(context, it) } }?.also { loadedIcons[app.id] = it }
        missing = value == null
    }
    // Empty for the moment that loading takes the first time.
    Box(modifier.size(size)) {
        icon?.let { Image(it, contentDescription = null, Modifier.fillMaxSize()) }
        if (missing) Glyph(R.drawable.ic_android, Modifier.fillMaxSize(), MaterialTheme.colorScheme.outline)
    }
}

/** Reading an icon out of another app takes long enough to hold up an animation, so it happens once and in the background. */
private val loadedIcons = ConcurrentHashMap<String, ImageBitmap>()

/** The app's own icon from the phone, so FilePitara ships no other company's logo. */
private fun appIcon(context: Context, packageName: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(156, 156).asImageBitmap() }.getOrNull()

/** The phone's storage as the dial of a vault door. Tapping it opens the folders. */
@Composable
private fun PhoneCard(volume: Volume, summary: Map<FileCategory, Measure>?, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val hero = LocalHero.current
    val touch = remember { MutableInteractionSource() }
    Surface(
        onClick,
        modifier.padding(horizontal = 12.dp).fillMaxWidth().pressScale(touch),
        shape = MaterialTheme.shapes.extraLarge,
        color = hero.container,
        contentColor = hero.content,
        interactionSource = touch,
    ) {
        val numbers = @Composable {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(volume.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, color = hero.accent)
                Glyph(R.drawable.ic_chevron_right, Modifier.size(20.dp), hero.accent)
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.storage_free, context.bytes(volume.freeBytes)), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.storage_used, context.bytes(volume.usedBytes), context.bytes(volume.totalBytes)),
                style = MaterialTheme.typography.bodyMedium,
                color = hero.muted,
            )
        }
        Column(Modifier.padding(20.dp)) {
            if (isTextLarge() || volume.totalBytes <= 0) {
                if (volume.totalBytes > 0) StorageDial(volume, summary, Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(12.dp))
                numbers()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StorageDial(volume, summary)
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f)) { numbers() }
                }
            }
            Spacer(Modifier.height(16.dp))
            DialLegend(volume, summary)
        }
    }
}

/** Every colour on the dial, its name and its size. Sizes appear once the files are counted. */
@Composable
private fun DialLegend(volume: Volume, summary: Map<FileCategory, Measure>?) {
    val context = LocalContext.current
    val sizes = summary?.let { storageSegments(it, volume.usedBytes).toMap() }
    val size = { category: FileCategory -> sizes?.let { context.bytes(it[category] ?: 0L) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pair in HOME_CATEGORIES.chunked(if (isTextLarge()) 1 else 2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (category in pair) LegendEntry(category, size(category).orEmpty(), Modifier.weight(1f))
            }
        }
        // Android does not let file apps look inside this part, so it has no tile below.
        LegendEntry(FileCategory.OTHER, size(FileCategory.OTHER) ?: stringResource(R.string.counting), Modifier.fillMaxWidth())
    }
}

@Composable
private fun LegendEntry(category: FileCategory, size: String, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Dot(category.dialColor)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(category.label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = LocalHero.current.muted)
        Spacer(Modifier.width(8.dp))
        Text(size, style = MaterialTheme.typography.bodySmall)
    }
}

/** A memory card or USB drive. */
@Composable
private fun VolumeCard(volume: Volume, summary: Map<FileCategory, Measure>?, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    TouchCard(onClick, modifier.padding(horizontal = 12.dp).fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(R.drawable.ic_sd_card)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(volume.label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.storage_used, context.bytes(volume.usedBytes), context.bytes(volume.totalBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Glyph(R.drawable.ic_chevron_right, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
            }
            if (volume.totalBytes > 0) {
                Spacer(Modifier.height(14.dp))
                StorageBar(volume, summary)
            }
        }
    }
}

/** Two by two, or one below the other when large text needs the width. */
@Composable
private fun CategoryTiles(summaries: Map<File?, Map<FileCategory, Measure>>?, onOpen: (FileCategory) -> Unit, modifier: Modifier) {
    Column(modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (pair in HOME_CATEGORIES.chunked(if (isTextLarge()) 1 else 2)) {
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                for (category in pair) {
                    val count = summaries?.values?.sumOf { it[category]?.fileCount ?: 0 }
                    TouchCard({ onOpen(category) }, Modifier.weight(1f).fillMaxHeight()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CategoryIcon(category, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(category.label), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    count?.let { fileCount(it) } ?: stringResource(R.string.counting),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** In the colour the category has on the storage dial. */
@Composable
fun CategoryIcon(category: FileCategory, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(category.dialColor), contentAlignment = Alignment.Center) {
        Glyph(category.icon, Modifier.fillMaxSize(0.55f), OnDialColor)
    }
}

@Composable
private fun TouchCard(onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(
        onClick,
        modifier.pressScale(touch),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        interactionSource = touch,
        content = content,
    )
}

@Composable
private fun IconTile(icon: Int) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, Modifier.size(24.dp), MaterialTheme.colorScheme.onPrimaryContainer) }
}

@Composable
private fun ToolRow(icon: Int, title: Int, detail: String, place: Place, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape(place))
            .background(rowColor(selected = false))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Glyph(R.drawable.ic_chevron_right, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
    }
}

val SocialApp.label: Int
    get() = when (id) {
        "whatsapp" -> R.string.social_whatsapp
        "whatsapp_business" -> R.string.social_whatsapp_business
        "instagram" -> R.string.social_instagram
        "telegram" -> R.string.social_telegram
        "facebook" -> R.string.social_facebook
        "messenger" -> R.string.social_messenger
        "snapchat" -> R.string.social_snapchat
        "x" -> R.string.social_x
        "signal" -> R.string.social_signal
        else -> error("No name for $id")
    }
