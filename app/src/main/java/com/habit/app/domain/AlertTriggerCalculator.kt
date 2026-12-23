package com.habit.app.domain

import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import java.time.LocalDate
import java.time.ZoneId

data class PlannedAlarm(
    val requestCode: Int,
    val taskId: Long,
    val taskTitle: String,
    val triggerAtMillis: Long,
    val label: String,
    val useAlarmSound: Boolean,
    val isAllDaySummary: Boolean = false
) {
    fun toLogEntity(): ScheduledAlertLogEntity = ScheduledAlertLogEntity(
        requestCode = requestCode,
        taskId = taskId,
        taskTitle = taskTitle,
        triggerAtMillis = triggerAtMillis,
        label = label,
        wasFired = false
    )
}

/**
 * Pure, unit-testable calculator computing upcoming exact trigger timestamps and
 * deterministic requestCodes for timed task alerts and daily All-Day summary alerts.
 */
object AlertTriggerCalculator {
    const val ALL_DAY_ALERT_LABEL = "All-Day Alert"
    const val TEST_NOTIFICATION_ID = 99_999

    fun computeTaskAlertRequestCode(
        taskId: Long,
        triggerType: String,
        offsetMinutes: Int
    ): Int {
        val raw = "${taskId}_${triggerType}_${offsetMinutes}".hashCode() and 0x7FFFFFFF
        return 100_000 + (raw % 2_000_000_000)
    }

    fun computeAllDayRequestCode(dateEpochDay: Long): Int {
        val bucket = (dateEpochDay % 80_000L).toInt()
        val nonNegative = if (bucket < 0) bucket + 80_000 else bucket
        return 10_000 + nonNegative
    }

    fun calculateTaskAlertTriggerMillis(
        dateEpochDay: Long,
        startMinuteOfDay: Int,
        durationMinutes: Int,
        alert: TaskAlertEntity,
        zoneId: ZoneId
    ): Long? {
        val date = LocalDate.ofEpochDay(dateEpochDay)
        val safeStart = startMinuteOfDay.coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
        val safeDuration = durationMinutes.coerceAtLeast(1)
        val startDateTime = date.atTime(safeStart / 60, safeStart % 60)

        val triggerDateTime = when (alert.triggerType) {
            AlertFormatting.TRIGGER_AT_START -> startDateTime
            AlertFormatting.TRIGGER_AT_END -> startDateTime.plusMinutes(safeDuration.toLong())
            AlertFormatting.TRIGGER_BEFORE_START -> {
                val safeOffset = alert.offsetMinutes.coerceAtLeast(1)
                startDateTime.minusMinutes(safeOffset.toLong())
            }
            else -> return null
        }

        return triggerDateTime.atZone(zoneId).toInstant().toEpochMilli()
    }

    fun planAlarms(
        tasks: List<TaskWithDetails>,
        preferences: UserPreferences,
        today: LocalDate,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<PlannedAlarm> {
        val targetDays = setOf(today.toEpochDay(), today.plusDays(1).toEpochDay())
        val planned = mutableListOf<PlannedAlarm>()

        // 1. Timed task alerts for today & tomorrow
        tasks.forEach { details ->
            val task = details.task
            val epochDay = task.dateEpochDay ?: return@forEach
            val startMinute = task.startMinuteOfDay ?: return@forEach
            if (task.isCompleted || epochDay !in targetDays) return@forEach

            details.alerts.forEach { alert ->
                val triggerMillis = calculateTaskAlertTriggerMillis(
                    dateEpochDay = epochDay,
                    startMinuteOfDay = startMinute,
                    durationMinutes = task.durationMinutes,
                    alert = alert,
                    zoneId = zoneId
                ) ?: return@forEach

                if (triggerMillis <= nowMillis) return@forEach

                val requestCode = computeTaskAlertRequestCode(
                    taskId = task.id,
                    triggerType = alert.triggerType,
                    offsetMinutes = alert.offsetMinutes
                )
                planned.add(
                    PlannedAlarm(
                        requestCode = requestCode,
                        taskId = task.id,
                        taskTitle = task.title,
                        triggerAtMillis = triggerMillis,
                        label = AlertFormatting.formatLabel(alert.triggerType, alert.offsetMinutes),
                        useAlarmSound = alert.useAlarmSound,
                        isAllDaySummary = false
                    )
                )
            }
        }

        // 2. Daily All-Day summary alerts for today & tomorrow
        if (preferences.allDayAlertEnabled) {
            val alertMinute = preferences.allDayAlertMinuteOfDay.coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
            val alertHour = alertMinute / 60
            val alertMin = alertMinute % 60

            listOf(today, today.plusDays(1)).forEach { date ->
                val epochDay = date.toEpochDay()
                val allDayOpenTasks = tasks.filter {
                    it.task.dateEpochDay == epochDay &&
                        it.task.startMinuteOfDay == null &&
                        !it.task.isCompleted
                }
                if (allDayOpenTasks.isEmpty()) return@forEach

                val triggerMillis = date.atTime(alertHour, alertMin)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                if (triggerMillis <= nowMillis) return@forEach

                val title = if (allDayOpenTasks.size == 1) {
                    allDayOpenTasks.first().task.title
                } else {
                    "${allDayOpenTasks.size} All-Day tasks"
                }

                planned.add(
                    PlannedAlarm(
                        requestCode = computeAllDayRequestCode(epochDay),
                        taskId = 0L,
                        taskTitle = title,
                        triggerAtMillis = triggerMillis,
                        label = ALL_DAY_ALERT_LABEL,
                        useAlarmSound = false,
                        isAllDaySummary = true
                    )
                )
            }
        }

        return planned
            .distinctBy { it.requestCode }
            .sortedBy { it.triggerAtMillis }
    }
}
