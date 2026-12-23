package com.habit.app.domain

import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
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
    val isAllDaySummary: Boolean = false,
    val expectedDateEpochDay: Long? = null,
    val expectedCreatedAtMillis: Long = 0L,
    val expectedStartMinuteOfDay: Int? = null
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
 * Pure, unit-testable calculator computing upcoming trigger timestamps within a rolling
 * 48-hour window, collision-safe requestCodes, snooze scheduling, and stale-action guards.
 */
object AlertTriggerCalculator {
    const val ALL_DAY_ALERT_LABEL = "All-Day Alert"
    const val SNOOZE_LABEL_PREFIX = "Snoozed"
    const val TEST_NOTIFICATION_ID = 99_999

    const val ROLLING_WINDOW_HOURS = 48L
    const val ROLLING_WINDOW_MILLIS = ROLLING_WINDOW_HOURS * 60L * 60L * 1000L

    // Strictly disjoint, overflow-safe positive PendingIntent requestCode namespaces.
    const val ALL_DAY_REQUEST_CODE_BASE = 10_000        // 10_000 .. 89_999
    const val TASK_ALERT_REQUEST_CODE_BASE = 100_000    // 100_000 .. 1_099_999_999
    const val TASK_ALERT_REQUEST_CODE_SPAN = 1_000_000_000
    const val SNOOZE_REQUEST_CODE_BASE = 1_100_000_000  // 1_100_000_000 .. 1_599_999_999
    const val SNOOZE_REQUEST_CODE_SPAN = 500_000_000
    const val MARK_DONE_ACTION_CODE_BASE = 1_600_000_000 // 1_600_000_000 .. 1_799_999_999
    const val SNOOZE_ACTION_CODE_BASE = 1_800_000_000    // 1_800_000_000 .. 1_999_999_999
    private const val ACTION_CODE_SPAN = 200_000_000

    fun computeTaskAlertRequestCode(
        taskId: Long,
        triggerType: String,
        offsetMinutes: Int
    ): Int {
        val raw = "${taskId}_${triggerType}_${offsetMinutes}".hashCode() and 0x7FFFFFFF
        return TASK_ALERT_REQUEST_CODE_BASE + (raw % TASK_ALERT_REQUEST_CODE_SPAN)
    }

    fun computeSnoozeRequestCode(
        taskId: Long,
        triggerAtMillis: Long
    ): Int {
        val raw = "SNOOZE_${taskId}_${triggerAtMillis}".hashCode() and 0x7FFFFFFF
        return SNOOZE_REQUEST_CODE_BASE + (raw % SNOOZE_REQUEST_CODE_SPAN)
    }

    fun computeAllDayRequestCode(dateEpochDay: Long): Int {
        val bucket = (dateEpochDay % 80_000L).toInt()
        val nonNegative = if (bucket < 0) bucket + 80_000 else bucket
        return ALL_DAY_REQUEST_CODE_BASE + nonNegative
    }

    fun computeMarkDoneActionRequestCode(notificationId: Int): Int {
        val nonNegative = notificationId and 0x7FFFFFFF
        return MARK_DONE_ACTION_CODE_BASE + (nonNegative % ACTION_CODE_SPAN)
    }

    fun computeSnoozeActionRequestCode(notificationId: Int): Int {
        val nonNegative = notificationId and 0x7FFFFFFF
        return SNOOZE_ACTION_CODE_BASE + (nonNegative % ACTION_CODE_SPAN)
    }

    fun isSnoozeLog(log: ScheduledAlertLogEntity): Boolean =
        log.label.startsWith(SNOOZE_LABEL_PREFIX)

    fun formatSnoozeLabel(snoozeMinutes: Int): String =
        "$SNOOZE_LABEL_PREFIX (+${snoozeMinutes.coerceIn(1, 120)}m)"

    /**
     * Guards notification `Mark Done` actions against stale notifications fired before a task
     * was deleted, already completed, moved to another date/time, or replaced during restore.
     */
    fun shouldAcceptMarkDone(
        task: TaskEntity?,
        expectedDateEpochDay: Long?,
        expectedCreatedAtMillis: Long? = null,
        expectedStartMinuteOfDay: Int? = null
    ): Boolean {
        if (task == null || task.isCompleted) return false
        if (expectedDateEpochDay != null && task.dateEpochDay != expectedDateEpochDay) return false
        if (expectedCreatedAtMillis != null && expectedCreatedAtMillis > 0L &&
            task.createdAtMillis != expectedCreatedAtMillis
        ) {
            return false
        }
        if (expectedStartMinuteOfDay != null && task.startMinuteOfDay != expectedStartMinuteOfDay) {
            return false
        }
        return true
    }

