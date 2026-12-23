package com.habit.app.data.repo

import com.habit.app.data.db.ScheduledAlertLogDao
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskDao
import com.habit.app.data.db.TaskDateColorDot
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.SystemAnchorFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.util.UUID

class TaskRepository(
    private val taskDao: TaskDao,
    private val alertLogDao: ScheduledAlertLogDao,
    private val onScheduleChanged: (() -> Unit)? = null
) {
    private val materializeMutex = Mutex()

    private fun notifyScheduleChanged() {
        onScheduleChanged?.invoke()
    }

    fun observeInboxUnreadCount(): Flow<Int> = taskDao.observeInboxUnreadCount()

    fun observeInboxTasks(): Flow<List<TaskWithDetails>> = taskDao.observeInboxTasks()

    fun observeTasksForDate(epochDay: Long): Flow<List<TaskWithDetails>> =
        taskDao.observeTasksForDate(epochDay)

    fun observeTaskColorDotsInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<TaskDateColorDot>> =
        taskDao.observeTaskColorDotsInRange(startEpochDay, endEpochDay)

    fun observeTaskWithDetails(taskId: Long): Flow<TaskWithDetails?> =
        taskDao.observeTaskWithDetails(taskId)

    suspend fun getTaskWithDetails(taskId: Long): TaskWithDetails? =
        taskDao.getTaskWithDetails(taskId)

    suspend fun saveTaskWithDetails(
        task: TaskEntity,
        subtasks: List<SubtaskEntity> = emptyList(),
        alerts: List<TaskAlertEntity> = emptyList()
    ): Long {
        val sanitizedTask = task.copy(
            durationMinutes = task.durationMinutes.coerceAtLeast(1)
        )
        return taskDao.upsertTaskWithDetails(
            task = sanitizedTask,
            subtasks = subtasks,
            alerts = alerts
        ).also { notifyScheduleChanged() }
    }

    suspend fun setTaskCompleted(taskId: Long, isCompleted: Boolean) {
        taskDao.setTaskCompleted(taskId, isCompleted)
        notifyScheduleChanged()
    }

    suspend fun setSubtaskCompleted(subtaskId: Long, isCompleted: Boolean) {
        taskDao.setSubtaskCompleted(subtaskId, isCompleted)
    }

    /**
     * Moves an Inbox (or existing) task onto a specific [dateEpochDay].
     * Pass `startMinuteOfDay = null` to schedule it as an All-Day task.
     */
    suspend fun scheduleTask(
        taskId: Long,
        dateEpochDay: Long,
        startMinuteOfDay: Int?
    ): Boolean {
        val existing = taskDao.getTaskWithDetails(taskId) ?: return false
        taskDao.updateTask(
            existing.task.copy(
                dateEpochDay = dateEpochDay,
                startMinuteOfDay = startMinuteOfDay?.coerceIn(0, 1439)
            )
        )
        notifyScheduleChanged()
        return true
    }

    suspend fun deleteTask(taskId: Long) {
        alertLogDao.deleteLogsForTask(taskId)
        taskDao.deleteTaskById(taskId)
        notifyScheduleChanged()
    }

    /**
     * Deletes a recurring task either for this single occurrence or for this and all future
     * occurrences (stopping earlier rows from projecting deleted future days again).
     */
    suspend fun deleteTaskWithScope(
        taskId: Long,
        scope: RecurrenceEditScope
    ) {
        val existing = taskDao.getTaskWithDetails(taskId) ?: return
        val seriesId = existing.task.recurrenceSeriesId
        val dateEpochDay = existing.task.dateEpochDay

        if (scope == RecurrenceEditScope.THIS_ONLY || seriesId == null || dateEpochDay == null) {
            deleteTask(taskId)
            return
        }

        alertLogDao.deleteLogsForSeriesFromDate(seriesId, dateEpochDay)
        taskDao.deleteSeriesFromDate(seriesId, dateEpochDay)
        taskDao.stopSeriesBeforeDate(seriesId, dateEpochDay)
        notifyScheduleChanged()
    }

    /**
     * Saves a new or edited task with full recurrence semantics:
     * - New recurring tasks materialize forward at least [horizonDays] days.
     * - Editing with [RecurrenceEditScope.THIS_ONLY] updates only the targeted row.
     * - Editing with [RecurrenceEditScope.THIS_AND_FUTURE] updates all occurrences on or after
     *   the target date (or splits into a new series if the recurrence rule or anchor date changed).
     */
    suspend fun saveTaskWithRecurrence(
        task: TaskEntity,
        subtasks: List<SubtaskEntity> = emptyList(),
        alerts: List<TaskAlertEntity> = emptyList(),
        scope: RecurrenceEditScope = RecurrenceEditScope.THIS_ONLY,
        horizonDays: Long = RecurrenceEngine.DEFAULT_HORIZON_DAYS,
        today: LocalDate = LocalDate.now()
    ): Long {
        val sanitizedTask = task.copy(
            durationMinutes = task.durationMinutes.coerceAtLeast(1)
        )

        // New task creation
        if (sanitizedTask.id == 0L) {
            val isScheduledRecurring =
                sanitizedTask.dateEpochDay != null && RecurrenceEngine.isRecurring(sanitizedTask.recurrenceRule)
            val toInsert = if (isScheduledRecurring) {
                sanitizedTask.copy(
                    recurrenceSeriesId = sanitizedTask.recurrenceSeriesId ?: UUID.randomUUID().toString()
                )
            } else {
                sanitizedTask.copy(
                    recurrenceRule = if (sanitizedTask.dateEpochDay == null) {
                        RecurrenceEngine.RULE_ONCE
                    } else {
                        sanitizedTask.recurrenceRule
                    },
                    recurrenceSeriesId = if (RecurrenceEngine.isRecurring(sanitizedTask.recurrenceRule)) {
                        sanitizedTask.recurrenceSeriesId
                    } else {
                        null
                    }
                )
            }
            val newId = taskDao.upsertTaskWithDetails(toInsert, subtasks, alerts)
            val seriesId = toInsert.recurrenceSeriesId
            val startEpochDay = toInsert.dateEpochDay
            if (isScheduledRecurring && seriesId != null && startEpochDay != null) {
                val rangeEnd = maxOf(LocalDate.ofEpochDay(startEpochDay), today).plusDays(horizonDays)
                materializeSeriesThrough(seriesId = seriesId, rangeStart = LocalDate.ofEpochDay(startEpochDay), rangeEnd = rangeEnd)
            }
            notifyScheduleChanged()
            return newId
        }

        // Editing an existing task
        val original = taskDao.getTaskWithDetails(sanitizedTask.id)
            ?: return taskDao.upsertTaskWithDetails(sanitizedTask, subtasks, alerts)

        val origSeriesId = original.task.recurrenceSeriesId
        val origDate = original.task.dateEpochDay
        val wasRecurring = origSeriesId != null && origDate != null && RecurrenceEngine.isRecurring(original.task.recurrenceRule)
        val nowRecurring = sanitizedTask.dateEpochDay != null && RecurrenceEngine.isRecurring(sanitizedTask.recurrenceRule)

        if (scope == RecurrenceEditScope.THIS_ONLY) {
            val updatedTask = sanitizedTask.copy(
                recurrenceSeriesId = if (nowRecurring) sanitizedTask.recurrenceSeriesId ?: origSeriesId else null
            )
            return taskDao.upsertTaskWithDetails(updatedTask, subtasks, alerts)
                .also { notifyScheduleChanged() }
        }

        // Scope == THIS_AND_FUTURE
        if (!wasRecurring) {
            // Converting ONCE -> recurring or editing a non-recurring task
            val assignedSeriesId = if (nowRecurring) {
                origSeriesId ?: sanitizedTask.recurrenceSeriesId ?: UUID.randomUUID().toString()
            } else {
                null
            }
            val updated = sanitizedTask.copy(recurrenceSeriesId = assignedSeriesId)
            val savedId = taskDao.upsertTaskWithDetails(updated, subtasks, alerts)
            if (nowRecurring && assignedSeriesId != null && updated.dateEpochDay != null) {
                val anchorDate = LocalDate.ofEpochDay(updated.dateEpochDay)
                val rangeEnd = maxOf(anchorDate, today).plusDays(horizonDays)
                materializeSeriesThrough(seriesId = assignedSeriesId, rangeStart = anchorDate, rangeEnd = rangeEnd)
            }
            notifyScheduleChanged()
            return savedId
        }

        // Was recurring & editing THIS_AND_FUTURE
        if (!nowRecurring) {
            // Stopping recurrence from origDate onward
            taskDao.stopSeriesBeforeDate(origSeriesId, origDate)
            alertLogDao.deleteLogsForSeriesFromDate(origSeriesId, origDate + 1L)
            taskDao.deleteSeriesAfterDate(origSeriesId, origDate)
            return taskDao.upsertTaskWithDetails(
                sanitizedTask.copy(
                    recurrenceRule = RecurrenceEngine.RULE_ONCE,
                    recurrenceSeriesId = null
                ),
                subtasks,
                alerts
            ).also { notifyScheduleChanged() }
        }

        val sameRuleAndDate = sanitizedTask.recurrenceRule == original.task.recurrenceRule &&
            sanitizedTask.dateEpochDay == original.task.dateEpochDay

        if (sameRuleAndDate) {
            // In-place update across target + all future instances in this series
            val futureItems = taskDao.getTasksWithDetailsForSeriesFromDate(origSeriesId, origDate)
            val incompleteSubtasks = subtasks.mapIndexed { index, sub ->
                sub.copy(id = 0L, taskId = 0L, isCompleted = false, sortOrder = index)
            }
            val clonedAlerts = alerts.map { it.copy(id = 0L, taskId = 0L) }

            futureItems.forEach { existingItem ->
                val isTarget = existingItem.task.id == sanitizedTask.id
                val updatedRow = existingItem.task.copy(
                    title = sanitizedTask.title,
                    iconKey = sanitizedTask.iconKey,
                    colorHex = sanitizedTask.colorHex,
                    startMinuteOfDay = sanitizedTask.startMinuteOfDay,
                    durationMinutes = sanitizedTask.durationMinutes,
                    notes = sanitizedTask.notes,
                    recurrenceRule = sanitizedTask.recurrenceRule
                )
                taskDao.upsertTaskWithDetails(
                    task = updatedRow,
                    subtasks = if (isTarget) subtasks else incompleteSubtasks,
                    alerts = if (isTarget) alerts else clonedAlerts
                )
            }
            notifyScheduleChanged()
            return sanitizedTask.id
        } else {
            // Rule or anchor date changed: stop old series before origDate, delete future rows, start a new series
            taskDao.stopSeriesBeforeDate(origSeriesId, origDate)
            alertLogDao.deleteLogsForSeriesFromDate(origSeriesId, origDate + 1L)
            taskDao.deleteSeriesAfterDate(origSeriesId, origDate)

            val newSeriesId = UUID.randomUUID().toString()
            val updatedTarget = sanitizedTask.copy(recurrenceSeriesId = newSeriesId)
            taskDao.upsertTaskWithDetails(updatedTarget, subtasks, alerts)

            val newStartEpochDay = updatedTarget.dateEpochDay
            if (newStartEpochDay != null) {
                val anchorDate = LocalDate.ofEpochDay(newStartEpochDay)
                val rangeEnd = maxOf(anchorDate, today).plusDays(horizonDays)
                materializeSeriesThrough(seriesId = newSeriesId, rangeStart = anchorDate, rangeEnd = rangeEnd)
            }
            notifyScheduleChanged()
            return updatedTarget.id
        }
    }

    /**
     * Ensures every active recurring series is materialized through at least [rangeEnd]
     * without ever creating duplicate `(recurrenceSeriesId, dateEpochDay)` rows.
     */
    suspend fun materializeRecurringThrough(
        rangeEnd: LocalDate,
        today: LocalDate = LocalDate.now(),
        nowMillis: Long = System.currentTimeMillis()
    ): Int = materializeMutex.withLock {
        val activeRows = taskDao.getAllActiveRecurringTasks()
        val grouped = activeRows.groupBy { it.recurrenceSeriesId }
        var createdCount = 0

        for ((seriesId, _) in grouped) {
            if (seriesId == null) continue
            createdCount += materializeSeriesInternal(
                seriesId = seriesId,
                rangeStart = today,
                rangeEnd = rangeEnd,
                nowMillis = nowMillis
            )
        }
        createdCount
    }

    suspend fun materializeSeriesThrough(
        seriesId: String,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = materializeMutex.withLock {
        materializeSeriesInternal(
            seriesId = seriesId,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            nowMillis = nowMillis
        )
    }

    private suspend fun materializeSeriesInternal(
        seriesId: String,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        nowMillis: Long
    ): Int {
        val existingSeriesRows = taskDao.getRecurringSeriesRows(seriesId)
        val activeRows = existingSeriesRows.filter { RecurrenceEngine.isRecurring(it.recurrenceRule) }
        if (activeRows.isEmpty()) return 0

        val existingKeys = existingSeriesRows
            .mapNotNull { row ->
                val day = row.dateEpochDay
                if (day != null) seriesId to day else null
            }
            .toSet()

        val missingInstances = RecurrenceEngine.buildMissingInstances(
            existingSeriesRows = activeRows,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            existingKeys = existingKeys,
            nowMillis = nowMillis,
            allowBackfill = false
        )
        if (missingInstances.isEmpty()) return 0

        val templateDetails = taskDao.getTaskWithDetails(activeRows.last().id)
        val templateSubtasks = templateDetails?.subtasks
            ?.sortedBy { it.sortOrder }
            ?.mapIndexed { idx, sub -> sub.copy(id = 0L, taskId = 0L, isCompleted = false, sortOrder = idx) }
            .orEmpty()
        val templateAlerts = templateDetails?.alerts
            ?.map { it.copy(id = 0L, taskId = 0L) }
            .orEmpty()

        missingInstances.forEach { instance ->
            if (templateSubtasks.isEmpty() && templateAlerts.isEmpty()) {
                taskDao.insertTask(instance)
            } else {
                taskDao.upsertTaskWithDetails(
                    task = instance,
                    subtasks = templateSubtasks,
                    alerts = templateAlerts
                )
            }
        }
        return missingInstances.size
    }

    /**
     * Updates future (today and onward) Rise and Shine / Wind Down system anchor start times.
     */
    suspend fun updateFutureSystemAnchorTimes(
        wakeUpMinuteOfDay: Int? = null,
        sleepMinuteOfDay: Int? = null,
        fromEpochDay: Long = LocalDate.now().toEpochDay()
    ) {
        if (wakeUpMinuteOfDay != null) {
            taskDao.updateSystemAnchorStartMinute(
                title = SystemAnchorFactory.RISE_AND_SHINE_TITLE,
                fromEpochDay = fromEpochDay,
                newStartMinuteOfDay = wakeUpMinuteOfDay.coerceIn(0, 1439)
            )
        }
        if (sleepMinuteOfDay != null) {
            taskDao.updateSystemAnchorStartMinute(
                title = SystemAnchorFactory.WIND_DOWN_TITLE,
                fromEpochDay = fromEpochDay,
                newStartMinuteOfDay = sleepMinuteOfDay.coerceIn(0, 1439)
            )
        }
        notifyScheduleChanged()
    }

    /**
     * Duplicates a task along with its subtasks (reset to incomplete) and alerts.
     * Duplicates are always created as non-anchor incomplete tasks.
     */
    suspend fun duplicateTask(
        taskId: Long,
        targetDateEpochDay: Long? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): Long? {
        val existing = taskDao.getTaskWithDetails(taskId) ?: return null
        val copiedTask = existing.task.copy(
            id = 0L,
            dateEpochDay = targetDateEpochDay ?: existing.task.dateEpochDay,
            isCompleted = false,
            isSystemAnchor = false,
            recurrenceSeriesId = if (existing.task.recurrenceRule != "ONCE") {
                UUID.randomUUID().toString()
            } else {
                null
            },
            createdAtMillis = nowMillis
        )
        val copiedSubtasks = existing.subtasks
            .sortedBy { it.sortOrder }
            .mapIndexed { index, subtask ->
                subtask.copy(id = 0L, taskId = 0L, isCompleted = false, sortOrder = index)
            }
        val copiedAlerts = existing.alerts.map { alert ->
            alert.copy(id = 0L, taskId = 0L)
        }
        return saveTaskWithDetails(
            task = copiedTask,
            subtasks = copiedSubtasks,
            alerts = copiedAlerts
        )
    }

    fun observeAllAlertLogs(): Flow<List<ScheduledAlertLogEntity>> = alertLogDao.observeAllLogs()

    fun observePendingAlertLogs(): Flow<List<ScheduledAlertLogEntity>> =
        alertLogDao.observePendingLogs()

    suspend fun getAlertLogsForTask(taskId: Long): List<ScheduledAlertLogEntity> =
        alertLogDao.getLogsForTask(taskId)

    suspend fun upsertAlertLogs(logs: List<ScheduledAlertLogEntity>) {
        if (logs.isNotEmpty()) {
            alertLogDao.upsertLogs(logs)
        }
    }

    suspend fun markAlertFired(requestCode: Int) {
        alertLogDao.markFired(requestCode)
    }

    suspend fun deleteAlertLogsForTask(taskId: Long) {
        alertLogDao.deleteLogsForTask(taskId)
    }

    /**
     * Seeds the two recurring daily system anchors ("Rise and Shine" and "Wind Down") once.
     * Returns true if anchors were inserted, or false if system anchors already exist.
     */
    suspend fun seedSystemAnchorsIfNeeded(
        wakeUpMinuteOfDay: Int,
        sleepMinuteOfDay: Int,
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
        nowMillis: Long = System.currentTimeMillis(),
        horizonDays: Long = RecurrenceEngine.DEFAULT_HORIZON_DAYS
    ): Boolean {
        if (taskDao.countSystemAnchors() > 0) {
            return false
        }
        val anchors = SystemAnchorFactory.createDefaultAnchors(
            wakeUpMinuteOfDay = wakeUpMinuteOfDay,
            sleepMinuteOfDay = sleepMinuteOfDay,
            todayEpochDay = todayEpochDay,
            nowMillis = nowMillis
        )
        anchors.forEach { anchor ->
            taskDao.insertTask(anchor)
        }
        if (horizonDays > 0L) {
            val startDate = LocalDate.ofEpochDay(todayEpochDay)
            materializeRecurringThrough(
                rangeEnd = startDate.plusDays(horizonDays),
                today = startDate,
                nowMillis = nowMillis + 10L
            )
        }
        return true
    }
}
