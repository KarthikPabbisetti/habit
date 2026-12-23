package com.habit.app.data.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.habit.app.HabitApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val app = context.applicationContext as HabitApplication
        val container = app.container

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_MARK_DONE -> {
                        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
                        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                        if (taskId > 0L) {
                            container.taskRepository.setTaskCompleted(taskId, true)
                        }
                        if (requestCode >= 0) {
                            NotificationManagerCompat.from(context).cancel(requestCode)
                        }
                        container.alarmScheduler.syncAlarms()
                    }

                    else -> {
                        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
                        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Habit Reminder"
                        val label = intent.getStringExtra(EXTRA_LABEL) ?: "Scheduled task"
                        val useAlarmSound = intent.getBooleanExtra(EXTRA_USE_ALARM_SOUND, false)
                        val isAllDay = intent.getBooleanExtra(EXTRA_IS_ALL_DAY, false)

                        if (requestCode >= 0) {
                            container.database.scheduledAlertLogDao().markFired(requestCode)
                        }

                        NotificationChannels.showTaskNotification(
                            context = context,
                            notificationId = if (requestCode >= 0) requestCode else title.hashCode(),
                            taskId = taskId,
                            title = title,
                            body = label,
                            useAlarmSound = useAlarmSound,
                            includeMarkDoneAction = !isAllDay && taskId > 0L
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_ALARM_TRIGGER = "com.habit.app.ACTION_ALARM_TRIGGER"
        const val ACTION_MARK_DONE = "com.habit.app.ACTION_MARK_DONE"

        const val EXTRA_REQUEST_CODE = "extra_request_code"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_USE_ALARM_SOUND = "extra_use_alarm_sound"
        const val EXTRA_IS_ALL_DAY = "extra_is_all_day"
    }
}
