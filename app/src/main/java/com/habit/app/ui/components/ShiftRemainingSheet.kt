package com.habit.app.ui.components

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
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.habit.app.domain.ShiftCandidate
import com.habit.app.domain.ShiftOffset
import com.habit.app.domain.ShiftPlanResult
import com.habit.app.domain.ShiftTasksPlanner
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.parseHexColor

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShiftRemainingSheet(
    plan: ShiftPlanResult,
    selectedTaskIds: Set<Long>,
    moveOverflowingToTomorrow: Boolean,
    onSelectOffset: (ShiftOffset) -> Unit,
    onToggleTask: (Long) -> Unit,
    onToggleMoveOverflowingToTomorrow: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors
    val warnTone = if (colors.isDark) Color(0xFFF59E0B) else Color(0xFFB45309)
    val selectedCount = plan.candidates.count { it.taskId in selectedTaskIds }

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
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Running late?",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
                Text(
                    text = "Shift remaining tasks by ${ShiftTasksPlanner.formatEffectiveDelta(plan.effectiveDeltaMinutes)}. Uncheck fixed classes or exams to leave them untouched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            if (plan.hasExcludedRecurringTasks) {
                Surface(
                    color = colors.subtlePill,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "Recurring routines stay fixed",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Offset selector chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShiftOffset.PRESETS.forEach { preset ->
                    val selected = plan.offset == preset
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.accent else colors.subtlePill)
                            .clickable { onSelectOffset(preset) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) colors.onAccent else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Live warning chips
            if (plan.conflictCount > 0 || plan.windDownOverflowCount > 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (plan.conflictCount > 0) {
                        WarningChip(
                            icon = Icons.Rounded.WarningAmber,
                            text = if (plan.conflictCount == 1) {
                                "1 scheduling conflict"
                            } else {
                                "${plan.conflictCount} scheduling conflicts"
                            },
                            tone = warnTone
                        )
                    }
                    if (plan.windDownOverflowCount > 0) {
                        WarningChip(
                            icon = Icons.Rounded.Bedtime,
                            text = if (plan.windDownOverflowCount == 1) {
                                "1 task crosses bedtime"
                            } else {
                                "${plan.windDownOverflowCount} tasks cross bedtime"
                            },
                            tone = warnTone
                        )
                    }
                }
            }

            // Checkable preview list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = plan.candidates,
                    key = { "shift_${it.taskId}" }
                ) { candidate ->
                    ShiftCandidateRow(
                        candidate = candidate,
                        isChecked = candidate.taskId in selectedTaskIds,
                        warnTone = warnTone,
                        onToggle = { onToggleTask(candidate.taskId) }
                    )
                }
            }

            // Explicit opt-in for moving overflowing tasks to Tomorrow
            if (plan.windDownOverflowCount > 0) {
                Surface(
                    color = warnTone.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onToggleMoveOverflowingToTomorrow(!moveOverflowingToTomorrow) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = moveOverflowingToTomorrow,
                            onCheckedChange = onToggleMoveOverflowingToTomorrow,
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.accent,
                                checkmarkColor = colors.onAccent
                            )
                        )
                        Text(
                            text = "Move overflowing checked tasks to Tomorrow",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Primary action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary
                    )
                }
                Button(
                    onClick = onConfirm,
                    enabled = selectedCount > 0,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    modifier = Modifier
                        .weight(1.6f)
                        .heightIn(min = 50.dp)
                ) {
                    Text(
                        text = if (selectedCount == 1) "Shift 1 task" else "Shift $selectedCount tasks",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun WarningChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    tone: Color
) {
    Surface(
        color = tone.copy(alpha = 0.14f),
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = tone
            )
        }
    }
}

@Composable
private fun ShiftCandidateRow(
    candidate: ShiftCandidate,
    isChecked: Boolean,
    warnTone: Color,
    onToggle: () -> Unit
) {
    val colors = HabitTheme.colors
    val taskColor = parseHexColor(candidate.colorHex, colors.accent)
    val hasIssue = isChecked && (candidate.hasConflict || candidate.exceedsWindDown)

    Surface(
        color = if (hasIssue) warnTone.copy(alpha = 0.08f) else colors.canvas,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(
                if (hasIssue) {
                    Modifier.border(1.dp, warnTone.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .alpha(if (isChecked) 1f else 0.58f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isChecked) taskColor else Color.Transparent)
                    .border(2.dp, taskColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isChecked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${TimeFormatting.formatCompact24Hour(candidate.oldStartMin)} → " +
                        TimeFormatting.formatCompact24Hour(candidate.newStartMin),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (hasIssue) warnTone else colors.textSecondary
                )
            }

            if (isChecked && candidate.hasConflict) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = "Scheduling conflict",
                    tint = warnTone,
                    modifier = Modifier.size(16.dp)
                )
            } else if (isChecked && candidate.exceedsWindDown) {
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = "Crosses bedtime",
                    tint = warnTone,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
