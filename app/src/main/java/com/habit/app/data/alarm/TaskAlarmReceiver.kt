package com.habit.app.data.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.habit.app.HabitApplication
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.AlertTriggerCalculator
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.widget.WidgetRefreshManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class TaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val app = context.applicationContext as HabitApplication
        val container = app.container

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_MARK_DONE -> {
                        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
                        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                        val expectedDateEpochDay = if (intent.hasExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY)) {
                            intent.getLongExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY, Long.MIN_VALUE)
                                .takeIf { it != Long.MIN_VALUE }
                        } else {
                            null
                        }
                        val expectedCreatedAtMillis = intent.getLongExtra(EXTRA_EXPECTED_CREATED_AT_MILLIS, 0L)
                            .takeIf { it > 0L }
                        val expectedStartMinute = intent.getIntExtra(
                            EXTRA_EXPECTED_START_MINUTE,
                            NO_EXPECTED_START_MINUTE
                        ).takeIf { it >= 0 }

                        val currentTask = if (taskId > 0L) {
                            container.taskRepository.getTaskWithDetails(taskId)?.task
                        } else {
                            null
                        }
                        val isValidAction = AlertTriggerCalculator.shouldAcceptMarkDone(
                            task = currentTask,
                            expectedDateEpochDay = expectedDateEpochDay,
                            expectedCreatedAtMillis = expectedCreatedAtMillis,
                            expectedStartMinuteOfDay = expectedStartMinute
                        )
                        if (isValidAction && currentTask != null) {
                            container.taskRepository.setTaskCompleted(
                                taskId = currentTask.id,
                                isCompleted = true,
                                notifyScheduleChanged = false
                            )
                        }
                        if (requestCode >= 0) {
                            NotificationManagerCompat.from(context).cancel(requestCode)
                        }
                        container.alarmScheduler.syncAlarms()
                        WidgetRefreshManager.requestCoalescedRefresh(context)
                    }

                    ACTION_SNOOZE -> {
                        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
                        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                        val useAlarmSound = intent.getBooleanExtra(EXTRA_USE_ALARM_SOUND, false)
                        val snoozeMinutes = intent.getIntExtra(
                            EXTRA_SNOOZE_MINUTES,
                            UserPreferences.DEFAULT_ALARM_SNOOZE_MINUTES
                        ).coerceIn(1, 120)
                        val expectedDateEpochDay = if (intent.hasExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY)) {
                            intent.getLongExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY, Long.MIN_VALUE)
                                .takeIf { it != Long.MIN_VALUE }
                        } else {
                            null
                        }
                        val expectedCreatedAtMillis = intent.getLongExtra(EXTRA_EXPECTED_CREATED_AT_MILLIS, 0L)
                            .takeIf { it > 0L }
                        val expectedStartMinute = intent.getIntExtra(
                            EXTRA_EXPECTED_START_MINUTE,
                            NO_EXPECTED_START_MINUTE
                        ).takeIf { it >= 0 }

                        if (requestCode >= 0) {
                            NotificationManagerCompat.from(context).cancel(requestCode)
                        }

                        val currentTask = if (taskId > 0L) {
                            container.taskRepository.getTaskWithDetails(taskId)?.task
                        } else {
                            null
                        }
                        val canSnooze = AlertTriggerCalculator.shouldAcceptMarkDone(
                            task = currentTask,
                            expectedDateEpochDay = expectedDateEpochDay,
                            expectedCreatedAtMillis = expectedCreatedAtMillis,
                            expectedStartMinuteOfDay = expectedStartMinute
                        )
                        if (canSnooze && currentTask != null) {
                            container.alarmScheduler.scheduleSnooze(
                                taskId = currentTask.id,
                                snoozeMinutes = snoozeMinutes,
                                useAlarmSound = useAlarmSound
                            )
                        }
                        container.alarmScheduler.syncAlarms()
                        WidgetRefreshManager.requestCoalescedRefresh(context)
                    }

                    else -> {
                        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
                        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Habit Reminder"
                        val label = intent.getStringExtra(EXTRA_LABEL) ?: "Scheduled task"
                        val useAlarmSound = intent.getBooleanExtra(EXTRA_USE_ALARM_SOUND, false)
                        val isAllDay = intent.getBooleanExtra(EXTRA_IS_ALL_DAY, false)
                        val expectedDateEpochDay = if (intent.hasExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY)) {
                            intent.getLongExtra(EXTRA_EXPECTED_DATE_EPOCH_DAY, Long.MIN_VALUE)
                                .takeIf { it != Long.MIN_VALUE }
                        } else {
                            null
                        }
                        val expectedCreatedAtMillis = intent.getLongExtra(EXTRA_EXPECTED_CREATED_AT_MILLIS, 0L)
                            .takeIf { it > 0L }
                        val expectedStartMinute = intent.getIntExtra(
                            EXTRA_EXPECTED_START_MINUTE,
                            NO_EXPECTED_START_MINUTE
                        ).takeIf { it >= 0 }

                        if (requestCode >= 0) {
                            container.database.scheduledAlertLogDao().markFired(requestCode)
                        }

                        val prefs = container.userPreferencesRepository.preferencesFlow.first()
                        val shouldDisplay = if (isAllDay || taskId <= 0L) {
                            true
                        } else {
                            val currentTask = container.taskRepository.getTaskWithDetails(taskId)?.task
                            AlertTriggerCalculator.shouldAcceptMarkDone(
                                task = currentTask,
                                expectedDateEpochDay = expectedDateEpochDay,
                                expectedCreatedAtMillis = expectedCreatedAtMillis,
                                expectedStartMinuteOfDay = expectedStartMinute
                            )
                        }

                        if (shouldDisplay) {
                            NotificationChannels.showTaskNotification(
                                context = context,
                                notificationId = if (requestCode >= 0) requestCode else title.hashCode(),
                                taskId = taskId,
                                title = title,
                                body = label,
                                useAlarmSound = useAlarmSound,
                                includeMarkDoneAction = !isAllDay && taskId > 0L,
                                snoozeMinutes = prefs.alarmSnoozeMinutes,
                                expectedDateEpochDay = expectedDateEpochDay,
                                expectedCreatedAtMillis = expectedCreatedAtMillis ?: 0L,
                                expectedStartMinuteOfDay = expectedStartMinute
                            )
                        }

                        // Opportunistic rollover & 48h window reconciliation on every fired reminder.
                        val today = LocalDate.now()
                        container.taskRepository.materializeRecurringThrough(
                            rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                            today = today
                        )
                        container.alarmScheduler.syncAlarms(today = today)
                        WidgetRefreshManager.refreshNow(context)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_ALARM_TRIGGER = "com.habit.app.ACTION_ALARM_TRIGGER"
        const val ACTION_MARK_DONE = "com.habit.app.ACTION_MARK_DONE"
        const val ACTION_SNOOZE = "com.habit.app.ACTION_SNOOZE"

        const val EXTRA_REQUEST_CODE = "extra_request_code"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_USE_ALARM_SOUND = "extra_use_alarm_sound"
        const val EXTRA_IS_ALL_DAY = "extra_is_all_day"
        const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"
        const val EXTRA_EXPECTED_DATE_EPOCH_DAY = "extra_expected_date_epoch_day"
        const val EXTRA_EXPECTED_CREATED_AT_MILLIS = "extra_expected_created_at_millis"
        const val EXTRA_EXPECTED_START_MINUTE = "extra_expected_start_minute"

        const val NO_EXPECTED_START_MINUTE = -1
    }
}
