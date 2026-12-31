package com.habit.app

import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.ShiftOffset
import com.habit.app.domain.ShiftTasksPlanner
import com.habit.app.domain.SystemAnchorFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShiftTasksPlannerTest {

    private val todayEpochDay = 20450L

    private fun taskWithDetails(
        id: Long,
        title: String,
        startMinute: Int?,
        durationMinutes: Int = 30,
        isCompleted: Boolean = false,
        isSystemAnchor: Boolean = false,
        recurrenceRule: String = RecurrenceEngine.RULE_ONCE,
        recurrenceSeriesId: String? = null,
        dateEpochDay: Long? = todayEpochDay
    ): TaskWithDetails = TaskWithDetails(
        task = TaskEntity(
            id = id,
            title = title,
            dateEpochDay = dateEpochDay,
            startMinuteOfDay = startMinute,
            durationMinutes = durationMinutes,
            isCompleted = isCompleted,
            isSystemAnchor = isSystemAnchor,
            recurrenceRule = recurrenceRule,
            recurrenceSeriesId = recurrenceSeriesId,
            createdAtMillis = id * 100L
        ),
        subtasks = emptyList(),
        alerts = emptyList()
    )

    @Test
    fun fixedOffsetsExcludeCompletedAnchorsPastAndRecurringTasks() {
        val tasks = listOf(
            taskWithDetails(id = 1L, title = "Past Done", startMinute = 480, durationMinutes = 30, isCompleted = true),
            taskWithDetails(id = 2L, title = "Past Ended", startMinute = 540, durationMinutes = 30), // ends 570 < 600
            taskWithDetails(id = 3L, title = SystemAnchorFactory.RISE_AND_SHINE_TITLE, startMinute = 610, durationMinutes = 15, isSystemAnchor = true),
            taskWithDetails(id = 4L, title = "Daily Reading", startMinute = 660, durationMinutes = 30, recurrenceRule = RecurrenceEngine.RULE_DAILY, recurrenceSeriesId = "daily-1"),
            taskWithDetails(id = 5L, title = "Chemistry", startMinute = 720, durationMinutes = 60),
            taskWithDetails(id = 6L, title = "Math", startMinute = 840, durationMinutes = 45),
            taskWithDetails(id = 7L, title = SystemAnchorFactory.WIND_DOWN_TITLE, startMinute = 1320, durationMinutes = 15, isSystemAnchor = true)
        )

        val plan15 = ShiftTasksPlanner.plan(tasks, todayEpochDay, currentMinuteOfDay = 600, offset = ShiftOffset.PLUS_15)
        assertTrue(plan15.hasExcludedRecurringTasks)
        assertEquals(listOf(5L, 6L), plan15.candidates.map { it.taskId })
        assertEquals(listOf(735, 855), plan15.candidates.map { it.newStartMin })
        assertEquals(15, plan15.effectiveDeltaMinutes)

        val plan30 = ShiftTasksPlanner.plan(tasks, todayEpochDay, currentMinuteOfDay = 600, offset = ShiftOffset.PLUS_30)
        assertEquals(listOf(750, 870), plan30.candidates.map { it.newStartMin })

        val plan60 = ShiftTasksPlanner.plan(tasks, todayEpochDay, currentMinuteOfDay = 600, offset = ShiftOffset.PLUS_60)
        assertEquals(listOf(780, 900), plan60.candidates.map { it.newStartMin })
    }

    @Test
    fun snapToNowWorksForInProgressAndUpcomingTasks() {
        assertEquals(600, ShiftTasksPlanner.ceilToNearest5Minutes(600))
        assertEquals(605, ShiftTasksPlanner.ceilToNearest5Minutes(601))
        assertEquals(615, ShiftTasksPlanner.ceilToNearest5Minutes(612))

        // In-progress task: started 10:00 (600) lasting 60m, current time 10:12 (612) -> snaps to 10:15 (615), delta = +15m
        val inProgressTasks = listOf(
            taskWithDetails(id = 1L, title = "Lab", startMinute = 600, durationMinutes = 60),
            taskWithDetails(id = 2L, title = "Notes", startMinute = 660, durationMinutes = 30)
        )
        val inProgressPlan = ShiftTasksPlanner.plan(
            todayTasks = inProgressTasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = 612,
            offset = ShiftOffset.SnapToNow
        )
        assertEquals(15, inProgressPlan.effectiveDeltaMinutes)
        assertEquals(listOf(615, 675), inProgressPlan.candidates.map { it.newStartMin })

        // Upcoming task: starts 10:30 (630), current time 10:12 (612) -> snaps to 10:15 (615), delta = -15m
        val upcomingTasks = listOf(
            taskWithDetails(id = 3L, title = "Quiz Prep", startMinute = 630, durationMinutes = 30),
            taskWithDetails(id = 4L, title = "Break", startMinute = 690, durationMinutes = 15)
        )
        val upcomingPlan = ShiftTasksPlanner.plan(
            todayTasks = upcomingTasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = 612,
            offset = ShiftOffset.SnapToNow
        )
        assertEquals(-15, upcomingPlan.effectiveDeltaMinutes)
        assertEquals(listOf(615, 675), upcomingPlan.candidates.map { it.newStartMin })
    }

    @Test
    fun detectsConflictAgainstUncheckedAndRecurringTasks() {
        val tasks = listOf(
            taskWithDetails(id = 1L, title = "Study", startMinute = 600, durationMinutes = 60),   // 10:00-11:00 -> shifted 10:30-11:30
            taskWithDetails(id = 2L, title = "Tuition", startMinute = 660, durationMinutes = 60), // 11:00-12:00 (unchecked fixed)
            taskWithDetails(id = 3L, title = "Dinner", startMinute = 720, durationMinutes = 45),  // 12:00-12:45 -> shifted 12:30-13:15
            taskWithDetails(
                id = 4L,
                title = "Evening Routine",
                startMinute = 780, // 13:00-13:30 recurring fixed
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "rec-1"
            )
        )

        val plan = ShiftTasksPlanner.plan(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = 590,
            offset = ShiftOffset.PLUS_30,
            selectedTaskIds = setOf(1L, 3L) // Uncheck Tuition (#2)
        )

        assertEquals(2, plan.conflictCount)
        val study = plan.candidates.first { it.taskId == 1L }
        val tuition = plan.candidates.first { it.taskId == 2L }
        val dinner = plan.candidates.first { it.taskId == 3L }
        assertTrue(study.hasConflict)
        assertFalse(tuition.hasConflict)
        assertTrue(dinner.hasConflict)
    }

    @Test
    fun detectsWindDownOverflowAndRespectsExplicitMoveToTomorrowOptIn() {
        val tasks = listOf(
            taskWithDetails(id = 1L, title = "Late Revision", startMinute = 1290, durationMinutes = 30), // 21:30-22:00 -> shifted 22:00-22:30
            taskWithDetails(id = 2L, title = "Early Wrap", startMinute = 1230, durationMinutes = 30),    // 20:30-21:00 -> shifted 21:00-21:30
            taskWithDetails(id = 3L, title = SystemAnchorFactory.WIND_DOWN_TITLE, startMinute = 1320, durationMinutes = 15, isSystemAnchor = true)
        )

        val plan = ShiftTasksPlanner.plan(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = 1200,
            offset = ShiftOffset.PLUS_30
        )

        assertEquals(1320, plan.windDownMinuteOfDay)
        assertEquals(1, plan.windDownOverflowCount)
        assertTrue(plan.candidates.first { it.taskId == 1L }.exceedsWindDown)
        assertFalse(plan.candidates.first { it.taskId == 2L }.exceedsWindDown)

        // Default (opt-in FALSE): nothing moves to Tomorrow
        val keepTodayUpdates = ShiftTasksPlanner.buildUpdates(
            todayEpochDay = todayEpochDay,
            plan = plan,
            selectedTaskIds = setOf(1L, 2L),
            moveOverflowingToTomorrow = false
        )
        assertTrue(keepTodayUpdates.all { it.newDateEpochDay == todayEpochDay })

        // Explicit opt-in TRUE: only overflowing checked task moves to Tomorrow
        val moveUpdates = ShiftTasksPlanner.buildUpdates(
            todayEpochDay = todayEpochDay,
            plan = plan,
            selectedTaskIds = setOf(1L, 2L),
            moveOverflowingToTomorrow = true
        )
        val movedLate = moveUpdates.first { it.taskId == 1L }
        val keptEarly = moveUpdates.first { it.taskId == 2L }
        assertEquals(todayEpochDay + 1L, movedLate.newDateEpochDay)
        assertEquals(ShiftTasksPlanner.DEFAULT_WAKE_UP_MINUTE, movedLate.newStartMinuteOfDay)
        assertEquals(todayEpochDay, keptEarly.newDateEpochDay)
        assertEquals(1260, keptEarly.newStartMinuteOfDay)
    }

    @Test
    fun overflowingTasksPlaceSequentiallyAtWakeUpMinuteAndResolveRenamedSleepAnchor() {
        val tasks = listOf(
            taskWithDetails(id = 1L, title = "Late Prep", startMinute = 1290, durationMinutes = 60), // 21:30 + 60m -> 22:30
            taskWithDetails(id = 2L, title = "Night Pack", startMinute = 1350, durationMinutes = 30), // 22:30 + 60m -> 23:30
            taskWithDetails(
                id = 3L,
                title = "Lights Out",
                startMinute = 1320,
                durationMinutes = 15,
                isSystemAnchor = true,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = SystemAnchorFactory.SLEEP_ANCHOR_SERIES_ID
            ).let { it.copy(task = it.task.copy(iconKey = "moon")) }
        )

        val resolved = ShiftTasksPlanner.resolveWindDownMinute(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            fallbackWindDownMinute = 1400
        )
        assertEquals(1320, resolved)

        val plan = ShiftTasksPlanner.plan(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = 1260,
            offset = ShiftOffset.PLUS_60,
            fallbackWindDownMinute = 1400
        )
        assertEquals(2, plan.windDownOverflowCount)

        val updates = ShiftTasksPlanner.buildUpdates(
            todayEpochDay = todayEpochDay,
            plan = plan,
            selectedTaskIds = setOf(1L, 2L),
            moveOverflowingToTomorrow = true,
            wakeUpMinuteOfDay = 450 // 07:30
        )
        val firstMoved = updates.first { it.taskId == 1L }
        val secondMoved = updates.first { it.taskId == 2L }
        assertEquals(todayEpochDay + 1L, firstMoved.newDateEpochDay)
        assertEquals(450, firstMoved.newStartMinuteOfDay) // 07:30, NOT 22:30
        assertEquals(todayEpochDay + 1L, secondMoved.newDateEpochDay)
        assertEquals(510, secondMoved.newStartMinuteOfDay) // 08:30 sequentially after 60m task
    }
}
