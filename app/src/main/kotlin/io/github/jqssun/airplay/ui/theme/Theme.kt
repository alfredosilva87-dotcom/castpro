package io.github.jqssun.airplay.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

private fun contrast(a: Color, b: Color): Float {
    val x = a.luminance(); val y = b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

// accent for text on the page background, unless it could not be read there
fun Palette.accentText(min: Float = 4.5f): Color = if (contrast(accent, bg) >= min) accent else text

val LocalPalette = staticCompositionLocalOf { PALETTES.first() }

@Composable
fun AirPlayTheme(paletteId: String, content: @Composable () -> Unit) {
    val p = PALETTES.firstOrNull { it.id == paletteId } ?: PALETTES.first()
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.accent, onPrimary = p.onAccent,
        primaryContainer = p.accent, onPrimaryContainer = p.onAccent,
        secondary = p.accent, onSecondary = p.onAccent,
        secondaryContainer = p.accent, onSecondaryContainer = p.onAccent,
        tertiary = p.accent, onTertiary = p.onAccent,
        background = p.bg, onBackground = p.text,
        surface = p.bg, onSurface = p.text,
        surfaceVariant = p.surface2, onSurfaceVariant = p.muted,
        surfaceContainerLowest = p.bg, surfaceContainerLow = p.surface,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surface2, surfaceContainerHighest = p.surface2,
        outline = p.muted, outlineVariant = p.muted.copy(alpha = 0.3f),
        error = p.danger,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
