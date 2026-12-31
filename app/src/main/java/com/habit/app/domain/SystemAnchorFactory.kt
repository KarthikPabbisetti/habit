package com.habit.app.domain

import com.habit.app.data.db.TaskEntity
import com.habit.app.ui.theme.HabitPalette

object SystemAnchorFactory {
    const val RISE_AND_SHINE_TITLE = "Rise and Shine"
    const val WIND_DOWN_TITLE = "Wind Down"
    const val WAKE_ANCHOR_SERIES_ID = "system_anchor_wake"
    const val SLEEP_ANCHOR_SERIES_ID = "system_anchor_sleep"
    const val WAKE_ANCHOR_ICON_KEY = "alarm"
    const val SLEEP_ANCHOR_ICON_KEY = "sleep"
    const val ANCHOR_DURATION_MINUTES = 15
    const val DAILY_RECURRENCE_RULE = "DAILY"

    /**
     * Matches the Wake ("Rise and Shine") system anchor by stable [WAKE_ANCHOR_SERIES_ID],
     * falling back to legacy title or iconKey for pre-existing database rows even if renamed.
     */
    fun isWakeAnchor(task: TaskEntity): Boolean {
        if (!task.isSystemAnchor) return false
        if (task.recurrenceSeriesId == WAKE_ANCHOR_SERIES_ID) return true
        if (task.recurrenceSeriesId == SLEEP_ANCHOR_SERIES_ID) return false
        return task.title == RISE_AND_SHINE_TITLE ||
            (task.iconKey == WAKE_ANCHOR_ICON_KEY && task.title != WIND_DOWN_TITLE)
    }

    /**
     * Matches the Sleep ("Wind Down") system anchor by stable [SLEEP_ANCHOR_SERIES_ID],
     * falling back to legacy title or iconKey for pre-existing database rows even if renamed.
     */
    fun isSleepAnchor(task: TaskEntity): Boolean {
        if (!task.isSystemAnchor) return false
        if (task.recurrenceSeriesId == SLEEP_ANCHOR_SERIES_ID) return true
        if (task.recurrenceSeriesId == WAKE_ANCHOR_SERIES_ID) return false
        return task.title == WIND_DOWN_TITLE ||
            (task.iconKey == SLEEP_ANCHOR_ICON_KEY && task.title != RISE_AND_SHINE_TITLE)
    }

    fun createDefaultAnchors(
        wakeUpMinuteOfDay: Int,
        sleepMinuteOfDay: Int,
        todayEpochDay: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): List<TaskEntity> {
        return listOf(
            TaskEntity(
                title = RISE_AND_SHINE_TITLE,
                iconKey = WAKE_ANCHOR_ICON_KEY,
                colorHex = HabitPalette.DEFAULT_ACCENT_HEX,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = wakeUpMinuteOfDay.coerceIn(0, 1439),
                durationMinutes = ANCHOR_DURATION_MINUTES,
                isCompleted = false,
                notes = "",
                recurrenceRule = DAILY_RECURRENCE_RULE,
                recurrenceSeriesId = WAKE_ANCHOR_SERIES_ID,
                isSystemAnchor = true,
                createdAtMillis = nowMillis
            ),
            TaskEntity(
                title = WIND_DOWN_TITLE,
                iconKey = SLEEP_ANCHOR_ICON_KEY,
                colorHex = HabitPalette.SLEEP_SLATE_HEX,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = sleepMinuteOfDay.coerceIn(0, 1439),
                durationMinutes = ANCHOR_DURATION_MINUTES,
                isCompleted = false,
                notes = "",
                recurrenceRule = DAILY_RECURRENCE_RULE,
                recurrenceSeriesId = SLEEP_ANCHOR_SERIES_ID,
                isSystemAnchor = true,
                createdAtMillis = nowMillis + 1L
            )
        )
    }
}
