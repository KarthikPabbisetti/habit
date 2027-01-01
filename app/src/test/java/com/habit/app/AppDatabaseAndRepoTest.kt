package com.habit.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.ShiftTaskUpdate
import com.habit.app.domain.TaskScheduleMode
import com.habit.app.domain.TaskValidator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDatabaseAndRepoTest {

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
    fun inboxUnreadCountMatchesOnlyUnscheduledUncompletedTasks() = runTest {
        // 1. Open inbox task (counted)
        val openInboxId = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Open inbox task",
                dateEpochDay = null,
                isCompleted = false,
                createdAtMillis = 1000L
            )
        )
        // 2. Completed inbox task (excluded)
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Completed inbox task",
                dateEpochDay = null,
                isCompleted = true,
                createdAtMillis = 2000L
            )
        )
        // 3. Open scheduled task on a date (excluded)
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Scheduled task",
                dateEpochDay = 20400L,
                startMinuteOfDay = 540,
                isCompleted = false,
                createdAtMillis = 3000L
            )
        )
        // 4. Open all-day task on a date (excluded)
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "All-day task",
                dateEpochDay = 20400L,
                startMinuteOfDay = null,
                isCompleted = false,
                createdAtMillis = 4000L
            )
        )

        assertEquals(1, repository.observeInboxUnreadCount().first())

        repository.setTaskCompleted(openInboxId, true)
        assertEquals(0, repository.observeInboxUnreadCount().first())
    }

    @Test
    fun taskWithDetailsRelationAndCascadeDeleteWork() = runTest {
        val taskId = repository.saveTaskWithDetails(
            task = TaskEntity(
                title = "Morning Deep Work",
                iconKey = "code",
                colorHex = "#2E5278",
                dateEpochDay = 20401L,
                startMinuteOfDay = 540,
                durationMinutes = 0, // coerced to >= 1
                notes = "Focus block",
                recurrenceRule = "DAILY",
                recurrenceSeriesId = "series-1",
                createdAtMillis = 5000L
            ),
            subtasks = listOf(
                SubtaskEntity(taskId = 0L, title = "Step 1", sortOrder = 0),
                SubtaskEntity(taskId = 0L, title = "Step 2", sortOrder = 1)
            ),
            alerts = listOf(
                TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0),
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = "BEFORE_START",
                    offsetMinutes = 15,
                    useAlarmSound = true
                )
            )
        )

        val loaded = repository.getTaskWithDetails(taskId)
        assertNotNull(loaded)
        assertEquals(1, loaded!!.task.durationMinutes)
        assertEquals(2, loaded.subtasks.size)
        assertEquals(2, loaded.alerts.size)
        assertEquals(listOf("Step 1", "Step 2"), loaded.subtasks.sortedBy { it.sortOrder }.map { it.title })

        repository.upsertAlertLogs(
            listOf(
                ScheduledAlertLogEntity(
                    requestCode = 9001,
                    taskId = taskId,
                    taskTitle = loaded.task.title,
                    triggerAtMillis = 99999L,
                    label = "At start of task"
                )
            )
        )
        assertEquals(1, repository.getAlertLogsForTask(taskId).size)

        repository.markAlertFired(9001)
        assertTrue(repository.getAlertLogsForTask(taskId).single().wasFired)

        repository.deleteTask(taskId)
        assertNull(repository.getTaskWithDetails(taskId))
        assertTrue(repository.getAlertLogsForTask(taskId).isEmpty())
    }

    @Test
    fun seedSystemAnchorsInsertsBothDailyAnchorsIdempotently() = runTest {
        val epochDay = 20441L
        val firstInserted = repository.seedSystemAnchorsIfNeeded(
            wakeUpMinuteOfDay = 480,
            sleepMinuteOfDay = 1320,
            todayEpochDay = epochDay,
            nowMillis = 10_000L
        )
        assertTrue(firstInserted)

        val secondInserted = repository.seedSystemAnchorsIfNeeded(
            wakeUpMinuteOfDay = 420,
            sleepMinuteOfDay = 1380,
            todayEpochDay = epochDay,
            nowMillis = 20_000L
        )
        assertEquals(false, secondInserted)

        val dayTasks = repository.observeTasksForDate(epochDay).first()
        assertEquals(2, dayTasks.size)
        assertEquals(listOf("Rise and Shine", "Wind Down"), dayTasks.map { it.task.title })
        assertTrue(dayTasks.all { it.task.isSystemAnchor && it.task.recurrenceRule == "DAILY" })
        assertTrue(dayTasks.all { it.task.durationMinutes == 15 })
        // System anchors are scheduled on a date, so Inbox unread count stays 0.
        assertEquals(0, repository.observeInboxUnreadCount().first())
    }

    @Test
    fun observeTaskColorDotsInRangeReturnsColorsOrderedByStartTime() = runTest {
        val day1 = 20440L
        val day2 = 20442L
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Later",
                colorHex = "#2E5278",
                dateEpochDay = day1,
                startMinuteOfDay = 720,
                createdAtMillis = 1L
            )
        )
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Earlier",
                colorHex = "#F29F97",
                dateEpochDay = day1,
                startMinuteOfDay = 480,
                createdAtMillis = 2L
            )
        )
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Other Day",
                colorHex = "#82B965",
                dateEpochDay = day2,
                startMinuteOfDay = 540,
                createdAtMillis = 3L
            )
        )
        // Out of range (excluded)
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Outside",
                colorHex = "#1A1A1A",
                dateEpochDay = day2 + 10L,
                startMinuteOfDay = 540,
                createdAtMillis = 4L
            )
        )

        val dots = repository.observeTaskColorDotsInRange(day1, day2).first()
        assertEquals(3, dots.size)
        assertEquals(listOf("#F29F97", "#2E5278", "#82B965"), dots.map { it.colorHex })
    }

    @Test
    fun duplicateTaskClonesSubtasksAndAlertsAsIncompleteNonAnchor() = runTest {
        val originalId = repository.saveTaskWithDetails(
            task = TaskEntity(
                title = "Rise and Shine",
                iconKey = "alarm",
                colorHex = "#F29F97",
                dateEpochDay = 20441L,
                startMinuteOfDay = 480,
                durationMinutes = 15,
                isCompleted = true,
                notes = "Morning routine",
                recurrenceRule = "DAILY",
                recurrenceSeriesId = "orig-series",
                isSystemAnchor = true,
                createdAtMillis = 1000L
            ),
            subtasks = listOf(
                SubtaskEntity(taskId = 0L, title = "Hydrate", isCompleted = true, sortOrder = 0),
                SubtaskEntity(taskId = 0L, title = "Stretch", isCompleted = false, sortOrder = 1)
            ),
            alerts = listOf(
                TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0),
                TaskAlertEntity(taskId = 0L, triggerType = "BEFORE_START", offsetMinutes = 10, useAlarmSound = true)
            )
        )

        val duplicateId = repository.duplicateTask(originalId, nowMillis = 2000L)
        assertNotNull(duplicateId)

        val original = repository.getTaskWithDetails(originalId)!!
        val duplicate = repository.getTaskWithDetails(duplicateId!!)!!

        assertEquals(original.task.title, duplicate.task.title)
        assertEquals(original.task.notes, duplicate.task.notes)
        assertEquals(original.task.dateEpochDay, duplicate.task.dateEpochDay)
        assertEquals(false, duplicate.task.isCompleted)
        assertEquals(false, duplicate.task.isSystemAnchor)
        assertEquals(RecurrenceEngine.RULE_ONCE, duplicate.task.recurrenceRule)
        assertNull(duplicate.task.recurrenceSeriesId)
        assertEquals(2, duplicate.subtasks.size)
        assertTrue(duplicate.subtasks.all { !it.isCompleted })
        assertEquals(listOf("Hydrate", "Stretch"), duplicate.subtasks.sortedBy { it.sortOrder }.map { it.title })
        assertEquals(2, duplicate.alerts.size)
        assertEquals(true, duplicate.alerts.any { it.triggerType == "BEFORE_START" && it.offsetMinutes == 10 && it.useAlarmSound })

        // Toggle subtask live on duplicate and verify original is unaffected
        val firstDupSubtask = duplicate.subtasks.first { it.title == "Hydrate" }
        repository.setSubtaskCompleted(firstDupSubtask.id, true)
        assertTrue(
            repository.getTaskWithDetails(duplicateId)!!
                .subtasks.first { it.title == "Hydrate" }.isCompleted
        )
        assertEquals(true, original.subtasks.first { it.title == "Hydrate" }.isCompleted)
    }

    @Test
    fun editTaskReplacesSubtasksAndAlertsCleanly() = runTest {
        val taskId = repository.saveTaskWithDetails(
            task = TaskEntity(
                title = "Initial",
                dateEpochDay = 20441L,
                startMinuteOfDay = 600,
                durationMinutes = 30,
                createdAtMillis = 100L
            ),
            subtasks = listOf(SubtaskEntity(taskId = 0L, title = "Old step", sortOrder = 0)),
            alerts = listOf(TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0))
        )

        repository.saveTaskWithDetails(
            task = TaskEntity(
                id = taskId,
                title = "Updated",
                dateEpochDay = 20441L,
                startMinuteOfDay = 660,
                durationMinutes = 45,
                notes = "Updated notes",
                createdAtMillis = 100L
            ),
            subtasks = listOf(
                SubtaskEntity(taskId = 0L, title = "New A", sortOrder = 0),
                SubtaskEntity(taskId = 0L, title = "New B", sortOrder = 1)
            ),
            alerts = listOf(
                TaskAlertEntity(taskId = 0L, triggerType = "AT_END", offsetMinutes = 0, useAlarmSound = false)
            )
        )

        val loaded = repository.getTaskWithDetails(taskId)!!
        assertEquals("Updated", loaded.task.title)
        assertEquals(660, loaded.task.startMinuteOfDay)
        assertEquals(45, loaded.task.durationMinutes)
        assertEquals("Updated notes", loaded.task.notes)
        assertEquals(listOf("New A", "New B"), loaded.subtasks.sortedBy { it.sortOrder }.map { it.title })
        assertEquals(1, loaded.alerts.size)
        assertEquals("AT_END", loaded.alerts.single().triggerType)
    }

    @Test
    fun schedulingInboxTaskAndMutationsUpdateUnreadCountAndSplitLists() = runTest {
        val targetDay = 20445L

        val idA = repository.saveTaskWithDetails(
            TaskEntity(title = "Buy groceries", dateEpochDay = null, durationMinutes = 90, createdAtMillis = 1L)
        )
        val idB = repository.saveTaskWithDetails(
            TaskEntity(title = "Read chapter 3", dateEpochDay = null, durationMinutes = 45, createdAtMillis = 2L)
        )
        val idC = repository.saveTaskWithDetails(
            TaskEntity(title = "Call dentist", dateEpochDay = null, durationMinutes = 15, createdAtMillis = 3L)
        )

        assertEquals(3, repository.observeInboxUnreadCount().first())

        // Complete one -> unread drops to 2, completed stays in Inbox
        repository.setTaskCompleted(idA, true)
        assertEquals(2, repository.observeInboxUnreadCount().first())
        assertEquals(3, repository.observeInboxTasks().first().size)

        // Schedule one to Timeline -> unread drops to 1, leaves Inbox, appears on targetDay
        assertTrue(repository.scheduleTask(idB, dateEpochDay = targetDay, startMinuteOfDay = 600))
        assertEquals(1, repository.observeInboxUnreadCount().first())
        assertEquals(2, repository.observeInboxTasks().first().size)
        val dayTasks = repository.observeTasksForDate(targetDay).first()
        assertEquals(1, dayTasks.size)
        assertEquals(600, dayTasks.single().task.startMinuteOfDay)

        // Delete remaining open inbox task -> unread drops to 0
        repository.deleteTask(idC)
        assertEquals(0, repository.observeInboxUnreadCount().first())
    }

    @Test(expected = IllegalArgumentException::class)
    fun repositoryRejectsInboxTaskWithStartMinute() = runTest {
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Bad Inbox",
                dateEpochDay = null,
                startMinuteOfDay = 540,
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun repositoryRejectsRecurringInboxTask() = runTest {
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Bad Recurring Inbox",
                dateEpochDay = null,
                startMinuteOfDay = null,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "series-bad",
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun repositoryRejectsDuplicateSeriesDateRow() = runTest {
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Occurrence 1",
                dateEpochDay = 20445L,
                startMinuteOfDay = 540,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "dup-series",
                createdAtMillis = 1L
            )
        )
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Occurrence 1 duplicate",
                dateEpochDay = 20445L,
                startMinuteOfDay = 600,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "dup-series",
                createdAtMillis = 2L
            )
        )
    }

    @Test
    fun repositoryClampsDurationAndSanitizesMalformedColorHex() = runTest {
        val id = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Marathon",
                colorHex = "invalid-hex",
                dateEpochDay = 20445L,
                startMinuteOfDay = 600,
                durationMinutes = 5000,
                createdAtMillis = 1L
            )
        )
        val loaded = repository.getTaskWithDetails(id)!!.task
        assertEquals(1440, loaded.durationMinutes)
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, loaded.colorHex)
    }

    @Test
    fun moveToInboxClearsDateStartRecurrenceAndCancelsAlarms() = runTest {
        val canceledCodes = mutableListOf<Int>()
        val repoWithAlarmHook = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onCancelAlarmRequestCodes = { codes -> canceledCodes.addAll(codes) }
        )
        val taskId = repoWithAlarmHook.saveTaskWithDetails(
            TaskEntity(
                title = "Scheduled Recurring",
                dateEpochDay = 20445L,
                startMinuteOfDay = 600,
                durationMinutes = 45,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "move-series",
                createdAtMillis = 1L
            )
        )
        repoWithAlarmHook.upsertAlertLogs(
            listOf(
                ScheduledAlertLogEntity(
                    requestCode = 7771,
                    taskId = taskId,
                    taskTitle = "Scheduled Recurring",
                    triggerAtMillis = 999_999L,
                    label = "At start of task"
                )
            )
        )

        assertTrue(repoWithAlarmHook.moveToInbox(taskId))
        val moved = repoWithAlarmHook.getTaskWithDetails(taskId)!!.task
        assertNull(moved.dateEpochDay)
        assertNull(moved.startMinuteOfDay)
        assertEquals(RecurrenceEngine.RULE_ONCE, moved.recurrenceRule)
        assertNull(moved.recurrenceSeriesId)
        assertTrue(repoWithAlarmHook.getAlertLogsForTask(taskId).isEmpty())
        assertEquals(listOf(7771), canceledCodes)

        // Convert back to All-Day then Timed
        assertTrue(
            repoWithAlarmHook.convertTaskMode(
                taskId = taskId,
                mode = TaskScheduleMode.ALL_DAY,
                dateEpochDay = 20446L
            )
        )
        val allDay = repoWithAlarmHook.getTaskWithDetails(taskId)!!.task
        assertEquals(20446L, allDay.dateEpochDay)
        assertNull(allDay.startMinuteOfDay)

        assertTrue(
            repoWithAlarmHook.convertTaskMode(
                taskId = taskId,
                mode = TaskScheduleMode.TIMED,
                dateEpochDay = 20446L,
                startMinuteOfDay = 510
            )
        )
        val timed = repoWithAlarmHook.getTaskWithDetails(taskId)!!.task
        assertEquals(20446L, timed.dateEpochDay)
        assertEquals(510, timed.startMinuteOfDay)
    }

    @Test
    fun observeTasksForDateWithOvernightReturnsPreviousAndSelectedDays() = runTest {
        val dayD = 20450L
        repository.saveTaskWithDetails(
            TaskEntity(title = "D-2", dateEpochDay = dayD - 2L, startMinuteOfDay = 600, createdAtMillis = 1L)
        )
        repository.saveTaskWithDetails(
            TaskEntity(title = "D-1", dateEpochDay = dayD - 1L, startMinuteOfDay = 1380, durationMinutes = 120, createdAtMillis = 2L)
        )
        repository.saveTaskWithDetails(
            TaskEntity(title = "D", dateEpochDay = dayD, startMinuteOfDay = 480, createdAtMillis = 3L)
        )
        repository.saveTaskWithDetails(
            TaskEntity(title = "D+1", dateEpochDay = dayD + 1L, startMinuteOfDay = 480, createdAtMillis = 4L)
        )

        val window = repository.observeTasksForDateWithOvernight(dayD).first()
        assertEquals(listOf("D-1", "D"), window.map { it.task.title })
    }

    @Test
    fun completingTaskCancelsPendingAlarmLogsAndDuplicateCopiesNoAlertLogs() = runTest {
        val canceledCodes = mutableListOf<Int>()
        val repoWithAlarmHook = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onCancelAlarmRequestCodes = { codes -> canceledCodes.addAll(codes) }
        )
        val originalId = repoWithAlarmHook.saveTaskWithDetails(
            TaskEntity(
                title = "Exam Prep",
                dateEpochDay = 20455L,
                startMinuteOfDay = 540,
                durationMinutes = 60,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "orig-exam-series",
                createdAtMillis = 1000L
            )
        )
        repoWithAlarmHook.upsertAlertLogs(
            listOf(
                ScheduledAlertLogEntity(
                    requestCode = 8888,
                    taskId = originalId,
                    taskTitle = "Exam Prep",
                    triggerAtMillis = 555_555L,
                    label = "At start of task"
                )
            )
        )

        val duplicateId = repoWithAlarmHook.duplicateTask(originalId, nowMillis = 2000L)!!
        val duplicateTask = repoWithAlarmHook.getTaskWithDetails(duplicateId)!!.task
        assertTrue(duplicateId != originalId)
        assertEquals(RecurrenceEngine.RULE_ONCE, duplicateTask.recurrenceRule)
        assertNull(duplicateTask.recurrenceSeriesId)
        assertEquals(2000L, duplicateTask.createdAtMillis)
        assertTrue(repoWithAlarmHook.getAlertLogsForTask(duplicateId).isEmpty())

        // Materializing forward must NOT clone 60 future copies from the duplicated task
        repoWithAlarmHook.materializeRecurringThrough(java.time.LocalDate.ofEpochDay(20455L).plusDays(10), java.time.LocalDate.ofEpochDay(20455L))
        assertEquals(1, database.taskDao().getAllTasksWithDetails().count { it.task.recurrenceRule == RecurrenceEngine.RULE_ONCE })

        repoWithAlarmHook.setTaskCompleted(originalId, true)
        assertTrue(repoWithAlarmHook.getAlertLogsForTask(originalId).isEmpty())
        assertEquals(listOf(8888), canceledCodes)
    }

    @Test
    fun applyAndUndoTaskShiftsAreTransactionalAndRestoreExactSnapshot() = runTest {
        var syncCalls = 0
        val txRepo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onScheduleChanged = { syncCalls++ },
            database = database
        )
        val day = 20460L
        val idA = txRepo.saveTaskWithDetails(
            TaskEntity(title = "Task A", dateEpochDay = day, startMinuteOfDay = 600, durationMinutes = 30, createdAtMillis = 1L)
        )
        val idB = txRepo.saveTaskWithDetails(
            TaskEntity(title = "Task B", dateEpochDay = day, startMinuteOfDay = 720, durationMinutes = 45, createdAtMillis = 2L)
        )
        syncCalls = 0

        val snapshot = txRepo.applyTaskShifts(
            listOf(
                ShiftTaskUpdate(idA, day, 630),
                ShiftTaskUpdate(idB, day + 1L, 750)
            )
        )
        assertEquals(2, snapshot.size)
        assertEquals(1, syncCalls)
        assertEquals(630, txRepo.getTaskWithDetails(idA)!!.task.startMinuteOfDay)
        assertEquals(day + 1L, txRepo.getTaskWithDetails(idB)!!.task.dateEpochDay)
        assertEquals(750, txRepo.getTaskWithDetails(idB)!!.task.startMinuteOfDay)

        txRepo.restoreTaskShifts(snapshot)
        assertEquals(2, syncCalls)
        assertEquals(day, txRepo.getTaskWithDetails(idA)!!.task.dateEpochDay)
        assertEquals(600, txRepo.getTaskWithDetails(idA)!!.task.startMinuteOfDay)
        assertEquals(day, txRepo.getTaskWithDetails(idB)!!.task.dateEpochDay)
        assertEquals(720, txRepo.getTaskWithDetails(idB)!!.task.startMinuteOfDay)
    }

    @Test
    fun restoreDeletedTaskRecoversTaskSubtasksAndAlerts() = runTest {
        val txRepo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            database = database
        )
        val id = txRepo.saveTaskWithDetails(
            task = TaskEntity(
                title = "Undo Me",
                dateEpochDay = 20461L,
                startMinuteOfDay = 540,
                durationMinutes = 30,
                createdAtMillis = 55L
            ),
            subtasks = listOf(SubtaskEntity(taskId = 0L, title = "Sub 1", isCompleted = true, sortOrder = 0)),
            alerts = listOf(TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0))
        )
        val snapshot = txRepo.getTaskWithDetails(id)!!

        txRepo.deleteTask(id)
        assertNull(txRepo.getTaskWithDetails(id))

        val restoredId = txRepo.restoreDeletedTask(snapshot)
        assertEquals(id, restoredId)
        val restored = txRepo.getTaskWithDetails(restoredId)!!
        assertEquals("Undo Me", restored.task.title)
        assertEquals(listOf("Sub 1"), restored.subtasks.map { it.title })
        assertEquals(true, restored.subtasks.single().isCompleted)
        assertEquals(1, restored.alerts.size)
    }

    @Test
    fun applyTaskShiftsRejectsDuplicateSeriesOccurrenceAndRollsBack() = runTest {
        val txRepo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            database = database
        )
        val day1 = 20470L
        val day2 = 20471L
        val otherTaskId = txRepo.saveTaskWithDetails(
            TaskEntity(
                title = "Unrelated Task",
                dateEpochDay = day1,
                startMinuteOfDay = 500,
                durationMinutes = 30,
                createdAtMillis = 1L
            )
        )
        val seriesDay1Id = txRepo.saveTaskWithDetails(
            TaskEntity(
                title = "Daily Task",
                dateEpochDay = day1,
                startMinuteOfDay = 1350,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "shift-dup-series",
                createdAtMillis = 2L
            )
        )
        txRepo.saveTaskWithDetails(
            TaskEntity(
                title = "Daily Task",
                dateEpochDay = day2,
                startMinuteOfDay = 1350,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "shift-dup-series",
                createdAtMillis = 3L
            )
        )

        val failed = runCatching {
            txRepo.applyTaskShifts(
                listOf(
                    ShiftTaskUpdate(otherTaskId, day1, 560),
                    ShiftTaskUpdate(seriesDay1Id, day2, 480)
                )
            )
        }.exceptionOrNull()

        assertTrue(failed is IllegalArgumentException)
        // Transactional rollback kept the earlier shift untouched
        assertEquals(500, txRepo.getTaskWithDetails(otherTaskId)!!.task.startMinuteOfDay)
        assertEquals(day1, txRepo.getTaskWithDetails(seriesDay1Id)!!.task.dateEpochDay)
    }

    @Test
    fun batchedMaterializeRecurringProducesIdenticalInstancesWithZeroDuplicatesAndClonesTemplates() = runTest {
        val tempFile = java.io.File.createTempFile("batch_recurrence_prefs", ".preferences_pb")
        tempFile.deleteOnExit()
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFile }
        )
        val prefsRepo = com.habit.app.data.prefs.UserPreferencesRepository(dataStore)
        val txRepo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            database = database,
            userPreferencesRepository = prefsRepo
        )

        val startDay = java.time.LocalDate.of(2026, 12, 1)
        val startEpoch = startDay.toEpochDay()

        // Active DAILY series with out-of-order completed subtasks and alerts
        val meditationTaskId = database.taskDao().insertTask(
            TaskEntity(
                title = "Morning Meditation",
                dateEpochDay = startEpoch,
                startMinuteOfDay = 480,
                durationMinutes = 20,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "daily-meditation",
                createdAtMillis = 100L
            )
        )
        database.taskDao().insertSubtasks(
            listOf(
                SubtaskEntity(taskId = meditationTaskId, title = "Second", isCompleted = true, sortOrder = 5),
                SubtaskEntity(taskId = meditationTaskId, title = "First", isCompleted = true, sortOrder = 1)
            )
        )
        database.taskDao().insertAlerts(
            listOf(
                TaskAlertEntity(
                    taskId = meditationTaskId,
                    triggerType = "AT_START",
                    offsetMinutes = 0,
                    useAlarmSound = true
                )
            )
        )

        // Stopped ONCE row on startDay + 2 sharing the same seriesId must prevent duplicate on day + 2
        database.taskDao().insertTask(
            TaskEntity(
                title = "Stopped override",
                dateEpochDay = startEpoch + 2L,
                startMinuteOfDay = 510,
                durationMinutes = 20,
                recurrenceRule = RecurrenceEngine.RULE_ONCE,
                recurrenceSeriesId = "daily-meditation",
                createdAtMillis = 101L
            )
        )

        // Active WEEKLY series
        txRepo.saveTaskWithDetails(
            task = TaskEntity(
                title = "Weekly Review",
                dateEpochDay = startEpoch,
                startMinuteOfDay = 1080,
                durationMinutes = 45,
                recurrenceRule = RecurrenceEngine.RULE_WEEKLY,
                recurrenceSeriesId = "weekly-review",
                createdAtMillis = 200L
            )
        )

        val rangeEnd = startDay.plusDays(14)
        val firstInserted = txRepo.materializeRecurringThrough(
            rangeEnd = rangeEnd,
            today = startDay,
            nowMillis = 5000L
        )
        // Daily: days 1..14 minus day 2 (existing ONCE row) = 13 rows; Weekly: days 7, 14 = 2 rows -> 15 total
        assertEquals(15, firstInserted)

        // Second pass is completely idempotent with 0 duplicates
        val secondInserted = txRepo.materializeRecurringThrough(
            rangeEnd = rangeEnd,
            today = startDay,
            nowMillis = 6000L
        )
        assertEquals(0, secondInserted)

        val allTasks = database.taskDao().getAllTasksWithDetails()
        val seriesDateKeys = allTasks.mapNotNull { details ->
            val sid = details.task.recurrenceSeriesId
            val day = details.task.dateEpochDay
            if (sid != null && day != null) sid to day else null
        }
        assertEquals(seriesDateKeys.size, seriesDateKeys.toSet().size)

        // Verify template subtask normalization (isCompleted = false, sortOrder = 0..n-1) and alert cloning
        val generatedMeditation = allTasks.first {
            it.task.recurrenceSeriesId == "daily-meditation" && it.task.dateEpochDay == startEpoch + 3L
        }
        assertEquals(listOf("First", "Second"), generatedMeditation.subtasks.sortedBy { it.sortOrder }.map { it.title })
        assertEquals(listOf(0, 1), generatedMeditation.subtasks.sortedBy { it.sortOrder }.map { it.sortOrder })
        assertTrue(generatedMeditation.subtasks.all { !it.isCompleted })
        assertEquals(1, generatedMeditation.alerts.size)
        assertTrue(generatedMeditation.alerts.single().useAlarmSound)

        // Verify high-water marks advanced atomically
        assertEquals(startEpoch + 14L, prefsRepo.getSeriesHighWaterEpochDay("daily-meditation"))
        assertEquals(startEpoch + 14L, prefsRepo.getSeriesHighWaterEpochDay("weekly-review"))
    }

    @Test
    fun batchedMaterializeRecurringRollsBackTransactionAndSkipsHighWaterOnFailure() = runTest {
        val tempFile = java.io.File.createTempFile("batch_rollback_prefs", ".preferences_pb")
        tempFile.deleteOnExit()
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFile }
        )
        val prefsRepo = com.habit.app.data.prefs.UserPreferencesRepository(dataStore)
        val realDao = database.taskDao()
        val failingDao = object : com.habit.app.data.db.TaskDao by realDao {
            override suspend fun insertAlerts(alerts: List<TaskAlertEntity>): List<Long> {
                throw IllegalStateException("Simulated alert insert failure")
            }
        }
        val txRepo = TaskRepository(
            taskDao = failingDao,
            alertLogDao = database.scheduledAlertLogDao(),
            database = database,
            userPreferencesRepository = prefsRepo
        )

        val startDay = java.time.LocalDate.of(2026, 12, 1)
        realDao.upsertTaskWithDetails(
            task = TaskEntity(
                title = "Rollback Habit",
                dateEpochDay = startDay.toEpochDay(),
                startMinuteOfDay = 540,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "rollback-series",
                createdAtMillis = 10L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0))
        )

        val failure = runCatching {
            txRepo.materializeRecurringThrough(
                rangeEnd = startDay.plusDays(5),
                today = startDay,
                nowMillis = 1000L
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        // Transaction rolled back: only the original seed row remains, and high-water mark was NOT written
        assertEquals(1, realDao.getAllTasksWithDetails().size)
        assertNull(prefsRepo.getSeriesHighWaterEpochDay("rollback-series"))
    }

    @Test
    fun batchedMaterializeRecurringExecutesConstantQueriesAcross50SeriesAnd1000Rows() = runTest {
        val tempFile = java.io.File.createTempFile("batch_bench_prefs", ".preferences_pb")
        tempFile.deleteOnExit()
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFile }
        )
        val prefsRepo = com.habit.app.data.prefs.UserPreferencesRepository(dataStore)
        val realDao = database.taskDao()

        val baseDay = java.time.LocalDate.of(2026, 11, 1)
        val baseEpoch = baseDay.toEpochDay()

        // Seed 50 recurring series x 20 existing rows = 1,000 task rows
        val seedTasks = mutableListOf<TaskEntity>()
        for (s in 1..50) {
            for (d in 0 until 20) {
                seedTasks.add(
                    TaskEntity(
                        title = "Habit $s",
                        dateEpochDay = baseEpoch + d,
                        startMinuteOfDay = 480 + (s % 10) * 30,
                        durationMinutes = 30,
                        recurrenceRule = RecurrenceEngine.RULE_DAILY,
                        recurrenceSeriesId = "series-$s",
                        createdAtMillis = (s * 100 + d).toLong()
                    )
                )
            }
        }
        realDao.insertTasks(seedTasks)
        assertEquals(1_000, realDao.getAllRecurringSeriesRows().size)

        var allSeriesQueryCount = 0
        var perSeriesQueryCount = 0
        var duplicateCheckQueryCount = 0
        var singleTemplateQueryCount = 0
        var batchTemplateQueryCount = 0
        var bulkInsertTasksCalls = 0

        val countingDao = object : com.habit.app.data.db.TaskDao by realDao {
            override suspend fun getAllRecurringSeriesRows(): List<TaskEntity> {
                allSeriesQueryCount++
                return realDao.getAllRecurringSeriesRows()
            }

            override suspend fun getRecurringSeriesRows(seriesId: String): List<TaskEntity> {
                perSeriesQueryCount++
                return realDao.getRecurringSeriesRows(seriesId)
            }

            override suspend fun countSeriesRowsOnDate(
                seriesId: String,
                dateEpochDay: Long,
                excludeTaskId: Long
            ): Int {
                duplicateCheckQueryCount++
                return realDao.countSeriesRowsOnDate(seriesId, dateEpochDay, excludeTaskId)
            }

            override suspend fun getTaskWithDetails(taskId: Long): com.habit.app.data.db.TaskWithDetails? {
                singleTemplateQueryCount++
                return realDao.getTaskWithDetails(taskId)
            }

            override suspend fun getTasksWithDetailsByIds(taskIds: List<Long>): List<com.habit.app.data.db.TaskWithDetails> {
                batchTemplateQueryCount++
                return realDao.getTasksWithDetailsByIds(taskIds)
            }

            override suspend fun insertTasks(tasks: List<TaskEntity>): List<Long> {
                bulkInsertTasksCalls++
                return realDao.insertTasks(tasks)
            }
        }

        val benchRepo = TaskRepository(
            taskDao = countingDao,
            alertLogDao = database.scheduledAlertLogDao(),
            database = database,
            userPreferencesRepository = prefsRepo
        )

        val rangeEnd = baseDay.plusDays(26) // 7 new days x 50 series = 350 new rows
        val inserted = benchRepo.materializeRecurringThrough(
            rangeEnd = rangeEnd,
            today = baseDay.plusDays(20),
            nowMillis = 99_000L
        )

        assertEquals(350, inserted)
        // O(1) query counts regardless of S = 50 and M = 350
        assertEquals(1, allSeriesQueryCount)
        assertEquals(0, perSeriesQueryCount)
        assertEquals(0, duplicateCheckQueryCount)
        assertEquals(0, singleTemplateQueryCount)
        assertEquals(1, batchTemplateQueryCount)
        assertEquals(1, bulkInsertTasksCalls)

        val finalRows = realDao.getAllRecurringSeriesRows()
        assertEquals(1_350, finalRows.size)
        val uniqueKeys = finalRows.map { it.recurrenceSeriesId!! to it.dateEpochDay!! }.toSet()
        assertEquals(1_350, uniqueKeys.size)
        assertEquals(50, prefsRepo.getSeriesHighWaterEpochDays().size)
    }
}
