package com.vaultx.explorer.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory

// The design system is described in DESIGN.md. Screens use the roles below, never these raw colours.

/** Raw colours, named by hue and darkness. */
private object Palette {
    val Green950 = Color(0xFF06382C)
    val Green900 = Color(0xFF10372E)
    val Green800 = Color(0xFF143229)
    val Green700 = Color(0xFF1D4A3D)
    val Green600 = Color(0xFF0F6B55)
    val Green500 = Color(0xFF2A5649)
    val Mint300 = Color(0xFF6FDCB9)
    val Mint200 = Color(0xFF7FE3C3)
    val Mint100 = Color(0xFFC9EBDF)

    val Grey0 = Color.White
    val Grey25 = Color(0xFFF9FBFA)
    val Grey50 = Color(0xFFF1F5F3)
    val Grey100 = Color(0xFFE6EDEA)
    val Grey150 = Color(0xFFEDF2EF)
    val Grey200 = Color(0xFFD9E2DE)
    val Grey500 = Color(0xFF74817C)
    val Grey600 = Color(0xFF53605B)
    val Grey900 = Color(0xFF13201C)

    val Night0 = Color(0xFF0A100E)
    val Night50 = Color(0xFF0E1513)
    val Night100 = Color(0xFF18211E)
    val Night150 = Color(0xFF1E2825)
    val Night200 = Color(0xFF25302C)
    val Night300 = Color(0xFF303D38)
    val Night500 = Color(0xFF84938D)
    val Night700 = Color(0xFFA9B7B1)
    val Night900 = Color(0xFFE8EFEC)
}

private val Light = with(Palette) {
    lightColorScheme(
        primary = Green600, onPrimary = Grey0,
        primaryContainer = Mint100, onPrimaryContainer = Green950,
        secondary = Green600, onSecondary = Grey0,
        secondaryContainer = Mint100, onSecondaryContainer = Green950,
        tertiary = Green600, onTertiary = Grey0,
        background = Grey50, onBackground = Grey900,
        surface = Grey50, onSurface = Grey900,
        surfaceVariant = Grey150, onSurfaceVariant = Grey600,
        surfaceTint = Green600,
        surfaceContainerLowest = Grey0, surfaceContainerLow = Grey0,
        surfaceContainer = Grey100, surfaceContainerHigh = Grey25,
        surfaceContainerHighest = Grey200,
        outline = Grey500, outlineVariant = Grey200,
        inverseSurface = Green900, inverseOnSurface = Grey50, inversePrimary = Mint200,
        error = Color(0xFFB3261E), onError = Grey0,
    )
}

private val Dark = with(Palette) {
    darkColorScheme(
        primary = Mint300, onPrimary = Green950,
        primaryContainer = Green700, onPrimaryContainer = Mint100,
        secondary = Mint300, onSecondary = Green950,
        secondaryContainer = Green700, onSecondaryContainer = Mint100,
        tertiary = Mint300, onTertiary = Green950,
        background = Night50, onBackground = Night900,
        surface = Night50, onSurface = Night900,
        surfaceVariant = Night200, onSurfaceVariant = Night700,
        surfaceTint = Mint300,
        surfaceContainerLowest = Night0, surfaceContainerLow = Night100,
        surfaceContainer = Night150, surfaceContainerHigh = Night200,
        surfaceContainerHighest = Night300,
        outline = Night500, outlineVariant = Night300,
        inverseSurface = Night900, inverseOnSurface = Green900, inversePrimary = Green600,
        error = Color(0xFFFFB4AB), onError = Color(0xFF601410),
    )
}

/** The deep green card around the storage dial. It is dark in both modes, so it needs its own text and chart colours. */
@Immutable
data class HeroColors(val container: Color, val content: Color, val muted: Color, val accent: Color, val track: Color, val rest: Color)

private val LightHero = HeroColors(Palette.Green900, Palette.Grey50, Color(0xFFB5D3C8), Palette.Mint200, Palette.Green500, Color(0xFF849C93))
private val DarkHero = LightHero.copy(container = Palette.Green800)

