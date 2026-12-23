package com.habit.app.domain

import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.prefs.UserPreferences

object AlertFormatting {
    const val TRIGGER_AT_START = "AT_START"
    const val TRIGGER_AT_END = "AT_END"
    const val TRIGGER_BEFORE_START = "BEFORE_START"

    val QUICK_BEFORE_MINUTES: List<Int> = listOf(5, 10, 15, 30, 60)

    fun formatLabel(triggerType: String, offsetMinutes: Int): String {
        return when (triggerType) {
            TRIGGER_AT_START -> "At start of task"
            TRIGGER_AT_END -> "At end of task"
            TRIGGER_BEFORE_START -> {
                val safeOffset = offsetMinutes.coerceAtLeast(1)
                "${TimeFormatting.formatGapDuration(safeOffset)} before start"
            }
            else -> "Reminder"
        }
    }

    fun buildDefaultAlerts(preferences: UserPreferences): List<TaskAlertEntity> {
        if (!preferences.defaultAlertsEnabled) return emptyList()
        val alerts = mutableListOf<TaskAlertEntity>()
        if (preferences.defaultAlertStart) {
            alerts.add(
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = TRIGGER_AT_START,
                    offsetMinutes = 0,
                    useAlarmSound = false
                )
            )
        }
        val beforeMinutes = preferences.defaultAlertBeforeMinutes
        if (beforeMinutes != null && beforeMinutes > 0) {
            alerts.add(
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = TRIGGER_BEFORE_START,
                    offsetMinutes = beforeMinutes,
                    useAlarmSound = false
                )
            )
        }
        if (preferences.defaultAlertEnd) {
            alerts.add(
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = TRIGGER_AT_END,
                    offsetMinutes = 0,
                    useAlarmSound = false
                )
            )
        }
        return alerts
    }
}
