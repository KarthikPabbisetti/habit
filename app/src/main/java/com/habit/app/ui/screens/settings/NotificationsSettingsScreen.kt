package com.habit.app.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.habit.app.data.alarm.NotificationChannels
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.AlertTriggerCalculator
import com.habit.app.domain.ReminderHealthAdvisor
import com.habit.app.domain.ReminderHealthStatus
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.TimeWheelPicker
import com.habit.app.ui.theme.HabitTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TriggerTimeFormatter = DateTimeFormatter.ofPattern("hh:mm a", Locale.US)

fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

fun openAppDetailsSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        openAppNotificationSettings(context)
    }
}

fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings(context)
        }
    } else {
        openAppDetailsSettings(context)
    }
}

@Composable
fun ExactAlarmPermissionBanner(
    onEnableClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = HabitTheme.colors
    Surface(
        color = Color(0xFFE5AE0D).copy(alpha = 0.16f),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = Color(0xFFC28E00),
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Exact alarms are off",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                Text(
                    text = "Reminders may arrive slightly late until enabled.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
            }
            TextButton(onClick = onEnableClick) {
                Text(
                    text = "Enable",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accent
                )
            }
        }
    }
}

@Composable
fun NotificationsSettingsScreen(
    preferences: UserPreferences,
    pendingAlertLogsCount: Int,
    onUpdateDefaultAlertsEnabled: (Boolean) -> Unit,
    onUpdateDefaultAlertStart: (Boolean) -> Unit,
    onUpdateDefaultAlertEnd: (Boolean) -> Unit,
    onUpdateDefaultAlertBefore15: (Boolean) -> Unit,
    onUpdateAllDayAlertEnabled: (Boolean) -> Unit,
    onUpdateAllDayAlertMinute: (Int) -> Unit,
    onUpdateAlarmSnoozeMinutes: (Int) -> Unit,
    onOpenScheduledInspector: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = HabitTheme.colors

    var notificationsAllowed by remember {
        mutableStateOf(NotificationChannels.hasNotificationPermission(context))
    }
    var exactAlarmsAllowed by remember {
        mutableStateOf(NotificationChannels.canScheduleExactAlarms(context))
    }
    var batteryUnrestricted by remember {
        mutableStateOf(NotificationChannels.isIgnoringBatteryOptimizations(context))
    }
    var showAllDayTimePicker by remember { mutableStateOf(false) }

    val oemGuidance = remember {
        ReminderHealthAdvisor.guidanceFor(
            ReminderHealthAdvisor.detectOemProfile(Build.MANUFACTURER)
        )
    }
    val healthStatus = ReminderHealthStatus(
        notificationsGranted = notificationsAllowed,
        exactAlarmsAllowed = exactAlarmsAllowed,
        batteryUnrestricted = batteryUnrestricted
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsAllowed = NotificationChannels.hasNotificationPermission(context)
                exactAlarmsAllowed = NotificationChannels.canScheduleExactAlarms(context)
                batteryUnrestricted = NotificationChannels.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = "Notifications & Alerts",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Honest Reminder Health Summary Card
            ReminderHealthCard(
                status = healthStatus,
                oemTitle = oemGuidance.title,
                oemSteps = oemGuidance.steps,
                onNotificationsClick = { openAppNotificationSettings(context) },
                onExactAlarmsClick = { openExactAlarmSettings(context) },
                onBatteryClick = { openAppDetailsSettings(context) }
            )

            // Default Alerts Section (Free)
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Default Alerts (New Tasks)",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    ToggleSettingRow(
                        title = "Enable Default Alerts",
                        subtitle = "Automatically add alerts to new tasks",
                        checked = preferences.defaultAlertsEnabled,
                        accentColor = colors.accent,
                        onCheckedChange = onUpdateDefaultAlertsEnabled
                    )
                    ToggleSettingRow(
                        title = "At start of task",
                        subtitle = "Notify right when a timed task begins",
                        checked = preferences.defaultAlertStart,
                        enabled = preferences.defaultAlertsEnabled,
                        accentColor = colors.accent,
                        onCheckedChange = onUpdateDefaultAlertStart
                    )
                    ToggleSettingRow(
                        title = "At end of task",
                        subtitle = "Notify when a timed block finishes",
                        checked = preferences.defaultAlertEnd,
                        enabled = preferences.defaultAlertsEnabled,
                        accentColor = colors.accent,
                        onCheckedChange = onUpdateDefaultAlertEnd
                    )
                    ToggleSettingRow(
                        title = "15m before start",
                        subtitle = "Gentle heads-up 15 minutes ahead",
                        checked = preferences.defaultAlertBeforeMinutes == 15,
                        enabled = preferences.defaultAlertsEnabled,
                        accentColor = colors.accent,
                        onCheckedChange = onUpdateDefaultAlertBefore15
                    )
                }
            }

            // All-Day Alert Section (Free)
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "All-Day Alert",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    ToggleSettingRow(
                        title = "Daily All-Day summary",
                        subtitle = "Only rings on days with open All-Day tasks",
                        checked = preferences.allDayAlertEnabled,
                        accentColor = colors.accent,
                        onCheckedChange = onUpdateAllDayAlertEnabled
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.subtlePill)
                            .clickable(enabled = preferences.allDayAlertEnabled) {
                                showAllDayTimePicker = true
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Alert Time",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                        Text(
                            text = TimeFormatting.formatMinuteOfDay(preferences.allDayAlertMinuteOfDay),
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = if (preferences.allDayAlertEnabled) colors.textPrimary else colors.textSecondary
                        )
                    }
                }
            }

            // Snooze Duration Selector
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val snoozeChoices = listOf(5, 10, 15, 30)
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Snooze Duration",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Used by the Snooze action button on task reminders.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        snoozeChoices.forEach { minutes ->
                            val selected = preferences.alarmSnoozeMinutes == minutes
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) colors.accent else colors.subtlePill)
                                    .clickable { onUpdateAlarmSnoozeMinutes(minutes) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${minutes}m",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (selected) colors.onAccent else colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }

            // Scheduled Notifications Inspector link (secondary drill-down)
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenScheduledInspector)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Scheduled Notifications",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "$pendingAlertLogsCount upcoming alarm(s) queued",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.textSecondary
                    )
                }
            }
        }
    }

    if (showAllDayTimePicker) {
        AllDayTimePickerSheet(
            initialMinute = preferences.allDayAlertMinuteOfDay,
            onSave = { minute ->
                onUpdateAllDayAlertMinute(minute)
                showAllDayTimePicker = false
            },
            onDismiss = { showAllDayTimePicker = false }
        )
    }
}

