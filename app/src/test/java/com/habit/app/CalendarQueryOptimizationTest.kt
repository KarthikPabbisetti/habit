package com.habit.app

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.CalendarEventMapper
import com.habit.app.ui.screens.timeline.TimelineViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarQueryOptimizationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application
    private lateinit var database: AppDatabase
    private lateinit var prefsScope: TestScope
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var taskRepo: TaskRepository
    private lateinit var provider: CountingCalendarProvider

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

        provider = CountingCalendarProvider()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)

        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = prefsScope.backgroundScope,
            produceFile = { tempFolder.newFile("cal_opt_prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
        taskRepo = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            userPreferencesRepository = prefsRepo
        )
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun getEventsForDateRangeSkipsCalendarsQueryWhenCursorMetadataIsPopulated() = runBlocking {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2027, 1, 5)
        val begin = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val end = day.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()

        provider.instanceRows = listOf(
            InstanceRow(
                eventId = 1L,
                instanceId = 10L,
                calendarId = 1L,
                calendarDisplayName = "Work",
                title = "Architecture Review",
                displayColor = 0xFF1A8B64.toInt(),
                beginMillis = begin,
                endMillis = end,
                allDay = 0
            )
        )

        val repo = DeviceCalendarRepository(app)
        val events = repo.getEventsForDateRange(
            startDate = day,
            endDate = day.plusDays(6),
            selectedCalendarIds = setOf(1L),
            zoneId = zone
        )

        assertEquals(0, provider.calendarsQueryCount.get())
        assertEquals(1, provider.instancesQueryCount.get())
        assertEquals(1, events[day]?.size)
        val mapped = events[day]!!.single()
        assertEquals("Work", mapped.calendarName)
        assertEquals("#1A8B64", mapped.colorHex)
        assertEquals("Architecture Review", mapped.title)
    }

    @Test
    fun getEventsForDateRangeFetchesCalendarsLazilyOnlyWhenMetadataIsMissing() = runBlocking {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2027, 1, 5)
        val begin = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val end = day.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()

        provider.calendarRows = listOf(
            CalendarRow(
                id = 1L,
                displayName = "Fallback Work",
                accountName = "user@example.com",
                accountType = "com.google",
                color = 0xFF2E5278.toInt(),
                visible = 1
            )
        )
        provider.instanceRows = listOf(
            InstanceRow(
                eventId = 1L,
                instanceId = 10L,
                calendarId = 1L,
                calendarDisplayName = "",
                title = "Missing Name Event",
                displayColor = 0xFF1A8B64.toInt(),
                beginMillis = begin,
                endMillis = end,
                allDay = 0
            ),
            InstanceRow(
                eventId = 2L,
                instanceId = 11L,
                calendarId = 1L,
                calendarDisplayName = "Direct Name",
                title = "Zero Color Event",
                displayColor = 0,
                beginMillis = begin + 3_600_000L,
                endMillis = end + 3_600_000L,
                allDay = 0
            ),
            InstanceRow(
                eventId = 3L,
                instanceId = 12L,
                calendarId = 99L,
                calendarDisplayName = null,
                title = "Unknown Calendar Event",
                displayColor = null,
                beginMillis = begin + 7_200_000L,
                endMillis = end + 7_200_000L,
                allDay = 0
            )
        )

        val repo = DeviceCalendarRepository(app)
        val events = repo.getEventsForDateRange(
            startDate = day,
            endDate = day,
            selectedCalendarIds = setOf(1L, 99L),
            zoneId = zone
        )

        assertEquals(1, provider.calendarsQueryCount.get())
        assertEquals(1, provider.instancesQueryCount.get())
        val dayEvents = events[day].orEmpty()
        assertEquals(3, dayEvents.size)

        val e1 = dayEvents.first { it.eventId == 1L }
        assertEquals("Fallback Work", e1.calendarName)
        assertEquals("#1A8B64", e1.colorHex)

        val e2 = dayEvents.first { it.eventId == 2L }
        assertEquals("Direct Name", e2.calendarName)
        assertEquals("#2E5278", e2.colorHex)

        val e3 = dayEvents.first { it.eventId == 3L }
        assertEquals("Calendar", e3.calendarName)
        assertEquals(CalendarEventMapper.DEFAULT_CALENDAR_COLOR_HEX, e3.colorHex)
    }

    @Test
    fun sameWeekDayTapsTriggerZeroAdditionalQueriesWhileRefreshAndWeekChangeFetch() = runBlocking {
        prefsRepo.setCalendarImportEnabled(true)
        prefsRepo.setSelectedCalendarIds(setOf(1L))

        val today = LocalDate.now()
        val weekStart = TimelineViewModel.startOfWeekSunday(today)
        val zone = ZoneId.systemDefault()

        provider.instanceRows = (0..6).map { offset ->
            val date = weekStart.plusDays(offset.toLong())
            val begin = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            val end = date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
            InstanceRow(
                eventId = 100L + offset,
                instanceId = 1000L + offset,
                calendarId = 1L,
                calendarDisplayName = "Work",
                title = "Standup Day $offset",
                displayColor = 0xFF1A8B64.toInt(),
                beginMillis = begin,
                endMillis = end,
                allDay = 0
            )
        }

        val calendarRepo = DeviceCalendarRepository(app)
        val viewModelStore = ViewModelStore()
        try {
            val viewModel = ViewModelProvider(
                viewModelStore,
                TimelineViewModel.Factory(
                    taskRepository = taskRepo,
                    userPreferencesRepository = prefsRepo,
                    deviceCalendarRepository = calendarRepo
                )
            )[TimelineViewModel::class.java]

            val collectJob = launch {
                viewModel.uiState.collect { }
            }
            try {
                // Wait for initial calendar load to populate
                withTimeout(5_000L) {
                    viewModel.uiState.first { it.calendarEventsForSelectedDate.isNotEmpty() }
                }

                assertEquals(1, provider.instancesQueryCount.get())
                assertEquals(0, provider.calendarsQueryCount.get())

                // Tap all 7 days of the same week
                for (offset in 0..6) {
                    val targetDay = weekStart.plusDays(offset.toLong())
                    viewModel.selectDate(targetDay)
                    withTimeout(5_000L) {
                        viewModel.uiState.first {
                            it.selectedDate == targetDay &&
                                it.calendarEventsForSelectedDate.any { ev -> ev.title == "Standup Day $offset" }
                        }
                    }
                }
                delay(150L)

                // Zero additional queries across all 7 same-week taps (total stays 1, not 14)
                assertEquals(1, provider.instancesQueryCount.get())
                assertEquals(0, provider.calendarsQueryCount.get())

                // Manual refresh MUST still trigger a fresh query
                viewModel.refreshCalendarEvents()
                withTimeout(5_000L) {
                    while (provider.instancesQueryCount.get() < 2) {
                        delay(20L)
                    }
                }
                assertEquals(2, provider.instancesQueryCount.get())
                assertEquals(0, provider.calendarsQueryCount.get())

                // Navigating to next week MUST trigger a fresh query
                val nextWeekDay = weekStart.plusDays(7)
                viewModel.selectDate(nextWeekDay)
                withTimeout(5_000L) {
                    while (provider.instancesQueryCount.get() < 3) {
                        delay(20L)
                    }
                }
                assertTrue(provider.instancesQueryCount.get() >= 3)
                assertEquals(0, provider.calendarsQueryCount.get())
            } finally {
                collectJob.cancel()
            }
        } finally {
            viewModelStore.clear()
        }
    }

    private data class CalendarRow(
        val id: Long,
        val displayName: String?,
        val accountName: String?,
        val accountType: String?,
        val color: Int?,
        val visible: Int
    )

    private data class InstanceRow(
        val eventId: Long,
        val instanceId: Long,
        val calendarId: Long,
        val calendarDisplayName: String?,
        val title: String?,
        val displayColor: Int?,
        val beginMillis: Long,
        val endMillis: Long,
        val allDay: Int,
        val location: String = "",
        val description: String = "",
        val status: Int = CalendarContract.Events.STATUS_CONFIRMED,
        val selfAttendeeStatus: Int = CalendarContract.Attendees.ATTENDEE_STATUS_NONE
    )

    private class CountingCalendarProvider : ContentProvider() {
        val calendarsQueryCount = AtomicInteger(0)
        val instancesQueryCount = AtomicInteger(0)
        @Volatile var calendarRows: List<CalendarRow> = emptyList()
        @Volatile var instanceRows: List<InstanceRow> = emptyList()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val uriStr = uri.toString()
            return when {
                uriStr.startsWith(CalendarContract.Calendars.CONTENT_URI.toString()) -> {
                    calendarsQueryCount.incrementAndGet()
                    MatrixCursor(
                        arrayOf(
                            CalendarContract.Calendars._ID,
                            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                            CalendarContract.Calendars.ACCOUNT_NAME,
                            CalendarContract.Calendars.ACCOUNT_TYPE,
                            CalendarContract.Calendars.CALENDAR_COLOR,
                            CalendarContract.Calendars.VISIBLE
                        )
                    ).apply {
                        for (row in calendarRows) {
                            addRow(
                                arrayOf(
                                    row.id,
                                    row.displayName,
                                    row.accountName,
                                    row.accountType,
                                    row.color,
                                    row.visible
                                )
                            )
                        }
                    }
                }

                uriStr.startsWith(CalendarContract.Instances.CONTENT_URI.toString()) -> {
                    instancesQueryCount.incrementAndGet()
                    MatrixCursor(
                        arrayOf(
                            CalendarContract.Instances.EVENT_ID,
                            CalendarContract.Instances._ID,
                            CalendarContract.Instances.CALENDAR_ID,
                            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
                            CalendarContract.Instances.TITLE,
                            CalendarContract.Instances.DISPLAY_COLOR,
                            CalendarContract.Instances.BEGIN,
                            CalendarContract.Instances.END,
                            CalendarContract.Instances.ALL_DAY,
                            CalendarContract.Instances.EVENT_LOCATION,
                            CalendarContract.Instances.DESCRIPTION,
                            CalendarContract.Instances.STATUS,
                            CalendarContract.Instances.SELF_ATTENDEE_STATUS
                        )
                    ).apply {
                        for (row in instanceRows) {
                            addRow(
                                arrayOf(
                                    row.eventId,
                                    row.instanceId,
                                    row.calendarId,
                                    row.calendarDisplayName,
                                    row.title,
                                    row.displayColor,
                                    row.beginMillis,
                                    row.endMillis,
                                    row.allDay,
                                    row.location,
                                    row.description,
                                    row.status,
                                    row.selfAttendeeStatus
                                )
                            )
                        }
                    }
                }

                else -> MatrixCursor(emptyArray())
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
