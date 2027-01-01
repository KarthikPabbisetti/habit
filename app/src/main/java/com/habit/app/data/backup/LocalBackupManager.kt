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
import java.io.ByteArrayOutputStream
import java.io.InputStream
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

    const val MAX_BACKUP_BYTES = 5 * 1024 * 1024 // 5 MiB
    const val MAX_BACKUP_CHARS = 5 * 1024 * 1024
    const val MAX_JSON_DEPTH = 16
    const val MAX_TASKS = 10_000
    const val MAX_SUBTASKS_PER_TASK = 200
    const val MAX_ALERTS_PER_TASK = 50
    const val MAX_TOP_LEVEL_FOREIGN_KEY_ITEMS = 50_000
    const val MAX_TITLE_LENGTH = 500
    const val MAX_NOTES_LENGTH = 10_000
    const val MAX_ICON_KEY_LENGTH = 100
    const val MAX_SERIES_ID_LENGTH = 200
    const val MAX_SUBTASK_TITLE_LENGTH = 500
    const val MAX_PREF_STRING_LENGTH = 500

    private val NULL_BYTES = "null".toByteArray(Charsets.UTF_8)
    private const val OPEN_BRACE_BYTE = '{'.code.toByte()
    private const val CLOSE_BRACE_BYTE = '}'.code.toByte()
    private const val OPEN_BRACKET_BYTE = '['.code.toByte()
    private const val CLOSE_BRACKET_BYTE = ']'.code.toByte()
    private const val COMMA_BYTE = ','.code.toByte()
    private const val COLON_BYTE = ':'.code.toByte()
    private const val STREAM_BUFFER_SIZE = 8192

    private val VALID_ALERT_TYPES = setOf(
        AlertFormatting.TRIGGER_AT_START,
        AlertFormatting.TRIGGER_AT_END,
        AlertFormatting.TRIGGER_BEFORE_START
    )

    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private const val HEX_CHARS = "0123456789abcdef"

    /**
     * Reads UTF-8 text from [inputStream] while enforcing a strict [maxBytes] cap so
     * oversized files fail fast with [IllegalArgumentException] before exhausting heap memory.
     */
    fun readBoundedUtf8(
        inputStream: InputStream,
        maxBytes: Int = MAX_BACKUP_BYTES
    ): String {
        require(maxBytes > 0) { "maxBytes must be positive." }
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        val output = ByteArrayOutputStream()
        var totalBytes = 0
        while (true) {
            val read = inputStream.read(buffer)
            if (read == -1) break
            totalBytes += read
            if (totalBytes > maxBytes) {
                throw IllegalArgumentException(
                    "Backup file exceeds maximum allowed size of ${maxBytes / (1024 * 1024)} MB."
                )
            }
            output.write(buffer, 0, read)
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    fun computeCanonicalSha256(payload: JSONObject): String {
        val digest = MessageDigest.getInstance("SHA-256")
        updateCanonicalDigest(payload, digest, depth = 0)
        val hashBytes = digest.digest()
        return buildString(hashBytes.size * 2) {
            for (byte in hashBytes) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
    }

    private fun updateCanonicalDigest(
        value: Any?,
        digest: MessageDigest,
        depth: Int
    ) {
        when (value) {
            null, JSONObject.NULL -> digest.update(NULL_BYTES)
            is JSONObject -> {
                val nextDepth = depth + 1
                if (nextDepth > MAX_JSON_DEPTH) {
                    throw IllegalArgumentException(
                        "Backup file exceeds maximum JSON nesting depth of $MAX_JSON_DEPTH."
                    )
                }
                digest.update(OPEN_BRACE_BYTE)
                val keys = ArrayList<String>(value.length())
                val keyIterator = value.keys()
                while (keyIterator.hasNext()) {
                    keys.add(keyIterator.next())
                }
                keys.sort()
                for (i in keys.indices) {
                    if (i > 0) {
                        digest.update(COMMA_BYTE)
                    }
                    val key = keys[i]
                    digest.update(JSONObject.quote(key).toByteArray(Charsets.UTF_8))
                    digest.update(COLON_BYTE)
                    updateCanonicalDigest(value.get(key), digest, nextDepth)
                }
                digest.update(CLOSE_BRACE_BYTE)
            }
            is JSONArray -> {
                val nextDepth = depth + 1
                if (nextDepth > MAX_JSON_DEPTH) {
                    throw IllegalArgumentException(
                        "Backup file exceeds maximum JSON nesting depth of $MAX_JSON_DEPTH."
                    )
                }
                digest.update(OPEN_BRACKET_BYTE)
                val length = value.length()
                for (idx in 0 until length) {
                    if (idx > 0) {
                        digest.update(COMMA_BYTE)
                    }
                    updateCanonicalDigest(value.get(idx), digest, nextDepth)
                }
                digest.update(CLOSE_BRACKET_BYTE)
            }
            is String -> digest.update(JSONObject.quote(value).toByteArray(Charsets.UTF_8))
            is Number, is Boolean -> digest.update(value.toString().toByteArray(Charsets.UTF_8))
            else -> digest.update(JSONObject.quote(value.toString()).toByteArray(Charsets.UTF_8))
        }
    }

    private fun validateJsonNestingDepth(json: String, maxDepth: Int = MAX_JSON_DEPTH) {
        var inString = false
        var escaped = false
        var depth = 0
        for (i in 0 until json.length) {
            val ch = json[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        if (depth > maxDepth) {
                            throw IllegalArgumentException(
                                "Backup file exceeds maximum JSON nesting depth of $maxDepth."
                            )
                        }
                    }
                    '}', ']' -> {
                        if (depth > 0) depth--
                    }
                }
            }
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
        if (json.length > MAX_BACKUP_CHARS) {
            throw IllegalArgumentException(
                "Backup file exceeds maximum allowed size of $MAX_BACKUP_CHARS characters."
            )
        }
        validateJsonNestingDepth(json, MAX_JSON_DEPTH)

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
        if (rawTasksArray.length() > MAX_TASKS) {
            throw IllegalArgumentException(
                "Backup contains ${rawTasksArray.length()} tasks, exceeding the maximum of $MAX_TASKS."
            )
        }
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
        requireMaxLength("preferences.themeMode", sanitizedPrefs.themeMode, MAX_PREF_STRING_LENGTH)
        requireMaxLength(
            "preferences.durationPresetsCsv",
            sanitizedPrefs.durationPresetsCsv,
            MAX_PREF_STRING_LENGTH
        )

        if (backup.tasks.size > MAX_TASKS) {
            throw IllegalArgumentException(
                "Backup contains ${backup.tasks.size} tasks, exceeding the maximum of $MAX_TASKS."
            )
        }

        val explicitTaskIds = backup.tasks.mapNotNull { details ->
            details.task.id.takeIf { it > 0L }
        }.toSet()
        if (explicitTaskIds.size != backup.tasks.count { it.task.id > 0L }) {
            throw IllegalArgumentException("Backup contains duplicate task IDs.")
        }

        val normalizedTasks = backup.tasks.mapIndexed { idx, details ->
            requireMaxLength("tasks[$idx].title", details.task.title, MAX_TITLE_LENGTH)
            requireMaxLength("tasks[$idx].iconKey", details.task.iconKey, MAX_ICON_KEY_LENGTH)
            requireMaxLength("tasks[$idx].notes", details.task.notes, MAX_NOTES_LENGTH)
            details.task.recurrenceSeriesId?.let { seriesId ->
                requireMaxLength("tasks[$idx].recurrenceSeriesId", seriesId, MAX_SERIES_ID_LENGTH)
            }
            if (details.subtasks.size > MAX_SUBTASKS_PER_TASK) {
                throw IllegalArgumentException(
                    "Backup task #$idx contains ${details.subtasks.size} subtasks, exceeding the maximum of $MAX_SUBTASKS_PER_TASK."
                )
            }
            if (details.alerts.size > MAX_ALERTS_PER_TASK) {
                throw IllegalArgumentException(
                    "Backup task #$idx contains ${details.alerts.size} alerts, exceeding the maximum of $MAX_ALERTS_PER_TASK."
                )
            }

            val validatedTask = TaskValidator.validateAndNormalize(details.task)
            val parentId = validatedTask.id

            details.subtasks.forEachIndexed { subIdx, sub ->
                requireMaxLength("tasks[$idx].subtasks[$subIdx].title", sub.title, MAX_SUBTASK_TITLE_LENGTH)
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
        if (array.length() > MAX_TOP_LEVEL_FOREIGN_KEY_ITEMS) {
            throw IllegalArgumentException(
                "Backup contains ${array.length()} top-level ${entityName}s, exceeding the maximum of $MAX_TOP_LEVEL_FOREIGN_KEY_ITEMS."
            )
        }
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

    private fun requireMaxLength(fieldName: String, value: String, maxLength: Int) {
        if (value.length > maxLength) {
            throw IllegalArgumentException(
                "Backup field '$fieldName' exceeds maximum length of $maxLength characters."
            )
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

        val rawAccentColor = obj.optString("accentColorHex", TaskValidator.DEFAULT_COLOR_HEX)
        requireMaxLength("preferences.accentColorHex", rawAccentColor, MAX_PREF_STRING_LENGTH)
        val accentColor = TaskValidator.sanitizeColorHex(rawAccentColor)

        val themeMode = obj.optString("themeMode", UserPreferences.THEME_MODE_SYSTEM)
        requireMaxLength("preferences.themeMode", themeMode, MAX_PREF_STRING_LENGTH)

        val durationPresetsCsv = obj.optString("durationPresetsCsv", UserPreferences.DEFAULT_DURATION_PRESETS_CSV)
        requireMaxLength("preferences.durationPresetsCsv", durationPresetsCsv, MAX_PREF_STRING_LENGTH)

        return UserPreferences(
            onboardingCompleted = obj.optBoolean("onboardingCompleted", true),
            wakeUpMinuteOfDay = wakeMinute,
            sleepMinuteOfDay = sleepMinute,
            accentColorHex = accentColor,
            themeMode = themeMode,
            durationPresetsCsv = durationPresetsCsv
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

        val title = obj.optString("title", "Untitled Task").ifBlank { "Untitled Task" }
        requireMaxLength("tasks[$taskIndex].title", title, MAX_TITLE_LENGTH)

        val iconKey = obj.optString("iconKey", "task").ifBlank { "task" }
        requireMaxLength("tasks[$taskIndex].iconKey", iconKey, MAX_ICON_KEY_LENGTH)

        val notes = obj.optString("notes", "")
        requireMaxLength("tasks[$taskIndex].notes", notes, MAX_NOTES_LENGTH)

        val recurrenceSeriesId = if (!obj.has("recurrenceSeriesId") || obj.isNull("recurrenceSeriesId")) {
            null
        } else {
            obj.optString("recurrenceSeriesId").also {
                requireMaxLength("tasks[$taskIndex].recurrenceSeriesId", it, MAX_SERIES_ID_LENGTH)
            }
        }

        val dateEpochDay = if (!obj.has("dateEpochDay") || obj.isNull("dateEpochDay")) {
            null
        } else {
            val rawDate = obj.opt("dateEpochDay")
            val parsedEpochDay = when (rawDate) {
                is Byte, is Short, is Int, is Long -> (rawDate as Number).toLong()
                else -> throw IllegalArgumentException(
                    "Backup field 'tasks[$taskIndex].dateEpochDay' must be an integer."
                )
            }
            if (!TaskValidator.isValidEpochDay(parsedEpochDay)) {
                throw IllegalArgumentException(
                    "Backup field 'tasks[$taskIndex].dateEpochDay' must be in " +
                        "${TaskValidator.MIN_EPOCH_DAY}..${TaskValidator.MAX_EPOCH_DAY}, got $parsedEpochDay."
                )
            }
            parsedEpochDay
        }

        val rawTask = TaskEntity(
            id = taskId,
            title = title,
            iconKey = iconKey,
            colorHex = TaskValidator.sanitizeColorHex(
                obj.optString("colorHex", TaskValidator.DEFAULT_COLOR_HEX)
            ),
            dateEpochDay = dateEpochDay,
            startMinuteOfDay = startMinuteOfDay,
            durationMinutes = obj.optInt("durationMinutes", 30),
            isCompleted = obj.optBoolean("isCompleted", false),
            notes = notes,
            recurrenceRule = obj.optString("recurrenceRule", "ONCE").ifBlank { "ONCE" },
            recurrenceSeriesId = recurrenceSeriesId,
            isSystemAnchor = obj.optBoolean("isSystemAnchor", false),
            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
        )
        val task = TaskValidator.validateAndNormalize(rawTask)

        val subtasksArray = obj.optJSONArray("subtasks") ?: JSONArray()
        if (subtasksArray.length() > MAX_SUBTASKS_PER_TASK) {
            throw IllegalArgumentException(
                "Backup task #$taskIndex contains ${subtasksArray.length()} subtasks, exceeding the maximum of $MAX_SUBTASKS_PER_TASK."
            )
        }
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
                val subTitle = subObj.optString("title", "")
                requireMaxLength("tasks[$taskIndex].subtasks[$i].title", subTitle, MAX_SUBTASK_TITLE_LENGTH)
                add(
                    SubtaskEntity(
                        id = 0L,
                        taskId = fkTaskId,
                        title = subTitle,
                        isCompleted = subObj.optBoolean("isCompleted", false),
                        sortOrder = subObj.optInt("sortOrder", i)
                    )
                )
            }
        }

        val alertsArray = obj.optJSONArray("alerts") ?: JSONArray()
        if (alertsArray.length() > MAX_ALERTS_PER_TASK) {
            throw IllegalArgumentException(
                "Backup task #$taskIndex contains ${alertsArray.length()} alerts, exceeding the maximum of $MAX_ALERTS_PER_TASK."
            )
        }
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
