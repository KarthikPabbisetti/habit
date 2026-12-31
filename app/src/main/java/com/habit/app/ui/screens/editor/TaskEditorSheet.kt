package com.habit.app.ui.screens.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.AddAlertSheet
import com.habit.app.ui.components.CustomColorPickerDialog
import com.habit.app.ui.components.DurationPickerSheet
import com.habit.app.ui.components.IconPickerSheet
import com.habit.app.ui.components.MonthCalendarSheet
import com.habit.app.ui.components.RecurrenceScopeDialog
import com.habit.app.ui.components.TaskIcons
import com.habit.app.ui.components.TimeWheelPicker
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import java.time.LocalDate

private val RecurrenceOptions = listOf(
    "ONCE" to "Once",
    "DAILY" to "Daily",
    "WEEKLY" to "Weekly",
    "MONTHLY" to "Monthly"
)

@Composable
fun TaskEditorScreen(
    request: TaskEditorLaunchRequest,
    viewModel: TaskEditorViewModel,
    onDismiss: () -> Unit
) {
    LaunchedEffect(request) {
        viewModel.initialize(request)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HabitTheme.colors
    val activeColor = parseHexColor(state.colorHex, colors.accent)

    BackHandler {
        if (state.currentStep == TaskEditorUiState.STEP_DETAILS && !state.isEditMode) {
            viewModel.goBackToWhat()
        } else {
            onDismiss()
        }
    }

    var showIconSheet by remember { mutableStateOf(false) }
    var showDateSheet by remember { mutableStateOf(false) }
    var showDurationSheet by remember { mutableStateOf(false) }
    var showColorDialog by remember { mutableStateOf(false) }
    var showAddAlertSheet by remember { mutableStateOf(false) }
    var showRecurrenceEditScopeDialog by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
        color = colors.canvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (state.currentStep == TaskEditorUiState.STEP_DETAILS && !state.isEditMode) {
                    IconButton(onClick = viewModel::goBackToWhat) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }

                Text(
                    text = when {
                        state.isEditMode -> "Edit Task"
                        state.currentStep == TaskEditorUiState.STEP_WHAT -> "What?"
                        else -> "Details"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            if (!state.isInitialized) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = activeColor)
                }
            } else {
                AnimatedContent(
                    targetState = state.currentStep,
                    transitionSpec = {
                        val forward = targetState > initialState
                        (slideInHorizontally(tween(240)) { if (forward) it / 3 else -it / 3 } +
                            fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(240)) { if (forward) -it / 3 else it / 3 } +
                                fadeOut(tween(160)))
                    },
                    label = "task_editor_steps",
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { step ->
                    if (step == TaskEditorUiState.STEP_WHAT && !state.isEditMode) {
                        WhatStepContent(
                            state = state,
                            activeColor = activeColor,
                            onOpenIconPicker = { showIconSheet = true },
                            onTitleChange = viewModel::updateTitle,
                            onApplySuggestion = viewModel::applyQuickSuggestion,
                            onContinue = viewModel::goToDetails
                        )
                    } else {
                        DetailsStepContent(
                            state = state,
                            activeColor = activeColor,
                            onOpenIconPicker = { showIconSheet = true },
                            onOpenDatePicker = { showDateSheet = true },
                            onOpenDurationPicker = { showDurationSheet = true },
                            onOpenColorPicker = { showColorDialog = true },
                            onOpenAddAlert = { showAddAlertSheet = true },
                            viewModel = viewModel,
                            onSave = {
                                if (state.isEditMode && state.wasOriginallyRecurring) {
                                    showRecurrenceEditScopeDialog = true
                                } else {
                                    viewModel.saveTask(onSaved = onDismiss)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showIconSheet) {
        IconPickerSheet(
            selectedIconKey = state.iconKey,
            accentColor = activeColor,
            onIconSelected = viewModel::updateIcon,
            onDismiss = { showIconSheet = false }
        )
    }

    if (showDateSheet) {
        MonthCalendarSheet(
            selectedDate = state.date,
            today = LocalDate.now(),
            onDateSelected = viewModel::updateDate,
            onDismiss = { showDateSheet = false }
        )
    }

    if (showDurationSheet) {
        DurationPickerSheet(
            initialDurationMinutes = state.durationMinutes,
            presets = state.durationPresets,
            accentColor = activeColor,
            onApplyDuration = viewModel::updateDurationMinutes,
            onUpdatePresets = viewModel::updateDurationPresets,
            onResetPresets = viewModel::resetDurationPresets,
            onDismiss = { showDurationSheet = false }
        )
    }

    if (showColorDialog) {
        CustomColorPickerDialog(
            initialHex = state.colorHex,
            onColorSelected = viewModel::updateColor,
            onDismiss = { showColorDialog = false }
        )
    }

    if (showAddAlertSheet) {
        AddAlertSheet(
            accentColor = activeColor,
            onAddAlert = viewModel::addOrUpdateAlert,
            onDismiss = { showAddAlertSheet = false }
        )
    }

    if (showRecurrenceEditScopeDialog) {
        RecurrenceScopeDialog(
            title = "Edit recurring task?",
            subtitle = "Choose whether these changes apply only to this occurrence or also future ones.",
            isDestructive = false,
            onSelectScope = { scope ->
                viewModel.saveTask(scope = scope, onSaved = onDismiss)
            },
            onDismiss = { showRecurrenceEditScopeDialog = false }
        )
    }
}

@Composable
private fun WhatStepContent(
    state: TaskEditorUiState,
    activeColor: Color,
    onOpenIconPicker: () -> Unit,
    onTitleChange: (String) -> Unit,
    onApplySuggestion: (QuickSuggestion) -> Unit,
    onContinue: () -> Unit
) {
    val colors = HabitTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Icon picker button + underline title input
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(activeColor.copy(alpha = 0.2f))
                            .border(2.dp, activeColor, CircleShape)
                            .clickable(onClick = onOpenIconPicker),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TaskIcons.resolve(state.iconKey),
                            contentDescription = "Choose icon",
                            tint = activeColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (state.title.isEmpty()) {
                                Text(
                                    text = "Enter task name...",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colors.textSecondary.copy(alpha = 0.6f)
                                )
                            }
                            BasicTextField(
                                value = state.title,
                                onValueChange = onTitleChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.titleLarge.copy(
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(activeColor),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                keyboardActions = KeyboardActions(
                                    onNext = {
                                        if (state.title.isNotBlank()) onContinue()
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(thickness = 2.dp, color = activeColor)
                    }
                }
            }

            // 4 Quick-Fill Suggestion Cards
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Quick Fill · Next Open Slot",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary
                )

                state.quickSuggestions.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { suggestion ->
                            val chipColor = parseHexColor(suggestion.colorHex, colors.accent)
                            val isChosen = state.title == suggestion.title
                            Surface(
                                color = if (isChosen) {
                                    chipColor.copy(alpha = 0.16f)
                                } else {
                                    colors.surfaceCard
                                },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .then(
                                        if (isChosen) {
                                            Modifier.border(
                                                1.5.dp,
                                                chipColor,
                                                RoundedCornerShape(18.dp)
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable { onApplySuggestion(suggestion) }
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(chipColor.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = TaskIcons.resolve(suggestion.iconKey),
                                                contentDescription = null,
                                                tint = chipColor,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Text(
                                            text = TimeFormatting.formatCompact24Hour(
                                                suggestion.suggestedStartMinute
                                            ),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = chipColor
                                        )
                                    }
                                    Text(
                                        text = suggestion.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = TimeFormatting.formatGapDuration(suggestion.durationMinutes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = onContinue,
            enabled = state.title.isNotBlank(),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = activeColor,
                contentColor = contrastingForeground(activeColor)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(vertical = 16.dp)
                .heightIn(min = 54.dp)
        ) {
            Text(
                text = "Continue",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsStepContent(
    state: TaskEditorUiState,
    activeColor: Color,
    onOpenIconPicker: () -> Unit,
    onOpenDatePicker: () -> Unit,
    onOpenDurationPicker: () -> Unit,
    onOpenColorPicker: () -> Unit,
    onOpenAddAlert: () -> Unit,
    viewModel: TaskEditorViewModel,
    onSave: () -> Unit
) {
    val colors = HabitTheme.colors
    val timeWheelSlots = remember(state.sessionId, state.initialStartMinute) {
        TimeFormatting.buildSlotsIncluding(state.initialStartMinute)
    }
    var subtaskInput by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Icon & Title header
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(activeColor)
                            .clickable(onClick = onOpenIconPicker),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TaskIcons.resolve(state.iconKey),
                            contentDescription = "Change icon",
                            tint = contrastingForeground(activeColor),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    OutlinedTextField(
                        value = state.title,
                        onValueChange = viewModel::updateTitle,
                        placeholder = { Text("Task title") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // When?
            FormSectionCard(title = "When?") {
                SegmentedPillRow(
                    options = ScheduleMode.entries.map { it to it.label },
                    selected = state.scheduleMode,
                    activeColor = activeColor,
                    onSelected = viewModel::updateScheduleMode
                )

                if (state.scheduleMode != ScheduleMode.INBOX) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = colors.subtlePill,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenDatePicker)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CalendarToday,
                                    contentDescription = null,
                                    tint = activeColor,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = TimeFormatting.formatShortDate(state.date),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.textPrimary
                                )
                            }
                        }

                        if (state.scheduleMode == ScheduleMode.TIMED) {
                            Text(
                                text = TimeFormatting.formatTimeWindow(
                                    state.startMinute,
                                    state.durationMinutes
                                ),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                color = activeColor
                            )
                        }
                    }
                }

                if (state.scheduleMode == ScheduleMode.TIMED) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.canvas)
                    ) {
                        key(state.sessionId) {
                            TimeWheelPicker(
                                minutes = timeWheelSlots,
                                selectedMinute = state.startMinute,
                                onMinuteSelected = viewModel::updateStartMinute,
                                pillColor = activeColor,
                                itemHeight = 46.dp,
                                visibleRowCount = 3,
                                labelFormatter = { start ->
                                    TimeFormatting.formatTimeWindow(start, state.durationMinutes)
                                }
                            )
                        }
                    }
                }
            }

            // How long?
            FormSectionCard(title = "How long?") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    state.durationPresets.forEach { preset ->
                        val isSelected = state.durationMinutes == preset
                        Surface(
                            color = if (isSelected) activeColor else colors.subtlePill,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { viewModel.updateDurationMinutes(preset) }
                        ) {
                            Text(
                                text = TimeFormatting.formatGapDuration(preset),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (isSelected) {
                                    contrastingForeground(activeColor)
                                } else {
                                    colors.textPrimary
                                },
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                            )
                        }
                    }

                    val isCustomDuration = state.durationMinutes !in state.durationPresets
                    Surface(
                        color = if (isCustomDuration) activeColor else colors.subtlePill,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenDurationPicker)
                    ) {
                        Text(
                            text = if (isCustomDuration) {
                                "${TimeFormatting.formatGapDuration(state.durationMinutes)} · More..."
                            } else {
                                "More..."
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isCustomDuration) {
                                contrastingForeground(activeColor)
                            } else {
                                colors.textSecondary
                            },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            }

            // What colour?
            FormSectionCard(title = "What colour?") {
                val builtInHexes = remember {
                    HabitPalette.BuiltInTaskColors.map { it.hex.uppercase() }.toSet()
                }
                val isCustomColor = state.colorHex.uppercase() !in builtInHexes

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HabitPalette.BuiltInTaskColors.forEach { swatch ->
                        val selected = state.colorHex.equals(swatch.hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(38.dp)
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
                                .clickable { viewModel.updateColor(swatch.hex) }
                        )
                    }

                    // More... custom hex / HSV picker
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .then(
                                if (isCustomColor) {
                                    Modifier.border(2.dp, activeColor, CircleShape)
                                } else {
                                    Modifier.border(1.5.dp, colors.divider, CircleShape)
                                }
                            )
                            .padding(if (isCustomColor) 4.dp else 0.dp)
                            .clip(CircleShape)
                            .background(if (isCustomColor) activeColor else colors.subtlePill)
                            .clickable(onClick = onOpenColorPicker),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = "More colors",
                            tint = if (isCustomColor) {
                                contrastingForeground(activeColor)
                            } else {
                                colors.textSecondary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // How often? (hidden for Inbox tasks, which cannot recur)
            if (state.scheduleMode != ScheduleMode.INBOX) {
                FormSectionCard(title = "How often?") {
                    SegmentedPillRow(
                        options = RecurrenceOptions,
                        selected = state.recurrenceRule,
                        activeColor = activeColor,
                        onSelected = viewModel::updateRecurrenceRule
                    )
                }
            }

            // Needs alerts? (hidden for Inbox; All-Day shows global alert note)
            when (state.scheduleMode) {
                ScheduleMode.TIMED -> {
                    FormSectionCard(title = "Needs alerts?") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.alerts.forEach { alert ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.canvas)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (alert.useAlarmSound) {
                                                Icons.Rounded.Alarm
                                            } else {
                                                Icons.Rounded.NotificationsActive
                                            },
                                            contentDescription = null,
                                            tint = activeColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = AlertFormatting.formatLabel(
                                                alert.triggerType,
                                                alert.offsetMinutes
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.textPrimary
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove alert",
                                        tint = colors.textSecondary,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .clickable { viewModel.removeAlert(alert) }
                                    )
                                }
                            }

                            Surface(
                                color = colors.subtlePill,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onOpenAddAlert)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        tint = activeColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Add Alert",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                ScheduleMode.ALL_DAY -> {
                    Surface(
                        color = colors.surfaceCard,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "All-Day tasks use your global All-Day Alert time from Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                ScheduleMode.INBOX -> Unit
            }

            // Any details? (Subtasks + Notes)
            FormSectionCard(title = "Any details?") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.subtasks.forEach { subtask ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.canvas)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (subtask.isCompleted) activeColor else Color.Transparent
                                    )
                                    .border(1.8.dp, activeColor, CircleShape)
                                    .clickable { viewModel.toggleDraftSubtask(subtask.localId) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (subtask.isCompleted) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = contrastingForeground(activeColor),
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                            Text(
                                text = subtask.title,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = if (subtask.isCompleted) {
                                        TextDecoration.LineThrough
                                    } else {
                                        TextDecoration.None
                                    }
                                ),
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove subtask",
                                tint = colors.textSecondary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { viewModel.removeSubtask(subtask.localId) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = subtaskInput,
                            onValueChange = { subtaskInput = it },
                            placeholder = { Text("Add subtask...") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (subtaskInput.isNotBlank()) {
                                        viewModel.addSubtask(subtaskInput)
                                        subtaskInput = ""
                                    }
                                }
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = activeColor.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (subtaskInput.isNotBlank()) {
                                        viewModel.addSubtask(subtaskInput)
                                        subtaskInput = ""
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Add Subtask",
                                    tint = activeColor
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.notes,
                        onValueChange = viewModel::updateNotes,
                        label = { Text("Notes") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }

        // Sticky bottom CTA button
        Surface(
            color = colors.canvas,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val errorText = state.errorMessage
                if (errorText != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
                Button(
                    onClick = onSave,
                    enabled = state.title.isNotBlank() && !state.isSaving,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = activeColor,
                        contentColor = contrastingForeground(activeColor)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                ) {
                    Text(
                        text = if (state.isEditMode) "Save Changes" else "Create Task",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
private fun FormSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = HabitTheme.colors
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
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
            content()
        }
    }
}

@Composable
private fun <T> SegmentedPillRow(
    options: List<Pair<T, String>>,
    selected: T,
    activeColor: Color,
    onSelected: (T) -> Unit
) {
    val colors = HabitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.subtlePill)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) activeColor else Color.Transparent)
                    .clickable { onSelected(value) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isSelected) contrastingForeground(activeColor) else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
