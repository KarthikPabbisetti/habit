package com.habit.app

import android.content.Context
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.ui.screens.editor.ScheduleMode
import com.habit.app.ui.screens.editor.TaskEditorLaunchRequest
import com.habit.app.ui.screens.editor.TaskEditorViewModel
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskEditorViewModelTest {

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
            produceFile = { tempFolder.newFile("editor_prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
        repository = TaskRepository(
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
    fun saveTaskCatchesIllegalArgumentExceptionAndExposesInlineError() = runBlocking {
        val day = LocalDate.of(2026, 12, 19)
        val nextDay = day.plusDays(1)
        // Existing recurring row on Day 2 in "collision-series"
        repository.saveTaskWithDetails(
            TaskEntity(
                title = "Day 2 Task",
                dateEpochDay = nextDay.toEpochDay(),
                startMinuteOfDay = 540,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "collision-series",
                createdAtMillis = 1L
            )
        )
        // Stopped ONCE row on Day 1 that still carries "collision-series"
        val singleId = repository.saveTaskWithDetails(
            TaskEntity(
                title = "Stopped Occurrence",
                dateEpochDay = day.toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 30,
                recurrenceRule = RecurrenceEngine.RULE_ONCE,
                recurrenceSeriesId = "collision-series",
                createdAtMillis = 2L
            )
        )

        val viewModelStore = ViewModelStore()
        try {
            val viewModel = ViewModelProvider(
                viewModelStore,
                TaskEditorViewModel.Factory(repository, prefsRepo)
            )[TaskEditorViewModel::class.java]

            viewModel.initialize(TaskEditorLaunchRequest.Edit(singleId))
            withTimeout(5_000L) {
                viewModel.uiState.first { it.isEditMode && it.editingTaskId == singleId }
            }
            viewModel.updateScheduleMode(ScheduleMode.TIMED)
            viewModel.updateRecurrenceRule(RecurrenceEngine.RULE_DAILY)
            viewModel.updateDate(nextDay)

            var savedCalled = false
            viewModel.saveTask(scope = RecurrenceEditScope.THIS_ONLY) { savedCalled = true }
            val finalState = withTimeout(5_000L) {
                viewModel.uiState.first { !it.isSaving && it.errorMessage != null }
            }
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(savedCalled)
            assertFalse(finalState.isSaving)
            assertNotNull(finalState.errorMessage)
            assertTrue(finalState.errorMessage!!.contains("Duplicate"))
        } finally {
            viewModelStore.clear()
        }
    }
}
