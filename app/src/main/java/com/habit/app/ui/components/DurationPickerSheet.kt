package com.habit.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground

private val HourOptions = (0..23).toList()
private val MinuteOptions = (0..59).toList()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DurationPickerSheet(
    initialDurationMinutes: Int,
    presets: List<Int>,
    accentColor: Color,
    onApplyDuration: (Int) -> Unit,
    onUpdatePresets: (List<Int>) -> Unit,
    onResetPresets: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors

    var hours by remember(initialDurationMinutes) {
        mutableIntStateOf((initialDurationMinutes / 60).coerceIn(0, 23))
    }
    var minutes by remember(initialDurationMinutes) {
        mutableIntStateOf((initialDurationMinutes % 60).coerceIn(0, 59))
    }

    val totalMinutes = (hours * 60 + minutes).coerceAtLeast(1)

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
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Custom Duration",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
                Surface(
                    color = accentColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = TimeFormatting.formatGapDuration(totalMinutes),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            // Dual Hours / Minutes snap wheels
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.canvas)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Hours",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    TimeWheelPicker(
                        minutes = HourOptions,
                        selectedMinute = hours,
                        onMinuteSelected = { hours = it },
                        pillColor = accentColor,
                        itemHeight = 46.dp,
                        visibleRowCount = 3,
                        labelFormatter = { "${it}h" }
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Minutes",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    TimeWheelPicker(
                        minutes = MinuteOptions,
                        selectedMinute = minutes,
                        onMinuteSelected = { minutes = it },
                        pillColor = accentColor,
                        itemHeight = 46.dp,
                        visibleRowCount = 3,
                        labelFormatter = { "${it}m" }
                    )
                }
            }

            // Removable Preset Chips + Reset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quick Presets",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (totalMinutes !in presets) {
                        TextButton(
                            onClick = { onUpdatePresets(presets + totalMinutes) }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Save Preset", color = accentColor)
                        }
                    }
                    TextButton(onClick = onResetPresets) {
                        Text("Reset", color = colors.textSecondary)
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    val canRemove = presets.size > 1
                    Surface(
                        color = if (preset == totalMinutes) accentColor.copy(alpha = 0.2f) else colors.subtlePill,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                hours = (preset / 60).coerceIn(0, 23)
                                minutes = (preset % 60).coerceIn(0, 59)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = TimeFormatting.formatGapDuration(preset),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFeatureSettings = "tnum",
                                    fontWeight = if (preset == totalMinutes) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = colors.textPrimary
                            )
                            if (canRemove) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove preset",
                                    tint = colors.textSecondary,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable {
                                            onUpdatePresets(presets.filterNot { it == preset })
                                        }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    onApplyDuration(totalMinutes)
                    onDismiss()
                },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = contrastingForeground(accentColor)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text(
                    text = "Apply ${TimeFormatting.formatGapDuration(totalMinutes)}",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
