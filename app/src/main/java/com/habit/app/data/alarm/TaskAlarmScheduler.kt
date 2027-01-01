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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class TaskAlarmScheduler(
    private val context: Context,
    private val taskDao: TaskDao,
    private val alertLogDao: ScheduledAlertLogDao,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val canScheduleExactAlarmsProvider: (Context) -> Boolean = NotificationChannels::canScheduleExactAlarms
) {
    private val appContext = context.applicationContext
    private val alarmManager: AlarmManager? = appContext.getSystemService(AlarmManager::class.java)
    private val syncMutex = Mutex()
    private val scheduledAlarmSnapshots = ConcurrentHashMap<Int, PlannedAlarm>()

    /**
     * Reconciles all upcoming alarms within a rolling 48-hour window (`now .. now + 48h`),
     * preserving active snoozes for valid incomplete tasks, canceling stale PendingIntents
     * via `FLAG_NO_CREATE | FLAG_IMMUTABLE`, diffing unchanged pending alarms unless
     * [forceReschedule] is true, and degrading cleanly to `setAndAllowWhileIdle()`
     * when exact alarms are not permitted.
     */
    suspend fun syncAlarms(
        nowMillis: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
        forceReschedule: Boolean = false
    ): Int = syncMutex.withLock {
        NotificationChannels.ensureCreated(appContext)
        val prefs = userPreferencesRepository.preferencesFlow.first()
        val tasks = taskDao.getTasksWithDetailsInRange(
            startEpochDay = today.toEpochDay() - 1L,
            endEpochDay = today.toEpochDay() + 2L
        )
        val plannedAlarms = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = prefs,
            today = today,
            nowMillis = nowMillis
        )

        val windowEndMillis = nowMillis + AlertTriggerCalculator.ROLLING_WINDOW_MILLIS
        val existingLogs = alertLogDao.getAllLogsOnce()
        val existingLogsByCode = existingLogs.associateBy { it.requestCode }
        val activeTaskDetailsById = tasks
            .filter { !it.task.isCompleted && it.task.dateEpochDay != null }
            .associateBy { it.task.id }

        val retainedSnoozeLogs = existingLogs
            .filter { log ->
                AlertTriggerCalculator.isSnoozeLog(log) &&
                    !log.wasFired &&
                    log.triggerAtMillis > nowMillis &&
                    log.triggerAtMillis <= windowEndMillis &&
                    log.taskId in activeTaskDetailsById
            }
        val retainedSnoozeCodes = retainedSnoozeLogs
            .map { it.requestCode }
            .toSet()

        val plannedRequestCodes = plannedAlarms.map { it.requestCode }.toSet()
        val keepCodes = plannedRequestCodes + retainedSnoozeCodes

        // Cancel & clear stale, canceled, or completed alarm entries
        val staleRequestCodes = existingLogs
            .map { it.requestCode }
            .filter { it !in keepCodes }
        val hadStaleSnoozeLogs = existingLogs.any { log ->
            AlertTriggerCalculator.isSnoozeLog(log) && log.requestCode !in retainedSnoozeCodes
        }
        staleRequestCodes.forEach { requestCode ->
            cancelPendingIntent(requestCode)
            scheduledAlarmSnapshots.remove(requestCode)
        }
        if (staleRequestCodes.isNotEmpty()) {
            alertLogDao.deleteByRequestCodes(staleRequestCodes)
        }
        if (hadStaleSnoozeLogs) {
            userPreferencesRepository.retainSnoozeAlarmSoundCodes(retainedSnoozeCodes)
        }

        // Diff planned alarms against existing unfired logs and OS PendingIntents
        val alarmsToSchedule = mutableListOf<PlannedAlarm>()
        plannedAlarms.forEach { alarm ->
            val existing = existingLogsByCode[alarm.requestCode]
            val snapshotMatches = scheduledAlarmSnapshots[alarm.requestCode]?.let { it == alarm } ?: true
            val isUnchanged = !forceReschedule &&
                existing != null &&
                !existing.wasFired &&
                existing.taskId == alarm.taskId &&
                existing.triggerAtMillis == alarm.triggerAtMillis &&
                existing.taskTitle == alarm.taskTitle &&
                existing.label == alarm.label &&
                snapshotMatches &&
                hasActivePendingIntent(alarm.requestCode)
            if (!isUnchanged) {
                alarmsToSchedule.add(alarm)
            }
        }

        // Determine which retained snoozes actually need re-registration with AlarmManager
        val snoozesToReschedule = retainedSnoozeLogs.filter { log ->
            val details = activeTaskDetailsById[log.taskId] ?: return@filter false
            val expectedTitle = log.taskTitle.ifBlank { details.task.title }
            val snapshot = scheduledAlarmSnapshots[log.requestCode]
            val snapshotMatches = snapshot == null || (
                snapshot.taskId == log.taskId &&
                    snapshot.triggerAtMillis == log.triggerAtMillis &&
                    snapshot.taskTitle == expectedTitle &&
                    snapshot.label == log.label &&
                    snapshot.expectedDateEpochDay == details.task.dateEpochDay &&
                    snapshot.expectedCreatedAtMillis == details.task.createdAtMillis &&
                    snapshot.expectedStartMinuteOfDay == details.task.startMinuteOfDay
                )
            forceReschedule || !snapshotMatches || !hasActivePendingIntent(log.requestCode)
        }

        // Cache exact-alarm permission check at most once per sync pass (0 calls on no-op sync)
        val manager = alarmManager
        var cachedCanExact: Boolean? = null
        fun resolveCanExact(): Boolean {
            return cachedCanExact ?: canScheduleExactAlarmsProvider(appContext).also {
                cachedCanExact = it
            }
        }

        // Schedule changed/new active alarms and mirror them into scheduled_alert_logs
        if (alarmsToSchedule.isNotEmpty()) {
            alarmsToSchedule.forEach { alarm ->
                if (manager != null) {
                    val usedExact = scheduleSingleAlarm(manager, alarm, resolveCanExact())
                    if (!usedExact && cachedCanExact == true) {
                        cachedCanExact = false
                    }
                    scheduledAlarmSnapshots[alarm.requestCode] = alarm
                }
            }
            alertLogDao.upsertLogs(alarmsToSchedule.map { it.toLogEntity() })
        }

        // Re-register retained unfired future snoozes with AlarmManager when forced or missing
        if (snoozesToReschedule.isNotEmpty()) {
            val snoozeSoundMap = userPreferencesRepository.getSnoozeAlarmSoundMap()
            snoozesToReschedule.forEach { log ->
                val details = activeTaskDetailsById[log.taskId] ?: return@forEach
                val useAlarmSound = snoozeSoundMap[log.requestCode]
                    ?: details.alerts.any { it.useAlarmSound }
                val snoozeAlarm = PlannedAlarm(
                    requestCode = log.requestCode,
                    taskId = log.taskId,
                    taskTitle = log.taskTitle.ifBlank { details.task.title },
                    triggerAtMillis = log.triggerAtMillis,
                    label = log.label,
                    useAlarmSound = useAlarmSound,
                    isAllDaySummary = false,
                    expectedDateEpochDay = details.task.dateEpochDay,
                    expectedCreatedAtMillis = details.task.createdAtMillis,
                    expectedStartMinuteOfDay = details.task.startMinuteOfDay
                )
                if (manager != null) {
                    val usedExact = scheduleSingleAlarm(manager, snoozeAlarm, resolveCanExact())
                    if (!usedExact && cachedCanExact == true) {
                        cachedCanExact = false
                    }
                    scheduledAlarmSnapshots[snoozeAlarm.requestCode] = snoozeAlarm
                }
            }
        }

        plannedAlarms.size + retainedSnoozeLogs.size
    }

    /**
     * Schedules a one-off snooze reminder for [taskId] at `nowMillis + snoozeMinutes`
     * using a collision-safe `requestCode` logged in `scheduled_alert_logs`.
     */
    suspend fun scheduleSnooze(
        taskId: Long,
        snoozeMinutes: Int,
        useAlarmSound: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): PlannedAlarm? = syncMutex.withLock {
        NotificationChannels.ensureCreated(appContext)
        val task = taskDao.getTaskWithDetails(taskId)?.task ?: return@withLock null
        val snoozeAlarm = AlertTriggerCalculator.planSnoozeAlarm(
            task = task,
            nowMillis = nowMillis,
            snoozeMinutes = snoozeMinutes,
            useAlarmSound = useAlarmSound
        ) ?: return@withLock null

        val manager = alarmManager
        if (manager != null) {
            scheduleSingleAlarm(
                manager = manager,
                alarm = snoozeAlarm,
                canExact = canScheduleExactAlarmsProvider(appContext)
            )
            scheduledAlarmSnapshots[snoozeAlarm.requestCode] = snoozeAlarm
        }
        alertLogDao.upsertLog(snoozeAlarm.toLogEntity())
        userPreferencesRepository.setSnoozeUseAlarmSound(snoozeAlarm.requestCode, useAlarmSound)
        snoozeAlarm
    }

    /**
     * Schedules a single alarm with [manager] using [canExact] and returns true if exact
     * scheduling succeeded (or false if it degraded to [AlarmManager.setAndAllowWhileIdle]).
     */
    private fun scheduleSingleAlarm(
        manager: AlarmManager,
        alarm: PlannedAlarm,
        canExact: Boolean
    ): Boolean {
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            action = TaskAlarmReceiver.ACTION_ALARM_TRIGGER
            putExtra(TaskAlarmReceiver.EXTRA_REQUEST_CODE, alarm.requestCode)
            putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, alarm.taskId)
            putExtra(TaskAlarmReceiver.EXTRA_TITLE, alarm.taskTitle)
            putExtra(TaskAlarmReceiver.EXTRA_LABEL, alarm.label)
            putExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, alarm.useAlarmSound)
            putExtra(TaskAlarmReceiver.EXTRA_IS_ALL_DAY, alarm.isAllDaySummary)
            if (alarm.expectedDateEpochDay != null) {
                putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_DATE_EPOCH_DAY, alarm.expectedDateEpochDay)
            }
            putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_CREATED_AT_MILLIS, alarm.expectedCreatedAtMillis)
            putExtra(
                TaskAlarmReceiver.EXTRA_EXPECTED_START_MINUTE,
                alarm.expectedStartMinuteOfDay ?: TaskAlarmReceiver.NO_EXPECTED_START_MINUTE
            )
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            alarm.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return if (canExact) {
            try {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    alarm.triggerAtMillis,
                    pendingIntent
                )
                true
            } catch (_: SecurityException) {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    alarm.triggerAtMillis,
                    pendingIntent
                )
                false
            }
        } else {
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarm.triggerAtMillis,
                pendingIntent
            )
            false
        }
    }

    private fun hasActivePendingIntent(requestCode: Int): Boolean {
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            action = TaskAlarmReceiver.ACTION_ALARM_TRIGGER
        }
        return PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) != null
    }

    fun cancelAlarms(requestCodes: List<Int>) {
        requestCodes.distinct().forEach { requestCode ->
            cancelPendingIntent(requestCode)
            scheduledAlarmSnapshots.remove(requestCode)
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

        /**
         * Periodic maintenance insurance only — correctness does not depend on exact `00:00`
         * execution because reconciliation also runs on task writes, reminder fires, foreground
         * resume, boot, package replace, time/timezone changes, and exact-alarm permission updates.
         */
        fun scheduleMidnightMaintenance(context: Context) {
            val now = ZonedDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).plusMinutes(1)
            val initialDelayMillis = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(60_000L)

            val request = PeriodicWorkRequestBuilder<MidnightMaintenanceWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                MIDNIGHT_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
