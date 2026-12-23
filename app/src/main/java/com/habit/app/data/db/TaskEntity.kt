package com.habit.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val iconKey: String = "task",
    val colorHex: String = "#F29F97",
    val dateEpochDay: Long? = null,
    val startMinuteOfDay: Int? = null,
    val durationMinutes: Int = 30,
    val isCompleted: Boolean = false,
    val notes: String = "",
    val recurrenceRule: String = "ONCE",
    val recurrenceSeriesId: String? = null,
    val isSystemAnchor: Boolean = false,
    val createdAtMillis: Long
)
