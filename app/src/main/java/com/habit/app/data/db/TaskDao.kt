package com.habit.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class TaskDateColorDot(
    val dateEpochDay: Long,
    val colorHex: String
)

@Dao
interface TaskDao {

    @Query("SELECT COUNT(*) FROM tasks WHERE dateEpochDay IS NULL AND isCompleted = 0")
    fun observeInboxUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM tasks WHERE isSystemAnchor = 1")
    suspend fun countSystemAnchors(): Int

    @Query(
        """
        SELECT dateEpochDay, colorHex
        FROM tasks
        WHERE dateEpochDay BETWEEN :startEpochDay AND :endEpochDay
        ORDER BY
            dateEpochDay ASC,
            CASE WHEN startMinuteOfDay IS NULL THEN 0 ELSE 1 END ASC,
            startMinuteOfDay ASC,
            createdAtMillis ASC
        """
    )
    fun observeTaskColorDotsInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<TaskDateColorDot>>

    @Transaction
    @Query(
        """
        SELECT * FROM tasks
        WHERE dateEpochDay IS NULL
        ORDER BY isCompleted ASC, createdAtMillis DESC
        """
    )
    fun observeInboxTasks(): Flow<List<TaskWithDetails>>

    @Transaction
    @Query(
        """
        SELECT * FROM tasks
        WHERE dateEpochDay = :epochDay
        ORDER BY
            dateEpochDay ASC,
            CASE WHEN startMinuteOfDay IS NULL THEN 0 ELSE 1 END ASC,
            startMinuteOfDay ASC,
            createdAtMillis ASC
        """
    )
    fun observeTasksForDate(epochDay: Long): Flow<List<TaskWithDetails>>

    @Transaction
    @Query(
        """
        SELECT * FROM tasks
        WHERE dateEpochDay BETWEEN :startEpochDay AND :endEpochDay
        ORDER BY
            dateEpochDay ASC,
            CASE WHEN startMinuteOfDay IS NULL THEN 0 ELSE 1 END ASC,
            startMinuteOfDay ASC,
            createdAtMillis ASC
        """
    )
    fun observeTasksInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<TaskWithDetails>>

