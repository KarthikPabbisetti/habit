package com.habit.app.data.alarm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.habit.app.HabitApplication
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.widget.WidgetRefreshManager
import java.time.LocalDate

class MidnightMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val container = (applicationContext as HabitApplication).container
            val today = LocalDate.now()
            container.taskRepository.materializeRecurringThrough(
                rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                today = today
            )
            container.alarmScheduler.syncAlarms(today = today)
            WidgetRefreshManager.refreshNow(applicationContext)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
