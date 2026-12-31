package com.habit.app.domain

import com.habit.app.data.db.TaskWithDetails
import java.time.LocalDate
import java.time.ZoneId

data class WidgetTaskEntry(
    val taskId: Long,
    val title: String,
    val colorHex: String,
    val startMinute: Int,
    val endMinute: Int,
    val timeWindowLabel: String
)

enum class WidgetEmptyState {
    NONE,
    ALL_DONE_TODAY,
    NO_TIMED_TASKS_TODAY
}

data class WidgetSnapshot(
    val dateEpochDay: Long,
    val nowTask: WidgetTaskEntry?,
    val upNextTasks: List<WidgetTaskEntry>,
    val emptyState: WidgetEmptyState,
    val nextBoundaryMinuteOfDay: Int?
)

/**
 * Pure JVM builder computing an honest, absolute-time snapshot for the Today home-screen widget.
 * ZERO `android.*` imports and ZERO ticking countdown fields.
 */
object WidgetSnapshotBuilder {
    const val DEFAULT_MAX_UP_NEXT = 3

    private data class ProjectedTimedTask(
        val taskId: Long,
        val title: String,
        val colorHex: String,
        val startMinute: Int,
        val endMinute: Int,
        val isCompleted: Boolean,
        val createdAtMillis: Long
    )

    fun build(
        todayEpochDay: Long,
        tasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int,
        widgetTodayOnly: Boolean = true,
        maxUpNext: Int = DEFAULT_MAX_UP_NEXT
    ): WidgetSnapshot {
        val safeNow = currentMinuteOfDay.coerceIn(
            TaskValidator.MIN_START_MINUTE,
            TaskValidator.MAX_START_MINUTE
        )
        val safeLimit = maxUpNext.coerceIn(1, 5)
        val previousEpochDay = todayEpochDay - 1L

        val projectedToday = tasks.mapNotNull { details ->
            val task = details.task
            val taskDate = task.dateEpochDay ?: return@mapNotNull null
            val rawStart = task.startMinuteOfDay ?: return@mapNotNull null

            if (widgetTodayOnly && taskDate > todayEpochDay) {
                return@mapNotNull null
            }

            val safeStart = rawStart.coerceIn(
                TaskValidator.MIN_START_MINUTE,
                TaskValidator.MAX_START_MINUTE
            )
            val safeDuration = task.durationMinutes.coerceIn(
                TaskValidator.MIN_DURATION_MINUTES,
                TaskValidator.MAX_DURATION_MINUTES
            )
            val rawEnd = safeStart + safeDuration

            when (taskDate) {
                todayEpochDay -> ProjectedTimedTask(
                    taskId = task.id,
                    title = task.title,
                    colorHex = TaskValidator.sanitizeColorHex(task.colorHex),
                    startMinute = safeStart,
                    endMinute = rawEnd.coerceAtMost(TimeFormatting.MINUTES_PER_DAY),
                    isCompleted = task.isCompleted,
                    createdAtMillis = task.createdAtMillis
                )

                previousEpochDay -> {
                    if (rawEnd <= TimeFormatting.MINUTES_PER_DAY) {
                        null
                    } else {
                        ProjectedTimedTask(
                            taskId = task.id,
                            title = task.title,
                            colorHex = TaskValidator.sanitizeColorHex(task.colorHex),
                            startMinute = 0,
                            endMinute = (rawEnd - TimeFormatting.MINUTES_PER_DAY)
                                .coerceIn(1, TimeFormatting.MINUTES_PER_DAY),
                            isCompleted = task.isCompleted,
                            createdAtMillis = task.createdAtMillis
                        )
                    }
                }

                else -> null
            }
        }.sortedWith(
            compareBy<ProjectedTimedTask>(
                { it.startMinute },
                { it.createdAtMillis },
                { it.taskId }
            )
        )

        val nowCandidate = projectedToday.firstOrNull { task ->
            !task.isCompleted && safeNow in task.startMinute until task.endMinute
        }

        val upNextCandidates = projectedToday
            .filter { task ->
                !task.isCompleted &&
                    task.taskId != nowCandidate?.taskId &&
                    task.startMinute > safeNow
            }
            .take(safeLimit)

        val emptyState = when {
            nowCandidate != null || upNextCandidates.isNotEmpty() -> WidgetEmptyState.NONE
            projectedToday.isNotEmpty() && projectedToday.all { it.isCompleted } ->
                WidgetEmptyState.ALL_DONE_TODAY
            else -> WidgetEmptyState.NO_TIMED_TASKS_TODAY
        }

        val nextBoundaryMinute = buildList {
            if (nowCandidate != null && nowCandidate.endMinute > safeNow) {
                add(nowCandidate.endMinute)
            }
            val firstUpcoming = upNextCandidates.firstOrNull()
            if (firstUpcoming != null && firstUpcoming.startMinute > safeNow) {
                add(firstUpcoming.startMinute)
            }
        }.minOrNull()

        return WidgetSnapshot(
            dateEpochDay = todayEpochDay,
            nowTask = nowCandidate?.toEntry(),
            upNextTasks = upNextCandidates.map { it.toEntry() },
            emptyState = emptyState,
            nextBoundaryMinuteOfDay = nextBoundaryMinute
        )
    }

    /**
     * Computes the next widget boundary refresh wall-clock instant in [zoneId].
     * When [nextBoundaryMinuteOfDay] is `null` (e.g., all tasks done for today) or past midnight,
     * returns next day at `00:01` so the widget rolls over automatically instead of staying stuck.
     */
    fun computeNextBoundaryRefreshMillis(
        today: LocalDate,
        nextBoundaryMinuteOfDay: Int?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val triggerDateTime = when {
            nextBoundaryMinuteOfDay == null || nextBoundaryMinuteOfDay >= TimeFormatting.MINUTES_PER_DAY ->
                today.plusDays(1).atTime(0, 1)
            else -> {
                val clamped = nextBoundaryMinuteOfDay.coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
                today.atTime(clamped / 60, clamped % 60)
            }
        }
        return triggerDateTime.atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun ProjectedTimedTask.toEntry(): WidgetTaskEntry {
        val endLabel = if (endMinute >= TimeFormatting.MINUTES_PER_DAY) {
            "24:00"
        } else {
            TimeFormatting.formatCompact24Hour(endMinute)
        }
        return WidgetTaskEntry(
            taskId = taskId,
            title = title,
            colorHex = colorHex,
            startMinute = startMinute,
            endMinute = endMinute,
            timeWindowLabel = "${TimeFormatting.formatCompact24Hour(startMinute)}–$endLabel"
        )
    }
}
