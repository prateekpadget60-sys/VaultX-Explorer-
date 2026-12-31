@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.vaultx.explorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

/** Trades the normal top bar for the selection bar and back. */
@Composable
fun SwappingBar(selecting: Boolean, selectionBar: @Composable () -> Unit, bar: @Composable () -> Unit) {
    AnimatedContent(
        selecting,
        transitionSpec = { fadeIn(tween(Motion.QUICK)) togetherWith fadeOut(tween(Motion.QUICK)) },
        label = "top bar",
    ) { shown -> Box(Modifier.ignoreTouches(shown != selecting)) { if (shown) selectionBar() else bar() } }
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
    val shape = MaterialTheme.shapes.large.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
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
            .clip(MaterialTheme.shapes.medium)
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
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    progress: DialProgress? = null,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 56.dp).appear(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DialBadge(icon, progress = progress)
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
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
        // Longer than a screen takes to slide in, because the content waits for that.
        delay(Motion.SCREEN + 200L)
        visible = true
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (visible) CircularProgressIndicator() }
}

/** Where a row sits in its group. The outer corners of a group are round, the ones between rows nearly square. */
data class Place(val first: Boolean, val last: Boolean) {
    constructor(index: Int, count: Int) : this(index == 0, index == count - 1)
}

/** The rounded background of a row. A selected row stands out of its group with round corners all around. */
@Composable
fun rowShape(place: Place, selected: Boolean = false): Shape {
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Dp>()
    val top by animateDpAsState(if (place.first || selected) 20.dp else 4.dp, spec, label = "top corners")
    val bottom by animateDpAsState(if (place.last || selected) 20.dp else 4.dp, spec, label = "bottom corners")
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
fun rowColor(selected: Boolean): Color = animateColorAsState(
    if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    MaterialTheme.motionScheme.fastEffectsSpec(),
    label = "row",
).value

/** The space around the rows of a list. */
val ListPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp)
val RowGap = Arrangement.spacedBy(2.dp)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(horizontal = 20.dp, vertical = 10.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
)

/** One number that matters on this screen, and what it means. */
@Composable
fun SummaryCard(value: String, label: String, modifier: Modifier = Modifier, note: String? = null, chart: (@Composable () -> Unit)? = null) {
    Surface(modifier.fillMaxWidth().padding(bottom = 10.dp), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(value, style = MaterialTheme.typography.headlineMedium)
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (chart != null) {
                Spacer(Modifier.height(14.dp))
                chart()
            }
            if (note != null) {
                Spacer(Modifier.height(10.dp))
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The tick on a selected file. Its ring has the colour of the row, so it stands out from any picture. */
@Composable
private fun SelectedBadge(selected: Boolean, ring: Color, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        selected,
        modifier,
        enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = scaleOut(MaterialTheme.motionScheme.fastEffectsSpec()) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
    ) {
        Box(
            Modifier.size(24.dp).background(ring, CircleShape).padding(2.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Glyph(R.drawable.ic_check, Modifier.size(14.dp), MaterialTheme.colorScheme.onPrimary) }
    }
}

/** A picture of the file where there is one, otherwise the icon of its kind. */
@Composable
fun FileThumb(item: FileItem, modifier: Modifier = Modifier) {
    Box(modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        when {
            item.isDirectory -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_folder, Modifier.size(24.dp), MaterialTheme.colorScheme.onPrimaryContainer)
            }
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
    place: Place,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
    subtitleLines: Int = if (isTextLarge()) 2 else 1,
    marks: List<IntRange> = emptyList(),
    leading: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val color = rowColor(selected)
    Row(
        modifier
            .fillMaxWidth()
            .clip(rowShape(place, selected))
            .background(color)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .semantics { this.selected = selected }
            .heightIn(min = 68.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            leading()
            SelectedBadge(selected, color, Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(marked(title, marks), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = subtitleLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

/** [text] with the parts that were searched for in the accent colour. */
@Composable
private fun marked(text: String, marks: List<IntRange>): AnnotatedString {
    val style = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    return buildAnnotatedString {
        append(text)
        marks.forEach { addStyle(style, it.first, it.last + 1) }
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
    header: (@Composable () -> Unit)? = null,
    subtitle: @Composable (FileItem) -> String = { it.subtitle() },
) {
    val click = { item: FileItem -> if (selection.active) selection.toggle(item.file.path) else onOpen(item) }
    if (grid) {
        LazyVerticalGrid(
            GridCells.Adaptive(108.dp),
            modifier.fillMaxSize().appear(),
            contentPadding = ListPadding,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (header != null) item(HEADER, span = { GridItemSpan(maxLineSpan) }) { header() }
            items(items, key = { it.file.path }) { item ->
                FileTile(item, item.file.path in selection, { click(item) }, { selection.toggle(item.file.path) }, Modifier.animateItem())
            }
        }
    } else {
        LazyColumn(modifier.fillMaxSize().appear(), contentPadding = ListPadding, verticalArrangement = RowGap) {
            if (header != null) item(HEADER) { header() }
            itemsIndexed(items, key = { _, it -> it.file.path }) { index, item ->
                ItemRow(
                    title = item.name,
                    subtitle = subtitle(item),
                    selected = item.file.path in selection,
                    place = Place(index, items.size),
                    onClick = { click(item) },
                    onLongClick = { selection.toggle(item.file.path) },
                    modifier = Modifier.animateItem(),
                ) { FileThumb(item, Modifier.size(48.dp)) }
            }
        }
    }
}

/** A path always starts with a slash, so no file has this key. */
private const val HEADER = "header"

@Composable
private fun FileTile(item: FileItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    val inset by animateDpAsState(if (selected) 10.dp else 0.dp, MaterialTheme.motionScheme.fastEffectsSpec(), label = "inset")
    Box(
        modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .background(rowColor(selected))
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
        FileThumb(item, Modifier.fillMaxSize().padding(inset))
        if (item.category == FileCategory.VIDEO) {
            Surface(Modifier.align(Alignment.BottomStart).padding(6.dp), CircleShape, Color(0xB3000000), Color.White) {
                Glyph(R.drawable.ic_movie, Modifier.padding(4.dp).size(14.dp))
            }
        }
        SelectedBadge(selected, rowColor(selected), Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
}
