package com.habit.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class HabitExtendedColors(
    val canvas: Color,
    val surfaceCard: Color,
    val subtlePill: Color,
    val accent: Color,
    val onAccent: Color,
    val sleepSlate: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val isDark: Boolean
)

private val LocalHabitColors = staticCompositionLocalOf {
    HabitExtendedColors(
        canvas = HabitPalette.LightCanvas,
        surfaceCard = HabitPalette.LightSurfaceCard,
        subtlePill = HabitPalette.LightSubtlePill,
        accent = HabitPalette.DefaultAccent,
        onAccent = contrastingForeground(HabitPalette.DefaultAccent),
        sleepSlate = HabitPalette.SleepSlate,
        textPrimary = HabitPalette.LightTextPrimary,
        textSecondary = HabitPalette.LightTextSecondary,
        divider = HabitPalette.LightDivider,
        isDark = false
    )
}

val HabitShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp)
)

object HabitTheme {
    val colors: HabitExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHabitColors.current
}

/**
 * Root theme for Habit supporting Light, Dark, and System theme modes plus dynamic
 * [accentColorHex] sourced from UserPreferences.
 */
@Composable
fun HabitTheme(
    themeMode: String = "SYSTEM",
    accentColorHex: String = HabitPalette.DEFAULT_ACCENT_HEX,
    content: @Composable () -> Unit
) {
    val useDarkTheme = when (themeMode.uppercase()) {
        "DARK" -> true
        "LIGHT" -> false
        else -> isSystemInDarkTheme()
    }

    val accent = parseHexColor(accentColorHex, HabitPalette.DefaultAccent)
    val onAccent = contrastingForeground(accent)

    val extendedColors = if (useDarkTheme) {
        HabitExtendedColors(
            canvas = HabitPalette.DarkCanvas,
            surfaceCard = HabitPalette.DarkSurfaceCard,
            subtlePill = HabitPalette.DarkSubtlePill,
            accent = accent,
            onAccent = onAccent,
            sleepSlate = HabitPalette.SleepSlate,
            textPrimary = HabitPalette.DarkTextPrimary,
            textSecondary = HabitPalette.DarkTextSecondary,
            divider = HabitPalette.DarkDivider,
            isDark = true
        )
    } else {
        HabitExtendedColors(
            canvas = HabitPalette.LightCanvas,
            surfaceCard = HabitPalette.LightSurfaceCard,
            subtlePill = HabitPalette.LightSubtlePill,
            accent = accent,
            onAccent = onAccent,
            sleepSlate = HabitPalette.SleepSlate,
            textPrimary = HabitPalette.LightTextPrimary,
            textSecondary = HabitPalette.LightTextSecondary,
            divider = HabitPalette.LightDivider,
            isDark = false
        )
    }

    val materialColorScheme = if (useDarkTheme) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = accent.copy(alpha = 0.22f),
            onPrimaryContainer = HabitPalette.DarkTextPrimary,
            secondary = HabitPalette.SleepSlate,
            onSecondary = Color.White,
            secondaryContainer = HabitPalette.DarkSubtlePill,
            onSecondaryContainer = HabitPalette.DarkTextPrimary,
            background = HabitPalette.DarkCanvas,
            onBackground = HabitPalette.DarkTextPrimary,
            surface = HabitPalette.DarkSurfaceCard,
            onSurface = HabitPalette.DarkTextPrimary,
            surfaceVariant = HabitPalette.DarkSubtlePill,
            onSurfaceVariant = HabitPalette.DarkTextSecondary,
            surfaceContainerLow = HabitPalette.DarkSurfaceCard,
            surfaceContainer = HabitPalette.DarkSurfaceCard,
            surfaceContainerHigh = HabitPalette.DarkSubtlePill,
            outline = HabitPalette.DarkDivider,
            outlineVariant = HabitPalette.DarkDivider
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = accent.copy(alpha = 0.22f),
            onPrimaryContainer = HabitPalette.LightTextPrimary,
            secondary = HabitPalette.SleepSlate,
            onSecondary = Color.White,
            secondaryContainer = HabitPalette.LightSubtlePill,
            onSecondaryContainer = HabitPalette.LightTextPrimary,
            background = HabitPalette.LightCanvas,
            onBackground = HabitPalette.LightTextPrimary,
            surface = HabitPalette.LightSurfaceCard,
            onSurface = HabitPalette.LightTextPrimary,
            surfaceVariant = HabitPalette.LightSubtlePill,
            onSurfaceVariant = HabitPalette.LightTextSecondary,
            surfaceContainerLow = HabitPalette.LightSurfaceCard,
            surfaceContainer = HabitPalette.LightSurfaceCard,
            surfaceContainerHigh = HabitPalette.LightSubtlePill,
            outline = HabitPalette.LightDivider,
            outlineVariant = HabitPalette.LightDivider
        )
    }

    CompositionLocalProvider(LocalHabitColors provides extendedColors) {
        MaterialTheme(
            colorScheme = materialColorScheme,
            typography = HabitTypography,
            shapes = HabitShapes,
            content = content
        )
    }
}
