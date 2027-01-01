package com.habit.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultsMatchSpecValues() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("prefs_defaults.preferences_pb") }
        )
        val repo = UserPreferencesRepository(dataStore)
        val prefs = repo.preferencesFlow.first()

        assertFalse(prefs.onboardingCompleted)
        assertEquals(480, prefs.wakeUpMinuteOfDay)
        assertEquals(1320, prefs.sleepMinuteOfDay)
        assertEquals("#F29F97", prefs.accentColorHex)
        assertEquals(UserPreferences.THEME_MODE_SYSTEM, prefs.themeMode)
        assertEquals("1,15,30,45,60,90", prefs.durationPresetsCsv)
        assertEquals(listOf(1, 15, 30, 45, 60, 90), prefs.durationPresets)
        assertTrue(prefs.defaultAlertsEnabled)
        assertTrue(prefs.defaultAlertStart)
        assertFalse(prefs.defaultAlertEnd)
        assertNull(prefs.defaultAlertBeforeMinutes)
        assertTrue(prefs.allDayAlertEnabled)
        assertEquals(540, prefs.allDayAlertMinuteOfDay)
        assertEquals(10, prefs.alarmSnoozeMinutes)
    }

    @Test
    fun updatesPersistAndNormalizeValues() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("prefs_updates.preferences_pb") }
        )
        val repo = UserPreferencesRepository(dataStore)

        repo.setOnboardingCompleted(true)
        repo.setWakeUpMinuteOfDay(420)
        repo.setSleepMinuteOfDay(1380)
        repo.setAccentColorHex("#1A8B64")
        repo.setThemeMode("dark")
        repo.setDefaultAlertBeforeMinutes(15)
        repo.setAllDayAlertMinuteOfDay(600)
        repo.setAlarmSnoozeMinutes(15)

        var updated = repo.preferencesFlow.first()
        assertTrue(updated.onboardingCompleted)
        assertEquals(420, updated.wakeUpMinuteOfDay)
        assertEquals(1380, updated.sleepMinuteOfDay)
        assertEquals("#1A8B64", updated.accentColorHex)
        assertEquals("DARK", updated.themeMode)
        assertEquals(15, updated.defaultAlertBeforeMinutes)
        assertEquals(600, updated.allDayAlertMinuteOfDay)
        assertEquals(15, updated.alarmSnoozeMinutes)

        repo.setDefaultAlertBeforeMinutes(null)
        updated = repo.preferencesFlow.first()
        assertNull(updated.defaultAlertBeforeMinutes)
    }

    @Test
    fun completeOnboardingAtomicallySavesWakeSleepAndFlag() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("prefs_onboarding.preferences_pb") }
        )
        val repo = UserPreferencesRepository(dataStore)

        repo.completeOnboarding(wakeUpMinuteOfDay = 450, sleepMinuteOfDay = 60)

        val prefs = repo.preferencesFlow.first()
        assertTrue(prefs.onboardingCompleted)
        assertEquals(450, prefs.wakeUpMinuteOfDay)
        assertEquals(60, prefs.sleepMinuteOfDay)
    }

    @Test
    fun seriesHighWaterAndSnoozeAlarmSoundMapsRoundTripAndCleanUp() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("prefs_meta.preferences_pb") }
        )
        val repo = UserPreferencesRepository(dataStore)

        repo.recordSeriesHighWaterEpochDay("series:with,special/chars", 20_500L)
        repo.recordSeriesHighWaterEpochDay("series:with,special/chars", 20_490L) // must not regress
        repo.recordSeriesHighWaterEpochDay("series-b", 20_510L)

        assertEquals(20_500L, repo.getSeriesHighWaterEpochDay("series:with,special/chars"))
        assertEquals(20_510L, repo.getSeriesHighWaterEpochDay("series-b"))

        repo.removeSeriesHighWaterEpochDay("series-b")
        assertNull(repo.getSeriesHighWaterEpochDay("series-b"))
        assertEquals(20_500L, repo.getSeriesHighWaterEpochDay("series:with,special/chars"))

        repo.clearSeriesHighWaterEpochDays()
        assertTrue(repo.getSeriesHighWaterEpochDays().isEmpty())

        repo.setSnoozeUseAlarmSound(1_100_000_001, true)
        repo.setSnoozeUseAlarmSound(1_100_000_002, false)
        assertEquals(
            mapOf(1_100_000_001 to true, 1_100_000_002 to false),
            repo.getSnoozeAlarmSoundMap()
        )

        repo.retainSnoozeAlarmSoundCodes(setOf(1_100_000_002))
        assertEquals(mapOf(1_100_000_002 to false), repo.getSnoozeAlarmSoundMap())

        repo.clearSnoozeAlarmSoundMap()
        assertTrue(repo.getSnoozeAlarmSoundMap().isEmpty())
    }

    @Test
    fun recordSeriesHighWaterEpochDaysBatchesMonotonicUpdatesWithoutRegressing() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("prefs_batch_hw.preferences_pb") }
        )
        val repo = UserPreferencesRepository(dataStore)

        repo.recordSeriesHighWaterEpochDays(
            mapOf(
                "series-a" to 20_500L,
                "series-b" to 20_510L,
                "   " to 99_999L
            )
        )
        assertEquals(
            mapOf("series-a" to 20_500L, "series-b" to 20_510L),
            repo.getSeriesHighWaterEpochDays()
        )

        // Attempt to regress series-a, keep series-b unchanged, and advance series-c
        repo.recordSeriesHighWaterEpochDays(
            mapOf(
                "series-a" to 20_400L,
                "series-b" to 20_510L,
                "series-c" to 20_525L
            )
        )
        assertEquals(
            mapOf(
                "series-a" to 20_500L,
                "series-b" to 20_510L,
                "series-c" to 20_525L
            ),
            repo.getSeriesHighWaterEpochDays()
        )
    }
}