@Composable
fun ScheduledNotificationsScreen(
    pendingLogs: List<ScheduledAlertLogEntity>,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val colors = HabitTheme.colors
    val today = remember { LocalDate.now() }
    val tomorrow = remember(today) { today.plusDays(1) }
    val zoneId = remember { ZoneId.systemDefault() }

    val grouped = remember(pendingLogs, today, zoneId) {
        val todayList = mutableListOf<ScheduledAlertLogEntity>()
        val tomorrowList = mutableListOf<ScheduledAlertLogEntity>()
        val laterList = mutableListOf<ScheduledAlertLogEntity>()
        pendingLogs.forEach { log ->
            val logDate = Instant.ofEpochMilli(log.triggerAtMillis).atZone(zoneId).toLocalDate()
            when {
                logDate.isEqual(today) -> todayList.add(log)
                logDate.isEqual(tomorrow) -> tomorrowList.add(log)
                else -> laterList.add(log)
            }
        }
        buildList {
            if (todayList.isNotEmpty()) add("Today" to todayList)
            if (tomorrowList.isNotEmpty()) add("Tomorrow" to tomorrowList)
            if (laterList.isNotEmpty()) add("Later" to laterList)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = "Scheduled Notifications",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh scheduled alarms",
                    tint = colors.textPrimary
                )
            }
        }

        if (grouped.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = colors.surfaceCard,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "No upcoming alerts",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Add alerts to tasks within the next 48 hours and they will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                grouped.forEach { (sectionTitle, sectionLogs) ->
                    item(key = "header_$sectionTitle") {
                        Text(
                            text = sectionTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(
                        items = sectionLogs,
                        key = { "log_${it.requestCode}" }
                    ) { log ->
                        val triggerTimeText = remember(log.triggerAtMillis, zoneId) {
                            Instant.ofEpochMilli(log.triggerAtMillis)
                                .atZone(zoneId)
                                .toLocalTime()
                                .format(TriggerTimeFormatter)
                        }
                        Surface(
                            color = colors.surfaceCard,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    color = colors.accent.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = triggerTimeText,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = colors.accent,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = log.taskTitle,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = log.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textSecondary
                                    )
                                }
                                Text(
                                    text = "#${log.requestCode}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Sticky bottom test notification button
        Surface(color = colors.canvas, modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    if (NotificationChannels.hasNotificationPermission(context)) {
                        NotificationChannels.showTaskNotification(
                            context = context,
                            notificationId = AlertTriggerCalculator.TEST_NOTIFICATION_ID,
                            taskId = 0L,
                            title = "Habit Test Notification",
                            body = "Offline reminders are working properly on this device.",
                            useAlarmSound = false,
                            includeMarkDoneAction = false
                        )
                    } else {
                        openAppNotificationSettings(context)
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .heightIn(min = 52.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Send Test Notification",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun ReminderHealthCard(
    status: ReminderHealthStatus,
    oemTitle: String,
    oemSteps: List<String>,
    onNotificationsClick: () -> Unit,
    onExactAlarmsClick: () -> Unit,
    onBatteryClick: () -> Unit
) {
    val colors = HabitTheme.colors
    val okColor = Color(0xFF1A8B64)
    val warnColor = if (colors.isDark) Color(0xFFF59E0B) else Color(0xFFC28E00)
    val tone = if (status.allHealthy) okColor else warnColor

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(tone.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (status.allHealthy) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.HealthAndSafety
                            },
                            contentDescription = null,
                            tint = tone,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Reminder Health",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = status.summaryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = tone
                        )
                    }
                }
            }

            PermissionStatusRow(
                icon = Icons.Rounded.NotificationsActive,
                label = "Notifications (POST_NOTIFICATIONS)",
                status = if (status.notificationsGranted) "Granted" else "Off",
                isGranted = status.notificationsGranted,
                onClick = onNotificationsClick
            )
            PermissionStatusRow(
                icon = Icons.Rounded.Alarm,
                label = "Exact Alarms",
                status = if (status.exactAlarmsAllowed) "Allowed" else "Inexact fallback",
                isGranted = status.exactAlarmsAllowed,
                onClick = onExactAlarmsClick
            )
            PermissionStatusRow(
                icon = Icons.Rounded.BatteryChargingFull,
                label = "Battery Optimization",
                status = if (status.batteryUnrestricted) "Unrestricted" else "Restricted",
                isGranted = status.batteryUnrestricted,
                onClick = onBatteryClick
            )

            Text(
                text = "Reminders are reconciled over a rolling 48-hour window and follow your device mute and Do Not Disturb settings.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary
            )

            HorizontalDivider(color = colors.divider.copy(alpha = 0.7f))

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = oemTitle,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
                oemSteps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            OutlinedButton(
                onClick = onBatteryClick,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Open App Info",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accent
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    status: String,
    isGranted: Boolean,
    onClick: () -> Unit
) {
    val colors = HabitTheme.colors
    val badgeColor = if (isGranted) Color(0xFF1A8B64) else Color(0xFFC28E00)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.subtlePill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = badgeColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelLarge,
                color = badgeColor
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accentColor: Color,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = HabitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textSecondary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = accentColor,
                checkedThumbColor = Color.White
            )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllDayTimePickerSheet(
    initialMinute: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors
    val slots = remember { TimeFormatting.buildQuarterHourSlots() }
    var selectedMinute by remember(initialMinute) {
        mutableIntStateOf(TimeFormatting.snapToNearest15Minutes(initialMinute))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceCard,
        contentColor = colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "All-Day Alert Time",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
            Surface(
                color = colors.canvas,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TimeWheelPicker(
                    minutes = slots,
                    selectedMinute = selectedMinute,
                    onMinuteSelected = { selectedMinute = it },
                    pillColor = colors.accent,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            Button(
                onClick = { onSave(selectedMinute) },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text(
                    text = "Save Alert Time",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
