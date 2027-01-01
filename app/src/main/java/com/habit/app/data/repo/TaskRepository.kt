package com.habit.app.data.repo

import androidx.room.withTransaction
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.ScheduledAlertLogDao
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskDao
import com.habit.app.data.db.TaskDateColorDot
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.ShiftSnapshotEntry
import com.habit.app.domain.ShiftTaskUpdate
import com.habit.app.domain.SystemAnchorFactory
import com.habit.app.domain.TaskScheduleMode
import com.habit.app.domain.TaskValidator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.util.UUID

class TaskRepository(
    private val taskDao: TaskDao,
    private val alertLogDao: ScheduledAlertLogDao,
    private val onScheduleChanged: (() -> Unit)? = null,
    private val onCancelAlarmRequestCodes: ((List<Int>) -> Unit)? = null,
    private val database: AppDatabase? = null,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val onScheduleChangedWithRecurrence: ((Boolean) -> Unit)? = null
) {
    private val materializeMutex = Mutex()

    private suspend fun <T> runInTransaction(block: suspend () -> T): T {
        val db = database
        return if (db != null) db.withTransaction(block) else block()
    }

    private fun notifyScheduleChanged(needsRecurrenceMaterialization: Boolean = false) {
        onScheduleChangedWithRecurrence?.invoke(needsRecurrenceMaterialization)
        onScheduleChanged?.invoke()
    }

    private suspend fun cancelAndDeleteAlertLogsForTask(taskId: Long) {
        val logs = alertLogDao.getLogsForTask(taskId)
        val requestCodes = logs.map { it.requestCode }
        if (requestCodes.isNotEmpty()) {
            onCancelAlarmRequestCodes?.invoke(requestCodes)
        }
        alertLogDao.deleteLogsForTask(taskId)
    }

    private suspend fun cancelAndDeleteAlertLogsForSeriesFromDate(
        seriesId: String,
        fromEpochDay: Long
    ) {
        val requestCodes = alertLogDao.getRequestCodesForSeriesFromDate(seriesId, fromEpochDay)
        if (requestCodes.isNotEmpty()) {
            onCancelAlarmRequestCodes?.invoke(requestCodes)
        }
        alertLogDao.deleteLogsForSeriesFromDate(seriesId, fromEpochDay)
    }

    private suspend fun recordSeriesHighWater(seriesId: String, epochDay: Long) {
        userPreferencesRepository?.recordSeriesHighWaterEpochDay(seriesId, epochDay)
    }

    private suspend fun cleanupHighWaterIfSeriesInactive(seriesId: String) {
        val prefsRepo = userPreferencesRepository ?: return
        val hasActiveRows = taskDao.getRecurringSeriesRows(seriesId)
            .any { RecurrenceEngine.isRecurring(it.recurrenceRule) }
        if (!hasActiveRows) {
            prefsRepo.removeSeriesHighWaterEpochDay(seriesId)
        }
    }

    private suspend fun ensureNoDuplicateSeriesOccurrence(task: TaskEntity) {
        val seriesId = task.recurrenceSeriesId ?: return
        val epochDay = task.dateEpochDay ?: return
        val conflictCount = taskDao.countSeriesRowsOnDate(
            seriesId = seriesId,
            dateEpochDay = epochDay,
            excludeTaskId = task.id
        )
        if (conflictCount > 0) {
            throw IllegalArgumentException(
                "Duplicate recurring task occurrence for series '$seriesId' on epoch day $epochDay."
            )
        }
    }

    fun observeInboxUnreadCount(): Flow<Int> = taskDao.observeInboxUnreadCount()

    fun observeInboxTasks(): Flow<List<TaskWithDetails>> = taskDao.observeInboxTasks()

    fun observeTasksForDate(epochDay: Long): Flow<List<TaskWithDetails>> =
        taskDao.observeTasksForDate(epochDay)

    fun observeTasksInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<TaskWithDetails>> =
        taskDao.observeTasksInRange(startEpochDay, endEpochDay)

    /**
     * Observes tasks across `[epochDay - 1, epochDay]` so overnight tasks spanning midnight
     * can project cleanly into [epochDay] without duplicating database rows.
     */
    fun observeTasksForDateWithOvernight(epochDay: Long): Flow<List<TaskWithDetails>> =
        taskDao.observeTasksInRange(
            startEpochDay = epochDay - 1L,
            endEpochDay = epochDay
        )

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
        val validatedTask = TaskValidator.validateAndNormalize(task)
        ensureNoDuplicateSeriesOccurrence(validatedTask)
        val savedId = taskDao.upsertTaskWithDetails(
            task = validatedTask,
            subtasks = subtasks,
            alerts = alerts
        )
        if (validatedTask.id != 0L && validatedTask.dateEpochDay == null) {
            cancelAndDeleteAlertLogsForTask(savedId)
        }
        notifyScheduleChanged(
            needsRecurrenceMaterialization = RecurrenceEngine.isRecurring(validatedTask.recurrenceRule)
        )
        return savedId
    }

    suspend fun setTaskCompleted(
        taskId: Long,
        isCompleted: Boolean,
        notifyScheduleChanged: Boolean = true
    ) {
        taskDao.setTaskCompleted(taskId, isCompleted)
        if (isCompleted) {
            cancelAndDeleteAlertLogsForTask(taskId)
        }
        if (notifyScheduleChanged) {
            notifyScheduleChanged(needsRecurrenceMaterialization = false)
        }
    }

    suspend fun setSubtaskCompleted(subtaskId: Long, isCompleted: Boolean) {
        taskDao.setSubtaskCompleted(subtaskId, isCompleted)
    }

    /**
     * Moves an Inbox (or existing) task onto a specific [dateEpochDay].
     * Pass `startMinuteOfDay = null` to schedule it as an All-Day task.
     * When scheduling an Inbox task onto a timed slot with no existing alerts, attaches
     * the user's enabled Default Alerts from [UserPreferencesRepository].
     */
    suspend fun scheduleTask(
        taskId: Long,
        dateEpochDay: Long,
        startMinuteOfDay: Int?
    ): Boolean {
        val existing = taskDao.getTaskWithDetails(taskId) ?: return false
        val wasInbox = existing.task.dateEpochDay == null
        val isTimed = startMinuteOfDay != null
        val mode = if (isTimed) TaskScheduleMode.TIMED else TaskScheduleMode.ALL_DAY
        val converted = TaskValidator.normalizeForMode(
            task = existing.task,
            mode = mode,
            dateEpochDay = dateEpochDay,
            startMinuteOfDay = startMinuteOfDay
        )
        ensureNoDuplicateSeriesOccurrence(converted)

        val defaultAlerts = if (wasInbox && isTimed && existing.alerts.isEmpty()) {
            val prefs = userPreferencesRepository?.preferencesFlow?.first()
            if (prefs != null && prefs.defaultAlertsEnabled) {
                AlertFormatting.buildDefaultAlerts(prefs).map { alert ->
                    alert.copy(id = 0L, taskId = taskId)
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        runInTransaction {
            taskDao.updateTask(converted)
            if (defaultAlerts.isNotEmpty()) {
                taskDao.insertAlerts(defaultAlerts)
            }
        }
        notifyScheduleChanged(
            needsRecurrenceMaterialization = RecurrenceEngine.isRecurring(converted.recurrenceRule)
        )
        return true
    }

    /**
     * Moves a task to Inbox, atomically clearing `dateEpochDay`, `startMinuteOfDay`,
     * recurrence fields, and canceling any pending alarms.
     */
    suspend fun moveToInbox(taskId: Long): Boolean =
        convertTaskMode(
            taskId = taskId,
            mode = TaskScheduleMode.INBOX
        )

    /**
     * Converts an existing task between [TaskScheduleMode.TIMED], [TaskScheduleMode.ALL_DAY],
     * and [TaskScheduleMode.INBOX], clearing incompatible fields and validating invariants.
     */
    suspend fun convertTaskMode(
        taskId: Long,
        mode: TaskScheduleMode,
        dateEpochDay: Long? = null,
        startMinuteOfDay: Int? = null
    ): Boolean {
        val existing = taskDao.getTaskWithDetails(taskId) ?: return false
        val targetDate = when (mode) {
            TaskScheduleMode.INBOX -> null
            TaskScheduleMode.ALL_DAY, TaskScheduleMode.TIMED -> dateEpochDay ?: existing.task.dateEpochDay
        }
        val targetStart = when (mode) {
            TaskScheduleMode.INBOX, TaskScheduleMode.ALL_DAY -> null
            TaskScheduleMode.TIMED -> startMinuteOfDay ?: existing.task.startMinuteOfDay
        }
        val converted = TaskValidator.normalizeForMode(
            task = existing.task,
            mode = mode,
            dateEpochDay = targetDate,
            startMinuteOfDay = targetStart
        )
        val origSeriesId = existing.task.recurrenceSeriesId
        val origDate = existing.task.dateEpochDay
        val wasRecurring = origSeriesId != null && origDate != null &&
            RecurrenceEngine.isRecurring(existing.task.recurrenceRule)
        if (mode == TaskScheduleMode.INBOX && wasRecurring) {
            recordSeriesHighWater(origSeriesId, origDate)
        }
        ensureNoDuplicateSeriesOccurrence(converted)
        taskDao.updateTask(converted)
        if (mode == TaskScheduleMode.INBOX) {
            cancelAndDeleteAlertLogsForTask(taskId)
            if (wasRecurring) {
                cleanupHighWaterIfSeriesInactive(origSeriesId)
            }
        }
        notifyScheduleChanged(
            needsRecurrenceMaterialization = RecurrenceEngine.isRecurring(converted.recurrenceRule)
        )
        return true
    }

    suspend fun deleteTask(taskId: Long) {
        val existing = taskDao.getTaskWithDetails(taskId)?.task
        val seriesId = existing?.recurrenceSeriesId
        val dateEpochDay = existing?.dateEpochDay
        if (seriesId != null && dateEpochDay != null && RecurrenceEngine.isRecurring(existing.recurrenceRule)) {
            recordSeriesHighWater(seriesId, dateEpochDay)
        }
        cancelAndDeleteAlertLogsForTask(taskId)
        taskDao.deleteTaskById(taskId)
        if (seriesId != null) {
            cleanupHighWaterIfSeriesInactive(seriesId)
        }
        notifyScheduleChanged()
    }

    /**
     * Atomically captures the previous `(taskId, dateEpochDay, startMinuteOfDay)` snapshot
     * and applies all [updates] inside a single Room transaction, then reconciles alarms.
     */
    suspend fun applyTaskShifts(updates: List<ShiftTaskUpdate>): List<ShiftSnapshotEntry> {
        if (updates.isEmpty()) return emptyList()
        updates.forEach { update ->
            require(update.newStartMinuteOfDay in TaskValidator.MIN_START_MINUTE..TaskValidator.MAX_START_MINUTE) {
                "newStartMinuteOfDay must be in ${TaskValidator.MIN_START_MINUTE}..${TaskValidator.MAX_START_MINUTE}, got ${update.newStartMinuteOfDay}."
            }
        }
        val snapshot = mutableListOf<ShiftSnapshotEntry>()
        runInTransaction {
            updates.forEach { update ->
                val existing = taskDao.getTaskWithDetails(update.taskId)?.task ?: return@forEach
                val oldDate = existing.dateEpochDay ?: return@forEach
                val oldStart = existing.startMinuteOfDay ?: return@forEach
                if (update.newDateEpochDay != oldDate && existing.recurrenceSeriesId != null) {
                    ensureNoDuplicateSeriesOccurrence(
                        existing.copy(
                            dateEpochDay = update.newDateEpochDay,
                            startMinuteOfDay = update.newStartMinuteOfDay
                        )
                    )
                }
                snapshot.add(
                    ShiftSnapshotEntry(
                        taskId = existing.id,
                        dateEpochDay = oldDate,
                        startMinuteOfDay = oldStart
                    )
                )
                taskDao.updateTaskSchedule(
                    taskId = existing.id,
                    dateEpochDay = update.newDateEpochDay,
                    startMinuteOfDay = update.newStartMinuteOfDay
                )
            }
        }
        notifyScheduleChanged()
        return snapshot
    }

    /**
     * Restores exact previous `(dateEpochDay, startMinuteOfDay)` values from [snapshot]
     * inside a single Room transaction and re-reconciles alarms.
     */
    suspend fun restoreTaskShifts(snapshot: List<ShiftSnapshotEntry>) {
        if (snapshot.isEmpty()) return
        snapshot.forEach { entry ->
            require(entry.startMinuteOfDay in TaskValidator.MIN_START_MINUTE..TaskValidator.MAX_START_MINUTE) {
                "startMinuteOfDay must be in ${TaskValidator.MIN_START_MINUTE}..${TaskValidator.MAX_START_MINUTE}, got ${entry.startMinuteOfDay}."
            }
        }
        runInTransaction {
            snapshot.forEach { entry ->
                taskDao.updateTaskSchedule(
                    taskId = entry.taskId,
                    dateEpochDay = entry.dateEpochDay,
                    startMinuteOfDay = entry.startMinuteOfDay
                )
            }
        }
        notifyScheduleChanged()
    }

    /**
     * Restores a previously deleted single task along with its subtasks and alerts inside
     * a single Room transaction, preserving the original task ID when available.
     */
    suspend fun restoreDeletedTask(details: TaskWithDetails): Long {
        val validatedTask = TaskValidator.validateAndNormalize(details.task)
        ensureNoDuplicateSeriesOccurrence(validatedTask)
        val restoredId = runInTransaction {
            val insertedId = taskDao.insertTask(validatedTask)
            if (details.subtasks.isNotEmpty()) {
                taskDao.insertSubtasks(
                    details.subtasks.sortedBy { it.sortOrder }.mapIndexed { index, sub ->
                        sub.copy(id = 0L, taskId = insertedId, sortOrder = index)
                    }
                )
            }
            if (details.alerts.isNotEmpty()) {
                taskDao.insertAlerts(
                    details.alerts.map { alert ->
                        alert.copy(id = 0L, taskId = insertedId)
                    }
                )
            }
            insertedId
        }
        notifyScheduleChanged(
            needsRecurrenceMaterialization = RecurrenceEngine.isRecurring(validatedTask.recurrenceRule)
        )
        return restoredId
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

        cancelAndDeleteAlertLogsForSeriesFromDate(seriesId, dateEpochDay)
        taskDao.deleteSeriesFromDate(seriesId, dateEpochDay)
        taskDao.stopSeriesBeforeDate(seriesId, dateEpochDay)
        cleanupHighWaterIfSeriesInactive(seriesId)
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
        // Assign a fresh seriesId only when creating a new recurring task with null seriesId
        // (explicitly blank seriesIds are rejected by TaskValidator).
        val preparedInput = if (
            task.dateEpochDay != null &&
            RecurrenceEngine.isRecurring(task.recurrenceRule.trim().uppercase()) &&
            task.recurrenceSeriesId == null
        ) {
            task.copy(recurrenceSeriesId = UUID.randomUUID().toString())
        } else {
            task
        }

        val validatedTask = TaskValidator.validateAndNormalize(preparedInput)

        // New task creation
        if (validatedTask.id == 0L) {
            val isScheduledRecurring =
                validatedTask.dateEpochDay != null && RecurrenceEngine.isRecurring(validatedTask.recurrenceRule)
            val toInsert = if (isScheduledRecurring) {
                validatedTask
            } else {
                validatedTask.copy(recurrenceSeriesId = null)
            }
            ensureNoDuplicateSeriesOccurrence(toInsert)
            val newId = taskDao.upsertTaskWithDetails(toInsert, subtasks, alerts)
            val seriesId = toInsert.recurrenceSeriesId
            val startEpochDay = toInsert.dateEpochDay
            if (isScheduledRecurring && seriesId != null && startEpochDay != null) {
                recordSeriesHighWater(seriesId, startEpochDay)
                val rangeEnd = maxOf(LocalDate.ofEpochDay(startEpochDay), today).plusDays(horizonDays)
                materializeSeriesThrough(
                    seriesId = seriesId,
                    rangeStart = LocalDate.ofEpochDay(startEpochDay),
                    rangeEnd = rangeEnd
                )
            }
            notifyScheduleChanged()
            return newId
        }

        // Editing an existing task
        val original = taskDao.getTaskWithDetails(validatedTask.id)
        if (original == null) {
            ensureNoDuplicateSeriesOccurrence(validatedTask)
            return taskDao.upsertTaskWithDetails(validatedTask, subtasks, alerts)
                .also {
                    notifyScheduleChanged(
                        needsRecurrenceMaterialization = RecurrenceEngine.isRecurring(validatedTask.recurrenceRule)
                    )
                }
        }

        val origSeriesId = original.task.recurrenceSeriesId
        val origDate = original.task.dateEpochDay
        val wasRecurring = origSeriesId != null && origDate != null &&
            RecurrenceEngine.isRecurring(original.task.recurrenceRule)
        val nowInbox = validatedTask.dateEpochDay == null
        val nowRecurring = !nowInbox && RecurrenceEngine.isRecurring(validatedTask.recurrenceRule)

        if (nowInbox) {
            val inboxTask = TaskValidator.normalizeForMode(
                task = validatedTask,
                mode = TaskScheduleMode.INBOX
            )
            if (wasRecurring && scope == RecurrenceEditScope.THIS_AND_FUTURE) {
                taskDao.stopSeriesBeforeDate(origSeriesId, origDate)
                cancelAndDeleteAlertLogsForSeriesFromDate(origSeriesId, origDate + 1L)
                taskDao.deleteSeriesAfterDate(origSeriesId, origDate)
            } else if (wasRecurring) {
                recordSeriesHighWater(origSeriesId, origDate)
            }
            cancelAndDeleteAlertLogsForTask(inboxTask.id)
            val savedId = taskDao.upsertTaskWithDetails(inboxTask, subtasks, alerts)
            if (wasRecurring) {
                cleanupHighWaterIfSeriesInactive(origSeriesId)
            }
            notifyScheduleChanged()
            return savedId
        }

        if (scope == RecurrenceEditScope.THIS_ONLY) {
            if (wasRecurring) {
                recordSeriesHighWater(origSeriesId, origDate)
                val detachedTask = TaskValidator.validateAndNormalize(
                    validatedTask.copy(
                        recurrenceRule = RecurrenceEngine.RULE_ONCE,
                        recurrenceSeriesId = null
                    )
                )
                val savedId = taskDao.upsertTaskWithDetails(detachedTask, subtasks, alerts)
                cleanupHighWaterIfSeriesInactive(origSeriesId)
                notifyScheduleChanged()
                return savedId
            }
            val updatedTask = TaskValidator.validateAndNormalize(
                validatedTask.copy(
                    recurrenceSeriesId = if (nowRecurring) {
                        validatedTask.recurrenceSeriesId ?: origSeriesId
                    } else {
                        null
                    }
                )
            )
            ensureNoDuplicateSeriesOccurrence(updatedTask)
            return taskDao.upsertTaskWithDetails(updatedTask, subtasks, alerts)
                .also { notifyScheduleChanged(needsRecurrenceMaterialization = nowRecurring) }
        }

        // Scope == THIS_AND_FUTURE
        if (!wasRecurring) {
            val assignedSeriesId = if (nowRecurring) {
                origSeriesId ?: validatedTask.recurrenceSeriesId ?: UUID.randomUUID().toString()
            } else {
                null
            }
            val updated = TaskValidator.validateAndNormalize(
                validatedTask.copy(recurrenceSeriesId = assignedSeriesId)
            )
            ensureNoDuplicateSeriesOccurrence(updated)
            val savedId = taskDao.upsertTaskWithDetails(updated, subtasks, alerts)
            if (nowRecurring && assignedSeriesId != null && updated.dateEpochDay != null) {
                val anchorDate = LocalDate.ofEpochDay(updated.dateEpochDay)
                val rangeEnd = maxOf(anchorDate, today).plusDays(horizonDays)
                materializeSeriesThrough(
                    seriesId = assignedSeriesId,
                    rangeStart = anchorDate,
                    rangeEnd = rangeEnd
                )
            }
            notifyScheduleChanged()
            return savedId
        }

        // Was recurring & editing THIS_AND_FUTURE
        if (!nowRecurring) {
            taskDao.stopSeriesBeforeDate(origSeriesId, origDate)
            cancelAndDeleteAlertLogsForSeriesFromDate(origSeriesId, origDate + 1L)
            taskDao.deleteSeriesAfterDate(origSeriesId, origDate)
            cleanupHighWaterIfSeriesInactive(origSeriesId)
            val stopped = TaskValidator.validateAndNormalize(
                validatedTask.copy(
                    recurrenceRule = RecurrenceEngine.RULE_ONCE,
                    recurrenceSeriesId = null
                )
            )
            return taskDao.upsertTaskWithDetails(stopped, subtasks, alerts)
                .also { notifyScheduleChanged() }
        }

        val sameRuleAndDate = validatedTask.recurrenceRule == original.task.recurrenceRule &&
            validatedTask.dateEpochDay == original.task.dateEpochDay

        if (sameRuleAndDate) {
            val futureItems = taskDao.getTasksWithDetailsForSeriesFromDate(origSeriesId, origDate)
            val incompleteSubtasks = subtasks.mapIndexed { index, sub ->
                sub.copy(id = 0L, taskId = 0L, isCompleted = false, sortOrder = index)
            }
            val clonedAlerts = alerts.map { it.copy(id = 0L, taskId = 0L) }

            futureItems.forEach { existingItem ->
                val isTarget = existingItem.task.id == validatedTask.id
                val updatedRow = TaskValidator.validateAndNormalize(
                    existingItem.task.copy(
                        title = validatedTask.title,
                        iconKey = validatedTask.iconKey,
                        colorHex = validatedTask.colorHex,
                        startMinuteOfDay = validatedTask.startMinuteOfDay,
                        durationMinutes = validatedTask.durationMinutes,
                        notes = validatedTask.notes,
                        recurrenceRule = validatedTask.recurrenceRule
                    )
                )
                taskDao.upsertTaskWithDetails(
                    task = updatedRow,
                    subtasks = if (isTarget) subtasks else incompleteSubtasks,
                    alerts = if (isTarget) alerts else clonedAlerts
                )
            }
            notifyScheduleChanged()
            return validatedTask.id
        } else {
            taskDao.stopSeriesBeforeDate(origSeriesId, origDate)
            cancelAndDeleteAlertLogsForSeriesFromDate(origSeriesId, origDate + 1L)
            taskDao.deleteSeriesAfterDate(origSeriesId, origDate)
            cleanupHighWaterIfSeriesInactive(origSeriesId)

            val newSeriesId = UUID.randomUUID().toString()
            val updatedTarget = TaskValidator.validateAndNormalize(
                validatedTask.copy(recurrenceSeriesId = newSeriesId)
            )
            ensureNoDuplicateSeriesOccurrence(updatedTarget)
            taskDao.upsertTaskWithDetails(updatedTarget, subtasks, alerts)

            val newStartEpochDay = updatedTarget.dateEpochDay
            if (newStartEpochDay != null) {
                recordSeriesHighWater(newSeriesId, newStartEpochDay)
                val anchorDate = LocalDate.ofEpochDay(newStartEpochDay)
                val rangeEnd = maxOf(anchorDate, today).plusDays(horizonDays)
                materializeSeriesThrough(
                    seriesId = newSeriesId,
                    rangeStart = anchorDate,
                    rangeEnd = rangeEnd
                )
            }
            notifyScheduleChanged()
            return updatedTarget.id
        }
    }

    /**
     * Ensures every active recurring series is materialized through at least [rangeEnd]
     * without ever creating duplicate `(recurrenceSeriesId, dateEpochDay)` rows.
     *
     * Executes in a single batched pass within Room Schema v1:
     * 1. One query loads all recurring series rows (both active and stopped `ONCE` rows).
     * 2. One DataStore read loads all series high-water marks.
     * 3. In-memory grouping, projection, validation, and deduplication compute missing rows.
     * 4. At most one batched query loads template subtasks/alerts for series with new rows.
     * 5. One Room transaction bulk-inserts all new tasks, subtasks, and alerts.
     * 6. At most one DataStore write persists increased high-water marks after commit.
     */
    suspend fun materializeRecurringThrough(
        rangeEnd: LocalDate,
        today: LocalDate = LocalDate.now(),
        nowMillis: Long = System.currentTimeMillis()
    ): Int = materializeMutex.withLock {
        val allSeriesRows = taskDao.getAllRecurringSeriesRows()
        if (allSeriesRows.isEmpty()) return@withLock 0

        val storedHighWaterMap = userPreferencesRepository?.getSeriesHighWaterEpochDays().orEmpty()
        val rowsBySeries = linkedMapOf<String, MutableList<TaskEntity>>()
        allSeriesRows.forEach { row ->
            val seriesId = row.recurrenceSeriesId ?: return@forEach
            rowsBySeries.getOrPut(seriesId) { mutableListOf() }.add(row)
        }
        materializeSeriesBatchInternal(
            rowsBySeries = rowsBySeries,
            storedHighWaterMap = storedHighWaterMap,
            rangeStart = today,
            rangeEnd = rangeEnd,
            nowMillis = nowMillis,
            skipMalformedSeries = true
        )
    }

    suspend fun materializeSeriesThrough(
        seriesId: String,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = materializeMutex.withLock {
        val existingSeriesRows = taskDao.getRecurringSeriesRows(seriesId)
        if (existingSeriesRows.isEmpty()) return@withLock 0
        val storedHighWater = userPreferencesRepository?.getSeriesHighWaterEpochDay(seriesId)
        val highWaterMap = if (storedHighWater != null) mapOf(seriesId to storedHighWater) else emptyMap()
        materializeSeriesBatchInternal(
            rowsBySeries = mapOf(seriesId to existingSeriesRows),
            storedHighWaterMap = highWaterMap,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            nowMillis = nowMillis,
            skipMalformedSeries = false
        )
    }

    private data class PendingSeriesMaterialization(
        val seriesId: String,
        val templateTaskId: Long,
        val instances: List<TaskEntity>
    )

    private suspend fun materializeSeriesBatchInternal(
        rowsBySeries: Map<String, List<TaskEntity>>,
        storedHighWaterMap: Map<String, Long>,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        nowMillis: Long,
        skipMalformedSeries: Boolean = false
    ): Int {
        val pendingBySeries = mutableListOf<PendingSeriesMaterialization>()
        val highWaterUpdates = linkedMapOf<String, Long>()

        for ((seriesId, existingSeriesRows) in rowsBySeries) {
            try {
                val activeRows = existingSeriesRows
                    .filter {
                        val epochDay = it.dateEpochDay
                        epochDay != null &&
                            TaskValidator.isValidEpochDay(epochDay) &&
                            RecurrenceEngine.isRecurring(it.recurrenceRule)
                    }
                    .sortedBy { it.dateEpochDay }
                if (activeRows.isEmpty()) continue

                val existingKeys = existingSeriesRows
                    .mapNotNull { row ->
                        val day = row.dateEpochDay
                        if (day != null) seriesId to day else null
                    }
                    .toMutableSet()

                val storedHighWater = storedHighWaterMap[seriesId]
                val maxExistingEpochDay = activeRows.mapNotNull { it.dateEpochDay }.maxOrNull()

                val missingInstances = RecurrenceEngine.buildMissingInstances(
                    existingSeriesRows = activeRows,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd,
                    existingKeys = existingKeys,
                    nowMillis = nowMillis,
                    allowBackfill = false,
                    storedHighWaterEpochDay = storedHighWater
                )
                if (missingInstances.isEmpty()) {
                    if (maxExistingEpochDay != null && (storedHighWater == null || maxExistingEpochDay > storedHighWater)) {
                        highWaterUpdates[seriesId] = maxExistingEpochDay
                    }
                    continue
                }

                val acceptedInstances = mutableListOf<TaskEntity>()
                var highestMaterializedEpochDay = maxExistingEpochDay
                missingInstances.forEach { instance ->
                    val validated = TaskValidator.validateAndNormalize(instance)
                    val key = validated.recurrenceSeriesId?.let { sid ->
                        validated.dateEpochDay?.let { day -> sid to day }
                    }
                    if (key != null && !existingKeys.add(key)) {
                        return@forEach
                    }
                    acceptedInstances.add(validated)
                    val insertedDay = validated.dateEpochDay
                    if (insertedDay != null && (highestMaterializedEpochDay == null || insertedDay > highestMaterializedEpochDay!!)) {
                        highestMaterializedEpochDay = insertedDay
                    }
                }

                if (acceptedInstances.isNotEmpty()) {
                    pendingBySeries.add(
                        PendingSeriesMaterialization(
                            seriesId = seriesId,
                            templateTaskId = activeRows.last().id,
                            instances = acceptedInstances
                        )
                    )
                }
                val finalHighWater = highestMaterializedEpochDay
                if (finalHighWater != null && (storedHighWater == null || finalHighWater > storedHighWater)) {
                    highWaterUpdates[seriesId] = finalHighWater
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!skipMalformedSeries) throw e
                // Skip malformed series rows so a single corrupted series cannot block or crash sync.
            }
        }

        var insertedCount = 0
        if (pendingBySeries.isNotEmpty()) {
            val templateIds = pendingBySeries.map { it.templateTaskId }.distinct()
            val templateDetailsById = templateIds
                .chunked(TEMPLATE_BATCH_CHUNK_SIZE)
                .flatMap { chunk -> taskDao.getTasksWithDetailsByIds(chunk) }
                .associateBy { it.task.id }

            val tasksToInsert = mutableListOf<TaskEntity>()
            val templateSubtasksPerTask = mutableListOf<List<SubtaskEntity>>()
            val templateAlertsPerTask = mutableListOf<List<TaskAlertEntity>>()

            pendingBySeries.forEach { pending ->
                val templateDetails = templateDetailsById[pending.templateTaskId]
                val templateSubtasks = templateDetails?.subtasks
                    ?.sortedBy { it.sortOrder }
                    ?.mapIndexed { idx, sub ->
                        sub.copy(id = 0L, taskId = 0L, isCompleted = false, sortOrder = idx)
                    }
                    .orEmpty()
                val templateAlerts = templateDetails?.alerts
                    ?.map { it.copy(id = 0L, taskId = 0L) }
                    .orEmpty()

                pending.instances.forEach { instance ->
                    tasksToInsert.add(instance)
                    templateSubtasksPerTask.add(templateSubtasks)
                    templateAlertsPerTask.add(templateAlerts)
                }
            }

            runInTransaction {
                val insertedIds = taskDao.insertTasks(tasksToInsert)
                val subtasksToInsert = mutableListOf<SubtaskEntity>()
                val alertsToInsert = mutableListOf<TaskAlertEntity>()

                insertedIds.forEachIndexed { index, insertedTaskId ->
                    templateSubtasksPerTask[index].forEach { sub ->
                        subtasksToInsert.add(sub.copy(id = 0L, taskId = insertedTaskId))
                    }
                    templateAlertsPerTask[index].forEach { alert ->
                        alertsToInsert.add(alert.copy(id = 0L, taskId = insertedTaskId))
                    }
                }

                if (subtasksToInsert.isNotEmpty()) {
                    taskDao.insertSubtasks(subtasksToInsert)
                }
                if (alertsToInsert.isNotEmpty()) {
                    taskDao.insertAlerts(alertsToInsert)
                }
            }
            insertedCount = tasksToInsert.size
        }

        if (highWaterUpdates.isNotEmpty()) {
            userPreferencesRepository?.recordSeriesHighWaterEpochDays(highWaterUpdates)
        }
        return insertedCount
    }

    private companion object {
        const val TEMPLATE_BATCH_CHUNK_SIZE = 500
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
            require(wakeUpMinuteOfDay in TaskValidator.MIN_START_MINUTE..TaskValidator.MAX_START_MINUTE) {
                "wakeUpMinuteOfDay must be in ${TaskValidator.MIN_START_MINUTE}..${TaskValidator.MAX_START_MINUTE}, got $wakeUpMinuteOfDay."
            }
            taskDao.updateSystemAnchorStartMinute(
                seriesId = SystemAnchorFactory.WAKE_ANCHOR_SERIES_ID,
                otherSeriesId = SystemAnchorFactory.SLEEP_ANCHOR_SERIES_ID,
                fallbackIconKey = SystemAnchorFactory.WAKE_ANCHOR_ICON_KEY,
                fallbackTitle = SystemAnchorFactory.RISE_AND_SHINE_TITLE,
                otherFallbackTitle = SystemAnchorFactory.WIND_DOWN_TITLE,
                fromEpochDay = fromEpochDay,
                newStartMinuteOfDay = wakeUpMinuteOfDay
            )
        }
        if (sleepMinuteOfDay != null) {
            require(sleepMinuteOfDay in TaskValidator.MIN_START_MINUTE..TaskValidator.MAX_START_MINUTE) {
                "sleepMinuteOfDay must be in ${TaskValidator.MIN_START_MINUTE}..${TaskValidator.MAX_START_MINUTE}, got $sleepMinuteOfDay."
            }
            taskDao.updateSystemAnchorStartMinute(
                seriesId = SystemAnchorFactory.SLEEP_ANCHOR_SERIES_ID,
                otherSeriesId = SystemAnchorFactory.WAKE_ANCHOR_SERIES_ID,
                fallbackIconKey = SystemAnchorFactory.SLEEP_ANCHOR_ICON_KEY,
                fallbackTitle = SystemAnchorFactory.WIND_DOWN_TITLE,
                otherFallbackTitle = SystemAnchorFactory.RISE_AND_SHINE_TITLE,
                fromEpochDay = fromEpochDay,
                newStartMinuteOfDay = sleepMinuteOfDay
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
        val copiedTask = TaskValidator.validateAndNormalize(
            existing.task.copy(
                id = 0L,
                dateEpochDay = targetDateEpochDay ?: existing.task.dateEpochDay,
                isCompleted = false,
                isSystemAnchor = false,
                recurrenceRule = RecurrenceEngine.RULE_ONCE,
                recurrenceSeriesId = null,
                createdAtMillis = nowMillis
            )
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
        cancelAndDeleteAlertLogsForTask(taskId)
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
        ).map { TaskValidator.validateAndNormalize(it) }

        TaskValidator.assertNoDuplicateSeriesOccurrence(anchors)
        anchors.forEach { anchor ->
            ensureNoDuplicateSeriesOccurrence(anchor)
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
