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
import kotlinx.coroutines.flow.map
import java.io.IOException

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
            widgetTodayOnly = prefs[Keys.WIDGET_TODAY_ONLY] ?: true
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
    }
}
