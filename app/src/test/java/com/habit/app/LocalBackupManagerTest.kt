package com.habit.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.backup.LocalBackupManager
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.TaskValidator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalBackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun serializeAndParseRoundTripPreservesPreferencesTasksSubtasksAndAlerts() {
        val prefs = UserPreferences(
            onboardingCompleted = true,
            wakeUpMinuteOfDay = 420,
            sleepMinuteOfDay = 1380,
            accentColorHex = "#1A8B64",
            themeMode = UserPreferences.THEME_MODE_DARK,
            durationPresetsCsv = "10,20,45,60",
            defaultAlertsEnabled = true,
            defaultAlertStart = false,
            defaultAlertEnd = true,
            defaultAlertBeforeMinutes = 15,
            allDayAlertEnabled = false,
            allDayAlertMinuteOfDay = 600
        )
        val tasks = listOf(
            TaskWithDetails(
                task = TaskEntity(
                    id = 1L,
                    title = "Deep Study",
                    iconKey = "study",
                    colorHex = "#2E5278",
                    dateEpochDay = 20441L,
                    startMinuteOfDay = 540,
                    durationMinutes = 90,
                    isCompleted = false,
                    notes = "Chapter 4",
                    recurrenceRule = "WEEKLY",
                    recurrenceSeriesId = "series-abc",
                    isSystemAnchor = false,
                    createdAtMillis = 1234L
                ),
                subtasks = listOf(
                    SubtaskEntity(taskId = 1L, title = "Read", isCompleted = true, sortOrder = 0),
                    SubtaskEntity(taskId = 1L, title = "Notes", isCompleted = false, sortOrder = 1)
                ),
                alerts = listOf(
                    TaskAlertEntity(
                        taskId = 1L,
                        triggerType = "BEFORE_START",
                        offsetMinutes = 15,
                        useAlarmSound = true
                    )
                )
            ),
            TaskWithDetails(
                task = TaskEntity(
                    id = 2L,
                    title = "Inbox Idea",
                    dateEpochDay = null,
                    startMinuteOfDay = null,
                    durationMinutes = 25,
                    createdAtMillis = 5678L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            )
        )

        val json = LocalBackupManager.serializeToJson(prefs, tasks, exportedAtMillis = 9999L)
        val parsed = LocalBackupManager.parseFromJson(json)

        assertEquals(LocalBackupManager.FORMAT_VERSION, parsed.formatVersion)
        assertEquals(LocalBackupManager.SCHEMA_VERSION, parsed.schemaVersion)
        assertNotNull(parsed.sha256PayloadChecksum)
        assertEquals(64, parsed.sha256PayloadChecksum!!.length)
        assertEquals(9999L, parsed.exportedAtMillis)
        assertEquals(prefs, parsed.preferences)
        assertEquals(2, parsed.tasks.size)
        assertEquals("Deep Study", parsed.tasks[0].task.title)
        assertEquals(2, parsed.tasks[0].subtasks.size)
        assertTrue(parsed.tasks[0].subtasks[0].isCompleted)
        assertEquals(1, parsed.tasks[0].alerts.size)
        assertTrue(parsed.tasks[0].alerts[0].useAlarmSound)
        assertEquals(null, parsed.tasks[1].task.dateEpochDay)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsCorruptJson() {
        LocalBackupManager.parseFromJson("{not valid json")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsUnsupportedVersion() {
        LocalBackupManager.parseFromJson("""{"formatVersion": 99, "tasks": []}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsFutureSchemaVersion() {
        LocalBackupManager.parseFromJson(
            """{"formatVersion": 1, "schemaVersion": 99, "tasks": []}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsCorruptedChecksum() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = emptyList(),
            exportedAtMillis = 100L
        )
        val obj = JSONObject(json)
        obj.put(LocalBackupManager.FIELD_CHECKSUM, "0".repeat(64))
        LocalBackupManager.parseFromJson(obj.toString(2))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsTamperedPayloadWithOriginalChecksum() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(id = 1L, title = "Original", createdAtMillis = 1L),
                    subtasks = emptyList(),
                    alerts = emptyList()
                )
            ),
            exportedAtMillis = 100L
        )
        val obj = JSONObject(json)
        obj.getJSONArray("tasks").getJSONObject(0).put("title", "Tampered")
        LocalBackupManager.parseFromJson(obj.toString(2))
    }

    @Test
    fun parseSupportsLegacyV1BackupWithoutSchemaVersionOrChecksum() {
        val legacyJson = """
            {
              "formatVersion": 1,
              "exportedAtMillis": 500,
              "preferences": {
                "onboardingCompleted": true,
                "wakeUpMinuteOfDay": 480,
                "sleepMinuteOfDay": 1320,
                "accentColorHex": "bad-color"
              },
              "tasks": [
                {
                  "title": "Legacy Task",
                  "colorHex": "nope",
                  "dateEpochDay": null,
                  "startMinuteOfDay": null,
                  "durationMinutes": 30,
                  "recurrenceRule": "ONCE"
                }
              ]
            }
        """.trimIndent()
        val parsed = LocalBackupManager.parseFromJson(legacyJson)
        assertEquals(1, parsed.tasks.size)
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, parsed.preferences.accentColorHex)
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, parsed.tasks.single().task.colorHex)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsDanglingSubtaskForeignKey() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(id = 1L, title = "Parent", createdAtMillis = 1L),
                    subtasks = listOf(SubtaskEntity(taskId = 999L, title = "Orphan", sortOrder = 0)),
                    alerts = emptyList()
                )
            )
        )
        LocalBackupManager.parseFromJson(json)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsOutOfRangeStartMinute() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(
                        id = 1L,
                        title = "Bad Minute",
                        dateEpochDay = 20441L,
                        startMinuteOfDay = 1500,
                        createdAtMillis = 1L
                    ),
                    subtasks = emptyList(),
                    alerts = emptyList()
                )
            )
        )
        LocalBackupManager.parseFromJson(json)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsDuplicateRecurringSeriesDate() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(
                        id = 1L,
                        title = "Dup A",
                        dateEpochDay = 20441L,
                        startMinuteOfDay = 540,
                        recurrenceRule = "DAILY",
                        recurrenceSeriesId = "s-dup",
                        createdAtMillis = 1L
                    ),
                    subtasks = emptyList(),
                    alerts = emptyList()
                ),
                TaskWithDetails(
                    task = TaskEntity(
                        id = 2L,
                        title = "Dup B",
                        dateEpochDay = 20441L,
                        startMinuteOfDay = 600,
                        recurrenceRule = "DAILY",
                        recurrenceSeriesId = "s-dup",
                        createdAtMillis = 2L
                    ),
                    subtasks = emptyList(),
                    alerts = emptyList()
                )
            )
        )
        LocalBackupManager.parseFromJson(json)
    }

    @Test
    fun corruptedBackupAbortLeavesExistingRoomDataUntouched() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("abort_prefs.preferences_pb") }
        )
        val prefsRepo = UserPreferencesRepository(dataStore)
        val existingId = database.taskDao().insertTask(
            TaskEntity(
                title = "Keep Me",
                dateEpochDay = 20440L,
                startMinuteOfDay = 480,
                durationMinutes = 30,
                createdAtMillis = 1L
            )
        )
        var canceledCalled = false
        var reconciledCalled = false

        val validJson = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(id = 10L, title = "Should Never Land", createdAtMillis = 2L),
                    subtasks = emptyList(),
                    alerts = emptyList()
                )
            )
        )
        val corruptedObj = JSONObject(validJson).apply {
            put(LocalBackupManager.FIELD_CHECKSUM, "f".repeat(64))
        }

        val failed = runCatching {
            val parsed = LocalBackupManager.parseFromJson(corruptedObj.toString(2))
            LocalBackupManager.importBackup(
                backup = parsed,
                database = database,
                userPreferencesRepository = prefsRepo,
                onCancelStaleAlarms = { canceledCalled = true },
                onReconcileAlarms = { reconciledCalled = true }
            )
        }.isFailure

        assertTrue(failed)
        assertFalse(canceledCalled)
        assertFalse(reconciledCalled)
        val remaining = database.taskDao().getAllTasksWithDetails()
        assertEquals(1, remaining.size)
        assertEquals(existingId, remaining.single().task.id)
        assertEquals("Keep Me", remaining.single().task.title)
    }

    @Test
    fun importBackupReplacesDatabaseCancelsStaleAlarmsAndReconciles() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("backup_prefs.preferences_pb") }
        )
        val prefsRepo = UserPreferencesRepository(dataStore)

        // Seed existing row & alert log that should be replaced and canceled
        val oldTaskId = database.taskDao().insertTask(
            TaskEntity(
                title = "Old Task",
                dateEpochDay = 20440L,
                startMinuteOfDay = 480,
                durationMinutes = 30,
                createdAtMillis = 1L
            )
        )
        database.scheduledAlertLogDao().upsertLog(
            ScheduledAlertLogEntity(
                requestCode = 4242,
                taskId = oldTaskId,
                taskTitle = "Old Task",
                triggerAtMillis = 123_456L,
                label = "At start of task"
            )
        )

        val targetPrefs = UserPreferences(
            onboardingCompleted = true,
            wakeUpMinuteOfDay = 450,
            sleepMinuteOfDay = 1350,
            accentColorHex = "#8E4463",
            themeMode = UserPreferences.THEME_MODE_LIGHT,
            durationPresetsCsv = "15,30,60",
            defaultAlertsEnabled = true,
            defaultAlertStart = true,
            defaultAlertEnd = false,
            defaultAlertBeforeMinutes = 15,
            allDayAlertEnabled = true,
            allDayAlertMinuteOfDay = 570
        )
        val backupJson = LocalBackupManager.serializeToJson(
            preferences = targetPrefs,
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(
                        title = "Restored Task",
                        dateEpochDay = 20441L,
                        startMinuteOfDay = 600,
                        durationMinutes = 45,
                        createdAtMillis = 2L
                    ),
                    subtasks = listOf(
                        SubtaskEntity(taskId = 0L, title = "Step A", isCompleted = false, sortOrder = 0)
                    ),
                    alerts = listOf(
                        TaskAlertEntity(taskId = 0L, triggerType = "AT_START", offsetMinutes = 0)
                    )
                )
            )
        )

        val canceledCodes = mutableListOf<Int>()
        var reconciled = false
        prefsRepo.recordSeriesHighWaterEpochDay("series-old", 99_999L)
        prefsRepo.setSnoozeUseAlarmSound(1_100_000_001, true)

        LocalBackupManager.importBackup(
            backup = LocalBackupManager.parseFromJson(backupJson),
            database = database,
            userPreferencesRepository = prefsRepo,
            onCancelStaleAlarms = { codes -> canceledCodes.addAll(codes) },
            onReconcileAlarms = { reconciled = true }
        )

        val allTasks = database.taskDao().getAllTasksWithDetails()
        assertEquals(1, allTasks.size)
        assertEquals("Restored Task", allTasks.single().task.title)
        assertEquals(1, allTasks.single().subtasks.size)
        assertEquals(1, allTasks.single().alerts.size)
        assertEquals(targetPrefs, prefsRepo.preferencesFlow.first())
        assertTrue(prefsRepo.getSeriesHighWaterEpochDays().isEmpty())
        assertTrue(prefsRepo.getSnoozeAlarmSoundMap().isEmpty())
        assertEquals(listOf(4242), canceledCodes)
        assertTrue(reconciled)
    }
}
