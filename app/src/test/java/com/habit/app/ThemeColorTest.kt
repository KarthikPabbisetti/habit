package com.habit.app

import androidx.compose.ui.graphics.Color
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.parseHexColor
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeColorTest {

    @Test
    fun builtInTaskColorsMatchSpecPalette() {
        val expectedHexes = listOf(
            "#F29F97",
            "#F6A477",
            "#E5AE0D",
            "#82B965",
            "#6685A4",
            "#1A8B64",
            "#8E4463",
            "#2E5278",
            "#1A1A1A"
        )
        assertEquals(9, HabitPalette.BuiltInTaskColors.size)
        assertEquals(expectedHexes, HabitPalette.BuiltInTaskColors.map { it.hex })
    }

    @Test
    fun parseHexColorHandlesValidAndMalformedInputs() {
        assertEquals(Color(0xFFF29F97), parseHexColor("#F29F97"))
        assertEquals(Color(0xFF6685A4), parseHexColor("6685a4"))
        assertEquals(Color(0x801A8B64), parseHexColor("#801A8B64"))
        assertEquals(HabitPalette.DefaultAccent, parseHexColor("not-a-color"))
    }
}
