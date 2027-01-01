package com.habit.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.backup.HabitBackupData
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
import com.habit.app.ui.screens.settings.parseBackupFromJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.time.LocalDate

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

    @Test
    fun computeCanonicalSha256MatchesReferenceCanonicalizerAcrossAllJsonTypes() {
        val nestedPayload = JSONObject().apply {
            put("z_key", "escaped \"quotes\" \\ backslash \n newline \t tab / slash \u2603")
            put("a_null", JSONObject.NULL)
            put("m_bool_true", true)
            put("b_bool_false", false)
            put("int_val", -42)
            put("long_val", 9_876_543_210L)
            put("double_val", 3.14159)
            put("empty_obj", JSONObject())
            put("empty_arr", JSONArray())
            put(
                "nested_obj",
                JSONObject().apply {
                    put("beta", 2)
                    put("alpha", 1)
                    put(
                        "deep_arr",
                        JSONArray().apply {
                            put(JSONObject.NULL)
                            put(true)
                            put("text with \"quotes\"")
                            put(JSONObject().apply { put("k2", "v2"); put("k1", "v1") })
                            put(JSONArray().apply { put(1); put(2); put(3) })
                        }
                    )
                }
            )
        }

        val expectedDigest = referenceComputeCanonicalSha256(nestedPayload)
        val actualDigest = LocalBackupManager.computeCanonicalSha256(nestedPayload)
        assertEquals(expectedDigest, actualDigest)

        // Key-order invariance check: reversed insertion order must yield the exact same digest.
        val reorderedPayload = JSONObject().apply {
            put(
                "nested_obj",
                JSONObject().apply {
                    put(
                        "deep_arr",
                        JSONArray().apply {
                            put(JSONObject.NULL)
                            put(true)
                            put("text with \"quotes\"")
                            put(JSONObject().apply { put("k1", "v1"); put("k2", "v2") })
                            put(JSONArray().apply { put(1); put(2); put(3) })
                        }
                    )
                    put("alpha", 1)
                    put("beta", 2)
                }
            )
            put("empty_arr", JSONArray())
            put("empty_obj", JSONObject())
            put("double_val", 3.14159)
            put("long_val", 9_876_543_210L)
            put("int_val", -42)
            put("b_bool_false", false)
            put("m_bool_true", true)
            put("a_null", JSONObject.NULL)
            put("z_key", "escaped \"quotes\" \\ backslash \n newline \t tab / slash \u2603")
        }
        assertEquals(expectedDigest, LocalBackupManager.computeCanonicalSha256(reorderedPayload))
    }

    @Test
    fun largeBackupRoundTripMatchesReferenceSha256AndPreservesAllTasks() {
        val prefs = UserPreferences(
            onboardingCompleted = true,
            wakeUpMinuteOfDay = 420,
            sleepMinuteOfDay = 1380,
            accentColorHex = "#1A8B64",
            themeMode = UserPreferences.THEME_MODE_DARK,
            durationPresetsCsv = "15,30,45,60",
            defaultAlertsEnabled = true,
            defaultAlertStart = true,
            defaultAlertEnd = false,
            defaultAlertBeforeMinutes = 10,
            allDayAlertEnabled = true,
            allDayAlertMinuteOfDay = 540
        )
        val tasks = (1..1000).map { i ->
            TaskWithDetails(
                task = TaskEntity(
                    id = i.toLong(),
                    title = "Task #$i \"quoted\" \\ item",
                    iconKey = "study",
                    colorHex = "#2E5278",
                    dateEpochDay = 20440L + (i % 365),
                    startMinuteOfDay = (480 + (i * 7)) % 1440,
                    durationMinutes = 30,
                    isCompleted = (i % 2 == 0),
                    notes = "Line 1\nLine 2 for task $i",
                    recurrenceRule = "ONCE",
                    recurrenceSeriesId = null,
                    isSystemAnchor = false,
                    createdAtMillis = 100_000L + i
                ),
                subtasks = listOf(
                    SubtaskEntity(taskId = i.toLong(), title = "Sub A $i", isCompleted = true, sortOrder = 0),
                    SubtaskEntity(taskId = i.toLong(), title = "Sub B $i", isCompleted = false, sortOrder = 1)
                ),
                alerts = listOf(
                    TaskAlertEntity(
                        taskId = i.toLong(),
                        triggerType = "BEFORE_START",
                        offsetMinutes = 15,
                        useAlarmSound = (i % 3 == 0)
                    )
                )
            )
        }

        val json = LocalBackupManager.serializeToJson(prefs, tasks, exportedAtMillis = 123_456_789L)
        val root = JSONObject(json)
        val payloadWithoutChecksum = JSONObject().apply {
            put(LocalBackupManager.FIELD_FORMAT_VERSION, root.getInt(LocalBackupManager.FIELD_FORMAT_VERSION))
            put(LocalBackupManager.FIELD_SCHEMA_VERSION, root.getInt(LocalBackupManager.FIELD_SCHEMA_VERSION))
            put(LocalBackupManager.FIELD_EXPORTED_AT_MILLIS, root.getLong(LocalBackupManager.FIELD_EXPORTED_AT_MILLIS))
            put(LocalBackupManager.FIELD_PREFERENCES, root.getJSONObject(LocalBackupManager.FIELD_PREFERENCES))
            put(LocalBackupManager.FIELD_TASKS, root.getJSONArray(LocalBackupManager.FIELD_TASKS))
        }

        val referenceChecksum = referenceComputeCanonicalSha256(payloadWithoutChecksum)
        val streamingChecksum = LocalBackupManager.computeCanonicalSha256(payloadWithoutChecksum)
        assertEquals(referenceChecksum, streamingChecksum)
        assertEquals(referenceChecksum, root.getString(LocalBackupManager.FIELD_CHECKSUM))

        val parsed = LocalBackupManager.parseFromJson(json)
        assertEquals(1000, parsed.tasks.size)
        assertEquals(prefs, parsed.preferences)
        assertEquals(referenceChecksum, parsed.sha256PayloadChecksum)
        assertEquals("Task #1 \"quoted\" \\ item", parsed.tasks.first().task.title)
        assertEquals("Task #1000 \"quoted\" \\ item", parsed.tasks.last().task.title)
        assertEquals(2, parsed.tasks.last().subtasks.size)
        assertEquals(1, parsed.tasks.last().alerts.size)
    }

    @Test
    fun parseBackupFromJsonRunsOffCallingMainThreadAndPropagatesCancellation() {
        val json = LocalBackupManager.serializeToJson(
            preferences = UserPreferences(),
            tasks = listOf(
                TaskWithDetails(
                    task = TaskEntity(id = 1L, title = "Background Parsed", createdAtMillis = 42L),
                    subtasks = emptyList(),
                    alerts = emptyList()
                )
            ),
            exportedAtMillis = 777L
        )

        val simulatedMainExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "simulated-main-thread")
        }
        val simulatedMainDispatcher = simulatedMainExecutor.asCoroutineDispatcher()
        try {
            runBlocking(simulatedMainDispatcher) {
                val callerThread = Thread.currentThread()
                val callerThreadName = callerThread.name
                var parserThreadId: Long? = null
                var parserThreadName: String? = null

                val parsed = parseBackupFromJson(json) { input ->
                    val current = Thread.currentThread()
                    parserThreadId = current.id
                    parserThreadName = current.name
                    LocalBackupManager.parseFromJson(input)
                }

                assertTrue(
                    "Expected caller on simulated-main-thread, got $callerThreadName",
                    callerThreadName.startsWith("simulated-main-thread")
                )
                assertNotNull(parserThreadName)
                assertNotEquals(callerThread.id, parserThreadId)
                assertTrue(
                    "Expected parser to run on DefaultDispatcher, got $parserThreadName",
                    parserThreadName!!.contains("DefaultDispatcher")
                )
                assertEquals(1, parsed.tasks.size)
                assertEquals("Background Parsed", parsed.tasks.single().task.title)

                var cancellationPropagated = false
                try {
                    parseBackupFromJson(json) {
                        throw CancellationException("Screen left during parse")
                    }
                } catch (_: CancellationException) {
                    cancellationPropagated = true
                }
                assertTrue(cancellationPropagated)
            }
        } finally {
            simulatedMainDispatcher.close()
            simulatedMainExecutor.shutdownNow()
        }
    }

    private fun referenceComputeCanonicalSha256(payload: JSONObject): String {
        val canonical = referenceCanonicalizeJson(payload)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
    }

    private fun referenceCanonicalizeJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val keys = value.keys().asSequence().toList().sorted()
            keys.joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
                "${JSONObject.quote(key)}:${referenceCanonicalizeJson(value.get(key))}"
            }
        }
        is JSONArray -> {
            (0 until value.length()).joinToString(prefix = "[", postfix = "]", separator = ",") { idx ->
                referenceCanonicalizeJson(value.get(idx))
            }
        }
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    @Test
    fun parseAndImportRejectOutOfRangeDateEpochDayAndLeaveRoomUntouched() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("bad_date_prefs.preferences_pb") }
        )
        val prefsRepo = UserPreferencesRepository(dataStore)
        val existingId = database.taskDao().insertTask(
            TaskEntity(
                title = "Existing Safe Task",
                dateEpochDay = 20440L,
                startMinuteOfDay = 480,
                durationMinutes = 30,
                createdAtMillis = 1L
            )
        )

        val invalidEpochDays = listOf(
            400_000_000_000L,
            LocalDate.MAX.toEpochDay(),
            Long.MIN_VALUE,
            TaskValidator.MIN_EPOCH_DAY - 1L,
            TaskValidator.MAX_EPOCH_DAY + 1L
        )
        for (badEpochDay in invalidEpochDays) {
            val json = LocalBackupManager.serializeToJson(
                preferences = UserPreferences(),
                tasks = listOf(
                    TaskWithDetails(
                        task = TaskEntity(
                            id = 1L,
                            title = "Bad Date Task",
                            dateEpochDay = badEpochDay,
                            startMinuteOfDay = 540,
                            recurrenceRule = "DAILY",
                            recurrenceSeriesId = "bad-series",
                            createdAtMillis = 1L
                        ),
                        subtasks = emptyList(),
                        alerts = emptyList()
                    )
                )
            )
            val parseError = runCatching { LocalBackupManager.parseFromJson(json) }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException in parseFromJson for $badEpochDay",
                parseError is IllegalArgumentException
            )

            // Also verify direct importBackup rejects out-of-range dateEpochDay before touching Room.
            val directBackup = HabitBackupData(
                formatVersion = LocalBackupManager.FORMAT_VERSION,
                exportedAtMillis = 100L,
                preferences = UserPreferences(),
                tasks = listOf(
                    TaskWithDetails(
                        task = TaskEntity(
                            id = 1L,
                            title = "Direct Bad Date",
                            dateEpochDay = badEpochDay,
                            startMinuteOfDay = 540,
                            createdAtMillis = 2L
                        ),
                        subtasks = emptyList(),
                        alerts = emptyList()
                    )
                )
            )
            val importError = runCatching {
                LocalBackupManager.importBackup(
                    backup = directBackup,
                    database = database,
                    userPreferencesRepository = prefsRepo
                )
            }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException in importBackup for $badEpochDay",
                importError is IllegalArgumentException
            )
        }

        val remaining = database.taskDao().getAllTasksWithDetails()
        assertEquals(1, remaining.size)
        assertEquals(existingId, remaining.single().task.id)
        assertEquals("Existing Safe Task", remaining.single().task.title)
    }

    @Test
    fun parseRejectsNonIntegralDateEpochDayJsonValues() {
        val badDateLiterals = listOf(
            """"20441"""",
            """"not-a-date"""",
            "true",
            "20441.5",
            "{}",
            "[]"
        )
        for (literal in badDateLiterals) {
            val legacyJson = """
                {
                  "formatVersion": 1,
                  "exportedAtMillis": 500,
                  "preferences": {},
                  "tasks": [
                    {
                      "title": "Malformed Date Type",
                      "dateEpochDay": $literal,
                      "startMinuteOfDay": 540,
                      "durationMinutes": 30,
                      "recurrenceRule": "ONCE"
                    }
                  ]
                }
            """.trimIndent()
            val error = runCatching { LocalBackupManager.parseFromJson(legacyJson) }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException for dateEpochDay=$literal, got $error",
                error is IllegalArgumentException
            )
        }
    }

    @Test
    fun readBoundedUtf8RejectsOversizedStreamWithoutExhaustingMemory() {
        // Synthetic stream that would emit 100 MiB if read unboundedly.
        var bytesEmitted = 0L
        val oversizedStream = object : InputStream() {
            private val limit = 100L * 1024L * 1024L
            override fun read(): Int {
                if (bytesEmitted >= limit) return -1
                bytesEmitted++
                return 'a'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (bytesEmitted >= limit) return -1
                val toWrite = minOf(len.toLong(), limit - bytesEmitted).toInt()
                b.fill('a'.code.toByte(), off, off + toWrite)
                bytesEmitted += toWrite
                return toWrite
            }
        }

        val error = runCatching {
            LocalBackupManager.readBoundedUtf8(oversizedStream, maxBytes = LocalBackupManager.MAX_BACKUP_BYTES)
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        // Must abort immediately once limit is crossed, well below 100 MiB.
        assertTrue(bytesEmitted <= LocalBackupManager.MAX_BACKUP_BYTES + 16_384L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsOversizedJsonPayload() {
        val oversized = " ".repeat(LocalBackupManager.MAX_BACKUP_CHARS + 1)
        LocalBackupManager.parseFromJson(oversized)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsDeeplyNestedJsonWithoutStackOverflow() {
        val depth = 500
        val deeplyNested = """{"a":""".repeat(depth) + "1" + "}".repeat(depth)
        LocalBackupManager.parseFromJson(deeplyNested)
    }

    @Test
    fun parseRejectsExcessiveSubtaskAndAlertCounts() {
        val tooManySubtasks = JSONArray().apply {
            repeat(LocalBackupManager.MAX_SUBTASKS_PER_TASK + 1) { idx ->
                put(JSONObject().apply {
                    put("taskId", 1L)
                    put("title", "Sub $idx")
                    put("isCompleted", false)
                    put("sortOrder", idx)
                })
            }
        }
        val subtaskBackup = JSONObject().apply {
            put("formatVersion", 1)
            put("exportedAtMillis", 100L)
            put("preferences", JSONObject())
            put("tasks", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", 1L)
                    put("title", "Task")
                    put("subtasks", tooManySubtasks)
                    put("alerts", JSONArray())
                })
            })
        }
        assertTrue(
            runCatching { LocalBackupManager.parseFromJson(subtaskBackup.toString()) }
                .exceptionOrNull() is IllegalArgumentException
        )

        val tooManyAlerts = JSONArray().apply {
            repeat(LocalBackupManager.MAX_ALERTS_PER_TASK + 1) {
                put(JSONObject().apply {
                    put("taskId", 1L)
                    put("triggerType", "AT_START")
                    put("offsetMinutes", 0)
                })
            }
        }
        val alertBackup = JSONObject().apply {
            put("formatVersion", 1)
            put("exportedAtMillis", 100L)
            put("preferences", JSONObject())
            put("tasks", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", 1L)
                    put("title", "Task")
                    put("subtasks", JSONArray())
                    put("alerts", tooManyAlerts)
                })
            })
        }
        assertTrue(
            runCatching { LocalBackupManager.parseFromJson(alertBackup.toString()) }
                .exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test
    fun parseRejectsExcessiveTaskCount() {
        val tasksArray = JSONArray().apply {
            repeat(LocalBackupManager.MAX_TASKS + 1) {
                put(JSONObject().put("title", "T"))
            }
        }
        val backup = JSONObject().apply {
            put("formatVersion", 1)
            put("exportedAtMillis", 100L)
            put("preferences", JSONObject())
            put("tasks", tasksArray)
        }
        assertTrue(
            runCatching { LocalBackupManager.parseFromJson(backup.toString()) }
                .exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test
    fun parseRejectsOversizedStringFields() {
        val longTitleBackup = JSONObject().apply {
            put("formatVersion", 1)
            put("exportedAtMillis", 100L)
            put("preferences", JSONObject())
            put("tasks", JSONArray().apply {
                put(JSONObject().apply {
                    put("title", "x".repeat(LocalBackupManager.MAX_TITLE_LENGTH + 1))
                })
            })
        }
        assertTrue(
            runCatching { LocalBackupManager.parseFromJson(longTitleBackup.toString()) }
                .exceptionOrNull() is IllegalArgumentException
        )

        val longNotesBackup = JSONObject().apply {
            put("formatVersion", 1)
            put("exportedAtMillis", 100L)
            put("preferences", JSONObject())
            put("tasks", JSONArray().apply {
                put(JSONObject().apply {
                    put("title", "Valid")
                    put("notes", "n".repeat(LocalBackupManager.MAX_NOTES_LENGTH + 1))
                })
            })
        }
        assertTrue(
            runCatching { LocalBackupManager.parseFromJson(longNotesBackup.toString()) }
                .exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test
    fun streamingSha256MatchesExactCanonicalUtf8Digest() {
        val payload = JSONObject().apply {
            put("zKey", "hello \"world\" \n ✓")
            put("aKey", JSONArray().apply {
                put(1)
                put(true)
                put(JSONObject.NULL)
                put(JSONObject().apply {
                    put("b", 2)
                    put("a", "nested")
                })
            })
        }
        val expectedCanonical =
            """{"aKey":[1,true,null,{"a":"nested","b":2}],"zKey":"hello \"world\" \n ✓"}"""
        val expectedDigest = MessageDigest.getInstance("SHA-256")
            .digest(expectedCanonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        assertEquals(expectedDigest, LocalBackupManager.computeCanonicalSha256(payload))
    }
}
