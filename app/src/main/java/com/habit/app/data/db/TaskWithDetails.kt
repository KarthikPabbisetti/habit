package com.habit.app.data.db

import androidx.room.Embedded
import androidx.room.Relation

data class TaskWithDetails(
    @Embedded
    val task: TaskEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "taskId"
    )
    val subtasks: List<SubtaskEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "taskId"
    )
    val alerts: List<TaskAlertEntity>
)
