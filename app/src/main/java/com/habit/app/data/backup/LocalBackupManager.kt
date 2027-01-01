package com.habit.app.data.backup

import androidx.room.withTransaction
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.DurationPresets
import com.habit.app.domain.TaskValidator
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

data class HabitBackupData(
    val formatVersion: Int,
    val exportedAtMillis: Long,
    val preferences: UserPreferences,
    val tasks: List<TaskWithDetails>,
    val schemaVersion: Int = LocalBackupManager.SCHEMA_VERSION,
    val sha256PayloadChecksum: String? = null
)

object LocalBackupManager {
    const val FORMAT_VERSION = 1
    const val SCHEMA_VERSION = 1

    const val FIELD_FORMAT_VERSION = "formatVersion"
    const val FIELD_SCHEMA_VERSION = "schemaVersion"
    const val FIELD_EXPORTED_AT_MILLIS = "exportedAtMillis"
    const val FIELD_PREFERENCES = "preferences"
    const val FIELD_TASKS = "tasks"
    const val FIELD_CHECKSUM = "sha256PayloadChecksum"

    private val VALID_ALERT_TYPES = setOf(
        AlertFormatting.TRIGGER_AT_START,
        AlertFormatting.TRIGGER_AT_END,
        AlertFormatting.TRIGGER_BEFORE_START
    )

    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private const val HEX_CHARS = "0123456789abcdef"

    fun computeCanonicalSha256(payload: JSONObject): String {
        val canonical = canonicalizeJson(payload)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
    }

    private fun canonicalizeJson(value: Any?): String {
        val out = StringBuilder(256)
        appendCanonicalJson(value, out)
        return out.toString()
    }

    private fun appendCanonicalJson(value: Any?, out: StringBuilder) {
        when (value) {
            null, JSONObject.NULL -> out.append("null")
            is JSONObject -> {
                out.append('{')
                val keys = ArrayList<String>(value.length())
                val keyIterator = value.keys()
                while (keyIterator.hasNext()) {
                    keys.add(keyIterator.next())
                }
                keys.sort()
                for (i in keys.indices) {
                    if (i > 0) out.append(',')
                    val key = keys[i]
                    out.append(JSONObject.quote(key))
                    out.append(':')
                    appendCanonicalJson(value.get(key), out)
                }
                out.append('}')
            }
            is JSONArray -> {
                out.append('[')
                val length = value.length()
                for (i in 0 until length) {
                    if (i > 0) out.append(',')
                    appendCanonicalJson(value.get(i), out)
                }
                out.append(']')
            }
            is String -> out.append(JSONObject.quote(value))
            is Number, is Boolean -> out.append(value.toString())
            else -> out.append(JSONObject.quote(value.toString()))
        }
    }

    private fun buildPayloadObject(
        formatVersion: Int,
        schemaVersion: Int,
        exportedAtMillis: Long,
        preferences: JSONObject,
        tasks: JSONArray
    ): JSONObject = JSONObject().apply {
        put(FIELD_FORMAT_VERSION, formatVersion)
        put(FIELD_SCHEMA_VERSION, schemaVersion)
        put(FIELD_EXPORTED_AT_MILLIS, exportedAtMillis)
        put(FIELD_PREFERENCES, preferences)
        put(FIELD_TASKS, tasks)
    }

    fun serializeToJson(
        preferences: UserPreferences,
        tasks: List<TaskWithDetails>,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val prefsJson = encodePreferences(preferences)
        val tasksJson = JSONArray().apply {
            tasks.forEach { details -> put(encodeTaskWithDetails(details)) }
        }
        val payload = buildPayloadObject(
            formatVersion = FORMAT_VERSION,
            schemaVersion = SCHEMA_VERSION,
            exportedAtMillis = exportedAtMillis,
            preferences = prefsJson,
            tasks = tasksJson
        )
        val checksum = computeCanonicalSha256(payload)
        payload.put(FIELD_CHECKSUM, checksum)
        return payload.toString(2)
    }

    fun parseFromJson(json: String): HabitBackupData {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw IllegalArgumentException("Invalid backup file format.", e)
        }

