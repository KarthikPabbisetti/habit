package com.habit.app

import android.app.AlarmManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.alarm.TaskAlarmReceiver
import com.habit.app.data.alarm.TaskAlarmScheduler
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.AlertTriggerCalculator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
        val count = scheduler.syncAlarms(nowMillis = nowMillis, today = today)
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

        scheduler.syncAlarms(nowMillis = nowMillis, today = today)

        val snoozeAlarm = shadowAlarmManager.scheduledAlarms.first {
            shadowOf(requireNotNull(it.operation)).requestCode == snooze.requestCode
        }
        val intent = shadowOf(requireNotNull(snoozeAlarm.operation)).savedIntent
        assertFalse(intent.getBooleanExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, true))
        assertTrue(AlertTriggerCalculator.isSnoozeLog(snooze.toLogEntity()))
    }
}
