package com.habit.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecurrenceEngineTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: TaskRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao()
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun dailyWeeklyAndMonthlyClampingGenerateExactDates() {
        val start = LocalDate.of(2026, 1, 31)

        // DAILY
        val daily = RecurrenceEngine.generateOccurrenceDates(
            anchorDate = start,
            rule = RecurrenceEngine.RULE_DAILY,
            rangeStart = start,
            rangeEnd = start.plusDays(4)
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 2, 2),
                LocalDate.of(2026, 2, 3),
                LocalDate.of(2026, 2, 4)
            ),
            daily
        )

        // WEEKLY (Saturday)
        val weekly = RecurrenceEngine.generateOccurrenceDates(
            anchorDate = start,
            rule = RecurrenceEngine.RULE_WEEKLY,
            rangeStart = LocalDate.of(2026, 2, 1),
            rangeEnd = LocalDate.of(2026, 2, 28)
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 2, 7),
                LocalDate.of(2026, 2, 14),
                LocalDate.of(2026, 2, 21),
                LocalDate.of(2026, 2, 28)
            ),
            weekly
        )
        assertTrue(weekly.all { it.dayOfWeek == start.dayOfWeek })

        // MONTHLY clamping across non-leap year 2026: Jan 31 -> Feb 28 -> Mar 31 -> Apr 30
        val monthly2026 = RecurrenceEngine.generateOccurrenceDates(
            anchorDate = start,
            rule = RecurrenceEngine.RULE_MONTHLY,
            rangeStart = start,
            rangeEnd = LocalDate.of(2026, 4, 30)
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 28),
                LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30)
            ),
            monthly2026
        )

        // MONTHLY clamping in leap year 2028: Jan 31 -> Feb 29 -> Mar 31
        val leapStart = LocalDate.of(2028, 1, 31)
        val monthly2028 = RecurrenceEngine.generateOccurrenceDates(
            anchorDate = leapStart,
            rule = RecurrenceEngine.RULE_MONTHLY,
            rangeStart = leapStart,
            rangeEnd = LocalDate.of(2028, 3, 31)
        )
        assertEquals(
            listOf(
                LocalDate.of(2028, 1, 31),
                LocalDate.of(2028, 2, 29),
                LocalDate.of(2028, 3, 31)
            ),
            monthly2028
        )
    }

    @Test
    fun materializeNeverCreatesDuplicateSeriesDateRows() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val seedId = repository.saveTaskWithRecurrence(
            task = TaskEntity(
                title = "Hydrate",
                iconKey = "water",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 540,
                durationMinutes = 15,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                createdAtMillis = 100L
            ),
            subtasks = listOf(SubtaskEntity(taskId = 0L, title = "Fill bottle", sortOrder = 0)),
            alerts = listOf(TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0)),
            horizonDays = 60L,
            today = today
        )

        val seed = repository.getTaskWithDetails(seedId)!!.task
        val seriesId = seed.recurrenceSeriesId!!

        // Repeated materializations for the same and overlapping ranges add 0 duplicates
        val secondPass = repository.materializeRecurringThrough(
            rangeEnd = today.plusDays(60),
            today = today
        )
        assertEquals(0, secondPass)

        val rows = database.taskDao().getRecurringSeriesRows(seriesId)
        assertEquals(61, rows.size) // day 0..60 inclusive
        assertEquals(rows.size, rows.map { it.dateEpochDay }.distinct().size)

        // Extending to day 70 adds strictly 10 new occurrences (days 61..70)
        val extended = repository.materializeRecurringThrough(
            rangeEnd = today.plusDays(70),
            today = today
        )
        assertEquals(10, extended)

        val afterExtend = database.taskDao().getRecurringSeriesRows(seriesId)
        assertEquals(71, afterExtend.size)
        assertEquals(afterExtend.size, afterExtend.map { it.dateEpochDay }.distinct().size)
        // Cloned subtasks & alerts exist on materialized future rows
        val futureDetails = repository.getTaskWithDetails(afterExtend.last().id)!!
        assertEquals(1, futureDetails.subtasks.size)
        assertEquals(1, futureDetails.alerts.size)
    }

    @Test
    fun deleteSingleOccurrenceDoesNotRespawnAndDeleteFutureStopsSeries() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val seedId = repository.saveTaskWithRecurrence(
            task = TaskEntity(
                title = "Evening Walk",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 1080,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                createdAtMillis = 100L
            ),
            horizonDays = 10L,
            today = today
        )
        val seriesId = repository.getTaskWithDetails(seedId)!!.task.recurrenceSeriesId!!

        // Delete Day 2 only -> Day 2 stays gone even after re-materializing forward
        val day2 = today.plusDays(2)
        val day2Task = repository.observeTasksForDate(day2.toEpochDay()).first().single()
        repository.deleteTaskWithScope(day2Task.task.id, RecurrenceEditScope.THIS_ONLY)
        assertTrue(repository.observeTasksForDate(day2.toEpochDay()).first().isEmpty())

        repository.materializeRecurringThrough(today.plusDays(15), today = today)
        assertTrue(repository.observeTasksForDate(day2.toEpochDay()).first().isEmpty())

        // Delete Day 5 and all future occurrences -> Days 0,1,3,4 remain as ONCE, Days 5+ gone
        val day5 = today.plusDays(5)
        val day5Task = repository.observeTasksForDate(day5.toEpochDay()).first().single()
        repository.deleteTaskWithScope(day5Task.task.id, RecurrenceEditScope.THIS_AND_FUTURE)

        assertTrue(repository.observeTasksForDate(day5.toEpochDay()).first().isEmpty())
        assertTrue(repository.observeTasksForDate(today.plusDays(10).toEpochDay()).first().isEmpty())

        val remainingRows = database.taskDao().getRecurringSeriesRows(seriesId)
        assertEquals(4, remainingRows.size) // Days 0, 1, 3, 4
        assertTrue(remainingRows.all { it.recurrenceRule == RecurrenceEngine.RULE_ONCE })

        // Re-materializing does not resurrect deleted future rows
        assertEquals(0, repository.materializeRecurringThrough(today.plusDays(20), today = today))
    }

    @Test
    fun editSingleVsFutureOccurrencesAndRuleChangeWorkProperly() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        repository.saveTaskWithRecurrence(
            task = TaskEntity(
                title = "Standup",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 540,
                durationMinutes = 15,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                createdAtMillis = 100L
            ),
            horizonDays = 5L,
            today = today
        )

        // Edit Day 1 ONLY
        val day1Task = repository.observeTasksForDate(today.plusDays(1).toEpochDay()).first().single().task
        repository.saveTaskWithRecurrence(
            task = day1Task.copy(title = "Special Day 1 Standup"),
            scope = RecurrenceEditScope.THIS_ONLY,
            today = today
        )
        assertEquals("Standup", repository.observeTasksForDate(today.toEpochDay()).first().single().task.title)
        assertEquals(
            "Special Day 1 Standup",
            repository.observeTasksForDate(today.plusDays(1).toEpochDay()).first().single().task.title
        )
        assertEquals("Standup", repository.observeTasksForDate(today.plusDays(2).toEpochDay()).first().single().task.title)

        // Edit Day 3 AND FUTURE (same rule, updated title & time)
        val day3Task = repository.observeTasksForDate(today.plusDays(3).toEpochDay()).first().single().task
        repository.saveTaskWithRecurrence(
            task = day3Task.copy(title = "Updated Standup", startMinuteOfDay = 600),
            scope = RecurrenceEditScope.THIS_AND_FUTURE,
            today = today
        )
        assertEquals("Standup", repository.observeTasksForDate(today.plusDays(2).toEpochDay()).first().single().task.title)
        assertEquals(540, repository.observeTasksForDate(today.plusDays(2).toEpochDay()).first().single().task.startMinuteOfDay)
        assertEquals("Updated Standup", repository.observeTasksForDate(today.plusDays(3).toEpochDay()).first().single().task.title)
        assertEquals(600, repository.observeTasksForDate(today.plusDays(5).toEpochDay()).first().single().task.startMinuteOfDay)

        // Edit Day 4 AND FUTURE changing rule DAILY -> WEEKLY
        val day4 = today.plusDays(4)
        val day4Task = repository.observeTasksForDate(day4.toEpochDay()).first().single().task
        val oldSeriesId = day4Task.recurrenceSeriesId
        repository.saveTaskWithRecurrence(
            task = day4Task.copy(title = "Weekly Sync", recurrenceRule = RecurrenceEngine.RULE_WEEKLY),
            scope = RecurrenceEditScope.THIS_AND_FUTURE,
            horizonDays = 14L,
            today = today
        )

        val updatedDay4 = repository.observeTasksForDate(day4.toEpochDay()).first().single().task
        assertEquals("Weekly Sync", updatedDay4.title)
        assertTrue(updatedDay4.recurrenceSeriesId != oldSeriesId)
        assertTrue(repository.observeTasksForDate(day4.plusDays(1).toEpochDay()).first().isEmpty())
        assertEquals("Weekly Sync", repository.observeTasksForDate(day4.plusDays(7).toEpochDay()).first().single().task.title)
    }

    @Test
    fun updatingWakeUpAndSleepTimesUpdatesOnlyFutureSystemAnchors() = runTest {
        val yesterday = LocalDate.of(2026, 12, 18)
        val today = LocalDate.of(2026, 12, 19)

        repository.seedSystemAnchorsIfNeeded(
            wakeUpMinuteOfDay = 480,
            sleepMinuteOfDay = 1320,
            todayEpochDay = yesterday.toEpochDay(),
            nowMillis = 100L,
            horizonDays = 5L
        )

        repository.updateFutureSystemAnchorTimes(
            wakeUpMinuteOfDay = 420,
            sleepMinuteOfDay = 1380,
            fromEpochDay = today.toEpochDay()
        )

        val yesterdayTasks = repository.observeTasksForDate(yesterday.toEpochDay()).first()
        assertEquals(480, yesterdayTasks.first { it.task.title == "Rise and Shine" }.task.startMinuteOfDay)
        assertEquals(1320, yesterdayTasks.first { it.task.title == "Wind Down" }.task.startMinuteOfDay)

        val todayTasks = repository.observeTasksForDate(today.toEpochDay()).first()
        assertEquals(420, todayTasks.first { it.task.title == "Rise and Shine" }.task.startMinuteOfDay)
        assertEquals(1380, todayTasks.first { it.task.title == "Wind Down" }.task.startMinuteOfDay)

        val futureTasks = repository.observeTasksForDate(today.plusDays(3).toEpochDay()).first()
        assertEquals(420, futureTasks.first { it.task.title == "Rise and Shine" }.task.startMinuteOfDay)
        assertEquals(1380, futureTasks.first { it.task.title == "Wind Down" }.task.startMinuteOfDay)
    }
}
