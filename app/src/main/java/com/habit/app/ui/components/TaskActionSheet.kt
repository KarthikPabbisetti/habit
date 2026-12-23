package com.habit.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskActionSheet(
    details: TaskWithDetails,
    onToggleTaskComplete: () -> Unit,
    onToggleSubtask: (subtaskId: Long, isCompleted: Boolean) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HabitTheme.colors
    val task = details.task
    val taskColor = parseHexColor(task.colorHex, colors.accent)
    val sortedSubtasks = details.subtasks.sortedBy { it.sortOrder }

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
                .padding(bottom = 22.dp)
        ) {
            // Header with icon badge, title, schedule metadata & color pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(taskColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TaskIcons.resolve(task.iconKey),
                        contentDescription = null,
                        tint = contrastingForeground(taskColor),
                        modifier = Modifier.size(25.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val dateLabel = task.dateEpochDay?.let {
                        TimeFormatting.formatShortDate(LocalDate.ofEpochDay(it))
                    } ?: "Inbox"
                    val timeLabel = task.startMinuteOfDay?.let { start ->
                        "${TimeFormatting.formatTimeWindow(start, task.durationMinutes)} · " +
                            TimeFormatting.formatGapDuration(task.durationMinutes)
                    } ?: if (task.dateEpochDay != null) {
                        "All-Day"
                    } else {
                        TimeFormatting.formatGapDuration(task.durationMinutes)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(taskColor)
                        )
                        Text(
                            text = "$dateLabel · $timeLabel",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary
                        )
                        if (task.recurrenceRule != "ONCE") {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = "Recurring",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Optional scrollable details: notes, alerts summary, interactive subtasks
            if (task.notes.isNotBlank() || sortedSubtasks.isNotEmpty() || details.alerts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (task.notes.isNotBlank()) {
                        Surface(
                            color = colors.canvas,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = task.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (details.alerts.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = taskColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = details.alerts.joinToString(" · ") {
                                    AlertFormatting.formatLabel(it.triggerType, it.offsetMinutes)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary
                            )
                        }
                    }

                    if (sortedSubtasks.isNotEmpty()) {
                        val doneCount = sortedSubtasks.count { it.isCompleted }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Subtasks ($doneCount/${sortedSubtasks.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary
                            )
                            sortedSubtasks.forEach { subtask ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.canvas)
                                        .clickable {
                                            onToggleSubtask(subtask.id, subtask.isCompleted)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (subtask.isCompleted) taskColor else Color.Transparent
                                            )
                                            .border(
                                                width = 1.8.dp,
                                                color = taskColor,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (subtask.isCompleted) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = contrastingForeground(taskColor),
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
                                        color = if (subtask.isCompleted) {
                                            colors.textSecondary
                                        } else {
                                            colors.textPrimary
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(modifier = Modifier.height(14.dp))

            // 4 Action Buttons: Complete, Edit Task, Duplicate, Delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TaskActionTile(
                    icon = Icons.Rounded.Check,
                    label = if (task.isCompleted) "Undo" else "Complete",
                    tint = taskColor,
                    containerColor = taskColor.copy(alpha = 0.16f),
                    onClick = {
                        onToggleTaskComplete()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                TaskActionTile(
                    icon = Icons.Rounded.Edit,
                    label = "Edit Task",
                    tint = colors.textPrimary,
                    containerColor = colors.subtlePill,
                    onClick = {
                        onDismiss()
                        onEdit()
                    },
                    modifier = Modifier.weight(1f)
                )
                TaskActionTile(
                    icon = Icons.Rounded.ContentCopy,
                    label = "Duplicate",
                    tint = colors.textPrimary,
                    containerColor = colors.subtlePill,
                    onClick = {
                        onDuplicate()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                TaskActionTile(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "Delete",
                    tint = Color(0xFFD64545),
                    containerColor = Color(0xFFD64545).copy(alpha = 0.12f),
                    onClick = {
                        onDelete()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TaskActionTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            maxLines = 1
        )
    }
}
