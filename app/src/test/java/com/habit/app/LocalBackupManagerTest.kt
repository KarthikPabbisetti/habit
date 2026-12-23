package com.habit.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.backup.LocalBackupManager
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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

    @Test
    fun importBackupReplacesDatabaseAndRestoresPreferences() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("backup_prefs.preferences_pb") }
        )
        val prefsRepo = UserPreferencesRepository(dataStore)

        // Seed existing row that should be replaced
        database.taskDao().insertTask(
            TaskEntity(
                title = "Old Task",
                dateEpochDay = 20440L,
                startMinuteOfDay = 480,
                durationMinutes = 30,
                createdAtMillis = 1L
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

        LocalBackupManager.importBackup(
            backup = LocalBackupManager.parseFromJson(backupJson),
            database = database,
            userPreferencesRepository = prefsRepo
        )

        val allTasks = database.taskDao().getAllTasksWithDetails()
        assertEquals(1, allTasks.size)
        assertEquals("Restored Task", allTasks.single().task.title)
        assertEquals(1, allTasks.single().subtasks.size)
        assertEquals(1, allTasks.single().alerts.size)
        assertEquals(targetPrefs, prefsRepo.preferencesFlow.first())
    }
}
