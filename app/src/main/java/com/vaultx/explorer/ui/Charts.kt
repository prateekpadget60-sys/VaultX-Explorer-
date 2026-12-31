package com.vaultx.explorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.HOME_CATEGORIES
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.TRASH_DAYS
import com.vaultx.explorer.core.storageSegments
import com.vaultx.explorer.data.Volume
import java.text.NumberFormat
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val ChartParts = HOME_CATEGORIES + FileCategory.OTHER

/** Slivers under half a percent would be all gap and no colour. */
private const val SMALLEST_SHARE = 0.005f

/**
 * Fills up from nothing the first time it is shown, and moves to new values after that.
 * Read the value only while drawing. Reading it any earlier rebuilds the chart's whole card for every frame.
 */
@Composable
private fun chartValue(target: Float): State<Float> {
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(if (shown) target else 0f, tween(Motion.CHART, easing = Motion.Arrive), label = "chart")
}

/** Each part's share of the whole volume, in a fixed order. What is not counted yet is part of OTHER. */
@Composable
private fun volumeShares(volume: Volume, summary: Map<FileCategory, Measure>?): List<Pair<FileCategory, State<Float>>> {
    val segments = storageSegments(summary.orEmpty(), volume.usedBytes).toMap()
    val whole = maxOf(volume.totalBytes, segments.values.sum()).toFloat()
    return ChartParts.map { it to chartValue((segments[it] ?: 0L) / whole) }
}

/** The dial of a vault door: one tick for every 2 percent, a longer one for every 10. */
private fun DrawScope.ticks(color: Color, longColor: Color) {
    val outer = size.minDimension / 2
    repeat(50) { i ->
        val long = i % 5 == 0
        val angle = 2 * PI.toFloat() * i / 50
        val direction = Offset(sin(angle), -cos(angle))
        drawLine(
            if (long) longColor else color,
            center + direction * (outer - (if (long) 5.dp else 3.dp).toPx()),
            center + direction * outer,
            1.5.dp.toPx(),
            StrokeCap.Round,
        )
    }
}

private fun DrawScope.ring(color: Color, start: Float, sweep: Float, thickness: Float, inset: Float, cap: StrokeCap = StrokeCap.Butt) {
    val edge = inset + thickness / 2
    drawArc(
        color, start - 90f, sweep, useCenter = false,
        topLeft = Offset(edge, edge), size = Size(size.width - edge * 2, size.height - edge * 2), style = Stroke(thickness, cap = cap),
    )
}

/** How full a volume is, and with what. The legend is next to it on its card. */
@Composable
fun StorageDial(volume: Volume, summary: Map<FileCategory, Measure>?, modifier: Modifier = Modifier) {
    val hero = LocalHero.current
    val shares = volumeShares(volume, summary)
    val colors = shares.map { it.first.dialColor }
    val percent = remember { NumberFormat.getPercentInstance() }
    val description = stringResource(R.string.storage_dial, percent.format(volume.usedBytes.toDouble() / volume.totalBytes))
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
    Box(modifier.size(136.dp * scale).clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            ticks(hero.track, hero.muted)
            val thickness = 14.dp.toPx()
            val inset = 10.dp.toPx()
            ring(hero.track, 0f, 360f, thickness, inset)
            val radius = size.minDimension / 2 - inset - thickness / 2
            val gap = Math.toDegrees(2.0 * asin(1.dp.toPx() / radius)).toFloat()
            var start = 0f
            shares.forEachIndexed { i, (_, value) ->
                val share = value.value
                val sweep = share * 360f
                if (share >= SMALLEST_SHARE) ring(colors[i], start + gap / 2, (sweep - gap).coerceAtLeast(0.5f), thickness, inset)
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Sized with the dial instead of the text setting, so that it always fits inside.
            val size = with(LocalDensity.current) { (28.dp * scale).toSp() }
            val small = with(LocalDensity.current) { (12.dp * scale).toSp() }
            DialNumber({ percent.format(shares.sumOf { it.second.value.toDouble() }) }, size, hero.content, Modifier.size(84.dp * scale, 30.dp * scale))
            Text(
                stringResource(R.string.storage_dial_used),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = small, lineHeight = small * 1.3f),
                color = hero.muted,
            )
        }
    }
}

