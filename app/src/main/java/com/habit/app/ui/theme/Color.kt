package com.habit.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Named built-in task color option from SPEC.md.
 */
data class HabitTaskColor(
    val name: String,
    val hex: String,
    val color: Color
)

object HabitPalette {
    // Light Mode Surface & Canvas Tokens
    val LightCanvas = Color(0xFFF4F4F6)
    val LightSurfaceCard = Color(0xFFFFFFFF)
    val LightSubtlePill = Color(0xFFEAEAEF)
    val LightTextPrimary = Color(0xFF15161A)
    val LightTextSecondary = Color(0xFF5F636E)
    val LightDivider = Color(0xFFE0E1E7)

    // Dark Mode Surface & Canvas Tokens
    val DarkCanvas = Color(0xFF111214)
    val DarkSurfaceCard = Color(0xFF1C1D21)
    val DarkSubtlePill = Color(0xFF2A2C32)
    val DarkTextPrimary = Color(0xFFF4F4F6)
    val DarkTextSecondary = Color(0xFFA0A4B0)
    val DarkDivider = Color(0xFF2F323A)

    // Semantic Defaults
    const val DEFAULT_ACCENT_HEX = "#F29F97"
    const val SLEEP_SLATE_HEX = "#6685A4"

    val DefaultAccent = Color(0xFFF29F97)
    val SleepSlate = Color(0xFF6685A4)

    // 9 Built-in Task Colors (SPEC.md Section 2)
    val BuiltInTaskColors: List<HabitTaskColor> = listOf(
        HabitTaskColor(name = "Coral", hex = "#F29F97", color = Color(0xFFF29F97)),
        HabitTaskColor(name = "Peach", hex = "#F6A477", color = Color(0xFFF6A477)),
        HabitTaskColor(name = "Mustard", hex = "#E5AE0D", color = Color(0xFFE5AE0D)),
        HabitTaskColor(name = "Sage", hex = "#82B965", color = Color(0xFF82B965)),
        HabitTaskColor(name = "Slate", hex = "#6685A4", color = Color(0xFF6685A4)),
        HabitTaskColor(name = "Emerald", hex = "#1A8B64", color = Color(0xFF1A8B64)),
        HabitTaskColor(name = "Plum", hex = "#8E4463", color = Color(0xFF8E4463)),
        HabitTaskColor(name = "Navy", hex = "#2E5278", color = Color(0xFF2E5278)),
        HabitTaskColor(name = "Charcoal", hex = "#1A1A1A", color = Color(0xFF1A1A1A))
    )
}

/**
 * Parses a `#RRGGBB` or `#AARRGGBB` hex string into a Compose [Color].
 * Falls back safely to [fallback] if the string is malformed.
 */
fun parseHexColor(hex: String, fallback: Color = HabitPalette.DefaultAccent): Color {
    val normalized = hex.trim().removePrefix("#")
    val argbLong = when (normalized.length) {
        6 -> normalized.toLongOrNull(16)?.let { 0xFF000000L or it }
        8 -> normalized.toLongOrNull(16)
        else -> null
    } ?: return fallback
    return Color(argbLong)
}

/**
 * Computes a legible foreground color (near-black or white) against [background].
 */
fun contrastingForeground(background: Color): Color {
    return if (background.luminance() > 0.45f) {
        Color(0xFF15161A)
    } else {
        Color(0xFFFFFFFF)
    }
}
