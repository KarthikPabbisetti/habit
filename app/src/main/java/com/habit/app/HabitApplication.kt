package com.habit.app

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import com.habit.app.data.alarm.NotificationChannels
import com.habit.app.data.alarm.TaskAlarmScheduler
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.widget.WidgetRefreshManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }

    val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    val deviceCalendarRepository: DeviceCalendarRepository by lazy {
        DeviceCalendarRepository(appContext)
    }

    val alarmScheduler: TaskAlarmScheduler by lazy {
        TaskAlarmScheduler(
            context = appContext,
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            userPreferencesRepository = userPreferencesRepository
        )
    }

    val taskRepository: TaskRepository by lazy {
        TaskRepository(
            taskDao = database.taskDao(),
            alertLogDao = database.scheduledAlertLogDao(),
            onScheduleChanged = { requestAlarmSync() },
            onCancelAlarmRequestCodes = { requestCodes ->
                alarmScheduler.cancelAlarms(requestCodes)
            },
            database = database,
            userPreferencesRepository = userPreferencesRepository
        )
    }

    fun requestAlarmSync() {
        WidgetRefreshManager.requestCoalescedRefresh(appContext)
        appScope.launch {
            val today = LocalDate.now()
            taskRepository.materializeRecurringThrough(
                rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                today = today
            )
            alarmScheduler.syncAlarms(today = today)
        }
    }
}

class HabitApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        container = AppContainer(this)
        TaskAlarmScheduler.scheduleMidnightMaintenance(this)
        container.requestAlarmSync()
    }
}
