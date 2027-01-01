package com.habit.app.ui.screens.settings

import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.habit.app.data.backup.HabitBackupData
import com.habit.app.data.backup.LocalBackupManager
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.CustomColorPickerDialog
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val ThemeModes = listOf(
    UserPreferences.THEME_MODE_SYSTEM to "System",
    UserPreferences.THEME_MODE_LIGHT to "Light",
    UserPreferences.THEME_MODE_DARK to "Dark"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomisationSettingsScreen(
    preferences: UserPreferences,
    onUpdateThemeMode: (String) -> Unit,
    onUpdateAccentColor: (String) -> Unit,
    onUpdateWidgetTodayOnly: (Boolean) -> Unit = {},
    onOpenWakeUpPicker: () -> Unit,
    onOpenSleepPicker: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val colors = HabitTheme.colors
    var showColorDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        SubScreenTopBar(title = "Customisation", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Theme Mode
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Appearance",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.subtlePill)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        ThemeModes.forEach { (mode, label) ->
                            val selected = preferences.themeMode.equals(mode, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) colors.accent else Color.Transparent)
                                    .clickable { onUpdateThemeMode(mode) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) colors.onAccent else colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Accent Color
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val builtInHexes = remember {
                    HabitPalette.BuiltInTaskColors.map { it.hex.uppercase() }.toSet()
                }
                val isCustomAccent = preferences.accentColorHex.uppercase() !in builtInHexes
                val activeAccent = parseHexColor(preferences.accentColorHex, HabitPalette.DefaultAccent)

                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Accent Color",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = preferences.accentColorHex.uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HabitPalette.BuiltInTaskColors.forEach { swatch ->
                            val selected = preferences.accentColorHex.equals(swatch.hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (selected) {
                                            Modifier.border(2.dp, swatch.color, CircleShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(if (selected) 4.dp else 0.dp)
                                    .clip(CircleShape)
                                    .background(swatch.color)
                                    .clickable { onUpdateAccentColor(swatch.hex) }
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .then(
                                    if (isCustomAccent) {
                                        Modifier.border(2.dp, activeAccent, CircleShape)
                                    } else {
                                        Modifier.border(1.5.dp, colors.divider, CircleShape)
                                    }
                                )
                                .padding(if (isCustomAccent) 4.dp else 0.dp)
                                .clip(CircleShape)
                                .background(if (isCustomAccent) activeAccent else colors.subtlePill)
                                .clickable { showColorDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Palette,
                                contentDescription = "Custom color",
                                tint = if (isCustomAccent) {
                                    contrastingForeground(activeAccent)
                                } else {
                                    colors.textSecondary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Daily Anchors
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsActionRow(
                        icon = Icons.Rounded.WbSunny,
                        iconTint = HabitPalette.DefaultAccent,
                        title = "Wake-Up Time",
                        subtitle = "Rise and Shine · ${TimeFormatting.formatMinuteOfDay(preferences.wakeUpMinuteOfDay)}",
                        onClick = onOpenWakeUpPicker
                    )
                    HorizontalDivider(
                        color = colors.divider.copy(alpha = 0.7f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    SettingsActionRow(
                        icon = Icons.Rounded.Bedtime,
                        iconTint = HabitPalette.SleepSlate,
                        title = "Sleep Time",
                        subtitle = "Wind Down · ${TimeFormatting.formatMinuteOfDay(preferences.sleepMinuteOfDay)}",
                        onClick = onOpenSleepPicker
                    )
                }
            }

            // Home-Screen Widget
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
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Widget: Show today's tasks only",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Keep the home-screen widget focused strictly on today",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    Switch(
                        checked = preferences.widgetTodayOnly,
                        onCheckedChange = onUpdateWidgetTodayOnly,
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = colors.accent,
                            checkedThumbColor = colors.onAccent
                        )
                    )
                }
            }
        }
    }

    if (showColorDialog) {
        CustomColorPickerDialog(
            initialHex = preferences.accentColorHex,
            onColorSelected = onUpdateAccentColor,
            onDismiss = { showColorDialog = false }
        )
    }
}

internal suspend fun parseBackupFromJson(
    json: String,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parser: (String) -> HabitBackupData = LocalBackupManager::parseFromJson
): HabitBackupData = withContext(dispatcher) {
    parser(json)
}

