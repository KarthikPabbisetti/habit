package com.habit.app.data.prefs

import com.habit.app.domain.DurationPresets
import com.habit.app.ui.theme.HabitPalette

/**
 * Strongly-typed snapshot of DataStore preferences defined in SPEC.md Section 4.
 */
data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val wakeUpMinuteOfDay: Int = DEFAULT_WAKE_UP_MINUTE,
    val sleepMinuteOfDay: Int = DEFAULT_SLEEP_MINUTE,
    val accentColorHex: String = HabitPalette.DEFAULT_ACCENT_HEX,
    val themeMode: String = THEME_MODE_SYSTEM,
    val durationPresetsCsv: String = DEFAULT_DURATION_PRESETS_CSV,
    val defaultAlertsEnabled: Boolean = true,
    val defaultAlertStart: Boolean = true,
    val defaultAlertEnd: Boolean = false,
    val defaultAlertBeforeMinutes: Int? = null,
    val allDayAlertEnabled: Boolean = true,
    val allDayAlertMinuteOfDay: Int = DEFAULT_ALL_DAY_ALERT_MINUTE,
    val alarmSnoozeMinutes: Int = DEFAULT_ALARM_SNOOZE_MINUTES,
    val widgetTodayOnly: Boolean = true,
    val calendarImportEnabled: Boolean = false,
    val selectedCalendarIdsCsv: String = ""
) {
    val durationPresets: List<Int>
        get() = DurationPresets.parseCsv(durationPresetsCsv)

    val selectedCalendarIds: Set<Long>
        get() = parseCalendarIdsCsv(selectedCalendarIdsCsv)

    companion object {
        const val DEFAULT_WAKE_UP_MINUTE = 480 // 08:00 AM
        const val DEFAULT_SLEEP_MINUTE = 1320 // 10:00 PM
        const val DEFAULT_ALL_DAY_ALERT_MINUTE = 540 // 09:00 AM
        const val DEFAULT_ALARM_SNOOZE_MINUTES = 10
        const val DEFAULT_DURATION_PRESETS_CSV = DurationPresets.DEFAULT_CSV

        const val THEME_MODE_SYSTEM = "SYSTEM"
        const val THEME_MODE_LIGHT = "LIGHT"
        const val THEME_MODE_DARK = "DARK"

        fun parseCalendarIdsCsv(csv: String): Set<Long> {
            if (csv.isBlank()) return emptySet()
            return csv.split(',')
                .mapNotNull { token -> token.trim().toLongOrNull()?.takeIf { it >= 0L } }
                .toCollection(linkedSetOf())
        }

        fun formatCalendarIdsCsv(ids: Set<Long>): String =
            ids.filter { it >= 0L }
                .distinct()
                .sorted()
                .joinToString(separator = ",")
    }
}