    /**
     * Creates a one-off snooze [PlannedAlarm] scheduled at `nowMillis + snoozeMinutes`
     * with a collision-safe requestCode in the dedicated snooze namespace.
     */
    fun planSnoozeAlarm(
        task: TaskEntity,
        nowMillis: Long,
        snoozeMinutes: Int,
        useAlarmSound: Boolean
    ): PlannedAlarm? {
        if (task.id <= 0L || task.isCompleted || task.dateEpochDay == null) return null
        val safeMinutes = snoozeMinutes.coerceIn(1, 120)
        val triggerAtMillis = nowMillis + safeMinutes * 60_000L
        return PlannedAlarm(
            requestCode = computeSnoozeRequestCode(task.id, triggerAtMillis),
            taskId = task.id,
            taskTitle = task.title,
            triggerAtMillis = triggerAtMillis,
            label = formatSnoozeLabel(safeMinutes),
            useAlarmSound = useAlarmSound,
            isAllDaySummary = false,
            expectedDateEpochDay = task.dateEpochDay,
            expectedCreatedAtMillis = task.createdAtMillis,
            expectedStartMinuteOfDay = task.startMinuteOfDay
        )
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
        val safeDuration = durationMinutes.coerceIn(
            TaskValidator.MIN_DURATION_MINUTES,
            TaskValidator.MAX_DURATION_MINUTES
        )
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

    /**
     * Plans all upcoming task alerts and All-Day summary alerts within the rolling 48-hour
     * window `(nowMillis, nowMillis + 48h]`.
     */
    fun planAlarms(
        tasks: List<TaskWithDetails>,
        preferences: UserPreferences,
        today: LocalDate,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<PlannedAlarm> {
        val windowEndMillis = nowMillis + ROLLING_WINDOW_MILLIS
        val planned = mutableListOf<PlannedAlarm>()

        // 1. Timed task alerts within the rolling 48-hour window (includes overnight AT_END from D-1
        //    and early-morning reminders on D+2).
        tasks.forEach { details ->
            val task = details.task
            val epochDay = task.dateEpochDay ?: return@forEach
            val startMinute = task.startMinuteOfDay ?: return@forEach
            if (task.isCompleted) return@forEach

            details.alerts.forEach { alert ->
                val triggerMillis = calculateTaskAlertTriggerMillis(
                    dateEpochDay = epochDay,
                    startMinuteOfDay = startMinute,
                    durationMinutes = task.durationMinutes,
                    alert = alert,
                    zoneId = zoneId
                ) ?: return@forEach

                if (triggerMillis <= nowMillis || triggerMillis > windowEndMillis) return@forEach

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
                        isAllDaySummary = false,
                        expectedDateEpochDay = epochDay,
                        expectedCreatedAtMillis = task.createdAtMillis,
                        expectedStartMinuteOfDay = startMinute
                    )
                )
            }
        }

        // 2. Daily All-Day summary alerts within the rolling 48-hour window
        if (preferences.allDayAlertEnabled) {
            val alertMinute = preferences.allDayAlertMinuteOfDay.coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
            val alertHour = alertMinute / 60
            val alertMin = alertMinute % 60

            listOf(today, today.plusDays(1), today.plusDays(2)).forEach { date ->
                val epochDay = date.toEpochDay()
                val triggerMillis = date.atTime(alertHour, alertMin)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                if (triggerMillis <= nowMillis || triggerMillis > windowEndMillis) return@forEach

                val allDayOpenTasks = tasks.filter {
                    it.task.dateEpochDay == epochDay &&
                        it.task.startMinuteOfDay == null &&
                        !it.task.isCompleted
                }
                if (allDayOpenTasks.isEmpty()) return@forEach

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
                        isAllDaySummary = true,
                        expectedDateEpochDay = epochDay,
                        expectedCreatedAtMillis = 0L,
                        expectedStartMinuteOfDay = null
                    )
                )
            }
        }

        return planned
            .distinctBy { it.requestCode }
            .sortedBy { it.triggerAtMillis }
    }
}
