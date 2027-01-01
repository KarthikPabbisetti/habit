package com.habit.app.domain

import com.habit.app.data.db.TaskWithDetails
import java.time.LocalDate

enum class OvernightBadge {
    NONE,
    CONTINUES_NEXT_DAY, // "+1" on Day D
    FROM_PREVIOUS_DAY   // "-1" on Day D+1
}

data class OccupiedMinuteInterval(
    val startMinute: Int,
    val endMinute: Int
)

sealed interface TimelineItem {
    val startMinute: Int
    val endMinute: Int

    data class TaskItem(
        val details: TaskWithDetails,
        override val startMinute: Int,
        override val endMinute: Int,
        val isActiveNow: Boolean,
        val isElapsed: Boolean,
        val isUpcoming: Boolean,
        val overnightBadge: OvernightBadge = OvernightBadge.NONE,
        val overlapGroupId: Int? = null,
        val overlapGroupSize: Int = 1
    ) : TimelineItem

    data class CalendarEventItem(
        val event: ExternalCalendarEvent,
        override val startMinute: Int,
        override val endMinute: Int,
        val isActiveNow: Boolean,
        val isElapsed: Boolean,
        val isUpcoming: Boolean,
        val overlapGroupId: Int? = null,
        val overlapGroupSize: Int = 1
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
 * Pure builder converting `[selectedDate - 1, selectedDate]` scheduled tasks (and optional
 * read-only external calendar events) into ordered timeline rows, overnight `-1`/`+1` projections,
 * overlap groups, and free-time gaps.
 */
object TimelineBuilder {
    const val SHORT_GAP_MIN_MINUTES = 5
    const val LONG_GAP_MIN_MINUTES = 30

    private sealed interface ProjectedEntry {
        val startMinute: Int
        val endMinute: Int
        val sortPriority: Int
        val sortTimestamp: Long
        val sortId: Long

        data class TaskEntry(
            val details: TaskWithDetails,
            override val startMinute: Int,
            override val endMinute: Int,
            val overnightBadge: OvernightBadge
        ) : ProjectedEntry {
            override val sortPriority: Int = 0
            override val sortTimestamp: Long = details.task.createdAtMillis
            override val sortId: Long = details.task.id
        }

        data class CalendarEntry(
            val event: ExternalCalendarEvent,
            override val startMinute: Int,
            override val endMinute: Int
        ) : ProjectedEntry {
            override val sortPriority: Int = 1
            override val sortTimestamp: Long = event.beginMillis
            override val sortId: Long = event.eventId
        }
    }

    private data class MergedCluster(
        val startMinute: Int,
        val endMinute: Int,
        val entries: List<ProjectedEntry>
    )

    /**
     * Merges overlapping or contiguous occupied minute intervals in ascending order.
     */
    fun mergeOccupiedIntervals(
        intervals: List<OccupiedMinuteInterval>
    ): List<OccupiedMinuteInterval> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals
            .filter { it.endMinute > it.startMinute }
            .sortedWith(compareBy<OccupiedMinuteInterval>({ it.startMinute }, { it.endMinute }))
        if (sorted.isEmpty()) return emptyList()

        val merged = mutableListOf<OccupiedMinuteInterval>()
        var current = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.startMinute <= current.endMinute) {
                current = OccupiedMinuteInterval(
                    startMinute = current.startMinute,
                    endMinute = maxOf(current.endMinute, next.endMinute)
                )
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    @JvmOverloads
    fun build(
        selectedDate: LocalDate,
        tasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int,
        today: LocalDate = LocalDate.now(),
        externalEvents: List<ExternalCalendarEvent> = emptyList()
    ): List<TimelineItem> {
        val selectedEpochDay = selectedDate.toEpochDay()
        val previousEpochDay = selectedEpochDay - 1L

        val projectedTasks = tasks.mapNotNull { details ->
            val task = details.task
            val taskDate = task.dateEpochDay ?: return@mapNotNull null
            val rawStart = task.startMinuteOfDay ?: return@mapNotNull null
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
                selectedEpochDay -> {
                    val spansNextDay = rawEnd > TimeFormatting.MINUTES_PER_DAY
                    ProjectedEntry.TaskEntry(
                        details = details,
                        startMinute = safeStart,
                        endMinute = rawEnd.coerceAtMost(TimeFormatting.MINUTES_PER_DAY),
                        overnightBadge = if (spansNextDay) {
                            OvernightBadge.CONTINUES_NEXT_DAY
                        } else {
                            OvernightBadge.NONE
                        }
                    )
                }

                previousEpochDay -> {
                    if (rawEnd <= TimeFormatting.MINUTES_PER_DAY) {
                        null
                    } else {
                        val spilloverEnd = (rawEnd - TimeFormatting.MINUTES_PER_DAY)
                            .coerceIn(1, TimeFormatting.MINUTES_PER_DAY)
                        ProjectedEntry.TaskEntry(
                            details = details,
                            startMinute = 0,
                            endMinute = spilloverEnd,
                            overnightBadge = OvernightBadge.FROM_PREVIOUS_DAY
                        )
                    }
                }

                else -> null
            }
        }

        val projectedCalendarEvents = externalEvents.mapNotNull { event ->
            if (event.isAllDay || event.dateEpochDay != selectedEpochDay) return@mapNotNull null
            val rawStart = event.startMinuteOfDay ?: return@mapNotNull null
            val safeStart = rawStart.coerceIn(
                TaskValidator.MIN_START_MINUTE,
                TaskValidator.MAX_START_MINUTE
            )
            val safeEnd = (safeStart + event.durationMinutes.coerceAtLeast(1))
                .coerceAtMost(TimeFormatting.MINUTES_PER_DAY)
            ProjectedEntry.CalendarEntry(
                event = event,
                startMinute = safeStart,
                endMinute = safeEnd
            )
        }

        val projectedEntries = (projectedTasks + projectedCalendarEvents).sortedWith(
            compareBy<ProjectedEntry>(
                { it.startMinute },
                { it.sortPriority },
                { it.sortTimestamp },
                { it.sortId }
            )
        )

        if (projectedEntries.isEmpty()) {
            return emptyList()
        }

        // Step 1: Merge strictly overlapping intervals into occupied clusters BEFORE computing gaps.
        val clusters = mutableListOf<MergedCluster>()
        var activeStart = projectedEntries.first().startMinute
        var activeEnd = projectedEntries.first().endMinute
        var activeEntries = mutableListOf(projectedEntries.first())

        for (i in 1 until projectedEntries.size) {
            val projected = projectedEntries[i]
            if (projected.startMinute < activeEnd) {
                activeEnd = maxOf(activeEnd, projected.endMinute)
                activeEntries.add(projected)
            } else {
                clusters.add(
                    MergedCluster(
                        startMinute = activeStart,
                        endMinute = activeEnd,
                        entries = activeEntries
                    )
                )
                activeStart = projected.startMinute
                activeEnd = projected.endMinute
                activeEntries = mutableListOf(projected)
            }
        }
        clusters.add(
            MergedCluster(
                startMinute = activeStart,
                endMinute = activeEnd,
                entries = activeEntries
            )
        )

        // Step 2: Emit free-time gaps solely between merged occupied clusters, then emit every item.
        val isPastDay = selectedDate.isBefore(today)
        val isFutureDay = selectedDate.isAfter(today)
        val result = mutableListOf<TimelineItem>()
        var previousClusterEnd: Int? = null
        var nextOverlapGroupId = 1

        for (cluster in clusters) {
            val prevEnd = previousClusterEnd
            if (prevEnd != null) {
                val gapMinutes = cluster.startMinute - prevEnd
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
                        else -> cluster.startMinute <= currentMinuteOfDay
                    }
                    result.add(
                        TimelineItem.FreeGapItem(
                            startMinute = prevEnd,
                            endMinute = cluster.startMinute,
                            durationMinutes = gapMinutes,
                            label = label,
                            showAddAction = isLongGap,
                            isElapsed = gapElapsed
                        )
                    )
                }
            }

            val isOverlappingCluster = cluster.entries.size > 1
            val groupId = if (isOverlappingCluster) nextOverlapGroupId++ else null
            val groupSize = cluster.entries.size

            for (projected in cluster.entries) {
                val isActiveNow = !isPastDay && !isFutureDay &&
                    currentMinuteOfDay in projected.startMinute until projected.endMinute
                val isElapsed = when {
                    isPastDay -> true
                    isFutureDay -> false
                    else -> projected.endMinute <= currentMinuteOfDay
                }
                val isUpcoming = when {
                    isPastDay -> false
                    isFutureDay -> true
                    else -> projected.startMinute > currentMinuteOfDay
                }

                when (projected) {
                    is ProjectedEntry.TaskEntry -> {
                        result.add(
                            TimelineItem.TaskItem(
                                details = projected.details,
                                startMinute = projected.startMinute,
                                endMinute = projected.endMinute,
                                isActiveNow = isActiveNow,
                                isElapsed = isElapsed,
                                isUpcoming = isUpcoming,
                                overnightBadge = projected.overnightBadge,
                                overlapGroupId = groupId,
                                overlapGroupSize = groupSize
                            )
                        )
                    }

                    is ProjectedEntry.CalendarEntry -> {
                        result.add(
                            TimelineItem.CalendarEventItem(
                                event = projected.event,
                                startMinute = projected.startMinute,
                                endMinute = projected.endMinute,
                                isActiveNow = isActiveNow,
                                isElapsed = isElapsed,
                                isUpcoming = isUpcoming,
                                overlapGroupId = groupId,
                                overlapGroupSize = groupSize
                            )
                        )
                    }
                }
            }

            previousClusterEnd = cluster.endMinute
        }

