package com.habit.app.data.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.habit.app.MainActivity
import com.habit.app.domain.AlertTriggerCalculator
import java.util.concurrent.atomic.AtomicBoolean

object NotificationChannels {
    const val CHANNEL_TASK_REMINDERS = "task_reminders"
    const val CHANNEL_TASK_ALARMS = "task_alarms"
    const val REMINDER_GROUP_KEY = "com.habit.app.REMINDERS"

    private val channelsCreated = AtomicBoolean(false)

    internal fun resetCreatedFlagForTesting() {
        channelsCreated.set(false)
    }

    fun ensureCreated(context: Context) {
        if (channelsCreated.get()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val reminderChannel = NotificationChannel(
            CHANNEL_TASK_REMINDERS,
            "Task Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Standard notifications for upcoming and All-Day tasks"
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
        }

        val alarmChannel = NotificationChannel(
            CHANNEL_TASK_ALARMS,
            "Task Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority reminder sound alerts for important tasks"
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
        }

        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(alarmChannel)
        channelsCreated.set(true)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            alarmManager?.canScheduleExactAlarms() ?: false
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun showTaskNotification(
        context: Context,
        notificationId: Int,
        taskId: Long,
        title: String,
        body: String,
        useAlarmSound: Boolean,
        includeMarkDoneAction: Boolean,
        snoozeMinutes: Int = 10,
        expectedDateEpochDay: Long? = null,
        expectedCreatedAtMillis: Long = 0L,
        expectedStartMinuteOfDay: Int? = null
    ) {
        ensureCreated(context)
        if (!hasNotificationPermission(context)) return

        val channelId = if (useAlarmSound) CHANNEL_TASK_ALARMS else CHANNEL_TASK_REMINDERS
        val safeSnoozeMinutes = snoozeMinutes.coerceIn(1, 120)
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setGroup(REMINDER_GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)

        if (includeMarkDoneAction && taskId > 0L) {
            val markDoneIntent = Intent(context, TaskAlarmReceiver::class.java).apply {
                action = TaskAlarmReceiver.ACTION_MARK_DONE
                putExtra(TaskAlarmReceiver.EXTRA_REQUEST_CODE, notificationId)
                putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, taskId)
                if (expectedDateEpochDay != null) {
                    putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_DATE_EPOCH_DAY, expectedDateEpochDay)
                }
                putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_CREATED_AT_MILLIS, expectedCreatedAtMillis)
                putExtra(
                    TaskAlarmReceiver.EXTRA_EXPECTED_START_MINUTE,
                    expectedStartMinuteOfDay ?: TaskAlarmReceiver.NO_EXPECTED_START_MINUTE
                )
            }
            val markDonePendingIntent = PendingIntent.getBroadcast(
                context,
                AlertTriggerCalculator.computeMarkDoneActionRequestCode(notificationId),
                markDoneIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.checkbox_on_background,
                "Mark Done",
                markDonePendingIntent
            )

            val snoozeIntent = Intent(context, TaskAlarmReceiver::class.java).apply {
                action = TaskAlarmReceiver.ACTION_SNOOZE
                putExtra(TaskAlarmReceiver.EXTRA_REQUEST_CODE, notificationId)
                putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, taskId)
                putExtra(TaskAlarmReceiver.EXTRA_USE_ALARM_SOUND, useAlarmSound)
                putExtra(TaskAlarmReceiver.EXTRA_SNOOZE_MINUTES, safeSnoozeMinutes)
                if (expectedDateEpochDay != null) {
                    putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_DATE_EPOCH_DAY, expectedDateEpochDay)
                }
                putExtra(TaskAlarmReceiver.EXTRA_EXPECTED_CREATED_AT_MILLIS, expectedCreatedAtMillis)
                putExtra(
                    TaskAlarmReceiver.EXTRA_EXPECTED_START_MINUTE,
                    expectedStartMinuteOfDay ?: TaskAlarmReceiver.NO_EXPECTED_START_MINUTE
                )
            }
            val snoozePendingIntent = PendingIntent.getBroadcast(
                context,
                AlertTriggerCalculator.computeSnoozeActionRequestCode(notificationId),
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_recent_history,
                "Snooze (+${safeSnoozeMinutes}m)",
                snoozePendingIntent
            )
        }

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Ignored safely if user revoked POST_NOTIFICATIONS at runtime.
        }
    }
}