@Composable
fun AdvancedSettingsScreen(
    preferences: UserPreferences,
    onExportBackupJson: suspend () -> String,
    onImportBackup: suspend (HabitBackupData) -> Unit,
    onResetDurationPresets: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = HabitTheme.colors

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<HabitBackupData?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val json = withContext(Dispatchers.IO) { onExportBackupJson() }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Could not open file for writing.")
                }
                statusIsError = false
                statusMessage = "Local backup exported successfully."
            } catch (e: Exception) {
                statusIsError = true
                statusMessage = e.message ?: "Failed to export backup."
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    val declaredSize = runCatching {
                        context.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.SIZE),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIndex >= 0 && cursor.moveToFirst() && !cursor.isNull(sizeIndex)) {
                                cursor.getLong(sizeIndex)
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                    if (declaredSize != null && declaredSize > LocalBackupManager.MAX_BACKUP_BYTES) {
                        throw IllegalArgumentException(
                            "Backup file exceeds maximum allowed size of " +
                                "${LocalBackupManager.MAX_BACKUP_BYTES / (1024 * 1024)} MB."
                        )
                    }
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        LocalBackupManager.readBoundedUtf8(stream)
                    } ?: throw IllegalStateException("Could not read selected file.")
                }
                val parsed = parseBackupFromJson(json)
                pendingImport = parsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusIsError = true
                statusMessage = e.message ?: "Invalid backup file."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        SubScreenTopBar(title = "Advanced", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (statusMessage != null) {
                val tone = if (statusIsError) Color(0xFFD64545) else Color(0xFF1A8B64)
                Surface(
                    color = tone.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tone,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }

            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsActionRow(
                        icon = Icons.Rounded.Upload,
                        iconTint = colors.accent,
                        title = "Export JSON Backup",
                        subtitle = "Save tasks, subtasks, alerts & preferences locally",
                        onClick = {
                            val stamp = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
                            exportLauncher.launch("habit-backup-$stamp.json")
                        }
                    )
                    HorizontalDivider(
                        color = colors.divider.copy(alpha = 0.7f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    SettingsActionRow(
                        icon = Icons.Rounded.Download,
                        iconTint = HabitPalette.SleepSlate,
                        title = "Import JSON Backup",
                        subtitle = "Restore from a saved Habit backup file",
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "*/*"))
                        }
                    )
                }
            }

            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsActionRow(
                    icon = Icons.Rounded.RestartAlt,
                    iconTint = colors.textSecondary,
                    title = "Reset Duration Presets",
                    subtitle = "Current: ${preferences.durationPresets.joinToString(", ") { "${it}m" }}",
                    onClick = {
                        onResetDurationPresets()
                        statusIsError = false
                        statusMessage = "Duration presets reset to defaults."
                    }
                )
            }
        }
    }

    val backupToImport = pendingImport
    if (backupToImport != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            containerColor = colors.surfaceCard,
            title = {
                Text(
                    text = "Import Backup?",
                    color = colors.textPrimary
                )
            },
            text = {
                Text(
                    text = "This will replace your current tasks and preferences with " +
                        "${backupToImport.tasks.size} task(s) from the selected backup file.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toRestore = backupToImport
                        pendingImport = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { onImportBackup(toRestore) }
                                statusIsError = false
                                statusMessage = "Imported ${toRestore.tasks.size} task(s) successfully."
                            } catch (e: Exception) {
                                statusIsError = true
                                statusMessage = e.message ?: "Failed to import backup."
                            }
                        }
                    }
                ) {
                    Text(
                        text = "Replace & Import",
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }
}

@Composable
fun PrivacyScreen(
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val colors = HabitTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        SubScreenTopBar(title = "Privacy", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Text(
                        text = "100% Offline • No Ads • No Tracking • No Subscriptions",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Habit has zero internet, network-state, ad-ID, contacts, or location permissions, and disables Android cloud auto-backup (allowBackup=false). Your tasks, routines, notes, and manual SAF backups stay on your device. Optional read-only Calendar access is only requested if you enable it in Settings.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    PrivacyBulletRow(
                        icon = Icons.Rounded.Lock,
                        title = "Local Storage Only",
                        description = "All planning data is stored exclusively inside Android Room & DataStore on your phone. Backups are only created when you explicitly export a local JSON file."
                    )
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.7f))
                    PrivacyBulletRow(
                        icon = Icons.Rounded.Shield,
                        title = "Exact Permissions Used",
                        description = "POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM, and RECEIVE_BOOT_COMPLETED for reminders, plus optional READ_CALENDAR only when you enable Calendar Import (and WorkManager's WAKE_LOCK and FOREGROUND_SERVICE for periodic maintenance)."
                    )
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.7f))
                    PrivacyBulletRow(
                        icon = Icons.Rounded.Block,
                        title = "Zero Analytics or Accounts",
                        description = "No INTERNET permission, no ACCESS_NETWORK_STATE, no AD_ID, no sign-ups, no cloud sync, and no telemetry."
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacyBulletRow(
    icon: ImageVector,
    title: String,
    description: String
) {
    val colors = HabitTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
internal fun SubScreenTopBar(
    title: String,
    onBack: () -> Unit
) {
    val colors = HabitTheme.colors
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
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary
        )
    }
}

@Composable
internal fun SettingsActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = HabitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(iconTint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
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
