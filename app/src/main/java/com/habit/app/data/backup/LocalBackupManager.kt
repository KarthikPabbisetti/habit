package com.habit.app.data.backup

import androidx.room.withTransaction
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.DurationPresets
import com.habit.app.ui.theme.HabitPalette
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class HabitBackupData(
    val formatVersion: Int,
    val exportedAtMillis: Long,
    val preferences: UserPreferences,
    val tasks: List<TaskWithDetails>
)

object LocalBackupManager {
    const val FORMAT_VERSION = 1

    fun serializeToJson(
        preferences: UserPreferences,
        tasks: List<TaskWithDetails>,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("formatVersion", FORMAT_VERSION)
            put("exportedAtMillis", exportedAtMillis)
            put("preferences", encodePreferences(preferences))
            put("tasks", JSONArray().apply {
                tasks.forEach { details -> put(encodeTaskWithDetails(details)) }
            })
        }
        return root.toString(2)
    }

    fun parseFromJson(json: String): HabitBackupData {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw IllegalArgumentException("Invalid backup file format.", e)
        }

        val version = root.optInt("formatVersion", -1)
        if (version != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup version: $version.")
        }

        val exportedAtMillis = root.optLong("exportedAtMillis", 0L)
        val prefsObj = root.optJSONObject("preferences") ?: JSONObject()
        val preferences = decodePreferences(prefsObj)

        val tasksArray = root.optJSONArray("tasks") ?: JSONArray()
        val tasks = buildList {
            for (i in 0 until tasksArray.length()) {
                val obj = tasksArray.optJSONObject(i) ?: continue
                add(decodeTaskWithDetails(obj))
            }
        }

        return HabitBackupData(
            formatVersion = version,
            exportedAtMillis = exportedAtMillis,
            preferences = preferences,
            tasks = tasks
        )
    }

    suspend fun exportBackupJson(
        database: AppDatabase,
        userPreferencesRepository: UserPreferencesRepository
    ): String {
        val prefs = userPreferencesRepository.preferencesFlow.first()
        val tasks = database.taskDao().getAllTasksWithDetails()
        return serializeToJson(preferences = prefs, tasks = tasks)
    }

    suspend fun importBackup(
        backup: HabitBackupData,
        database: AppDatabase,
        userPreferencesRepository: UserPreferencesRepository
    ) {
        database.withTransaction {
            val taskDao = database.taskDao()
            val alertLogDao = database.scheduledAlertLogDao()
            alertLogDao.deleteAllLogs()
            taskDao.deleteAllTasks()

            backup.tasks.forEach { details ->
                val cleanTask = details.task.copy(
                    id = 0L,
                    durationMinutes = details.task.durationMinutes.coerceAtLeast(1)
                )
                val cleanSubtasks = details.subtasks
                    .sortedBy { it.sortOrder }
                    .mapIndexed { index, sub ->
                        sub.copy(id = 0L, taskId = 0L, sortOrder = index)
                    }
                val cleanAlerts = details.alerts.map { alert ->
                    alert.copy(id = 0L, taskId = 0L)
                }
                taskDao.upsertTaskWithDetails(
                    task = cleanTask,
                    subtasks = cleanSubtasks,
                    alerts = cleanAlerts
                )
            }
        }

        val prefs = backup.preferences
        userPreferencesRepository.setOnboardingCompleted(prefs.onboardingCompleted)
        userPreferencesRepository.setWakeUpMinuteOfDay(prefs.wakeUpMinuteOfDay)
        userPreferencesRepository.setSleepMinuteOfDay(prefs.sleepMinuteOfDay)
        userPreferencesRepository.setAccentColorHex(prefs.accentColorHex)
        userPreferencesRepository.setThemeMode(prefs.themeMode)
        userPreferencesRepository.setDurationPresetsCsv(DurationPresets.toCsv(prefs.durationPresets))
        userPreferencesRepository.setDefaultAlertsEnabled(prefs.defaultAlertsEnabled)
        userPreferencesRepository.setDefaultAlertStart(prefs.defaultAlertStart)
        userPreferencesRepository.setDefaultAlertEnd(prefs.defaultAlertEnd)
        userPreferencesRepository.setDefaultAlertBeforeMinutes(prefs.defaultAlertBeforeMinutes)
        userPreferencesRepository.setAllDayAlertEnabled(prefs.allDayAlertEnabled)
        userPreferencesRepository.setAllDayAlertMinuteOfDay(prefs.allDayAlertMinuteOfDay)
    }

    private fun encodePreferences(prefs: UserPreferences): JSONObject = JSONObject().apply {
        put("onboardingCompleted", prefs.onboardingCompleted)
        put("wakeUpMinuteOfDay", prefs.wakeUpMinuteOfDay)
        put("sleepMinuteOfDay", prefs.sleepMinuteOfDay)
        put("accentColorHex", prefs.accentColorHex)
        put("themeMode", prefs.themeMode)
        put("durationPresetsCsv", prefs.durationPresetsCsv)
        put("defaultAlertsEnabled", prefs.defaultAlertsEnabled)
        put("defaultAlertStart", prefs.defaultAlertStart)
        put("defaultAlertEnd", prefs.defaultAlertEnd)
        if (prefs.defaultAlertBeforeMinutes != null) {
            put("defaultAlertBeforeMinutes", prefs.defaultAlertBeforeMinutes)
        } else {
            put("defaultAlertBeforeMinutes", JSONObject.NULL)
        }
        put("allDayAlertEnabled", prefs.allDayAlertEnabled)
        put("allDayAlertMinuteOfDay", prefs.allDayAlertMinuteOfDay)
    }

    private fun decodePreferences(obj: JSONObject): UserPreferences = UserPreferences(
        onboardingCompleted = obj.optBoolean("onboardingCompleted", true),
        wakeUpMinuteOfDay = obj.optInt("wakeUpMinuteOfDay", UserPreferences.DEFAULT_WAKE_UP_MINUTE)
            .coerceIn(0, 1439),
        sleepMinuteOfDay = obj.optInt("sleepMinuteOfDay", UserPreferences.DEFAULT_SLEEP_MINUTE)
            .coerceIn(0, 1439),
        accentColorHex = obj.optString("accentColorHex", HabitPalette.DEFAULT_ACCENT_HEX)
            .ifBlank { HabitPalette.DEFAULT_ACCENT_HEX },
        themeMode = obj.optString("themeMode", UserPreferences.THEME_MODE_SYSTEM),
        durationPresetsCsv = obj.optString("durationPresetsCsv", UserPreferences.DEFAULT_DURATION_PRESETS_CSV)
            .ifBlank { UserPreferences.DEFAULT_DURATION_PRESETS_CSV },
        defaultAlertsEnabled = obj.optBoolean("defaultAlertsEnabled", true),
        defaultAlertStart = obj.optBoolean("defaultAlertStart", true),
        defaultAlertEnd = obj.optBoolean("defaultAlertEnd", false),
        defaultAlertBeforeMinutes = if (obj.isNull("defaultAlertBeforeMinutes")) {
            null
        } else {
            obj.optInt("defaultAlertBeforeMinutes", 15).takeIf { it > 0 }
        },
        allDayAlertEnabled = obj.optBoolean("allDayAlertEnabled", true),
        allDayAlertMinuteOfDay = obj.optInt("allDayAlertMinuteOfDay", UserPreferences.DEFAULT_ALL_DAY_ALERT_MINUTE)
            .coerceIn(0, 1439)
    )

    private fun encodeTaskWithDetails(details: TaskWithDetails): JSONObject {
        val task = details.task
        return JSONObject().apply {
            put("title", task.title)
            put("iconKey", task.iconKey)
            put("colorHex", task.colorHex)
            put("dateEpochDay", task.dateEpochDay ?: JSONObject.NULL)
            put("startMinuteOfDay", task.startMinuteOfDay ?: JSONObject.NULL)
            put("durationMinutes", task.durationMinutes)
            put("isCompleted", task.isCompleted)
            put("notes", task.notes)
            put("recurrenceRule", task.recurrenceRule)
            put("recurrenceSeriesId", task.recurrenceSeriesId ?: JSONObject.NULL)
            put("isSystemAnchor", task.isSystemAnchor)
            put("createdAtMillis", task.createdAtMillis)
            put("subtasks", JSONArray().apply {
                details.subtasks.sortedBy { it.sortOrder }.forEach { sub ->
                    put(
                        JSONObject().apply {
                            put("title", sub.title)
                            put("isCompleted", sub.isCompleted)
                            put("sortOrder", sub.sortOrder)
                        }
                    )
                }
            })
            put("alerts", JSONArray().apply {
                details.alerts.forEach { alert ->
                    put(
                        JSONObject().apply {
                            put("triggerType", alert.triggerType)
                            put("offsetMinutes", alert.offsetMinutes)
                            put("useAlarmSound", alert.useAlarmSound)
                        }
                    )
                }
            })
        }
    }

    private fun decodeTaskWithDetails(obj: JSONObject): TaskWithDetails {
        val task = TaskEntity(
            id = 0L,
            title = obj.optString("title", "Untitled Task").ifBlank { "Untitled Task" },
            iconKey = obj.optString("iconKey", "task").ifBlank { "task" },
            colorHex = obj.optString("colorHex", HabitPalette.DEFAULT_ACCENT_HEX)
                .ifBlank { HabitPalette.DEFAULT_ACCENT_HEX },
            dateEpochDay = if (obj.isNull("dateEpochDay")) null else obj.optLong("dateEpochDay"),
            startMinuteOfDay = if (obj.isNull("startMinuteOfDay")) null else obj.optInt("startMinuteOfDay").coerceIn(0, 1439),
            durationMinutes = obj.optInt("durationMinutes", 30).coerceAtLeast(1),
            isCompleted = obj.optBoolean("isCompleted", false),
            notes = obj.optString("notes", ""),
            recurrenceRule = obj.optString("recurrenceRule", "ONCE").ifBlank { "ONCE" },
            recurrenceSeriesId = if (obj.isNull("recurrenceSeriesId")) null else obj.optString("recurrenceSeriesId").ifBlank { null },
            isSystemAnchor = obj.optBoolean("isSystemAnchor", false),
            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
        )

        val subtasksArray = obj.optJSONArray("subtasks") ?: JSONArray()
        val subtasks = buildList {
            for (i in 0 until subtasksArray.length()) {
                val subObj = subtasksArray.optJSONObject(i) ?: continue
                add(
                    SubtaskEntity(
                        id = 0L,
                        taskId = 0L,
                        title = subObj.optString("title", ""),
                        isCompleted = subObj.optBoolean("isCompleted", false),
                        sortOrder = subObj.optInt("sortOrder", i)
                    )
                )
            }
        }

        val alertsArray = obj.optJSONArray("alerts") ?: JSONArray()
        val alerts = buildList {
            for (i in 0 until alertsArray.length()) {
                val alertObj = alertsArray.optJSONObject(i) ?: continue
                add(
                    TaskAlertEntity(
                        id = 0L,
                        taskId = 0L,
                        triggerType = alertObj.optString("triggerType", "AT_START"),
                        offsetMinutes = alertObj.optInt("offsetMinutes", 0).coerceAtLeast(0),
                        useAlarmSound = alertObj.optBoolean("useAlarmSound", false)
                    )
                )
            }
        }

        return TaskWithDetails(task = task, subtasks = subtasks, alerts = alerts)
    }
}
