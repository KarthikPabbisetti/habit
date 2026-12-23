package com.habit.app.data.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.habit.app.data.db.ScheduledAlertLogDao
import com.habit.app.data.db.TaskDao
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.AlertTriggerCalculator
import com.habit.app.domain.PlannedAlarm
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class TaskAlarmScheduler(
    private val context: Context,
    private val taskDao: TaskDao,
    private val alertLogDao: ScheduledAlertLogDao,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    private val appContext = context.applicationContext
    private val alarmManager: AlarmManager? = appContext.getSystemService(AlarmManager::class.java)
    private val syncMutex = Mutex()

    /**
     * Recomputes all upcoming alarms for today & tomorrow, schedules deterministic
     * PendingIntents (using `setExactAndAllowWhileIdle` with safe fallback to
     * `setAndAllowWhileIdle`), cancels stale intents, and mirrors active entries into
     * `scheduled_alert_logs`.
     */
    suspend fun syncAlarms(
        nowMillis: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now()
    ): Int = syncMutex.withLock {
        NotificationChannels.ensureCreated(appContext)
        val prefs = userPreferencesRepository.preferencesFlow.first()
        val tasks = taskDao.getTasksWithDetailsInRange(
            startEpochDay = today.toEpochDay(),
            endEpochDay = today.plusDays(1).toEpochDay()
        )
        val plannedAlarms = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = prefs,
            today = today,
            nowMillis = nowMillis
        )

        val existingLogs = alertLogDao.getAllLogsOnce()
        val plannedRequestCodes = plannedAlarms.map { it.requestCode }.toSet()

        // Cancel & clear stale, canceled, or completed alarm entries
        val staleRequestCodes = existingLogs
            .map { it.requestCode }
            .filter { it !in plannedRequestCodes }
        staleRequestCodes.forEach { requestCode ->
            cancelPendingIntent(requestCode)
        }
        if (staleRequestCodes.isNotEmpty()) {
            alertLogDao.deleteByRequestCodes(staleRequestCodes)
        }

        // Schedule active alarms and mirror them into scheduled_alert_logs
        val manager = alarmManager
        plannedAlarms.forEach { alarm ->
            if (manager != null) {
                scheduleSingleAlarm(manager, alarm)
            }
        }
        if (plannedAlarms.isNotEmpty()) {
            alertLogDao.upsertLogs(plannedAlarms.map { it.toLogEntity() })
        }

        plannedAlarms.size
    }

    private fun scheduleSingleAlarm(manager: AlarmManager, alarm: PlannedAlarm) {
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            action = TaskAlarmReceiver.ACTION_ALARM_TRIGGER
            putExtra(TaskAlarmReceiver.EXTRA_REQUEST_CODE, alarm.requestCode)
            putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, alarm.taskId)
            putExtra(TaskAlarmReceiver.EXTRA_TITLE, alarm.taskTitle)
            putExtra(TaskAlarmReceiver.EXTRA_LABEL, alarm.label)
            putExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, alarm.useAlarmSound)
            putExtra(TaskAlarmReceiver.EXTRA_IS_ALL_DAY, alarm.isAllDaySummary)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            alarm.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = NotificationChannels.canScheduleExactAlarms(appContext)
        if (canExact) {
            try {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    alarm.triggerAtMillis,
                    pendingIntent
                )
            } catch (_: SecurityException) {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    alarm.triggerAtMillis,
                    pendingIntent
                )
            }
        } else {
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarm.triggerAtMillis,
                pendingIntent
            )
        }
    }

    fun cancelAlarms(requestCodes: List<Int>) {
        requestCodes.distinct().forEach { requestCode ->
            cancelPendingIntent(requestCode)
        }
    }

    private fun cancelPendingIntent(requestCode: Int) {
        val manager = alarmManager ?: return
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            action = TaskAlarmReceiver.ACTION_ALARM_TRIGGER
        }
        val existing = PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            manager.cancel(existing)
            existing.cancel()
        }
    }

    companion object {
        private const val MIDNIGHT_WORK_NAME = "habit_midnight_maintenance"

        fun scheduleMidnightMaintenance(context: Context) {
            val now = ZonedDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).plusMinutes(1)
            val initialDelayMillis = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(60_000L)

            val request = PeriodicWorkRequestBuilder<MidnightMaintenanceWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                MIDNIGHT_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
