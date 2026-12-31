package com.habit.app

import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.WidgetEmptyState
import com.habit.app.domain.WidgetSnapshotBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class WidgetSnapshotBuilderTest {

    private val todayEpochDay = 20460L

    private fun timedTask(
        id: Long,
        title: String,
        startMinute: Int,
        durationMinutes: Int = 60,
        isCompleted: Boolean = false,
        dateEpochDay: Long = todayEpochDay,
        colorHex: String = "#2E5278"
    ): TaskWithDetails = TaskWithDetails(
        task = TaskEntity(
            id = id,
            title = title,
            colorHex = colorHex,
            dateEpochDay = dateEpochDay,
            startMinuteOfDay = startMinute,
            durationMinutes = durationMinutes,
            isCompleted = isCompleted,
            createdAtMillis = id * 100L
        ),
        subtasks = emptyList(),
        alerts = emptyList()
    )

    @Test
    fun selectsNowTaskAndOrdersUpNextStrictlyForToday() {
        val tasks = listOf(
            // Completed morning task -> skipped
            timedTask(id = 1L, title = "Done Morning", startMinute = 480, isCompleted = true),
            // Active NOW: 16:00–17:00 at 16:20 (980)
            timedTask(id = 2L, title = "Chemistry", startMinute = 960, durationMinutes = 60),
            // Upcoming today (unsorted input to verify ordering)
            timedTask(id = 5L, title = "Read", startMinute = 1200, durationMinutes = 30),
            timedTask(id = 3L, title = "Math", startMinute = 1050, durationMinutes = 45),
            timedTask(id = 4L, title = "Dinner", startMinute = 1140, durationMinutes = 30),
            // 4th upcoming -> capped at maxUpNext = 3
            timedTask(id = 6L, title = "Journal", startMinute = 1260, durationMinutes = 20),
            // Tomorrow -> excluded when widgetTodayOnly = true
            timedTask(id = 7L, title = "Tomorrow Exam", startMinute = 540, dateEpochDay = todayEpochDay + 1L),
            // All-Day today -> excluded from timed widget list
            TaskWithDetails(
                task = TaskEntity(
                    id = 8L,
                    title = "All-Day Errand",
                    dateEpochDay = todayEpochDay,
                    startMinuteOfDay = null,
                    createdAtMillis = 800L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            ),
            // Inbox -> excluded
            TaskWithDetails(
                task = TaskEntity(
                    id = 9L,
                    title = "Inbox Idea",
                    dateEpochDay = null,
                    startMinuteOfDay = null,
                    createdAtMillis = 900L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            )
        )

        val snapshot = WidgetSnapshotBuilder.build(
            todayEpochDay = todayEpochDay,
            tasks = tasks,
            currentMinuteOfDay = 980,
            widgetTodayOnly = true,
            maxUpNext = 3
        )

        assertEquals(WidgetEmptyState.NONE, snapshot.emptyState)
        assertNotNull(snapshot.nowTask)
        assertEquals(2L, snapshot.nowTask!!.taskId)
        assertEquals("Chemistry", snapshot.nowTask!!.title)
        assertEquals("16:00–17:00", snapshot.nowTask!!.timeWindowLabel)

        assertEquals(listOf(3L, 4L, 5L), snapshot.upNextTasks.map { it.taskId })
        assertEquals("17:30–18:15", snapshot.upNextTasks[0].timeWindowLabel)
        // Next boundary is end of active Chemistry (1020)
        assertEquals(1020, snapshot.nextBoundaryMinuteOfDay)
    }

    @Test
    fun emitsAllDoneStateWhenAllTodayTimedTasksAreCompleted() {
        val tasks = listOf(
            timedTask(id = 1L, title = "Morning Study", startMinute = 540, isCompleted = true),
            timedTask(id = 2L, title = "Afternoon Lab", startMinute = 840, isCompleted = true),
            // Tomorrow task should NOT break Today's all-done state
            timedTask(id = 3L, title = "Tomorrow", startMinute = 540, dateEpochDay = todayEpochDay + 1L)
        )

        val snapshot = WidgetSnapshotBuilder.build(
            todayEpochDay = todayEpochDay,
            tasks = tasks,
            currentMinuteOfDay = 1000,
            widgetTodayOnly = true
        )

        assertNull(snapshot.nowTask)
        assertEquals(emptyList<Any>(), snapshot.upNextTasks)
        assertEquals(WidgetEmptyState.ALL_DONE_TODAY, snapshot.emptyState)
        assertNull(snapshot.nextBoundaryMinuteOfDay)
    }

    @Test
    fun emitsNoTimedTasksStateWhenTodayIsEmptyOrOnlyHasPastIncomplete() {
        val emptySnapshot = WidgetSnapshotBuilder.build(
            todayEpochDay = todayEpochDay,
            tasks = emptyList(),
            currentMinuteOfDay = 600,
            widgetTodayOnly = true
        )
        assertEquals(WidgetEmptyState.NO_TIMED_TASKS_TODAY, emptySnapshot.emptyState)
        assertNull(emptySnapshot.nextBoundaryMinuteOfDay)

        val pastIncompleteOnly = WidgetSnapshotBuilder.build(
            todayEpochDay = todayEpochDay,
            tasks = listOf(timedTask(id = 1L, title = "Missed", startMinute = 480, durationMinutes = 30, isCompleted = false)),
            currentMinuteOfDay = 900,
            widgetTodayOnly = true
        )
        assertEquals(WidgetEmptyState.NO_TIMED_TASKS_TODAY, pastIncompleteOnly.emptyState)
        assertNull(pastIncompleteOnly.nextBoundaryMinuteOfDay)
    }

    @Test
    fun includesOvernightSpilloverFromYesterdayAndNeverLeaksTomorrow() {
        val tasks = listOf(
            // Started yesterday 23:00 (1380) for 120m -> spills [0..60) into today
            timedTask(
                id = 10L,
                title = "Night Shift",
                startMinute = 1380,
                durationMinutes = 120,
                dateEpochDay = todayEpochDay - 1L
            ),
            // Started yesterday 19:00 for 60m -> does NOT spill into today
            timedTask(
                id = 11L,
                title = "Yesterday Dinner",
                startMinute = 1140,
                durationMinutes = 60,
                dateEpochDay = todayEpochDay - 1L
            ),
            // Tomorrow task -> NEVER leaks into Today
            timedTask(
                id = 12L,
                title = "Tomorrow Morning",
                startMinute = 480,
                durationMinutes = 30,
                dateEpochDay = todayEpochDay + 1L
            )
        )

        val snapshot = WidgetSnapshotBuilder.build(
            todayEpochDay = todayEpochDay,
            tasks = tasks,
            currentMinuteOfDay = 30,
            widgetTodayOnly = true
        )

        assertEquals(WidgetEmptyState.NONE, snapshot.emptyState)
        assertEquals(10L, snapshot.nowTask!!.taskId)
        assertEquals("0:00–1:00", snapshot.nowTask!!.timeWindowLabel)
        assertEquals(0, snapshot.upNextTasks.size)
        assertEquals(60, snapshot.nextBoundaryMinuteOfDay)
    }

    @Test
    fun nextBoundaryRefreshSchedulesNextDay0001WhenNoTasksRemainToday() {
        val today = LocalDate.of(2026, 12, 19)
        val zone = ZoneOffset.UTC

        val expectedRolloverMillis = today.plusDays(1)
            .atTime(0, 1)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        // No remaining tasks today -> null boundary -> schedules tomorrow 00:01
        assertEquals(
            expectedRolloverMillis,
            WidgetSnapshotBuilder.computeNextBoundaryRefreshMillis(
                today = today,
                nextBoundaryMinuteOfDay = null,
                zoneId = zone
            )
        )

        // Past-midnight boundary -> also rolls over to tomorrow 00:01
        assertEquals(
            expectedRolloverMillis,
            WidgetSnapshotBuilder.computeNextBoundaryRefreshMillis(
                today = today,
                nextBoundaryMinuteOfDay = 1440,
                zoneId = zone
            )
        )

        // Same-day boundary (e.g., 16:30 = 990) -> schedules today 16:30
        val expectedSameDayMillis = today.atTime(16, 30)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        assertEquals(
            expectedSameDayMillis,
            WidgetSnapshotBuilder.computeNextBoundaryRefreshMillis(
                today = today,
                nextBoundaryMinuteOfDay = 990,
                zoneId = zone
            )
        )
    }
}