        val hasSchemaVersion = root.has(FIELD_SCHEMA_VERSION) && !root.isNull(FIELD_SCHEMA_VERSION)
        val schemaVersion = if (hasSchemaVersion) {
            val raw = root.optInt(FIELD_SCHEMA_VERSION, -1)
            if (raw !in 1..SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "Unsupported backup schema version: $raw. Please update Habit to restore this file."
                )
            }
            raw
        } else {
            FORMAT_VERSION
        }

        val formatVersion = if (root.has(FIELD_FORMAT_VERSION) && !root.isNull(FIELD_FORMAT_VERSION)) {
            val raw = root.optInt(FIELD_FORMAT_VERSION, -1)
            if (raw != FORMAT_VERSION) {
                throw IllegalArgumentException("Unsupported backup version: $raw.")
            }
            raw
        } else if (hasSchemaVersion) {
            FORMAT_VERSION
        } else {
            throw IllegalArgumentException("Backup file is missing version metadata.")
        }

        val exportedAtMillis = root.optLong(FIELD_EXPORTED_AT_MILLIS, 0L)
        val rawPrefsObj = root.optJSONObject(FIELD_PREFERENCES) ?: JSONObject()
        val rawTasksArray = root.optJSONArray(FIELD_TASKS) ?: JSONArray()

        // Verify SHA-256 payload checksum (mandatory for schema-versioned backups;
        // also verified whenever present on legacy v1 backups).
        val declaredChecksum = if (root.has(FIELD_CHECKSUM) && !root.isNull(FIELD_CHECKSUM)) {
            root.optString(FIELD_CHECKSUM, "").trim()
        } else {
            null
        }
        if (hasSchemaVersion && declaredChecksum == null) {
            throw IllegalArgumentException(
                "Backup integrity check failed: missing SHA-256 checksum."
            )
        }
        if (declaredChecksum != null) {
            if (!SHA256_HEX_REGEX.matches(declaredChecksum)) {
                throw IllegalArgumentException(
                    "Backup integrity check failed: malformed SHA-256 checksum."
                )
            }
            val payloadForHash = JSONObject().apply {
                put(FIELD_FORMAT_VERSION, formatVersion)
                if (hasSchemaVersion) {
                    put(FIELD_SCHEMA_VERSION, schemaVersion)
                }
                put(FIELD_EXPORTED_AT_MILLIS, exportedAtMillis)
                put(FIELD_PREFERENCES, rawPrefsObj)
                put(FIELD_TASKS, rawTasksArray)
            }
            val actualChecksum = computeCanonicalSha256(payloadForHash)
            if (!actualChecksum.equals(declaredChecksum, ignoreCase = true)) {
                throw IllegalArgumentException(
                    "Backup integrity check failed: the file appears corrupted or modified."
                )
            }
        }

        val preferences = decodePreferences(rawPrefsObj)

        // First pass: collect explicit positive task IDs and verify uniqueness.
        val taskIds = mutableSetOf<Long>()
        val rawTaskObjects = buildList {
            for (i in 0 until rawTasksArray.length()) {
                val obj = rawTasksArray.optJSONObject(i)
                    ?: throw IllegalArgumentException("Backup contains an invalid task entry at index $i.")
                if (obj.has("id") && !obj.isNull("id")) {
                    val rawId = obj.optLong("id", -1L)
                    if (rawId < 0L) {
                        throw IllegalArgumentException("Backup contains a negative task id at index $i.")
                    }
                    if (rawId > 0L && !taskIds.add(rawId)) {
                        throw IllegalArgumentException("Backup contains duplicate task id #$rawId.")
                    }
                }
                add(obj)
            }
        }

        val tasks = rawTaskObjects.mapIndexed { index, obj ->
            decodeTaskWithDetails(obj, index, taskIds)
        }

        // Validate optional top-level subtasks / task_alerts foreign keys if present.
        validateTopLevelForeignKeys(root.optJSONArray("subtasks"), "subtask", taskIds)
        validateTopLevelForeignKeys(root.optJSONArray("task_alerts"), "alert", taskIds)

        val backup = HabitBackupData(
            formatVersion = formatVersion,
            exportedAtMillis = exportedAtMillis,
            preferences = preferences,
            tasks = tasks,
            schemaVersion = schemaVersion,
            sha256PayloadChecksum = declaredChecksum?.lowercase()
        )
        validateBackupInMemory(backup)
        return backup
    }

    /**
     * Validates schema version, preference minute ranges, task invariants, color hex fallback,
     * duplicate `(recurrenceSeriesId, dateEpochDay)` rows, and alert/subtask foreign keys
     * completely in memory before touching Room.
     */
    fun validateBackupInMemory(backup: HabitBackupData): HabitBackupData {
        if (backup.formatVersion != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup version: ${backup.formatVersion}.")
        }
        if (backup.schemaVersion !in 1..SCHEMA_VERSION) {
            throw IllegalArgumentException(
                "Unsupported backup schema version: ${backup.schemaVersion}."
            )
        }

        val prefs = backup.preferences
        requireMinuteInRange("wakeUpMinuteOfDay", prefs.wakeUpMinuteOfDay)
        requireMinuteInRange("sleepMinuteOfDay", prefs.sleepMinuteOfDay)
        requireMinuteInRange("allDayAlertMinuteOfDay", prefs.allDayAlertMinuteOfDay)
        val sanitizedPrefs = prefs.copy(
            accentColorHex = TaskValidator.sanitizeColorHex(prefs.accentColorHex)
        )

        val explicitTaskIds = backup.tasks.mapNotNull { details ->
            details.task.id.takeIf { it > 0L }
        }.toSet()
        if (explicitTaskIds.size != backup.tasks.count { it.task.id > 0L }) {
            throw IllegalArgumentException("Backup contains duplicate task IDs.")
        }

        val normalizedTasks = backup.tasks.mapIndexed { idx, details ->
            val validatedTask = TaskValidator.validateAndNormalize(details.task)
            val parentId = validatedTask.id

            details.subtasks.forEach { sub ->
                if (sub.taskId < 0L) {
                    throw IllegalArgumentException("Backup subtask references invalid taskId ${sub.taskId}.")
                }
                if (sub.taskId > 0L && (sub.taskId != parentId || sub.taskId !in explicitTaskIds)) {
                    throw IllegalArgumentException(
                        "Backup subtask '${sub.title}' references missing task #${sub.taskId}."
                    )
                }
            }

            details.alerts.forEach { alert ->
                if (alert.taskId < 0L) {
                    throw IllegalArgumentException("Backup alert references invalid taskId ${alert.taskId}.")
                }
                if (alert.taskId > 0L && (alert.taskId != parentId || alert.taskId !in explicitTaskIds)) {
                    throw IllegalArgumentException(
                        "Backup alert references missing task #${alert.taskId}."
                    )
                }
                if (alert.triggerType !in VALID_ALERT_TYPES) {
                    throw IllegalArgumentException(
                        "Backup task #$idx has unsupported alert triggerType '${alert.triggerType}'."
                    )
                }
                if (alert.offsetMinutes < 0) {
                    throw IllegalArgumentException(
                        "Backup task #$idx has negative alert offsetMinutes: ${alert.offsetMinutes}."
                    )
                }
            }

            TaskWithDetails(
                task = validatedTask,
                subtasks = details.subtasks,
                alerts = details.alerts
            )
        }

        TaskValidator.assertNoDuplicateSeriesOccurrence(normalizedTasks.map { it.task })

        return backup.copy(
            preferences = sanitizedPrefs,
            tasks = normalizedTasks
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

    /**
     * Validates [backup] completely in memory before touching Room, restores all tables
     * atomically inside [AppDatabase.withTransaction] (deleting child-to-parent and inserting
     * parent-to-child), cancels stale OS alarms, persists preferences, and reconciles alarms.
     */
    suspend fun importBackup(
        backup: HabitBackupData,
        database: AppDatabase,
        userPreferencesRepository: UserPreferencesRepository,
        onCancelStaleAlarms: ((List<Int>) -> Unit)? = null,
        onReconcileAlarms: (suspend () -> Unit)? = null
    ) {
        // Complete in-memory validation BEFORE touching Room.
        val validatedBackup = validateBackupInMemory(backup)
        val staleRequestCodes = mutableListOf<Int>()

        database.withTransaction {
            val taskDao = database.taskDao()
            val alertLogDao = database.scheduledAlertLogDao()

            staleRequestCodes.addAll(alertLogDao.getAllLogsOnce().map { it.requestCode })

            // Clear in dependency order (child logs -> parent tasks, cascading subtasks & alerts).
            alertLogDao.deleteAllLogs()
            taskDao.deleteAllTasks()

            // Reinsert in dependency order (parent task -> child subtasks & alerts).
            validatedBackup.tasks.forEach { details ->
                val cleanTask = details.task.copy(id = 0L)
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

        if (staleRequestCodes.isNotEmpty()) {
            onCancelStaleAlarms?.invoke(staleRequestCodes.distinct())
        }

        val prefs = validatedBackup.preferences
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
        userPreferencesRepository.setAlarmSnoozeMinutes(prefs.alarmSnoozeMinutes)
        userPreferencesRepository.setWidgetTodayOnly(prefs.widgetTodayOnly)
        userPreferencesRepository.clearSeriesHighWaterEpochDays()
        userPreferencesRepository.clearSnoozeAlarmSoundMap()

        onReconcileAlarms?.invoke()
    }

    private fun validateTopLevelForeignKeys(
        array: JSONArray?,
        entityName: String,
        validTaskIds: Set<Long>
    ) {
        if (array == null) return
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val fkTaskId = obj.optLong("taskId", -1L)
            if (fkTaskId <= 0L || fkTaskId !in validTaskIds) {
                throw IllegalArgumentException(
                    "Backup contains an orphaned $entityName referencing missing task #$fkTaskId."
                )
            }
        }
    }

    private fun requireMinuteInRange(fieldName: String, minute: Int) {
        if (minute !in TaskValidator.MIN_START_MINUTE..TaskValidator.MAX_START_MINUTE) {
            throw IllegalArgumentException(
                "Backup field '$fieldName' must be in ${TaskValidator.MIN_START_MINUTE}..${TaskValidator.MAX_START_MINUTE}, got $minute."
            )
        }
    }

    private fun encodePreferences(prefs: UserPreferences): JSONObject = JSONObject().apply {
        put("onboardingCompleted", prefs.onboardingCompleted)
        put("wakeUpMinuteOfDay", prefs.wakeUpMinuteOfDay)
        put("sleepMinuteOfDay", prefs.sleepMinuteOfDay)
        put("accentColorHex", TaskValidator.sanitizeColorHex(prefs.accentColorHex))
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
        put("alarmSnoozeMinutes", prefs.alarmSnoozeMinutes.coerceIn(1, 120))
        put("widgetTodayOnly", prefs.widgetTodayOnly)
    }

    private fun decodePreferences(obj: JSONObject): UserPreferences {
        val wakeMinute = if (obj.has("wakeUpMinuteOfDay") && !obj.isNull("wakeUpMinuteOfDay")) {
            obj.optInt("wakeUpMinuteOfDay", -1)
        } else {
            UserPreferences.DEFAULT_WAKE_UP_MINUTE
        }
        requireMinuteInRange("wakeUpMinuteOfDay", wakeMinute)

        val sleepMinute = if (obj.has("sleepMinuteOfDay") && !obj.isNull("sleepMinuteOfDay")) {
            obj.optInt("sleepMinuteOfDay", -1)
        } else {
            UserPreferences.DEFAULT_SLEEP_MINUTE
        }
        requireMinuteInRange("sleepMinuteOfDay", sleepMinute)

        val allDayMinute = if (obj.has("allDayAlertMinuteOfDay") && !obj.isNull("allDayAlertMinuteOfDay")) {
            obj.optInt("allDayAlertMinuteOfDay", -1)
        } else {
            UserPreferences.DEFAULT_ALL_DAY_ALERT_MINUTE
        }
        requireMinuteInRange("allDayAlertMinuteOfDay", allDayMinute)

        val accentColor = TaskValidator.sanitizeColorHex(
            obj.optString("accentColorHex", TaskValidator.DEFAULT_COLOR_HEX)
        )

        return UserPreferences(
            onboardingCompleted = obj.optBoolean("onboardingCompleted", true),
            wakeUpMinuteOfDay = wakeMinute,
            sleepMinuteOfDay = sleepMinute,
            accentColorHex = accentColor,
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
            allDayAlertMinuteOfDay = allDayMinute,
            alarmSnoozeMinutes = obj.optInt(
                "alarmSnoozeMinutes",
                UserPreferences.DEFAULT_ALARM_SNOOZE_MINUTES
            ).coerceIn(1, 120),
            widgetTodayOnly = obj.optBoolean("widgetTodayOnly", true)
        )
    }

    private fun encodeTaskWithDetails(details: TaskWithDetails): JSONObject {
        val task = details.task
        return JSONObject().apply {
            put("id", task.id)
            put("title", task.title)
            put("iconKey", task.iconKey)
            put("colorHex", TaskValidator.sanitizeColorHex(task.colorHex))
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
                            put("taskId", sub.taskId)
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
                            put("taskId", alert.taskId)
                            put("triggerType", alert.triggerType)
                            put("offsetMinutes", alert.offsetMinutes)
                            put("useAlarmSound", alert.useAlarmSound)
                        }
                    )
                }
            })
        }
    }

    private fun decodeTaskWithDetails(
        obj: JSONObject,
        taskIndex: Int,
        validTaskIds: Set<Long>
    ): TaskWithDetails {
        val taskId = if (obj.has("id") && !obj.isNull("id")) obj.optLong("id", 0L) else 0L
        val startMinuteOfDay = if (!obj.has("startMinuteOfDay") || obj.isNull("startMinuteOfDay")) {
            null
        } else {
            val rawMinute = obj.optInt("startMinuteOfDay", Int.MIN_VALUE)
            requireMinuteInRange("tasks[$taskIndex].startMinuteOfDay", rawMinute)
            rawMinute
        }

        val rawTask = TaskEntity(
            id = taskId,
            title = obj.optString("title", "Untitled Task").ifBlank { "Untitled Task" },
            iconKey = obj.optString("iconKey", "task").ifBlank { "task" },
            colorHex = TaskValidator.sanitizeColorHex(
                obj.optString("colorHex", TaskValidator.DEFAULT_COLOR_HEX)
            ),
            dateEpochDay = if (!obj.has("dateEpochDay") || obj.isNull("dateEpochDay")) {
                null
            } else {
                obj.optLong("dateEpochDay")
            },
            startMinuteOfDay = startMinuteOfDay,
            durationMinutes = obj.optInt("durationMinutes", 30),
            isCompleted = obj.optBoolean("isCompleted", false),
            notes = obj.optString("notes", ""),
            recurrenceRule = obj.optString("recurrenceRule", "ONCE").ifBlank { "ONCE" },
            recurrenceSeriesId = if (!obj.has("recurrenceSeriesId") || obj.isNull("recurrenceSeriesId")) {
                null
            } else {
                obj.optString("recurrenceSeriesId")
            },
            isSystemAnchor = obj.optBoolean("isSystemAnchor", false),
            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
        )
        val task = TaskValidator.validateAndNormalize(rawTask)

        val subtasksArray = obj.optJSONArray("subtasks") ?: JSONArray()
        val subtasks = buildList {
            for (i in 0 until subtasksArray.length()) {
                val subObj = subtasksArray.optJSONObject(i) ?: continue
                val fkTaskId = if (subObj.has("taskId") && !subObj.isNull("taskId")) {
                    subObj.optLong("taskId", -1L)
                } else {
                    taskId
                }
                if (fkTaskId < 0L || (fkTaskId > 0L && (fkTaskId != taskId || fkTaskId !in validTaskIds))) {
                    throw IllegalArgumentException(
                        "Backup subtask at tasks[$taskIndex].subtasks[$i] references missing task #$fkTaskId."
                    )
                }
                add(
                    SubtaskEntity(
                        id = 0L,
                        taskId = fkTaskId,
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
                val fkTaskId = if (alertObj.has("taskId") && !alertObj.isNull("taskId")) {
                    alertObj.optLong("taskId", -1L)
                } else {
                    taskId
                }
                if (fkTaskId < 0L || (fkTaskId > 0L && (fkTaskId != taskId || fkTaskId !in validTaskIds))) {
                    throw IllegalArgumentException(
                        "Backup alert at tasks[$taskIndex].alerts[$i] references missing task #$fkTaskId."
                    )
                }
                val triggerType = alertObj.optString("triggerType", AlertFormatting.TRIGGER_AT_START)
                if (triggerType !in VALID_ALERT_TYPES) {
                    throw IllegalArgumentException(
                        "Backup alert at tasks[$taskIndex].alerts[$i] has unsupported triggerType '$triggerType'."
                    )
                }
                val offsetMinutes = alertObj.optInt("offsetMinutes", 0)
                if (offsetMinutes < 0) {
                    throw IllegalArgumentException(
                        "Backup alert at tasks[$taskIndex].alerts[$i] has negative offsetMinutes: $offsetMinutes."
                    )
                }
                add(
                    TaskAlertEntity(
                        id = 0L,
                        taskId = fkTaskId,
                        triggerType = triggerType,
                        offsetMinutes = offsetMinutes,
                        useAlarmSound = alertObj.optBoolean("useAlarmSound", false)
                    )
                )
            }
        }

        return TaskWithDetails(task = task, subtasks = subtasks, alerts = alerts)
    }
}
