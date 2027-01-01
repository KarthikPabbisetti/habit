package com.habit.app.data.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.habit.app.HabitApplication
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.widget.WidgetRefreshManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

class BootRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) {
            return
        }

        val pendingResult = goAsync()
        val app = context.applicationContext as HabitApplication
        val container = app.container
        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            Log.e(TAG, "Uncaught exception during boot reschedule", throwable)
        }

        CoroutineScope(Dispatchers.IO + exceptionHandler).launch {
            try {
                NotificationChannels.ensureCreated(context)
                val today = LocalDate.now()
                try {
                    container.taskRepository.materializeRecurringThrough(
                        rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                        today = today
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Recurring task materialization failed during boot reschedule", e)
                }
                container.alarmScheduler.syncAlarms(
                    today = today,
                    forceReschedule = true
                )
                TaskAlarmScheduler.scheduleMidnightMaintenance(context)
                WidgetRefreshManager.refreshNow(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Boot reschedule failed", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BootRescheduleReceiver"
        val SUPPORTED_ACTIONS: Set<String> = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
