package com.habit.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.habit.app.ui.theme.HabitPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.Base64

val Context.habitUserPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "habit_user_preferences"
)

class UserPreferencesRepository(
    private val dataStore: DataStore<Preferences>
) {

    constructor(context: Context) : this(context.applicationContext.habitUserPreferencesDataStore)

    val preferencesFlow: Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> mapPreferences(prefs) }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun completeOnboarding(wakeUpMinuteOfDay: Int, sleepMinuteOfDay: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.WAKE_UP_MINUTE_OF_DAY] = wakeUpMinuteOfDay.coerceIn(0, 1439)
            prefs[Keys.SLEEP_MINUTE_OF_DAY] = sleepMinuteOfDay.coerceIn(0, 1439)
            prefs[Keys.ONBOARDING_COMPLETED] = true
        }
    }

    suspend fun setWakeUpMinuteOfDay(minuteOfDay: Int) {
        dataStore.edit { it[Keys.WAKE_UP_MINUTE_OF_DAY] = minuteOfDay.coerceIn(0, 1439) }
    }

    suspend fun setSleepMinuteOfDay(minuteOfDay: Int) {
        dataStore.edit { it[Keys.SLEEP_MINUTE_OF_DAY] = minuteOfDay.coerceIn(0, 1439) }
    }

    suspend fun setAccentColorHex(hex: String) {
        dataStore.edit { it[Keys.ACCENT_COLOR_HEX] = hex }
    }

    suspend fun setThemeMode(themeMode: String) {
        val normalized = when (themeMode.uppercase()) {
            UserPreferences.THEME_MODE_LIGHT -> UserPreferences.THEME_MODE_LIGHT
            UserPreferences.THEME_MODE_DARK -> UserPreferences.THEME_MODE_DARK
            else -> UserPreferences.THEME_MODE_SYSTEM
        }
        dataStore.edit { it[Keys.THEME_MODE] = normalized }
    }

    suspend fun setDurationPresetsCsv(csv: String) {
        dataStore.edit { it[Keys.DURATION_PRESETS_CSV] = csv }
    }

    suspend fun setDefaultAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.DEFAULT_ALERTS_ENABLED] = enabled }
    }

    suspend fun setDefaultAlertStart(enabled: Boolean) {
        dataStore.edit { it[Keys.DEFAULT_ALERT_START] = enabled }
    }

    suspend fun setDefaultAlertEnd(enabled: Boolean) {
        dataStore.edit { it[Keys.DEFAULT_ALERT_END] = enabled }
    }

    suspend fun setDefaultAlertBeforeMinutes(minutes: Int?) {
        dataStore.edit { prefs ->
            if (minutes == null) {
                prefs.remove(Keys.DEFAULT_ALERT_BEFORE_MINUTES)
            } else {
                prefs[Keys.DEFAULT_ALERT_BEFORE_MINUTES] = minutes.coerceAtLeast(1)
            }
        }
    }

    suspend fun setAllDayAlertEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.ALL_DAY_ALERT_ENABLED] = enabled }
    }

    suspend fun setAllDayAlertMinuteOfDay(minuteOfDay: Int) {
        dataStore.edit { it[Keys.ALL_DAY_ALERT_MINUTE_OF_DAY] = minuteOfDay.coerceIn(0, 1439) }
    }

    suspend fun setAlarmSnoozeMinutes(minutes: Int) {
        dataStore.edit { it[Keys.ALARM_SNOOZE_MINUTES] = minutes.coerceIn(1, 120) }
    }

    suspend fun setWidgetTodayOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.WIDGET_TODAY_ONLY] = enabled }
    }

    suspend fun setCalendarImportEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.CALENDAR_IMPORT_ENABLED] = enabled }
    }

    suspend fun setSelectedCalendarIds(ids: Set<Long>) {
        val csv = UserPreferences.formatCalendarIdsCsv(ids)
        dataStore.edit { prefs ->
            if (csv.isEmpty()) {
                prefs.remove(Keys.SELECTED_CALENDAR_IDS_CSV)
            } else {
                prefs[Keys.SELECTED_CALENDAR_IDS_CSV] = csv
            }
        }
    }

    suspend fun getSeriesHighWaterEpochDays(): Map<String, Long> {
        val prefs = readPreferencesOnce()
        return decodeSeriesHighWaterMap(prefs[Keys.SERIES_HIGH_WATER_MAP])
    }

    suspend fun getSeriesHighWaterEpochDay(seriesId: String): Long? {
        return getSeriesHighWaterEpochDays()[seriesId]
    }

    suspend fun recordSeriesHighWaterEpochDay(seriesId: String, epochDay: Long) {
        if (seriesId.isBlank()) return
        recordSeriesHighWaterEpochDays(mapOf(seriesId to epochDay))
    }

    suspend fun recordSeriesHighWaterEpochDays(updates: Map<String, Long>) {
        val validUpdates = updates.filterKeys { it.isNotBlank() }
        if (validUpdates.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeSeriesHighWaterMap(prefs[Keys.SERIES_HIGH_WATER_MAP]).toMutableMap()
            var changed = false
            validUpdates.forEach { (seriesId, epochDay) ->
                val existing = current[seriesId]
                if (existing == null || epochDay > existing) {
                    current[seriesId] = epochDay
                    changed = true
                }
            }
            if (changed) {
                prefs[Keys.SERIES_HIGH_WATER_MAP] = encodeSeriesHighWaterMap(current)
            }
        }
    }

    suspend fun removeSeriesHighWaterEpochDay(seriesId: String) {
        if (seriesId.isBlank()) return
        dataStore.edit { prefs ->
            val current = decodeSeriesHighWaterMap(prefs[Keys.SERIES_HIGH_WATER_MAP]).toMutableMap()
            if (current.remove(seriesId) != null) {
                if (current.isEmpty()) {
                    prefs.remove(Keys.SERIES_HIGH_WATER_MAP)
                } else {
                    prefs[Keys.SERIES_HIGH_WATER_MAP] = encodeSeriesHighWaterMap(current)
                }
            }
        }
    }

    suspend fun clearSeriesHighWaterEpochDays() {
        dataStore.edit { it.remove(Keys.SERIES_HIGH_WATER_MAP) }
    }

    suspend fun getSnoozeAlarmSoundMap(): Map<Int, Boolean> {
        val prefs = readPreferencesOnce()
        return decodeSnoozeAlarmSoundMap(prefs[Keys.SNOOZE_ALARM_SOUND_MAP])
    }

    suspend fun setSnoozeUseAlarmSound(requestCode: Int, useAlarmSound: Boolean) {
        dataStore.edit { prefs ->
            val current = decodeSnoozeAlarmSoundMap(prefs[Keys.SNOOZE_ALARM_SOUND_MAP]).toMutableMap()
            if (current[requestCode] != useAlarmSound) {
                current[requestCode] = useAlarmSound
                prefs[Keys.SNOOZE_ALARM_SOUND_MAP] = encodeSnoozeAlarmSoundMap(current)
            }
        }
    }

    suspend fun retainSnoozeAlarmSoundCodes(activeCodes: Set<Int>) {
        dataStore.edit { prefs ->
            val raw = prefs[Keys.SNOOZE_ALARM_SOUND_MAP] ?: return@edit
            val current = decodeSnoozeAlarmSoundMap(raw)
            val filtered = current.filterKeys { it in activeCodes }
            if (filtered.size != current.size) {
                if (filtered.isEmpty()) {
                    prefs.remove(Keys.SNOOZE_ALARM_SOUND_MAP)
                } else {
                    prefs[Keys.SNOOZE_ALARM_SOUND_MAP] = encodeSnoozeAlarmSoundMap(filtered)
                }
            }
        }
    }

    suspend fun clearSnoozeAlarmSoundMap() {
        dataStore.edit { it.remove(Keys.SNOOZE_ALARM_SOUND_MAP) }
    }

    private suspend fun readPreferencesOnce(): Preferences = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .first()

    private fun encodeSeriesHighWaterMap(map: Map<String, Long>): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return map.entries
            .sortedBy { it.key }
            .joinToString(separator = ",") { (seriesId, epochDay) ->
                val encodedId = encoder.encodeToString(seriesId.toByteArray(Charsets.UTF_8))
                "$encodedId:$epochDay"
            }
    }

    private fun decodeSeriesHighWaterMap(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        val decoder = Base64.getUrlDecoder()
        val result = linkedMapOf<String, Long>()
        raw.split(',').forEach { entry ->
            val sep = entry.indexOf(':')
            if (sep <= 0 || sep >= entry.lastIndex) return@forEach
            val encodedId = entry.substring(0, sep)
            val epochDay = entry.substring(sep + 1).toLongOrNull() ?: return@forEach
            val seriesId = try {
                String(decoder.decode(encodedId), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                return@forEach
            }
            if (seriesId.isNotBlank()) {
                result[seriesId] = epochDay
            }
        }
        return result
    }

    private fun encodeSnoozeAlarmSoundMap(map: Map<Int, Boolean>): String =
        map.entries
            .sortedBy { it.key }
            .joinToString(separator = ",") { (code, useAlarm) ->
                "$code:${if (useAlarm) "1" else "0"}"
            }

    private fun decodeSnoozeAlarmSoundMap(raw: String?): Map<Int, Boolean> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<Int, Boolean>()
        raw.split(',').forEach { entry ->
            val sep = entry.indexOf(':')
            if (sep <= 0 || sep >= entry.lastIndex) return@forEach
            val code = entry.substring(0, sep).toIntOrNull() ?: return@forEach
            val flag = when (entry.substring(sep + 1)) {
                "1" -> true
                "0" -> false
                else -> return@forEach
            }
            result[code] = flag
        }
        return result
    }

    private fun mapPreferences(prefs: Preferences): UserPreferences {
        return UserPreferences(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            wakeUpMinuteOfDay = prefs[Keys.WAKE_UP_MINUTE_OF_DAY]
                ?: UserPreferences.DEFAULT_WAKE_UP_MINUTE,
            sleepMinuteOfDay = prefs[Keys.SLEEP_MINUTE_OF_DAY]
                ?: UserPreferences.DEFAULT_SLEEP_MINUTE,
            accentColorHex = prefs[Keys.ACCENT_COLOR_HEX] ?: HabitPalette.DEFAULT_ACCENT_HEX,
            themeMode = prefs[Keys.THEME_MODE] ?: UserPreferences.THEME_MODE_SYSTEM,
            durationPresetsCsv = prefs[Keys.DURATION_PRESETS_CSV]
                ?: UserPreferences.DEFAULT_DURATION_PRESETS_CSV,
            defaultAlertsEnabled = prefs[Keys.DEFAULT_ALERTS_ENABLED] ?: true,
            defaultAlertStart = prefs[Keys.DEFAULT_ALERT_START] ?: true,
            defaultAlertEnd = prefs[Keys.DEFAULT_ALERT_END] ?: false,
            defaultAlertBeforeMinutes = prefs[Keys.DEFAULT_ALERT_BEFORE_MINUTES],
            allDayAlertEnabled = prefs[Keys.ALL_DAY_ALERT_ENABLED] ?: true,
            allDayAlertMinuteOfDay = prefs[Keys.ALL_DAY_ALERT_MINUTE_OF_DAY]
                ?: UserPreferences.DEFAULT_ALL_DAY_ALERT_MINUTE,
            alarmSnoozeMinutes = (prefs[Keys.ALARM_SNOOZE_MINUTES]
                ?: UserPreferences.DEFAULT_ALARM_SNOOZE_MINUTES).coerceIn(1, 120),
            widgetTodayOnly = prefs[Keys.WIDGET_TODAY_ONLY] ?: true,
            calendarImportEnabled = prefs[Keys.CALENDAR_IMPORT_ENABLED] ?: false,
            selectedCalendarIdsCsv = prefs[Keys.SELECTED_CALENDAR_IDS_CSV].orEmpty()
        )
    }

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val WAKE_UP_MINUTE_OF_DAY = intPreferencesKey("wake_up_minute_of_day")
        val SLEEP_MINUTE_OF_DAY = intPreferencesKey("sleep_minute_of_day")
        val ACCENT_COLOR_HEX = stringPreferencesKey("accent_color_hex")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DURATION_PRESETS_CSV = stringPreferencesKey("duration_presets_csv")
        val DEFAULT_ALERTS_ENABLED = booleanPreferencesKey("default_alerts_enabled")
        val DEFAULT_ALERT_START = booleanPreferencesKey("default_alert_start")
        val DEFAULT_ALERT_END = booleanPreferencesKey("default_alert_end")
        val DEFAULT_ALERT_BEFORE_MINUTES = intPreferencesKey("default_alert_before_minutes")
        val ALL_DAY_ALERT_ENABLED = booleanPreferencesKey("all_day_alert_enabled")
        val ALL_DAY_ALERT_MINUTE_OF_DAY = intPreferencesKey("all_day_alert_minute_of_day")
        val ALARM_SNOOZE_MINUTES = intPreferencesKey("alarm_snooze_minutes")
        val WIDGET_TODAY_ONLY = booleanPreferencesKey("widget_today_only")
        val CALENDAR_IMPORT_ENABLED = booleanPreferencesKey("calendar_import_enabled")
        val SELECTED_CALENDAR_IDS_CSV = stringPreferencesKey("selected_calendar_ids_csv")
        val SERIES_HIGH_WATER_MAP = stringPreferencesKey("series_high_water_map")
        val SNOOZE_ALARM_SOUND_MAP = stringPreferencesKey("snooze_alarm_sound_map")
    }
}
