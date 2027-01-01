package com.habit.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.habit.app.data.alarm.NotificationChannels
import com.habit.app.data.backup.HabitBackupData
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.db.ScheduledAlertLogEntity
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.TimeWheelPicker
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground

private enum class AnchorPickerType {
    WAKE_UP,
    SLEEP
}

private enum class SettingsSubRoute {
    ROOT,
    NOTIFICATIONS,
    SCHEDULED_INSPECTOR,
    CUSTOMISATION,
    ADVANCED,
    CALENDAR,
    PRIVACY
}

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    pendingAlertLogs: List<ScheduledAlertLogEntity> = emptyList(),
    appVersionName: String = "1.0.0",
    deviceCalendarRepository: DeviceCalendarRepository? = null,
    onUpdateWakeUpTime: (Int) -> Unit = {},
    onUpdateSleepTime: (Int) -> Unit = {},
    onUpdateThemeMode: (String) -> Unit = {},
    onUpdateAccentColor: (String) -> Unit = {},
    onUpdateDefaultAlertsEnabled: (Boolean) -> Unit = {},
    onUpdateDefaultAlertStart: (Boolean) -> Unit = {},
    onUpdateDefaultAlertEnd: (Boolean) -> Unit = {},
    onUpdateDefaultAlertBefore15: (Boolean) -> Unit = {},
    onUpdateAllDayAlertEnabled: (Boolean) -> Unit = {},
    onUpdateAllDayAlertMinute: (Int) -> Unit = {},
    onUpdateAlarmSnoozeMinutes: (Int) -> Unit = {},
    onUpdateWidgetTodayOnly: (Boolean) -> Unit = {},
    onUpdateCalendarImportEnabled: (Boolean) -> Unit = {},
    onUpdateSelectedCalendarIds: (Set<Long>) -> Unit = {},
    onRefreshCalendarEvents: () -> Unit = {},
    onResetDurationPresets: () -> Unit = {},
    onExportBackupJson: suspend () -> String = { "" },
    onImportBackup: suspend (HabitBackupData) -> Unit = {},
    onRefreshAlarms: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = HabitTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val resolvedCalendarRepo = remember(context, deviceCalendarRepository) {
        deviceCalendarRepository ?: DeviceCalendarRepository(context)
    }
    var activeAnchorPicker by remember { mutableStateOf<AnchorPickerType?>(null) }
    var subRoute by remember { mutableStateOf(SettingsSubRoute.ROOT) }
    var exactAlarmsAllowed by remember {
        mutableStateOf(NotificationChannels.canScheduleExactAlarms(context))
    }
    var hasCalendarPermission by remember {
        mutableStateOf(resolvedCalendarRepo.hasReadPermission())
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactAlarmsAllowed = NotificationChannels.canScheduleExactAlarms(context)
                hasCalendarPermission = resolvedCalendarRepo.hasReadPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when (subRoute) {
        SettingsSubRoute.NOTIFICATIONS -> {
            NotificationsSettingsScreen(
                preferences = preferences,
                pendingAlertLogsCount = pendingAlertLogs.size,
                onUpdateDefaultAlertsEnabled = onUpdateDefaultAlertsEnabled,
                onUpdateDefaultAlertStart = onUpdateDefaultAlertStart,
                onUpdateDefaultAlertEnd = onUpdateDefaultAlertEnd,
                onUpdateDefaultAlertBefore15 = onUpdateDefaultAlertBefore15,
                onUpdateAllDayAlertEnabled = onUpdateAllDayAlertEnabled,
                onUpdateAllDayAlertMinute = onUpdateAllDayAlertMinute,
                onUpdateAlarmSnoozeMinutes = onUpdateAlarmSnoozeMinutes,
                onOpenScheduledInspector = { subRoute = SettingsSubRoute.SCHEDULED_INSPECTOR },
                onBack = { subRoute = SettingsSubRoute.ROOT }
            )
            return
        }

        SettingsSubRoute.SCHEDULED_INSPECTOR -> {
            ScheduledNotificationsScreen(
                pendingLogs = pendingAlertLogs,
                onRefresh = onRefreshAlarms,
                onBack = { subRoute = SettingsSubRoute.NOTIFICATIONS }
            )
            return
        }

        SettingsSubRoute.CUSTOMISATION -> {
            CustomisationSettingsScreen(
                preferences = preferences,
                onUpdateThemeMode = onUpdateThemeMode,
                onUpdateAccentColor = onUpdateAccentColor,
                onUpdateWidgetTodayOnly = onUpdateWidgetTodayOnly,
                onOpenWakeUpPicker = { activeAnchorPicker = AnchorPickerType.WAKE_UP },
                onOpenSleepPicker = { activeAnchorPicker = AnchorPickerType.SLEEP },
                onBack = { subRoute = SettingsSubRoute.ROOT }
            )
            val pickerType = activeAnchorPicker
            if (pickerType != null) {
                val isWake = pickerType == AnchorPickerType.WAKE_UP
                AnchorTimePickerSheet(
                    title = if (isWake) "Wake-Up Time" else "Sleep Time",
                    slots = remember(pickerType) {
                        if (isWake) TimeFormatting.buildWakeUpTimeSlots() else TimeFormatting.buildSleepTimeSlots()
                    },
                    initialMinute = if (isWake) preferences.wakeUpMinuteOfDay else preferences.sleepMinuteOfDay,
                    pillColor = if (isWake) HabitPalette.DefaultAccent else HabitPalette.SleepSlate,
                    onSave = { newMinute ->
                        if (isWake) onUpdateWakeUpTime(newMinute) else onUpdateSleepTime(newMinute)
                        activeAnchorPicker = null
                    },
                    onDismiss = { activeAnchorPicker = null }
                )
            }
            return
        }

        SettingsSubRoute.ADVANCED -> {
            AdvancedSettingsScreen(
                preferences = preferences,
                onExportBackupJson = onExportBackupJson,
                onImportBackup = onImportBackup,
                onResetDurationPresets = onResetDurationPresets,
                onBack = { subRoute = SettingsSubRoute.ROOT }
            )
            return
        }

        SettingsSubRoute.CALENDAR -> {
            CalendarSettingsScreen(
                preferences = preferences,
                calendarRepository = resolvedCalendarRepo,
                onUpdateCalendarImportEnabled = onUpdateCalendarImportEnabled,
                onUpdateSelectedCalendarIds = onUpdateSelectedCalendarIds,
                onRefreshCalendarEvents = onRefreshCalendarEvents,
                onBack = { subRoute = SettingsSubRoute.ROOT }
            )
            return
        }

        SettingsSubRoute.PRIVACY -> {
            PrivacyScreen(onBack = { subRoute = SettingsSubRoute.ROOT })
            return
        }

        SettingsSubRoute.ROOT -> Unit
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary
        )

        if (!exactAlarmsAllowed) {
            ExactAlarmPermissionBanner(
                onEnableClick = { openExactAlarmSettings(context) }
            )
        }

        // GENERAL section
        SettingsSectionHeader(text = "GENERAL")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceCard,
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsActionRow(
                    icon = Icons.Rounded.NotificationsActive,
                    iconTint = colors.accent,
                    title = "Notifications & Alerts",
                    subtitle = "${pendingAlertLogs.size} upcoming • Default & All-Day alerts",
                    onClick = { subRoute = SettingsSubRoute.NOTIFICATIONS }
                )
                HorizontalDivider(
                    color = colors.divider.copy(alpha = 0.7f),
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Palette,
                    iconTint = HabitPalette.SleepSlate,
                    title = "Customisation",
                    subtitle = "${preferences.themeMode.lowercase().replaceFirstChar { it.uppercase() }} • ${preferences.accentColorHex.uppercase()} • Anchors",
                    onClick = { subRoute = SettingsSubRoute.CUSTOMISATION }
                )
                HorizontalDivider(
                    color = colors.divider.copy(alpha = 0.7f),
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Tune,
                    iconTint = Color(0xFF1A8B64),
                    title = "Advanced",
                    subtitle = "Local JSON backup, restore & presets",
                    onClick = { subRoute = SettingsSubRoute.ADVANCED }
                )
            }
        }

        // INTEGRATIONS section
        SettingsSectionHeader(text = "INTEGRATIONS")
        val calendarSubtitle = when {
            !preferences.calendarImportEnabled -> "Off"
            !hasCalendarPermission -> "Permission needed"
            else -> "${preferences.selectedCalendarIds.size} selected"
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceCard,
            shape = RoundedCornerShape(22.dp)
        ) {
            SettingsActionRow(
                icon = Icons.Rounded.CalendarMonth,
                iconTint = HabitPalette.SleepSlate,
                title = "Google / Device Calendar",
                subtitle = calendarSubtitle,
                onClick = { subRoute = SettingsSubRoute.CALENDAR }
            )
        }

        // ABOUT section
        SettingsSectionHeader(text = "ABOUT")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceCard,
            shape = RoundedCornerShape(22.dp)
        ) {
            SettingsActionRow(
                icon = Icons.Rounded.Shield,
                iconTint = colors.accent,
                title = "Privacy",
                subtitle = "100% Offline • No Ads • No Tracking",
                onClick = { subRoute = SettingsSubRoute.PRIVACY }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // App version footer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Habit v$appVersionName",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary
            )
            Text(
                text = "100% Offline • Free Forever",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = HabitTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnchorTimePickerSheet(
    title: String,
    slots: List<Int>,
    initialMinute: Int,
    pillColor: Color,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors
    var selectedMinute by remember(initialMinute) { mutableIntStateOf(initialMinute) }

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
                text = title,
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
                    pillColor = pillColor,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            Button(
                onClick = { onSave(selectedMinute) },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = pillColor,
                    contentColor = contrastingForeground(pillColor)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text(
                    text = "Update Future Anchors",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