        return result
    }

    /**
     * Finds the next open start minute on [selectedDate] that can fit [desiredDurationMinutes].
     * Prefers free gaps emitted by [build] at or after the earliest allowed minute, then
     * falls back to the end of the last scheduled block (or 09:00 / snapped current time).
     */
    @JvmOverloads
    fun findNextOpenSlot(
        selectedDate: LocalDate,
        tasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int,
        desiredDurationMinutes: Int = 30,
        today: LocalDate = LocalDate.now(),
        externalEvents: List<ExternalCalendarEvent> = emptyList()
    ): Int {
        val safeDuration = desiredDurationMinutes.coerceIn(
            TaskValidator.MIN_DURATION_MINUTES,
            TaskValidator.MAX_DURATION_MINUTES
        )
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
            today = today,
            externalEvents = externalEvents
        )
        if (items.isEmpty()) {
            return earliestAllowed.coerceIn(0, 1425)
        }

        val occupiedItems = items.filter { it !is TimelineItem.FreeGapItem }
        val firstStart = occupiedItems.firstOrNull()?.startMinute ?: earliestAllowed
        if (earliestAllowed + safeDuration <= firstStart) {
            return earliestAllowed.coerceIn(0, 1425)
        }

        for (gap in items.filterIsInstance<TimelineItem.FreeGapItem>()) {
            val candidateStart = if (isToday) {
                maxOf(gap.startMinute, currentMinuteOfDay)
            } else {
                gap.startMinute
            }
            if (gap.endMinute - candidateStart >= safeDuration) {
                val upperBound = (gap.endMinute - safeDuration).coerceAtLeast(gap.startMinute)
                return TimeFormatting.snapToNearest15Minutes(candidateStart)
                    .coerceIn(gap.startMinute, upperBound)
                    .coerceIn(TaskValidator.MIN_START_MINUTE, TaskValidator.MAX_START_MINUTE)
            }
        }

        val maxEnd = occupiedItems.maxOfOrNull { it.endMinute } ?: earliestAllowed
        return TimeFormatting.snapToNearest15Minutes(
            if (isToday) maxOf(maxEnd, currentMinuteOfDay) else maxEnd
        ).coerceIn(0, 1425)
    }
}
