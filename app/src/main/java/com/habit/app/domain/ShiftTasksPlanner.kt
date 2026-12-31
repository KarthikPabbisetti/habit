package com.habit.app.domain

import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails

sealed interface ShiftOffset {
    val label: String

    data class FixedMinutes(val minutes: Int) : ShiftOffset {
        override val label: String = if (minutes >= 0) "+${minutes}m" else "${minutes}m"
    }

    data object SnapToNow : ShiftOffset {
        override val label: String = "Snap to Now"
    }

    companion object {
        val PLUS_15 = FixedMinutes(15)
        val PLUS_30 = FixedMinutes(30)
        val PLUS_60 = FixedMinutes(60)
        val PRESETS: List<ShiftOffset> = listOf(PLUS_15, PLUS_30, PLUS_60, SnapToNow)
    }
}

data class ShiftSnapshotEntry(
    val taskId: Long,
    val dateEpochDay: Long,
    val startMinuteOfDay: Int
)

data class ShiftTaskUpdate(
    val taskId: Long,
    val newDateEpochDay: Long,
    val newStartMinuteOfDay: Int
)

data class ShiftCandidate(
    val taskId: Long,
    val title: String,
    val iconKey: String,
    val colorHex: String,
    val durationMinutes: Int,
    val oldStartMin: Int,
    val newStartMin: Int,
    val isSelectedByDefault: Boolean = true,
    val hasConflict: Boolean,
    val exceedsWindDown: Boolean
)

data class ShiftPlanResult(
    val offset: ShiftOffset,
    val effectiveDeltaMinutes: Int,
    val windDownMinuteOfDay: Int,
    val hasExcludedRecurringTasks: Boolean,
    val candidates: List<ShiftCandidate>,
    val conflictCount: Int,
    val windDownOverflowCount: Int
)

/**
 * Pure domain planner for "Shift Remaining Tasks" (Running Late).
 *
 * Intentionally contains ZERO `android.*` imports, ZERO automatic collision resolution,
 * and ZERO automatic anchor jumping. Recurring routines and system anchors stay fixed.
 */
object ShiftTasksPlanner {
    const val DEFAULT_WAKE_UP_MINUTE = 480 // 08:00
    const val DEFAULT_WIND_DOWN_MINUTE = 1320 // 22:00
    const val WIND_DOWN_TITLE = SystemAnchorFactory.WIND_DOWN_TITLE

    fun ceilToNearest5Minutes(minuteOfDay: Int): Int {
        val clamped = minuteOfDay.coerceIn(
            TaskValidator.MIN_START_MINUTE,
            TaskValidator.MAX_START_MINUTE
        )
        val remainder = clamped % TimeFormatting.STEP_MINUTES
        val rounded = if (remainder == 0) clamped else clamped + (TimeFormatting.STEP_MINUTES - remainder)
        return rounded.coerceAtMost(1435)
    }

    fun isEligibleForShift(
        task: TaskEntity,
        todayEpochDay: Long,
        currentMinuteOfDay: Int
    ): Boolean {
        val start = task.startMinuteOfDay ?: return false
        if (task.dateEpochDay != todayEpochDay) return false
        if (task.isCompleted) return false
        if (task.isSystemAnchor) return false
        if (RecurrenceEngine.isRecurring(task.recurrenceRule)) return false
        val safeDuration = task.durationMinutes.coerceIn(
            TaskValidator.MIN_DURATION_MINUTES,
            TaskValidator.MAX_DURATION_MINUTES
        )
        return start + safeDuration > currentMinuteOfDay
    }

    fun resolveWindDownMinute(
        todayTasks: List<TaskWithDetails>,
        todayEpochDay: Long,
        fallbackWindDownMinute: Int = DEFAULT_WIND_DOWN_MINUTE
    ): Int {
        val matchingAnchors = todayTasks
            .map { it.task }
            .filter {
                it.dateEpochDay == todayEpochDay &&
                    it.startMinuteOfDay != null &&
                    SystemAnchorFactory.isSleepAnchor(it)
            }
        val anchorMinute = (
            matchingAnchors.firstOrNull {
                it.recurrenceSeriesId == SystemAnchorFactory.SLEEP_ANCHOR_SERIES_ID
            } ?: matchingAnchors.firstOrNull()
            )
            ?.startMinuteOfDay
        return (anchorMinute ?: fallbackWindDownMinute).coerceIn(
            TaskValidator.MIN_START_MINUTE,
            TaskValidator.MAX_START_MINUTE
        )
    }

