package com.habit.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduledAlertLogDao {

    @Query("SELECT * FROM scheduled_alert_logs ORDER BY triggerAtMillis ASC")
    fun observeAllLogs(): Flow<List<ScheduledAlertLogEntity>>

    @Query("SELECT * FROM scheduled_alert_logs WHERE wasFired = 0 ORDER BY triggerAtMillis ASC")
    fun observePendingLogs(): Flow<List<ScheduledAlertLogEntity>>

    @Query("SELECT * FROM scheduled_alert_logs ORDER BY triggerAtMillis ASC")
    suspend fun getAllLogsOnce(): List<ScheduledAlertLogEntity>

    @Query("SELECT * FROM scheduled_alert_logs WHERE requestCode IN (:requestCodes)")
    suspend fun getLogsByRequestCodes(requestCodes: List<Int>): List<ScheduledAlertLogEntity>

    @Query("DELETE FROM scheduled_alert_logs WHERE requestCode IN (:requestCodes)")
    suspend fun deleteByRequestCodes(requestCodes: List<Int>)

    @Query("SELECT * FROM scheduled_alert_logs WHERE taskId = :taskId ORDER BY triggerAtMillis ASC")
    suspend fun getLogsForTask(taskId: Long): List<ScheduledAlertLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLog(log: ScheduledAlertLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLogs(logs: List<ScheduledAlertLogEntity>)

    @Query("UPDATE scheduled_alert_logs SET wasFired = 1 WHERE requestCode = :requestCode")
    suspend fun markFired(requestCode: Int)

    @Query("DELETE FROM scheduled_alert_logs WHERE taskId = :taskId")
    suspend fun deleteLogsForTask(taskId: Long)

    @Query(
        """
        SELECT requestCode FROM scheduled_alert_logs
        WHERE taskId IN (
            SELECT id FROM tasks
            WHERE recurrenceSeriesId = :seriesId
              AND dateEpochDay >= :fromEpochDay
        )
        """
    )
    suspend fun getRequestCodesForSeriesFromDate(seriesId: String, fromEpochDay: Long): List<Int>

    @Query(
        """
        DELETE FROM scheduled_alert_logs
        WHERE taskId IN (
            SELECT id FROM tasks
            WHERE recurrenceSeriesId = :seriesId
              AND dateEpochDay >= :fromEpochDay
        )
        """
    )
    suspend fun deleteLogsForSeriesFromDate(seriesId: String, fromEpochDay: Long)

    @Query("DELETE FROM scheduled_alert_logs")
    suspend fun deleteAllLogs()
}