val LocalHero = staticCompositionLocalOf { LightHero }

private val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
)

private val Type = Typography().run {
    fun TextStyle.figtree(weight: FontWeight = FontWeight.Normal, spacing: Double = 0.0) =
        copy(fontFamily = Figtree, fontWeight = weight, letterSpacing = spacing.sp)
    Typography(
        displayLarge = displayLarge.figtree(FontWeight.Bold, -1.0),
        displayMedium = displayMedium.figtree(FontWeight.Bold, -0.8),
        displaySmall = displaySmall.figtree(FontWeight.Bold, -0.6),
        headlineLarge = headlineLarge.figtree(FontWeight.Bold, -0.5),
        headlineMedium = headlineMedium.figtree(FontWeight.Bold, -0.4),
        headlineSmall = headlineSmall.figtree(FontWeight.Bold, -0.3),
        titleLarge = titleLarge.figtree(FontWeight.SemiBold, -0.2),
        titleMedium = titleMedium.figtree(FontWeight.SemiBold),
        titleSmall = titleSmall.figtree(FontWeight.SemiBold),
        bodyLarge = bodyLarge.figtree(FontWeight.Medium),
        bodyMedium = bodyMedium.figtree(),
        bodySmall = bodySmall.figtree(spacing = 0.1),
        labelLarge = labelLarge.figtree(FontWeight.SemiBold),
        labelMedium = labelMedium.figtree(FontWeight.Medium, 0.1),
        labelSmall = labelSmall.figtree(FontWeight.Medium, 0.2),
    )
}

/** Small for thumbnails, large for cards, extra large for the storage card and dialogs. */
private val Rounding = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun VaultXTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(if (dark) Dark else Light, MotionScheme.expressive(), Rounding, Type) {
        CompositionLocalProvider(LocalHero provides if (dark) DarkHero else LightHero, content = content)
    }
}

/**
 * The category colours of the storage dial and of the Home tiles that are its legend. The same in both modes,
 * because the dial's card is always dark. Checked against that card for contrast and for colour-blind readers.
 */
val FileCategory.dialColor: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        FileCategory.PHOTO -> Color(0xFF338CED)
        FileCategory.VIDEO -> Color(0xFFE76624)
        FileCategory.AUDIO -> Color(0xFF00A888)
        FileCategory.DOCUMENT -> Color(0xFFD28E05)
        else -> LocalHero.current.rest
    }

/** Icons on top of [dialColor]. At least 4.9:1 on each of them. */
val OnDialColor = Color(0xFF0B1F19)

/** One colour per kind of file, for bars on a normal card and their legends. Checked for colour-blind readers. */
val FileCategory.color: Color
    @Composable @ReadOnlyComposable
    get() {
        val dark = isSystemInDarkTheme()
        return when (this) {
            FileCategory.PHOTO -> if (dark) Color(0xFF338CED) else Color(0xFF257DE0)
            FileCategory.VIDEO -> if (dark) Color(0xFFE76624) else Color(0xFFF47230)
            FileCategory.AUDIO -> if (dark) Color(0xFF00A888) else Color(0xFF00B894)
            FileCategory.DOCUMENT -> if (dark) Color(0xFFD28E05) else Color(0xFFF2A600)
            else -> MaterialTheme.colorScheme.outline
        }
    }

/**
 * The same hues for the icons in lists, darker in light mode so they stand out from their grey tile (3:1 or more).
 * Not for the bar: these shades are too alike for colour-blind readers, who can tell icons apart by shape.
 */
val FileCategory.iconColor: Color
    @Composable @ReadOnlyComposable
    get() = if (isSystemInDarkTheme()) color else when (this) {
        FileCategory.VIDEO -> Color(0xFFCF3F0A)
        FileCategory.AUDIO -> Color(0xFF00876E)
        FileCategory.DOCUMENT -> Color(0xFFA06E00)
        else -> color
    }
