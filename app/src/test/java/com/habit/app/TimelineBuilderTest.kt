package com.habit.app

import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.TimeFormatting
import com.habit.app.domain.TimelineBuilder
import com.habit.app.domain.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TimelineBuilderTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 19)

    private fun task(
        id: Long,
        title: String,
        startMinute: Int?,
        durationMinutes: Int,
        createdAtMillis: Long = id * 100L
    ): TaskWithDetails = TaskWithDetails(
        task = TaskEntity(
            id = id,
            title = title,
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = startMinute,
            durationMinutes = durationMinutes,
            createdAtMillis = createdAtMillis
        ),
        subtasks = emptyList(),
        alerts = emptyList()
    )

    @Test
    fun emptyDayAndAllDayOnlyReturnEmptyTimeline() {
        assertTrue(
            TimelineBuilder.build(
                selectedDate = today,
                tasks = emptyList(),
                currentMinuteOfDay = 600,
                today = today
            ).isEmpty()
        )

        val allDayOnly = listOf(task(id = 1L, title = "All-day errand", startMinute = null, durationMinutes = 30))
        assertTrue(
            TimelineBuilder.build(
                selectedDate = today,
                tasks = allDayOnly,
                currentMinuteOfDay = 600,
                today = today
            ).isEmpty()
        )
    }

    @Test
    fun adjacentAndSubFiveMinuteGapsEmitNoGapItem() {
        val tasks = listOf(
            task(id = 1L, title = "Block A", startMinute = 480, durationMinutes = 30), // 8:00 - 8:30
            task(id = 2L, title = "Block B", startMinute = 510, durationMinutes = 30), // 8:30 - 9:00 (0m gap)
            task(id = 3L, title = "Block C", startMinute = 544, durationMinutes = 15)  // 9:04 - 9:19 (4m gap)
        )

        val items = TimelineBuilder.build(
            selectedDate = today,
            tasks = tasks,
            currentMinuteOfDay = 500,
            today = today
        )

        assertEquals(3, items.size)
        assertTrue(items.all { it is TimelineItem.TaskItem })
        val first = items[0] as TimelineItem.TaskItem
        val second = items[1] as TimelineItem.TaskItem
        val third = items[2] as TimelineItem.TaskItem
        assertTrue(first.isActiveNow)
        assertFalse(first.isElapsed)
        assertTrue(second.isUpcoming)
        assertTrue(third.isUpcoming)
    }

    @Test
    fun shortGaps5To29MinutesEmitPromptWithoutAddButton() {
        val tasks = listOf(
            task(id = 1L, title = "Warmup", startMinute = 480, durationMinutes = 15),   // 8:00 - 8:15
            task(id = 2L, title = "Standup", startMinute = 500, durationMinutes = 15),  // 5m gap
            task(id = 3L, title = "Review", startMinute = 544, durationMinutes = 30)    // 29m gap
        )

        val items = TimelineBuilder.build(
            selectedDate = today,
            tasks = tasks,
            currentMinuteOfDay = 520,
            today = today
        )

        assertEquals(5, items.size)

        val gap5 = items[1] as TimelineItem.FreeGapItem
        assertEquals(5, gap5.durationMinutes)
        assertEquals("Use 5m, task approaching.", gap5.label)
        assertFalse(gap5.showAddAction)
        assertTrue(gap5.isElapsed)

        val gap29 = items[3] as TimelineItem.FreeGapItem
        assertEquals(29, gap29.durationMinutes)
        assertEquals("Use 29m, task approaching.", gap29.label)
        assertFalse(gap29.showAddAction)
        assertFalse(gap29.isElapsed)
    }

    @Test
    fun longGaps30PlusMinutesEmitGoalPromptWithAddAction() {
        val tasks = listOf(
            task(id = 1L, title = "Morning", startMinute = 480, durationMinutes = 30),   // 8:00 - 8:30
            task(id = 2L, title = "Sprint", startMinute = 540, durationMinutes = 30),    // 30m gap
            task(id = 3L, title = "Lunch", startMinute = 660, durationMinutes = 60),     // 90m (1h 30m) gap
            task(id = 4L, title = "Wrap Up", startMinute = 780, durationMinutes = 30)    // 60m (1h) gap
        )

        val items = TimelineBuilder.build(
            selectedDate = today,
            tasks = tasks.reversed(), // Also verifies sorting
            currentMinuteOfDay = 400,
            today = today
        )

        assertEquals(7, items.size)

        val gap30 = items[1] as TimelineItem.FreeGapItem
        assertEquals(30, gap30.durationMinutes)
        assertEquals("30m—what's your goal?", gap30.label)
        assertTrue(gap30.showAddAction)

        val gap90 = items[3] as TimelineItem.FreeGapItem
        assertEquals(90, gap90.durationMinutes)
        assertEquals("1h 30m—what's your goal?", gap90.label)
        assertTrue(gap90.showAddAction)

        val gap60 = items[5] as TimelineItem.FreeGapItem
        assertEquals(60, gap60.durationMinutes)
        assertEquals("1h—what's your goal?", gap60.label)
        assertTrue(gap60.showAddAction)
    }

    @Test
    fun overlappingAndContainedTasksAreHandledGracefully() {
        val tasks = listOf(
            task(id = 1L, title = "Deep Work", startMinute = 540, durationMinutes = 180), // 9:00 - 12:00
            task(id = 2L, title = "Quick Call", startMinute = 570, durationMinutes = 30), // 9:30 - 10:00 (contained)
            task(id = 3L, title = "Sync", startMinute = 690, durationMinutes = 60),       // 11:30 - 12:30 (overlaps end)
            task(id = 4L, title = "Walk", startMinute = 780, durationMinutes = 30)        // 13:00 - 13:30 (30m gap after 12:30)
        )

        val items = TimelineBuilder.build(
            selectedDate = today,
            tasks = tasks,
            currentMinuteOfDay = 600,
            today = today
        )

        // Expect: Deep Work, Quick Call, Sync, FreeGap(12:30-13:00), Walk
        assertEquals(5, items.size)
        assertTrue(items[0] is TimelineItem.TaskItem)
        assertTrue(items[1] is TimelineItem.TaskItem)
        assertTrue(items[2] is TimelineItem.TaskItem)

        val gap = items[3] as TimelineItem.FreeGapItem
        assertEquals(750, gap.startMinute) // 12:30
        assertEquals(780, gap.endMinute)   // 13:00
        assertEquals(30, gap.durationMinutes)
        assertTrue(gap.showAddAction)
        assertTrue(items[4] is TimelineItem.TaskItem)
    }

    @Test
    fun pastAndFutureDatesComputeElapsedAndUpcomingFlagsProperly() {
        val tasks = listOf(task(id = 1L, title = "Read", startMinute = 600, durationMinutes = 30))

        val pastItem = TimelineBuilder.build(
            selectedDate = today.minusDays(1),
            tasks = tasks,
            currentMinuteOfDay = 0,
            today = today
        ).single() as TimelineItem.TaskItem
        assertTrue(pastItem.isElapsed)
        assertFalse(pastItem.isActiveNow)
        assertFalse(pastItem.isUpcoming)

        val futureItem = TimelineBuilder.build(
            selectedDate = today.plusDays(1),
            tasks = tasks,
            currentMinuteOfDay = 1439,
            today = today
        ).single() as TimelineItem.TaskItem
        assertFalse(futureItem.isElapsed)
        assertFalse(futureItem.isActiveNow)
        assertTrue(futureItem.isUpcoming)
    }

    @Test
    fun compactAndPadded24HourFormattingMatchSpec() {
        assertEquals("8:00", TimeFormatting.formatCompact24Hour(480))
        assertEquals("10:05", TimeFormatting.formatCompact24Hour(605))
        assertEquals("08:00", TimeFormatting.formatPadded24Hour(480))
        assertEquals("09:05", TimeFormatting.formatPadded24Hour(545))
        assertEquals("45m", TimeFormatting.formatGapDuration(45))
        assertEquals("2h", TimeFormatting.formatGapDuration(120))
        assertEquals("2h 15m", TimeFormatting.formatGapDuration(135))
    }
}
