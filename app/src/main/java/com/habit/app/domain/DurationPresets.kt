package com.habit.app.domain

object DurationPresets {
    val DEFAULT_PRESETS: List<Int> = listOf(1, 15, 30, 45, 60, 90)
    const val DEFAULT_CSV: String = "1,15,30,45,60,90"

    /**
     * Parses a CSV string of positive minute values into a sorted, deduplicated list.
     * Falls back to [DEFAULT_PRESETS] if no valid positive entries exist.
     */
    fun parseCsv(csv: String): List<Int> {
        val parsed = csv
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it >= 1 }
            .distinct()
            .sorted()
        return parsed.ifEmpty { DEFAULT_PRESETS }
    }

    /**
     * Serializes positive minute presets to a normalized CSV string.
     */
    fun toCsv(presets: List<Int>): String {
        val normalized = presets
            .filter { it >= 1 }
            .distinct()
            .sorted()
            .ifEmpty { DEFAULT_PRESETS }
        return normalized.joinToString(",")
    }
}
