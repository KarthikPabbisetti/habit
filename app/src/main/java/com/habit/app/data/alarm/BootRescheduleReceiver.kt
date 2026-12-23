package com.habit.app.data.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.habit.app.HabitApplication
import com.habit.app.domain.RecurrenceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

class BootRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }

        val pendingResult = goAsync()
        val app = context.applicationContext as HabitApplication
        val container = app.container

        CoroutineScope(Dispatchers.IO).launch {
            try {
                NotificationChannels.ensureCreated(context)
                val today = LocalDate.now()
                container.taskRepository.materializeRecurringThrough(
                    rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                    today = today
                )
                container.alarmScheduler.syncAlarms(today = today)
                TaskAlarmScheduler.scheduleMidnightMaintenance(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
