package com.habit.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "scheduled_alert_logs",
    indices = [Index(value = ["taskId"])]
)
data class ScheduledAlertLogEntity(
    @PrimaryKey
    val requestCode: Int,
    val taskId: Long,
    val taskTitle: String,
    val triggerAtMillis: Long,
    val label: String,
    val wasFired: Boolean = false
)