    @Transaction
    @Query(
        """
        SELECT * FROM tasks
        WHERE dateEpochDay BETWEEN :startEpochDay AND :endEpochDay
        ORDER BY dateEpochDay ASC, startMinuteOfDay ASC
        """
    )
    suspend fun getTasksWithDetailsInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): List<TaskWithDetails>

    @Transaction
    @Query("SELECT * FROM tasks WHERE id = :taskId")
    fun observeTaskWithDetails(taskId: Long): Flow<TaskWithDetails?>

    @Transaction
    @Query("SELECT * FROM tasks WHERE id = :taskId")
    suspend fun getTaskWithDetails(taskId: Long): TaskWithDetails?

    @Transaction
    @Query("SELECT * FROM tasks WHERE id IN (:taskIds)")
    suspend fun getTasksWithDetailsByIds(taskIds: List<Long>): List<TaskWithDetails>

    @Transaction
    @Query("SELECT * FROM tasks ORDER BY id ASC")
    suspend fun getAllTasksWithDetails(): List<TaskWithDetails>

    @Query("DELETE FROM tasks")
    suspend fun deleteAllTasks()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasks(tasks: List<TaskEntity>): List<Long>

    @Update
    suspend fun updateTask(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: Long)

    @Query("UPDATE tasks SET isCompleted = :isCompleted WHERE id = :taskId")
    suspend fun setTaskCompleted(taskId: Long, isCompleted: Boolean)

    @Query(
        """
        UPDATE tasks
        SET dateEpochDay = :dateEpochDay,
            startMinuteOfDay = :startMinuteOfDay
        WHERE id = :taskId
        """
    )
    suspend fun updateTaskSchedule(
        taskId: Long,
        dateEpochDay: Long,
        startMinuteOfDay: Int
    )

    @Query(
        """
        SELECT * FROM tasks
        WHERE recurrenceSeriesId IS NOT NULL
          AND dateEpochDay IS NOT NULL
        ORDER BY recurrenceSeriesId ASC, dateEpochDay ASC
        """
    )
    suspend fun getAllRecurringSeriesRows(): List<TaskEntity>

    @Query(
        """
        SELECT * FROM tasks
        WHERE recurrenceSeriesId IS NOT NULL
          AND dateEpochDay IS NOT NULL
          AND recurrenceRule != 'ONCE'
        ORDER BY recurrenceSeriesId ASC, dateEpochDay ASC
        """
    )
    suspend fun getAllActiveRecurringTasks(): List<TaskEntity>

    @Query(
        """
        SELECT * FROM tasks
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay IS NOT NULL
        ORDER BY dateEpochDay ASC
        """
    )
    suspend fun getRecurringSeriesRows(seriesId: String): List<TaskEntity>

    @Query(
        """
        SELECT COUNT(*) FROM tasks
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay = :dateEpochDay
          AND id != :excludeTaskId
        """
    )
    suspend fun countSeriesRowsOnDate(
        seriesId: String,
        dateEpochDay: Long,
        excludeTaskId: Long
    ): Int

    @Transaction
    @Query(
        """
        SELECT * FROM tasks
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay >= :fromEpochDay
        ORDER BY dateEpochDay ASC
        """
    )
    suspend fun getTasksWithDetailsForSeriesFromDate(
        seriesId: String,
        fromEpochDay: Long
    ): List<TaskWithDetails>

    @Query(
        """
        UPDATE tasks
        SET recurrenceRule = 'ONCE'
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay < :beforeEpochDay
        """
    )
    suspend fun stopSeriesBeforeDate(seriesId: String, beforeEpochDay: Long)

    @Query(
        """
        DELETE FROM tasks
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay >= :fromEpochDay
        """
    )
    suspend fun deleteSeriesFromDate(seriesId: String, fromEpochDay: Long)

    @Query(
        """
        DELETE FROM tasks
        WHERE recurrenceSeriesId = :seriesId
          AND dateEpochDay > :afterEpochDay
        """
    )
    suspend fun deleteSeriesAfterDate(seriesId: String, afterEpochDay: Long)

    @Query(
        """
        UPDATE tasks
        SET startMinuteOfDay = :newStartMinuteOfDay
        WHERE isSystemAnchor = 1
          AND dateEpochDay >= :fromEpochDay
          AND (
              recurrenceSeriesId = :seriesId
              OR (
                  (recurrenceSeriesId IS NULL OR recurrenceSeriesId != :otherSeriesId)
                  AND (
                      title = :fallbackTitle
                      OR (iconKey = :fallbackIconKey AND title != :otherFallbackTitle)
                  )
              )
          )
        """
    )
    suspend fun updateSystemAnchorStartMinute(
        seriesId: String,
        otherSeriesId: String,
        fallbackIconKey: String,
        fallbackTitle: String,
        otherFallbackTitle: String,
        fromEpochDay: Long,
        newStartMinuteOfDay: Int
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubtasks(subtasks: List<SubtaskEntity>): List<Long>

    @Query("DELETE FROM subtasks WHERE taskId = :taskId")
    suspend fun deleteSubtasksForTask(taskId: Long)

    @Query("UPDATE subtasks SET isCompleted = :isCompleted WHERE id = :subtaskId")
    suspend fun setSubtaskCompleted(subtaskId: Long, isCompleted: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlerts(alerts: List<TaskAlertEntity>): List<Long>

    @Query("DELETE FROM task_alerts WHERE taskId = :taskId")
    suspend fun deleteAlertsForTask(taskId: Long)

    @Transaction
    suspend fun upsertTaskWithDetails(
        task: TaskEntity,
        subtasks: List<SubtaskEntity>,
        alerts: List<TaskAlertEntity>
    ): Long {
        val resolvedTaskId = if (task.id == 0L) {
            insertTask(task)
        } else {
            updateTask(task)
            deleteSubtasksForTask(task.id)
            deleteAlertsForTask(task.id)
            task.id
        }

        if (subtasks.isNotEmpty()) {
            insertSubtasks(
                subtasks.mapIndexed { index, subtask ->
                    subtask.copy(id = 0L, taskId = resolvedTaskId, sortOrder = index)
                }
            )
        }

        if (alerts.isNotEmpty()) {
            insertAlerts(
                alerts.map { alert ->
                    alert.copy(id = 0L, taskId = resolvedTaskId)
                }
            )
        }

        return resolvedTaskId
    }
}