/** On its own and in a [modifier] of fixed size, so that counting up touches this text and nothing around it. */
@Composable
private fun DialNumber(text: () -> String, size: TextUnit, color: Color, modifier: Modifier) {
    val shown by remember { derivedStateOf(text) }
    Text(
        shown,
        modifier,
        color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        style = MaterialTheme.typography.headlineMedium.copy(fontSize = size, lineHeight = size),
    )
}

/** The same as the dial in one line, for memory cards and USB drives. */
@Composable
fun StorageBar(volume: Volume, summary: Map<FileCategory, Measure>?) {
    val context = LocalContext.current
    val description = stringResource(R.string.storage_bar, volume.label, context.bytes(volume.usedBytes), context.bytes(volume.totalBytes))
    PartsBar(volumeShares(volume, summary), Modifier.semantics { contentDescription = description })
}

@Composable
private fun PartsBar(shares: List<Pair<FileCategory, State<Float>>>, modifier: Modifier = Modifier) {
    val colors = shares.map { it.first.color }
    Canvas(modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        val gap = 2.dp.toPx()
        var start = 0f
        shares.forEachIndexed { i, (_, value) ->
            val width = value.value * size.width
            if (value.value >= SMALLEST_SHARE) {
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
                // Half the gap on either side, but none at the ends of the bar.
                val from = if (left <= 0.5f) 0f else left + gap / 2
                val to = if (left + width >= size.width - 0.5f) size.width else left + width - gap / 2
                drawRect(colors[i], Offset(from, 0f), Size((to - from).coerceAtLeast(1f), size.height))
            }
            start += width
        }
    }
}

/** What an app's files take up, by kind. The names and sizes below the bar are its legend. */
@Composable
fun TypeBreakdown(summary: Map<FileCategory, Measure>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val known = HOME_CATEGORIES.map { it to (summary[it]?.bytes ?: 0L) }
    val parts = known + (FileCategory.OTHER to summary.values.sumOf { it.bytes } - known.sumOf { it.second })
    val whole = parts.sumOf { it.second }.coerceAtLeast(1).toFloat()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PartsBar(parts.map { it.first to chartValue(it.second / whole) }, Modifier.clearAndSetSemantics {})
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((category, bytes) in parts) if (bytes > 0) {
                Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Dot(category.color)
                    Text(stringResource(if (category == FileCategory.OTHER) R.string.category_other else category.label), style = MaterialTheme.typography.bodySmall)
                    Text(context.bytes(bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun Dot(color: Color, size: Dp = 10.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

/** How much of its time in the trash bin a file has left. The row says the number of days in words. */
@Composable
fun DaysRing(daysLeft: Int) {
    val color = if (daysLeft <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(Modifier.size(22.dp)) {
        ring(track, 0f, 360f, 3.dp.toPx(), 0f)
        ring(color, 0f, 360f * min(daysLeft, TRASH_DAYS) / TRASH_DAYS, 3.dp.toPx(), 0f, StrokeCap.Round)
    }
}

/** What [DialBadge] is waiting for. */
sealed interface DialProgress {
    data object Unknown : DialProgress
    data class Part(val done: Float) : DialProgress
}

/** The vault dial around an icon, for screens with nothing else to show. It turns while working, or fills up. */
@Composable
fun DialBadge(@DrawableRes icon: Int, modifier: Modifier = Modifier, progress: DialProgress? = null) {
    val colors = MaterialTheme.colorScheme
    val turn = when (progress) {
        DialProgress.Unknown -> rememberInfiniteTransition(label = "dial")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(8_000, easing = LinearEasing), RepeatMode.Restart), label = "turn")
        else -> null
    }
    val done by animateFloatAsState((progress as? DialProgress.Part)?.done ?: 0f, tween(Motion.STANDARD), label = "progress")
    val meaning = when (progress) {
        null -> Modifier
        DialProgress.Unknown -> Modifier.progressSemantics()
        is DialProgress.Part -> Modifier.progressSemantics(progress.done)
    }
    Box(modifier.size(112.dp).then(meaning), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            rotate(turn?.value ?: 0f) { ticks(colors.outlineVariant, colors.primary) }
            if (done > 0f) ring(colors.primary, 0f, 360f * done, 4.dp.toPx(), 9.dp.toPx(), StrokeCap.Round)
        }
        Box(Modifier.size(76.dp).clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
            Glyph(icon, Modifier.size(32.dp), colors.onPrimaryContainer)
        }
    }
}
