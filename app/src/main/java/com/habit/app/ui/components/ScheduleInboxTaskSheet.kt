package com.habit.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.screens.inbox.ScheduleSheetState
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleInboxTaskSheet(
    state: ScheduleSheetState,
    onDateSelected: (LocalDate) -> Unit,
    onStartMinuteSelected: (Int) -> Unit,
    onAllDayToggled: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors
    val task = state.details.task
    val taskColor = parseHexColor(task.colorHex, colors.accent)
    val timeWheelSlots = remember(state.selectedDate) {
        TimeFormatting.buildSlotsIncluding(state.startMinute)
    }
    var showDateSheet by remember { mutableStateOf(false) }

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
            // Task header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(taskColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TaskIcons.resolve(task.iconKey),
                        contentDescription = null,
                        tint = taskColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Schedule to Timeline",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${task.title} · ${TimeFormatting.formatVerboseDuration(task.durationMinutes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                }
            }

            // Timed / All-Day segmented toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.subtlePill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                listOf(false to "Timed", true to "All-Day").forEach { (allDayOption, label) ->
                    val selected = state.isAllDay == allDayOption
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) taskColor else Color.Transparent)
                            .clickable { onAllDayToggled(allDayOption) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) contrastingForeground(taskColor) else colors.textSecondary
                        )
                    }
                }
            }

            // Date chip + live window summary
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
                        .clickable { showDateSheet = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarToday,
                            contentDescription = null,
                            tint = taskColor,
                            modifier = Modifier.size(16.dp)
                        )
                        val dateText = if (state.selectedDate == LocalDate.now()) {
                            "Today · ${TimeFormatting.formatShortDate(state.selectedDate)}"
                        } else {
                            TimeFormatting.formatShortDate(state.selectedDate)
                        }
                        Text(
                            text = dateText,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.textPrimary
                        )
                    }
                }

                if (!state.isAllDay) {
                    Text(
                        text = TimeFormatting.formatTimeWindow(
                            state.startMinute,
                            task.durationMinutes
                        ),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = taskColor
                    )
                }
            }

            if (!state.isAllDay) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.canvas)
                ) {
                    key(state.selectedDate) {
                        TimeWheelPicker(
                            minutes = timeWheelSlots,
                            selectedMinute = state.startMinute,
                            onMinuteSelected = onStartMinuteSelected,
                            pillColor = taskColor,
                            itemHeight = 46.dp,
                            visibleRowCount = 3,
                            labelFormatter = { start ->
                                TimeFormatting.formatTimeWindow(start, task.durationMinutes)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = taskColor,
                    contentColor = contrastingForeground(taskColor)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                val ctaLabel = if (state.isAllDay) {
                    "Schedule All-Day"
                } else {
                    "Schedule at ${TimeFormatting.formatCompact24Hour(state.startMinute)}"
                }
                Text(
                    text = ctaLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }

    if (showDateSheet) {
        MonthCalendarSheet(
            selectedDate = state.selectedDate,
            today = LocalDate.now(),
            onDateSelected = onDateSelected,
            onDismiss = { showDateSheet = false }
        )
    }
}
