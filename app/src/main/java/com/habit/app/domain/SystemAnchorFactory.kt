package com.habit.app.domain

import com.habit.app.data.db.TaskEntity
import com.habit.app.ui.theme.HabitPalette
import java.util.UUID

object SystemAnchorFactory {
    const val RISE_AND_SHINE_TITLE = "Rise and Shine"
    const val WIND_DOWN_TITLE = "Wind Down"
    const val ANCHOR_DURATION_MINUTES = 15
    const val DAILY_RECURRENCE_RULE = "DAILY"

    fun createDefaultAnchors(
        wakeUpMinuteOfDay: Int,
        sleepMinuteOfDay: Int,
        todayEpochDay: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): List<TaskEntity> {
        return listOf(
            TaskEntity(
                title = RISE_AND_SHINE_TITLE,
                iconKey = "alarm",
                colorHex = HabitPalette.DEFAULT_ACCENT_HEX,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = wakeUpMinuteOfDay.coerceIn(0, 1439),
                durationMinutes = ANCHOR_DURATION_MINUTES,
                isCompleted = false,
                notes = "",
                recurrenceRule = DAILY_RECURRENCE_RULE,
                recurrenceSeriesId = UUID.randomUUID().toString(),
                isSystemAnchor = true,
                createdAtMillis = nowMillis
            ),
            TaskEntity(
                title = WIND_DOWN_TITLE,
                iconKey = "sleep",
                colorHex = HabitPalette.SLEEP_SLATE_HEX,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = sleepMinuteOfDay.coerceIn(0, 1439),
                durationMinutes = ANCHOR_DURATION_MINUTES,
                isCompleted = false,
                notes = "",
                recurrenceRule = DAILY_RECURRENCE_RULE,
                recurrenceSeriesId = UUID.randomUUID().toString(),
                isSystemAnchor = true,
                createdAtMillis = nowMillis + 1L
            )
        )
    }
}
