package com.habit.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.ui.screens.inbox.InboxViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InboxAndScheduleAlertsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase
    private lateinit var prefsScope: TestScope
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repository: TaskRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = prefsScope.backgroundScope,
            produceFile = { tempFolder.newFile("inbox_prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
        repository = TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            database = database,
            userPreferencesRepository = prefsRepo
        )
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun quickAddAppliesCustomAccentColorHex() = runBlocking {
        val viewModelStore = ViewModelStore()
        try {
            val viewModel = ViewModelProvider(
                viewModelStore,
                InboxViewModel.Factory(repository)
            )[InboxViewModel::class.java]

            viewModel.updateQuickAddText("Buy notebooks")
            viewModel.submitQuickAdd(colorHex = "#2e5278")

            val inboxTasks = withTimeout(5_000L) {
                repository.observeInboxTasks().first { it.isNotEmpty() }
            }
            val saved = inboxTasks.single().task
            assertEquals("Buy notebooks", saved.title)
            assertEquals("#2E5278", saved.colorHex)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun schedulingInboxTimedTaskAttachesDefaultAlertsWhenEnabled() = runBlocking {
        prefsRepo.setDefaultAlertsEnabled(true)
        prefsRepo.setDefaultAlertStart(true)
        prefsRepo.setDefaultAlertEnd(true)
        prefsRepo.setDefaultAlertBeforeMinutes(15)

        val todayEpochDay = LocalDate.of(2026, 12, 19).toEpochDay()
        val taskId = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Draft Essay",
                dateEpochDay = null,
                startMinuteOfDay = null,
                durationMinutes = 45,
                createdAtMillis = 100L
            )
        )

        assertTrue(
            repository.scheduleTask(
                taskId = taskId,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = 600
            )
        )
        val scheduled = repository.getTaskWithDetails(taskId)!!
        assertEquals(todayEpochDay, scheduled.task.dateEpochDay)
        assertEquals(600, scheduled.task.startMinuteOfDay)
        assertEquals(
            listOf(
                AlertFormatting.TRIGGER_AT_START to 0,
                AlertFormatting.TRIGGER_BEFORE_START to 15,
                AlertFormatting.TRIGGER_AT_END to 0
            ),
            scheduled.alerts.map { it.triggerType to it.offsetMinutes }
        )

        // All-Day schedule must NOT attach per-task alerts
        val allDayTaskId = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Pay Bills",
                dateEpochDay = null,
                startMinuteOfDay = null,
                durationMinutes = 15,
                createdAtMillis = 101L
            )
        )
        assertTrue(
            repository.scheduleTask(
                taskId = allDayTaskId,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = null
            )
        )
        assertTrue(repository.getTaskWithDetails(allDayTaskId)!!.alerts.isEmpty())

        // Disabled Default Alerts must NOT attach alerts on timed schedule
        prefsRepo.setDefaultAlertsEnabled(false)
        val noAlertTaskId = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Quick Errand",
                dateEpochDay = null,
                startMinuteOfDay = null,
                durationMinutes = 15,
                createdAtMillis = 102L
            )
        )
        assertTrue(
            repository.scheduleTask(
                taskId = noAlertTaskId,
                dateEpochDay = todayEpochDay,
                startMinuteOfDay = 720
            )
        )
        assertTrue(repository.getTaskWithDetails(noAlertTaskId)!!.alerts.isEmpty())
    }
}
