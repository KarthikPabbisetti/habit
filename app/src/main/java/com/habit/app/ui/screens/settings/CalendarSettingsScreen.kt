package com.habit.app.ui.screens.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.ExternalCalendar
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.parseHexColor

@Composable
fun CalendarSettingsScreen(
    preferences: UserPreferences,
    calendarRepository: DeviceCalendarRepository,
    onUpdateCalendarImportEnabled: (Boolean) -> Unit,
    onUpdateSelectedCalendarIds: (Set<Long>) -> Unit,
    onRefreshCalendarEvents: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val colors = HabitTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember { mutableStateOf(calendarRepository.hasReadPermission()) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var calendars by remember { mutableStateOf<List<ExternalCalendar>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    val selectedIds = preferences.selectedCalendarIds

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) {
            permanentlyDenied = false
            onUpdateCalendarImportEnabled(true)
            refreshTrigger++
            onRefreshCalendarEvents()
        } else {
            val activity = context.findActivity()
            val canAskAgain = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(
                    it,
                    Manifest.permission.READ_CALENDAR
                )
            } ?: false
            permanentlyDenied = !canAskAgain
            onUpdateCalendarImportEnabled(false)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = calendarRepository.hasReadPermission()
                hasPermission = grantedNow
                if (grantedNow) {
                    permanentlyDenied = false
                    refreshTrigger++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hasPermission, refreshTrigger) {
        if (!hasPermission) {
            calendars = emptyList()
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        calendars = calendarRepository.getAvailableCalendars()
        isLoading = false
    }

    val groupedCalendars = remember(calendars) {
        calendars.groupBy { cal ->
            cal.accountName.ifBlank { "Local calendars" }
        }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Top bar with Back + Title + Refresh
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
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Google / Device Calendar",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    val grantedNow = calendarRepository.hasReadPermission()
                    hasPermission = grantedNow
                    if (grantedNow) {
                        refreshTrigger++
                        onRefreshCalendarEvents()
                    }
                }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh calendars",
                    tint = if (hasPermission) colors.textPrimary else colors.textSecondary.copy(alpha = 0.45f)
                )
            }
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
            // Master toggle card
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Show Calendar Events on Timeline",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (preferences.calendarImportEnabled && hasPermission) {
                                "${selectedIds.size} calendar(s) selected"
                            } else {
                                "Overlay synced events as read-only blocks"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    Switch(
                        checked = preferences.calendarImportEnabled && hasPermission,
                        onCheckedChange = { checked ->
                            if (checked) {
                                val grantedNow = calendarRepository.hasReadPermission()
                                hasPermission = grantedNow
                                if (grantedNow) {
                                    onUpdateCalendarImportEnabled(true)
                                    refreshTrigger++
                                    onRefreshCalendarEvents()
                                } else {
                                    permissionRequested = true
                                    permissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                                }
                            } else {
                                onUpdateCalendarImportEnabled(false)
                                onRefreshCalendarEvents()
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = colors.accent,
                            checkedThumbColor = colors.onAccent
                        )
                    )
                }
            }

            // Calm inline permission guidance when denied or revoked
            if (!hasPermission && (permanentlyDenied || permissionRequested || preferences.calendarImportEnabled)) {
                Surface(
                    color = colors.surfaceCard,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(HabitPalette.SleepSlate.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = null,
                                    tint = HabitPalette.SleepSlate,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = "Calendar permission needed",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary
                            )
                        }
                        Text(
                            text = if (permanentlyDenied) {
                                "Calendar access is currently turned off in Android settings. Open App Settings to allow read-only Calendar access."
                            } else {
                                "Habit needs read-only Calendar permission to display events from your phone's synced accounts."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (permanentlyDenied) {
                                Button(
                                    onClick = { openAppDetailsSettings(context) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accent,
                                        contentColor = colors.onAccent
                                    )
                                ) {
                                    Text("Open App Settings")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        permissionRequested = true
                                        permissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accent,
                                        contentColor = colors.onAccent
                                    )
                                ) {
                                    Text("Allow Access")
                                }
                                OutlinedButton(
                                    onClick = { openAppDetailsSettings(context) },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("App Settings", color = colors.textPrimary)
                                }
                            }
                        }
                    }
                }
            }

            // Read-only privacy note
            Surface(
                color = colors.subtlePill.copy(alpha = 0.7f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Read-only view of calendars synced to your phone. Events are not uploaded anywhere.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            // Calendar accounts list / loading / empty states
            if (hasPermission) {
                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = colors.accent,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    groupedCalendars.isEmpty() -> {
                        Surface(
                            color = colors.surfaceCard,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(HabitPalette.SleepSlate.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CalendarMonth,
                                        contentDescription = null,
                                        tint = HabitPalette.SleepSlate,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Text(
                                    text = "No synced calendars found",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Add or enable sync for your account in the Google Calendar app (or Android Settings > Accounts), then tap Refresh.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                OutlinedButton(
                                    onClick = { refreshTrigger++ },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Refresh", color = colors.textPrimary)
                                }
                            }
                        }
                    }

                    else -> {
                        groupedCalendars.forEach { (accountName, accountCalendars) ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = accountName.uppercase(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                                )
                                Surface(
                                    color = colors.surfaceCard,
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        accountCalendars.forEachIndexed { index, calendar ->
                                            val isChecked = calendar.id in selectedIds
                                            val calColor = parseHexColor(
                                                calendar.colorHex,
                                                HabitPalette.SleepSlate
                                            )
                                            val toggleCalendar = {
                                                val updated = if (isChecked) {
                                                    selectedIds - calendar.id
                                                } else {
                                                    selectedIds + calendar.id
                                                }
                                                onUpdateSelectedCalendarIds(updated)
                                                onRefreshCalendarEvents()
                                            }

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { toggleCalendar() }
                                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(14.dp)
                                                        .clip(CircleShape)
                                                        .background(calColor)
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = calendar.displayName,
                                                        style = MaterialTheme.typography.bodyLarge.copy(
                                                            fontWeight = FontWeight.Medium
                                                        ),
                                                        color = colors.textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val typeHint = formatAccountTypeHint(calendar.accountType)
                                                    if (typeHint.isNotBlank()) {
                                                        Text(
                                                            text = typeHint,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = colors.textSecondary
                                                        )
                                                    }
                                                }
                                                Checkbox(
                                                    checked = isChecked,
                                                    onCheckedChange = { toggleCalendar() },
                                                    colors = CheckboxDefaults.colors(
                                                        checkedColor = calColor,
                                                        uncheckedColor = colors.textSecondary
                                                    )
                                                )
                                            }

                                            if (index < accountCalendars.lastIndex) {
                                                HorizontalDivider(
                                                    color = colors.divider.copy(alpha = 0.7f),
                                                    modifier = Modifier.padding(horizontal = 16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatAccountTypeHint(accountType: String): String = when {
    accountType.equals("com.google", ignoreCase = true) -> "Google"
    accountType.contains("outlook", ignoreCase = true) -> "Outlook"
    accountType.contains("exchange", ignoreCase = true) -> "Exchange"
    accountType.contains("samsung", ignoreCase = true) -> "Samsung"
    accountType.equals("LOCAL", ignoreCase = true) || accountType.isBlank() -> "Local"
    else -> accountType.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
