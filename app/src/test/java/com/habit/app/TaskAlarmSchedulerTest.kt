package com.habit.app

import android.app.AlarmManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.alarm.AlarmSyncCoalescer
import com.habit.app.data.alarm.NotificationChannels
import com.habit.app.data.alarm.TaskAlarmReceiver
import com.habit.app.data.alarm.TaskAlarmScheduler
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.ScheduledAlertLogDao
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.AlertTriggerCalculator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskAlarmSchedulerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var prefsScope: TestScope
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var scheduler: TaskAlarmScheduler

    @OptIn(ExperimentalCoroutinesApi::class)
    @Before
    fun setUp() {
        NotificationChannels.resetCreatedFlagForTesting()
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = prefsScope.backgroundScope,
            produceFile = { tempFolder.newFile("alarm_prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
        scheduler = TaskAlarmScheduler(
            context = context,
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            userPreferencesRepository = prefsRepo
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Suppress("DEPRECATION")
    @Test
    fun syncAlarmsReschedulesRetainedUnfiredFutureSnoozeWithAlarmManager() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val nowMillis = today.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val taskId = database.taskDao().upsertTaskWithDetails(
            task = TaskEntity(
                title = "Lab Report",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 540,
                durationMinutes = 60,
                isCompleted = false,
                createdAtMillis = 1234L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                // Normal alert has useAlarmSound = false so we prove the snooze flag is preserved independently
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = AlertFormatting.TRIGGER_AT_START,
                    offsetMinutes = 0,
                    useAlarmSound = false
                )
            )
        )

        val scheduledSnooze = scheduler.scheduleSnooze(
            taskId = taskId,
            snoozeMinutes = 15,
            useAlarmSound = true,
            nowMillis = nowMillis
        )
        assertNotNull(scheduledSnooze)
        val expectedSnooze = scheduledSnooze!!

        // Simulate reboot / process restart clearing all registered OS alarms in AlarmManager
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val shadowAlarmManager = shadowOf(alarmManager)
        shadowAlarmManager.scheduledAlarms.toList().forEach { alarm ->
            alarm.operation?.let { alarmManager.cancel(it) }
        }
        assertTrue(shadowAlarmManager.scheduledAlarms.isEmpty())

        // Reconcile alarms (as BootRescheduleReceiver does on BOOT_COMPLETED / TIME_CHANGED / MY_PACKAGE_REPLACED)
        val count = scheduler.syncAlarms(nowMillis = nowMillis, today = today, forceReschedule = true)
        assertEquals(1, count)

        val reRegisteredAlarms = shadowAlarmManager.scheduledAlarms
        assertEquals(1, reRegisteredAlarms.size)
        val reRegistered = reRegisteredAlarms.single()
        assertEquals(expectedSnooze.triggerAtMillis, reRegistered.triggerAtMs)

        val shadowPendingIntent = shadowOf(requireNotNull(reRegistered.operation))
        assertEquals(expectedSnooze.requestCode, shadowPendingIntent.requestCode)
        val intent = shadowPendingIntent.savedIntent
        assertEquals(TaskAlarmReceiver.ACTION_ALARM_TRIGGER, intent.action)
        assertEquals(expectedSnooze.requestCode, intent.getIntExtra(TaskAlarmReceiver.EXTRA_REQUEST_CODE, -1))
        assertEquals(taskId, intent.getLongExtra(TaskAlarmReceiver.EXTRA_TASK_ID, -1L))
        assertEquals(expectedSnooze.label, intent.getStringExtra(TaskAlarmReceiver.EXTRA_LABEL))
        assertTrue(intent.getBooleanExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, false))
        assertEquals(
            today.toEpochDay(),
            intent.getLongExtra(TaskAlarmReceiver.EXTRA_EXPECTED_DATE_EPOCH_DAY, -1L)
        )
        assertEquals(
            1234L,
            intent.getLongExtra(TaskAlarmReceiver.EXTRA_EXPECTED_CREATED_AT_MILLIS, -1L)
        )
        assertEquals(540, intent.getIntExtra(TaskAlarmReceiver.EXTRA_EXPECTED_START_MINUTE, -1))

        // Once the snooze log is marked fired, syncAlarms cancels it and prunes the sound metadata
        database.scheduledAlertLogDao().markFired(expectedSnooze.requestCode)
        val afterFiredCount = scheduler.syncAlarms(nowMillis = nowMillis, today = today)
        assertEquals(0, afterFiredCount)
        assertTrue(prefsRepo.getSnoozeAlarmSoundMap().isEmpty())
    }

    @Suppress("DEPRECATION")
    @Test
    fun syncAlarmsPreservesFalseAlarmSoundFlagEvenWhenTaskHasAnotherAlarmSoundAlert() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val nowMillis = today.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val taskId = database.taskDao().upsertTaskWithDetails(
            task = TaskEntity(
                title = "Exam",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 60,
                isCompleted = false,
                createdAtMillis = 5555L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = AlertFormatting.TRIGGER_BEFORE_START,
                    offsetMinutes = 15,
                    useAlarmSound = true
                )
            )
        )

        val snooze = scheduler.scheduleSnooze(
            taskId = taskId,
            snoozeMinutes = 10,
            useAlarmSound = false,
            nowMillis = nowMillis
        )!!

        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val shadowAlarmManager = shadowOf(alarmManager)
        shadowAlarmManager.scheduledAlarms.toList().forEach { alarm ->
            alarm.operation?.let { alarmManager.cancel(it) }
        }

        scheduler.syncAlarms(nowMillis = nowMillis, today = today, forceReschedule = true)

        val snoozeAlarm = shadowAlarmManager.scheduledAlarms.first {
            shadowOf(requireNotNull(it.operation)).requestCode == snooze.requestCode
        }
        val intent = shadowOf(requireNotNull(snoozeAlarm.operation)).savedIntent
        assertFalse(intent.getBooleanExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, true))
        assertTrue(AlertTriggerCalculator.isSnoozeLog(snooze.toLogEntity()))
    }

    @Suppress("DEPRECATION")
    @Test
    fun syncAlarmsDiffsUnchangedPendingAlarmsAndCachesExactPermissionOncePerPass() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val nowMillis = today.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        repeat(3) { idx ->
            database.taskDao().upsertTaskWithDetails(
                task = TaskEntity(
                    title = "Focus Block $idx",
                    dateEpochDay = today.toEpochDay(),
                    startMinuteOfDay = 600 + idx * 60,
                    durationMinutes = 30,
                    isCompleted = false,
                    createdAtMillis = 1000L + idx
                ),
                subtasks = emptyList(),
                alerts = listOf(
                    TaskAlertEntity(
                        taskId = 0L,
                        triggerType = AlertFormatting.TRIGGER_AT_START,
                        offsetMinutes = 0,
                        useAlarmSound = false
                    )
                )
            )
        }

        val upsertLogsCalls = AtomicInteger(0)
        val countingAlertLogDao = object : ScheduledAlertLogDao by database.scheduledAlertLogDao() {
            override suspend fun upsertLogs(logs: List<ScheduledAlertLogEntity>) {
                upsertLogsCalls.incrementAndGet()
                database.scheduledAlertLogDao().upsertLogs(logs)
            }
        }
        val exactPermissionChecks = AtomicInteger(0)
        val instrumentedScheduler = TaskAlarmScheduler(
            context = context,
            taskDao = database.taskDao(),
            alertLogDao = countingAlertLogDao,
            userPreferencesRepository = prefsRepo,
            canScheduleExactAlarmsProvider = {
                exactPermissionChecks.incrementAndGet()
                true
            }
        )

        // Initial sync schedules all 3 alarms but checks exact-alarm permission only ONCE
        val initialCount = instrumentedScheduler.syncAlarms(nowMillis = nowMillis, today = today)
        assertEquals(3, initialCount)
        assertEquals(1, exactPermissionChecks.get())
        assertEquals(1, upsertLogsCalls.get())

        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val shadowAlarmManager = shadowOf(alarmManager)
        assertEquals(3, shadowAlarmManager.scheduledAlarms.size)

        // No-op resume sync: 0 permission checks, 0 upsertLogs writes, 0 redundant schedules
        val noopCount = instrumentedScheduler.syncAlarms(nowMillis = nowMillis, today = today)
        assertEquals(3, noopCount)
        assertEquals(1, exactPermissionChecks.get())
        assertEquals(1, upsertLogsCalls.get())

        // Force reschedule (boot/time/permission broadcast) re-registers all alarms and checks permission once
        shadowAlarmManager.scheduledAlarms.toList().forEach { alarm ->
            alarm.operation?.let { alarmManager.cancel(it) }
        }
        assertTrue(shadowAlarmManager.scheduledAlarms.isEmpty())

        val forcedCount = instrumentedScheduler.syncAlarms(
            nowMillis = nowMillis,
            today = today,
            forceReschedule = true
        )
        assertEquals(3, forcedCount)
        assertEquals(3, shadowAlarmManager.scheduledAlarms.size)
        assertEquals(2, exactPermissionChecks.get())
        assertEquals(2, upsertLogsCalls.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Suppress("DEPRECATION")
    @Test
    fun rapidConsecutiveTaskEditsCoalesceAlarmSyncsAndScheduleExactFinalAlarmTime() = runTest {
        val today = LocalDate.of(2026, 12, 19)
        val nowMillis = today.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val coalescerScope = TestScope(kotlinx.coroutines.test.StandardTestDispatcher())
        val syncCalls = AtomicInteger(0)
        val materializedFlags = mutableListOf<Boolean>()
        lateinit var coalescer: AlarmSyncCoalescer

        val repo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onScheduleChangedWithRecurrence = { needsMaterialization ->
                coalescer.requestSync(materializeRecurring = needsMaterialization)
            },
            userPreferencesRepository = prefsRepo
        )

        coalescer = AlarmSyncCoalescer(
            scope = coalescerScope.backgroundScope,
            debounceMillis = AlarmSyncCoalescer.DEFAULT_DEBOUNCE_MILLIS
        ) { shouldMaterialize ->
            syncCalls.incrementAndGet()
            materializedFlags.add(shouldMaterialize)
            scheduler.syncAlarms(nowMillis = nowMillis, today = today)
        }
        coalescerScope.runCurrent()

        val taskId = repo.saveTaskWithDetails(
            task = TaskEntity(
                title = "Standup",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 30,
                isCompleted = false,
                createdAtMillis = 2000L
            ),
            alerts = listOf(
                TaskAlertEntity(
                    taskId = 0L,
                    triggerType = AlertFormatting.TRIGGER_AT_START,
                    offsetMinutes = 0,
                    useAlarmSound = false
                )
            )
        )

        // Rapid burst of 10 consecutive time edits within the debounce window
        val finalStartMinute = 690
        for (step in 1..10) {
            val updatedStartMinute = 600 + step * 9 // final step = 690 (11:30 AM)
            repo.scheduleTask(
                taskId = taskId,
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = updatedStartMinute
            )
            coalescerScope.advanceTimeBy(10L)
            coalescerScope.runCurrent()
        }

        // Still inside debounce window -> 0 syncs executed yet
        assertEquals(0, syncCalls.get())

        // Advance past the 150ms debounce window -> collapses into 1 coalesced sync
        coalescerScope.advanceTimeBy(200L)
        coalescerScope.advanceUntilIdle()
        // Wait for Room/DataStore suspension inside the single coalesced syncAlarms call to complete
        var waitedMs = 0
        while (database.scheduledAlertLogDao().getLogsForTask(taskId).isEmpty() && waitedMs < 5_000) {
            Thread.sleep(10)
            coalescerScope.runCurrent()
            waitedMs += 10
        }

        assertEquals(1, syncCalls.get())
        assertEquals(listOf(false), materializedFlags)

        // Verify the exact final alarm time (11:30 AM) is scheduled in AlarmManager & logs
        val expectedFinalTriggerMillis = today
            .atTime(finalStartMinute / 60, finalStartMinute % 60)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val logs = database.scheduledAlertLogDao().getLogsForTask(taskId)
        assertEquals(1, logs.size)
        assertEquals(expectedFinalTriggerMillis, logs.single().triggerAtMillis)

        val shadowAlarmManager = shadowOf(context.getSystemService(AlarmManager::class.java))
        assertEquals(1, shadowAlarmManager.scheduledAlarms.size)
        assertEquals(expectedFinalTriggerMillis, shadowAlarmManager.scheduledAlarms.single().triggerAtMs)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun coalescerPreservesMaterializeRecurringFlagAcrossMixedBurst() = runTest {
        val observedMaterializeFlags = mutableListOf<Boolean>()
        val coalescer = AlarmSyncCoalescer(
            scope = backgroundScope,
            debounceMillis = 150L
        ) { shouldMaterialize ->
            observedMaterializeFlags.add(shouldMaterialize)
        }

        // Startup/recurrence request followed immediately by 9 non-recurrence edits
        coalescer.requestSync(materializeRecurring = true)
        repeat(9) {
            coalescer.requestSync(materializeRecurring = false)
            advanceTimeBy(10L)
            runCurrent()
        }

        advanceTimeBy(200L)
        advanceUntilIdle()

        assertEquals(listOf(true), observedMaterializeFlags)
    }

    @Test
    fun markDoneSuppressionAvoidsDuplicateScheduleCallback() = runTest {
        val callbackCount = AtomicInteger(0)
        val repo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onScheduleChangedWithRecurrence = { callbackCount.incrementAndGet() }
        )
        val taskId = repo.saveTaskWithDetails(
            TaskEntity(
                title = "Pay bills",
                dateEpochDay = LocalDate.of(2026, 12, 19).toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 30,
                createdAtMillis = 10L
            )
        )
        callbackCount.set(0)

        // TaskAlarmReceiver ACTION_MARK_DONE suppresses the debounced callback and calls syncAlarms directly once
        repo.setTaskCompleted(taskId = taskId, isCompleted = true, notifyScheduleChanged = false)
        assertEquals(0, callbackCount.get())
        assertTrue(repo.getTaskWithDetails(taskId)!!.task.isCompleted)
    }
}
