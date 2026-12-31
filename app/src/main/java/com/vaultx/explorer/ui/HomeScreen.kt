package com.vaultx.explorer.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

private class HomeState(val social: List<InstalledSocialApp>, val volumes: List<Volume>, val trash: Measure)

@Composable
fun HomeScreen(
    container: AppContainer,
    onSocial: (SocialApp) -> Unit,
    onCategory: (FileCategory) -> Unit,
    onVolume: (Volume) -> Unit,
    onVault: () -> Unit,
    onDuplicates: () -> Unit,
    onTrash: () -> Unit,
    onSearch: () -> Unit,
) {
    val home by viewModel(key = "home") {
        LoadViewModel(container) {
            val trash = container.trash.entries()
            HomeState(container.socialApps(), container.volumes.list(), Measure(trash.size, trash.sumOf { it.size }))
        }
    }.state.collectAsStateWithLifecycle()
    // Separate, because counting every file takes longer than the rest.
    val media by viewModel(key = "media") {
        LoadViewModel(container) { container.mediaIndex.files().groupBy { container.volumes.rootOf(it.file) }.mapValues { summarize(it.value) } }
    }.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            ScreenBar({ Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold) }, onBack = null) {
                GlyphButton(R.drawable.ic_search, R.string.search, onClick = onSearch)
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
            SectionTitle(stringResource(R.string.social_title))
            SocialRow(state.social, onSocial)
            Spacer(Modifier.height(20.dp))

            SectionTitle(stringResource(R.string.storage_title))
            state.volumes.forEach { volume -> VolumeRow(volume, summaries?.get(volume.root)) { onVolume(volume) } }
            Spacer(Modifier.height(4.dp))
            val totals = summaries?.values?.flatMap { it.entries }?.groupBy({ it.key }, { it.value })
            for (category in HOME_CATEGORIES) {
                val total = totals?.let { t ->
                    t[category].orEmpty().fold(Measure(0, 0)) { a, b -> Measure(a.fileCount + b.fileCount, a.bytes + b.bytes) }
                }
                CategoryRow(category, total?.let { countAndSize(it) }) { onCategory(category) }
            }
            // The rest of the bar. Android does not let file apps look inside it, so there is nothing to open.
            CategoryRow(
                FileCategory.OTHER,
                summaries?.let { s -> state.volumes.sumOf { v -> storageSegments(s[v.root].orEmpty(), v.usedBytes).toMap()[FileCategory.OTHER] ?: 0L } }
                    ?.let { LocalContext.current.bytes(it) },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ToolRow(R.drawable.ic_lock, R.string.vault_title, onVault)
            ToolRow(R.drawable.ic_content_copy, R.string.duplicates_title, onDuplicates)
            HomeRow(
                title = stringResource(R.string.trash_title),
                detail = if (state.trash.fileCount == 0) "" else LocalContext.current.bytes(state.trash.bytes),
                onClick = onTrash,
            ) { Glyph(R.drawable.ic_delete, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(
    text,
    Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
)

@Composable
private fun SocialRow(apps: List<InstalledSocialApp>, onOpen: (SocialApp) -> Unit) {
    if (apps.isEmpty()) {
        Text(
            stringResource(R.string.social_none),
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val context = LocalContext.current
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(apps, key = { it.app.id }) { installed ->
            Column(
                Modifier
                    .width(88.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f))
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpen(installed.app) }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val icon = remember(installed.packageName) { appIcon(context, installed.packageName) }
                if (icon != null) {
                    Image(icon, contentDescription = null, Modifier.size(52.dp))
                } else {
                    Glyph(R.drawable.ic_android, Modifier.size(52.dp), MaterialTheme.colorScheme.outline)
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

/** The app's own icon from the phone, so VaultX ships no other company's logo. */
private fun appIcon(context: Context, packageName: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(156, 156).asImageBitmap() }.getOrNull()

@Composable
private fun VolumeRow(volume: Volume, summary: Map<FileCategory, Measure>?, onClick: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(
                if (volume.isPhone) R.drawable.ic_hard_drive else R.drawable.ic_sd_card,
                Modifier.size(24.dp),
                MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(16.dp))
            val free = stringResource(R.string.storage_free, context.bytes(volume.freeBytes))
            Column(Modifier.weight(1f)) {
                Text(volume.label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.storage_used, context.bytes(volume.usedBytes), context.bytes(volume.totalBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isTextLarge()) Text(free, style = MaterialTheme.typography.bodyMedium)
            }
            if (!isTextLarge()) Text(free, style = MaterialTheme.typography.bodyMedium)
            Glyph(R.drawable.ic_chevron_right, Modifier.padding(start = 4.dp).size(20.dp), MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.height(10.dp))
        StorageBar(volume, summary)
    }
}

/** The coloured rows below the bar are its legend. */
@Composable
private fun StorageBar(volume: Volume, summary: Map<FileCategory, Measure>?) {
    if (volume.totalBytes <= 0) return
    val context = LocalContext.current
    val description = stringResource(R.string.storage_bar, volume.label, context.bytes(volume.usedBytes), context.bytes(volume.totalBytes))
    val segments = storageSegments(summary.orEmpty(), volume.usedBytes)
    val whole = maxOf(volume.totalBytes, segments.sumOf { it.second })
    Row(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((category, bytes) in segments) {
            val share = bytes.toFloat() / whole
            // Slivers under half a percent would be all gap and no colour.
            if (share >= 0.005f) Box(Modifier.weight(share).fillMaxHeight().background(category.color))
        }
        val free = 1f - segments.sumOf { it.second }.toFloat() / whole
        if (free > 0f) Spacer(Modifier.weight(free))
    }
}

@Composable
private fun CategoryRow(category: FileCategory, total: String?, onClick: (() -> Unit)? = null) = HomeRow(
    title = stringResource(category.label),
    detail = total ?: stringResource(R.string.counting),
    onClick = onClick,
) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(category.color).clearAndSetSemantics {})
    }
}

@Composable
private fun ToolRow(icon: Int, title: Int, onClick: () -> Unit) = HomeRow(stringResource(title), detail = "", onClick) {
    Glyph(icon, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HomeRow(title: String, detail: String, onClick: (() -> Unit)?, leading: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier.semantics(mergeDescendants = true) {} else Modifier.clickable(onClick = onClick))
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(16.dp))
        val info = @Composable {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val below = isTextLarge() && detail.isNotEmpty()
        Column(Modifier.weight(1f).padding(vertical = if (below) 8.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (below) info()
        }
        if (!below) info()
        // Keeps the space, so that the numbers line up.
        Glyph(
            R.drawable.ic_chevron_right,
            Modifier.padding(start = 4.dp).size(20.dp),
            if (onClick == null) Color.Transparent else MaterialTheme.colorScheme.outline,
        )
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
