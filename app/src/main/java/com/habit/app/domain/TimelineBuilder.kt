package com.habit.app.domain

import com.habit.app.data.db.TaskWithDetails
import java.time.LocalDate

sealed interface TimelineItem {
    val startMinute: Int
    val endMinute: Int

    data class TaskItem(
        val details: TaskWithDetails,
        override val startMinute: Int,
        override val endMinute: Int,
        val isActiveNow: Boolean,
        val isElapsed: Boolean,
        val isUpcoming: Boolean
    ) : TimelineItem

    data class FreeGapItem(
        override val startMinute: Int,
        override val endMinute: Int,
        val durationMinutes: Int,
        val label: String,
        val showAddAction: Boolean,
        val isElapsed: Boolean
    ) : TimelineItem
}

/**
 * Pure builder converting a day's scheduled tasks into ordered timeline rows and free-time gaps.
 */
object TimelineBuilder {
    const val SHORT_GAP_MIN_MINUTES = 5
    const val LONG_GAP_MIN_MINUTES = 30

    fun build(
        selectedDate: LocalDate,
        tasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int,
        today: LocalDate = LocalDate.now()
    ): List<TimelineItem> {
        val scheduledTasks = tasks
            .filter { it.task.startMinuteOfDay != null }
            .sortedWith(
                compareBy<TaskWithDetails>(
                    { it.task.startMinuteOfDay ?: 0 },
                    { it.task.createdAtMillis },
                    { it.task.id }
                )
            )

        if (scheduledTasks.isEmpty()) {
            return emptyList()
        }

        val isPastDay = selectedDate.isBefore(today)
        val isFutureDay = selectedDate.isAfter(today)
        val result = mutableListOf<TimelineItem>()
        var highWaterEndMinute: Int? = null

        for (details in scheduledTasks) {
            val taskStart = (details.task.startMinuteOfDay ?: 0).coerceIn(0, 1439)
            val safeDuration = details.task.durationMinutes.coerceAtLeast(1)
            val taskEnd = (taskStart + safeDuration).coerceAtMost(TimeFormatting.MINUTES_PER_DAY)

            val previousEnd = highWaterEndMinute
            if (previousEnd != null) {
                val gapMinutes = taskStart - previousEnd
                if (gapMinutes >= SHORT_GAP_MIN_MINUTES) {
                    val isLongGap = gapMinutes >= LONG_GAP_MIN_MINUTES
                    val label = if (isLongGap) {
                        "${TimeFormatting.formatGapDuration(gapMinutes)}—what's your goal?"
                    } else {
                        "Use ${gapMinutes}m, task approaching."
                    }
                    val gapElapsed = when {
                        isPastDay -> true
                        isFutureDay -> false
                        else -> taskStart <= currentMinuteOfDay
                    }
                    result.add(
                        TimelineItem.FreeGapItem(
                            startMinute = previousEnd,
                            endMinute = taskStart,
                            durationMinutes = gapMinutes,
                            label = label,
                            showAddAction = isLongGap,
                            isElapsed = gapElapsed
                        )
                    )
                }
            }

            val isActiveNow = !isPastDay && !isFutureDay &&
                currentMinuteOfDay in taskStart until taskEnd
            val isElapsed = when {
                isPastDay -> true
                isFutureDay -> false
                else -> taskEnd <= currentMinuteOfDay
            }
            val isUpcoming = when {
                isPastDay -> false
                isFutureDay -> true
                else -> taskStart > currentMinuteOfDay
            }

            result.add(
                TimelineItem.TaskItem(
                    details = details,
                    startMinute = taskStart,
                    endMinute = taskEnd,
                    isActiveNow = isActiveNow,
                    isElapsed = isElapsed,
                    isUpcoming = isUpcoming
                )
            )

            highWaterEndMinute = if (previousEnd == null) {
                taskEnd
            } else {
                maxOf(previousEnd, taskEnd)
            }
        }

        return result
    }

    /**
     * Finds the next open start minute on [selectedDate] that can fit [desiredDurationMinutes].
     * Prefers free gaps emitted by [build] at or after the earliest allowed minute, then
     * falls back to the end of the last scheduled task (or 09:00 / snapped current time).
     */
    fun findNextOpenSlot(
        selectedDate: LocalDate,
        tasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int,
        desiredDurationMinutes: Int = 30,
        today: LocalDate = LocalDate.now()
    ): Int {
        val safeDuration = desiredDurationMinutes.coerceAtLeast(1)
        val isToday = selectedDate.isEqual(today)
        val earliestAllowed = if (isToday) {
            TimeFormatting.snapToNearest15Minutes(currentMinuteOfDay)
        } else {
            540 // 09:00
        }

        val items = build(
            selectedDate = selectedDate,
            tasks = tasks,
            currentMinuteOfDay = currentMinuteOfDay,
            today = today
        )
        if (items.isEmpty()) {
            return earliestAllowed
        }

        val taskItems = items.filterIsInstance<TimelineItem.TaskItem>()
        val firstStart = taskItems.firstOrNull()?.startMinute ?: earliestAllowed
        if (earliestAllowed + safeDuration <= firstStart) {
            return earliestAllowed
        }

        for (gap in items.filterIsInstance<TimelineItem.FreeGapItem>()) {
            val candidateStart = if (isToday) {
                maxOf(gap.startMinute, currentMinuteOfDay)
            } else {
                gap.startMinute
            }
            if (gap.endMinute - candidateStart >= safeDuration) {
                return TimeFormatting.snapToNearest15Minutes(candidateStart)
                    .coerceIn(gap.startMinute, (gap.endMinute - safeDuration).coerceAtLeast(gap.startMinute))
            }
        }

        val maxEnd = taskItems.maxOfOrNull { it.endMinute } ?: earliestAllowed
        return TimeFormatting.snapToNearest15Minutes(
            if (isToday) maxOf(maxEnd, currentMinuteOfDay) else maxEnd
        )
    }
}