    fun plan(
        todayTasks: List<TaskWithDetails>,
        todayEpochDay: Long,
        currentMinuteOfDay: Int,
        offset: ShiftOffset,
        selectedTaskIds: Set<Long>? = null,
        fallbackWindDownMinute: Int = DEFAULT_WIND_DOWN_MINUTE
    ): ShiftPlanResult {
        val windDownMinute = resolveWindDownMinute(
            todayTasks = todayTasks,
            todayEpochDay = todayEpochDay,
            fallbackWindDownMinute = fallbackWindDownMinute
        )

        val todayTimedIncomplete = todayTasks
            .map { it.task }
            .filter {
                it.dateEpochDay == todayEpochDay &&
                    it.startMinuteOfDay != null &&
                    !it.isCompleted
            }

        val hasExcludedRecurring = todayTimedIncomplete.any { task ->
            val start = task.startMinuteOfDay ?: return@any false
            val duration = task.durationMinutes.coerceIn(
                TaskValidator.MIN_DURATION_MINUTES,
                TaskValidator.MAX_DURATION_MINUTES
            )
            !task.isSystemAnchor &&
                RecurrenceEngine.isRecurring(task.recurrenceRule) &&
                start + duration > currentMinuteOfDay
        }

        val eligibleTasks = todayTimedIncomplete
            .filter { isEligibleForShift(it, todayEpochDay, currentMinuteOfDay) }
            .sortedWith(compareBy<TaskEntity>({ it.startMinuteOfDay ?: 0 }, { it.createdAtMillis }, { it.id }))

        if (eligibleTasks.isEmpty()) {
            return ShiftPlanResult(
                offset = offset,
                effectiveDeltaMinutes = 0,
                windDownMinuteOfDay = windDownMinute,
                hasExcludedRecurringTasks = hasExcludedRecurring,
                candidates = emptyList(),
                conflictCount = 0,
                windDownOverflowCount = 0
            )
        }

        val earliestStart = eligibleTasks.first().startMinuteOfDay ?: 0
        val effectiveDelta = when (offset) {
            is ShiftOffset.FixedMinutes -> offset.minutes
            ShiftOffset.SnapToNow -> ceilToNearest5Minutes(currentMinuteOfDay) - earliestStart
        }

        val activeSelection = selectedTaskIds ?: eligibleTasks.map { it.id }.toSet()

        // Fixed obstacles: incomplete timed tasks today that are NOT being shifted
        // (unchecked candidates, recurring routines, and non-Wind-Down system anchors).
        // Wind Down overflow is reported separately via exceedsWindDown.
        val fixedObstacles = todayTimedIncomplete.filter { task ->
            val isWindDownAnchor = SystemAnchorFactory.isSleepAnchor(task)
            !isWindDownAnchor && task.id !in activeSelection
        }

        val candidates = eligibleTasks.map { task ->
            val oldStart = (task.startMinuteOfDay ?: 0).coerceIn(
                TaskValidator.MIN_START_MINUTE,
                TaskValidator.MAX_START_MINUTE
            )
            val safeDuration = task.durationMinutes.coerceIn(
                TaskValidator.MIN_DURATION_MINUTES,
                TaskValidator.MAX_DURATION_MINUTES
            )
            val newStart = (oldStart + effectiveDelta).coerceIn(
                TaskValidator.MIN_START_MINUTE,
                TaskValidator.MAX_START_MINUTE
            )
            val newEnd = newStart + safeDuration
            val isChecked = task.id in activeSelection

            val hasConflict = if (!isChecked) {
                false
            } else {
                fixedObstacles.any { obstacle ->
                    val obsStart = obstacle.startMinuteOfDay ?: return@any false
                    val obsDuration = obstacle.durationMinutes.coerceIn(
                        TaskValidator.MIN_DURATION_MINUTES,
                        TaskValidator.MAX_DURATION_MINUTES
                    )
                    intervalsOverlap(newStart, newEnd, obsStart, obsStart + obsDuration)
                }
            }

            val exceedsWindDown = if (!isChecked) {
                false
            } else {
                oldStart + effectiveDelta + safeDuration > windDownMinute
            }

            ShiftCandidate(
                taskId = task.id,
                title = task.title,
                iconKey = task.iconKey,
                colorHex = task.colorHex,
                durationMinutes = safeDuration,
                oldStartMin = oldStart,
                newStartMin = newStart,
                isSelectedByDefault = true,
                hasConflict = hasConflict,
                exceedsWindDown = exceedsWindDown
            )
        }

        return ShiftPlanResult(
            offset = offset,
            effectiveDeltaMinutes = effectiveDelta,
            windDownMinuteOfDay = windDownMinute,
            hasExcludedRecurringTasks = hasExcludedRecurring,
            candidates = candidates,
            conflictCount = candidates.count { it.hasConflict },
            windDownOverflowCount = candidates.count { it.exceedsWindDown }
        )
    }

    /**
     * Builds the exact update list for applying the checked shifts.
     * Overflowing tasks only move to Tomorrow when [moveOverflowingToTomorrow] is explicitly `true`,
     * placed sequentially starting from [wakeUpMinuteOfDay].
     */
    fun buildUpdates(
        todayEpochDay: Long,
        plan: ShiftPlanResult,
        selectedTaskIds: Set<Long>,
        moveOverflowingToTomorrow: Boolean,
        wakeUpMinuteOfDay: Int = DEFAULT_WAKE_UP_MINUTE
    ): List<ShiftTaskUpdate> {
        var nextTomorrowStart = wakeUpMinuteOfDay.coerceIn(
            TaskValidator.MIN_START_MINUTE,
            TaskValidator.MAX_START_MINUTE
        )
        return plan.candidates
            .filter { it.taskId in selectedTaskIds }
            .map { candidate ->
                if (moveOverflowingToTomorrow && candidate.exceedsWindDown) {
                    val targetStart = nextTomorrowStart.coerceIn(
                        TaskValidator.MIN_START_MINUTE,
                        TaskValidator.MAX_START_MINUTE
                    )
                    nextTomorrowStart = (targetStart + candidate.durationMinutes).coerceAtMost(
                        TaskValidator.MAX_START_MINUTE
                    )
                    ShiftTaskUpdate(
                        taskId = candidate.taskId,
                        newDateEpochDay = todayEpochDay + 1L,
                        newStartMinuteOfDay = targetStart
                    )
                } else {
                    ShiftTaskUpdate(
                        taskId = candidate.taskId,
                        newDateEpochDay = todayEpochDay,
                        newStartMinuteOfDay = candidate.newStartMin
                    )
                }
            }
    }

    fun formatEffectiveDelta(deltaMinutes: Int): String = when {
        deltaMinutes > 0 -> "+${deltaMinutes}m"
        deltaMinutes < 0 -> "${deltaMinutes}m"
        else -> "0m"
    }

    private fun intervalsOverlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Boolean =
        aStart < bEnd && bStart < aEnd
}
