package com.vaultx.explorer.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.vaultx.explorer.core.FileCategory

private val Light = lightColorScheme(
    primary = Color(0xFF1E5247), onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E8E2), onPrimaryContainer = Color(0xFF0C2B24),
    secondary = Color(0xFF1E5247), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5E8E2), onSecondaryContainer = Color(0xFF0C2B24),
    tertiary = Color(0xFF1E5247), onTertiary = Color.White,
    background = Color.White, onBackground = Color(0xFF191919),
    surface = Color.White, onSurface = Color(0xFF191919),
    surfaceVariant = Color(0xFFEDF0EE), onSurfaceVariant = Color(0xFF5C625F),
    surfaceTint = Color(0xFF1E5247),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8F7),
    surfaceContainer = Color(0xFFF1F4F2), surfaceContainerHigh = Color(0xFFF1F4F2),
    surfaceContainerHighest = Color(0xFFE6EAE8),
    outline = Color(0xFF7B827F), outlineVariant = Color(0xFFDDE2DF),
    inverseSurface = Color(0xFF26302D), inverseOnSurface = Color(0xFFF1F4F2), inversePrimary = Color(0xFF8FD0BF),
    error = Color(0xFFB3261E), onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD0BF), onPrimary = Color(0xFF0C2B24),
    primaryContainer = Color(0xFF274F46), onPrimaryContainer = Color(0xFFD5E8E2),
    secondary = Color(0xFF8FD0BF), onSecondary = Color(0xFF0C2B24),
    secondaryContainer = Color(0xFF274F46), onSecondaryContainer = Color(0xFFD5E8E2),
    tertiary = Color(0xFF8FD0BF), onTertiary = Color(0xFF0C2B24),
    background = Color(0xFF191919), onBackground = Color(0xFFEFEFEF),
    surface = Color(0xFF191919), onSurface = Color(0xFFEFEFEF),
    surfaceVariant = Color(0xFF2B2E2D), onSurfaceVariant = Color(0xFFAEB5B2),
    surfaceTint = Color(0xFF8FD0BF),
    surfaceContainerLowest = Color(0xFF121212), surfaceContainerLow = Color(0xFF1F2120),
    surfaceContainer = Color(0xFF242726), surfaceContainerHigh = Color(0xFF2A2D2C),
    surfaceContainerHighest = Color(0xFF353938),
    outline = Color(0xFF8A918E), outlineVariant = Color(0xFF3B403E),
    inverseSurface = Color(0xFFE6EAE8), inverseOnSurface = Color(0xFF26302D), inversePrimary = Color(0xFF1E5247),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410),
)

@Composable
fun VaultXTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/** One colour per kind of file, for the storage bar and its legend. Checked for colour-blind readers. */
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
        FileCategory.AUDIO -> Color(0xFF00957A)
        FileCategory.DOCUMENT -> Color(0xFFB07A00)
        else -> color
    }
