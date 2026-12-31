@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.vaultx.explorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import kotlinx.coroutines.delay

/** The selected items of one screen, by key, so that they survive a reload. */
class Selection(private val keys: Set<String>, private val started: Boolean, private val set: (Set<String>, Boolean) -> Unit) {
    /** Also true after [start], before anything is picked. */
    val active: Boolean get() = started || keys.isNotEmpty()
    fun start() = set(emptySet(), true)
    operator fun contains(key: String) = key in keys
    fun toggle(key: String) = set(if (key in keys) keys - key else keys + key, false)
    fun replace(all: Collection<String>) = set(all.toSet(), false)
    fun clear() = set(emptySet(), false)
}

/** Only keys that are still on screen count, so files that were moved away do not stay selected. */
@Composable
fun rememberSelection(available: Collection<String>): Selection {
    var keys by rememberSaveable { mutableStateOf(listOf<String>()) }
    var started by rememberSaveable { mutableStateOf(false) }
    val present = remember(keys, available) { if (keys.isEmpty()) emptySet() else available.toSet().intersect(keys.toSet()) }
    return Selection(present, started) { chosen, start ->
        keys = chosen.toList()
        started = start
    }
}

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Icon(painterResource(id), contentDescription = null, modifier = modifier, tint = tint)
}

@Composable
fun GlyphButton(@DrawableRes id: Int, label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(painterResource(id), stringResource(label)) }
}

@Composable
fun ScreenBar(title: @Composable () -> Unit, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = title,
        navigationIcon = { if (onBack != null) GlyphButton(R.drawable.ic_arrow_back, R.string.back, onClick = onBack) },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
    )
}

/** From here on, two texts side by side leave too little room for either. */
@Composable
fun isTextLarge() = LocalDensity.current.fontScale >= 1.3f

/** Large text shrinks before it is cut off, because the buttons next to it leave little room. */
@Composable
fun BarTitle(text: String) = Text(
    text,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    autoSize = if (isTextLarge()) TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = LocalTextStyle.current.fontSize) else null,
)

@Composable
fun SelectionBar(count: Int, onClear: () -> Unit, selectLabel: Int = R.string.select_all, onSelectAll: () -> Unit) {
    TopAppBar(
        title = { BarTitle(if (count == 0) stringResource(R.string.select_items) else pluralStringResource(R.plurals.selected, count, count)) },
        navigationIcon = { GlyphButton(R.drawable.ic_close, R.string.end_selection, onClick = onClear) },
        actions = { GlyphButton(R.drawable.ic_select_all, selectLabel, onClick = onSelectAll) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    )
}

@Composable
fun BottomPanel(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(Modifier.navigationBarsPadding().fillMaxWidth()) { content() }
    }
}

/** [count] actions side by side. They share the width, and scroll sideways if large text needs more than that. */
@Composable
fun PanelActions(count: Int, actions: @Composable (Modifier) -> Unit) = BottomPanel {
    BoxWithConstraints(Modifier.padding(horizontal = 8.dp)) {
        val each = Modifier.widthIn(min = maxWidth / count)
        Row(Modifier.horizontalScroll(rememberScrollState())) { actions(each) }
    }
}

@Composable
fun PanelAction(@DrawableRes icon: Int, label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Glyph(icon)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** The three dots at the end of a top bar. [items] gets a way to add an entry. */
@Composable
fun MoreMenu(items: @Composable (@Composable (label: Int, onClick: () -> Unit) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    GlyphButton(R.drawable.ic_more_vert, R.string.more) { open = true }
    DropdownMenu(open, { open = false }) {
        items { label, onClick ->
            DropdownMenuItem({ Text(stringResource(label)) }, onClick = {
                open = false
                onClick()
            })
        }
    }
}

/** Where messages show. Every screen passes this to its Scaffold, which keeps them clear of its bottom bar. */
val LocalSnackbars = staticCompositionLocalOf { SnackbarHostState() }

@Composable
fun Snackbars() = SnackbarHost(LocalSnackbars.current)

@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier, body: String? = null, action: @Composable () -> Unit = {}) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(icon, Modifier.size(40.dp), MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        action()
    }
}

/** Appears only if loading takes long enough to notice. */
@Composable
fun BusyState(modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        visible = true
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (visible) CircularProgressIndicator() }
}

/** A picture of the file where there is one, otherwise the icon of its kind. */
@Composable
fun FileThumb(item: FileItem, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        when {
            item.isDirectory -> Glyph(R.drawable.ic_folder, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
            else -> {
                Glyph(item.category.icon, Modifier.size(24.dp), item.category.iconColor)
                if (item.category == FileCategory.PHOTO || item.category == FileCategory.VIDEO) {
                    AsyncImage(item.file, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

@Composable
fun ItemRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .semantics { this.selected = selected }
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) Glyph(R.drawable.ic_check_circle, Modifier.padding(start = 12.dp), MaterialTheme.colorScheme.primary)
    }
}

/** Files as a list, or as a picture grid. Tap opens, long press starts selecting. */
@Composable
fun FileCollection(
    items: List<FileItem>,
    grid: Boolean,
    selection: Selection,
    onOpen: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: @Composable (FileItem) -> String = { it.subtitle() },
) {
    val click = { item: FileItem -> if (selection.active) selection.toggle(item.file.path) else onOpen(item) }
    if (grid) {
        LazyVerticalGrid(
            GridCells.Adaptive(108.dp),
            modifier.fillMaxSize(),
            contentPadding = PaddingValues(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(items, key = { it.file.path }) { item -> FileTile(item, item.file.path in selection, { click(item) }) { selection.toggle(item.file.path) } }
        }
    } else {
        LazyColumn(modifier.fillMaxSize()) {
            items(items, key = { it.file.path }) { item ->
                ItemRow(
                    title = item.name,
                    subtitle = subtitle(item),
                    selected = item.file.path in selection,
                    onClick = { click(item) },
                    onLongClick = { selection.toggle(item.file.path) },
                ) { FileThumb(item, Modifier.size(44.dp)) }
            }
        }
    }
}

@Composable
private fun FileTile(item: FileItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier
            .aspectRatio(1f)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .semantics {
                contentDescription = item.name
                this.selected = selected
            },
    ) {
        FileThumb(item, Modifier.fillMaxSize().padding(if (selected) 10.dp else 0.dp))
        if (item.category == FileCategory.VIDEO) {
            Surface(Modifier.align(Alignment.BottomStart).padding(6.dp), CircleShape, Color(0xB3000000), Color.White) {
                Glyph(R.drawable.ic_movie, Modifier.padding(4.dp).size(14.dp))
            }
        }
        if (selected) {
            Surface(Modifier.align(Alignment.TopEnd).padding(4.dp), CircleShape, MaterialTheme.colorScheme.surface) {
                Glyph(R.drawable.ic_check_circle, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
            }
        }
    }
}
