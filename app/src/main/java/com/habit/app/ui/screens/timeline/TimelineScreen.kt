package com.habit.app.ui.screens.timeline

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.domain.TimeFormatting
import com.habit.app.domain.TimelineItem
import com.habit.app.ui.components.MonthCalendarSheet
import com.habit.app.ui.components.TaskIcons
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val WEEK_PAGER_TOTAL_PAGES = 1041
private const val WEEK_PAGER_CENTER = 520

private val HeaderMonthFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
private val DayOfWeekShortFormatter = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())

private sealed interface TimelineDisplayRow {
    val stableKey: String

    data class TaskRow(val item: TimelineItem.TaskItem) : TimelineDisplayRow {
        override val stableKey: String = "task_${item.details.task.id}"
    }

    data class GapRow(val item: TimelineItem.FreeGapItem) : TimelineDisplayRow {
        override val stableKey: String = "gap_${item.startMinute}_${item.endMinute}"
    }

    data class CurrentTimeRow(val minuteOfDay: Int) : TimelineDisplayRow {
        override val stableKey: String = "current_time_marker"
    }
}

@Composable
fun TimelineScreen(
    viewModel: TimelineViewModel,
    onAddTask: (date: LocalDate, startMinute: Int?, durationMinutes: Int?) -> Unit,
    onTaskClick: (TaskWithDetails) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HabitTheme.colors
    var showMonthSheet by remember { mutableStateOf(false) }

    val baseWeekSunday = remember { TimelineViewModel.startOfWeekSunday(uiState.today) }
    val pagerState = rememberPagerState(
        initialPage = WEEK_PAGER_CENTER + weeksBetween(baseWeekSunday, uiState.visibleWeekStart),
        pageCount = { WEEK_PAGER_TOTAL_PAGES }
    )

    // Sync pager when user jumps via Month Calendar picker or "Today" chip
    LaunchedEffect(uiState.visibleWeekStart) {
        val targetPage = (WEEK_PAGER_CENTER + weeksBetween(baseWeekSunday, uiState.visibleWeekStart))
            .coerceIn(0, WEEK_PAGER_TOTAL_PAGES - 1)
        if (pagerState.currentPage != targetPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }

    // Sync ViewModel visible week when user swipes the week strip
    LaunchedEffect(pagerState.settledPage) {
        val swipedSunday = baseWeekSunday.plusWeeks((pagerState.settledPage - WEEK_PAGER_CENTER).toLong())
        if (swipedSunday != uiState.visibleWeekStart) {
            viewModel.setVisibleWeekStart(swipedSunday)
        }
    }

    val headerMonthText = remember(uiState.selectedDate) {
        uiState.selectedDate.format(HeaderMonthFormatter)
    }

    val displayRows = remember(uiState.items, uiState.isViewingToday, uiState.currentMinuteOfDay) {
        buildDisplayRows(
            items = uiState.items,
            isViewingToday = uiState.isViewingToday,
            currentMinuteOfDay = uiState.currentMinuteOfDay
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showMonthSheet = true }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = headerMonthText,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Choose date",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }

                if (!uiState.isViewingToday) {
                    Surface(
                        color = colors.accent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { viewModel.jumpToToday() }
                    ) {
                        Text(
                            text = "Today",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accent,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // 7-Day Horizontally Swipeable Week Strip (Sun–Sat)
            HorizontalPager(
                state = pagerState,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
            ) { page ->
                val weekSunday = baseWeekSunday.plusWeeks((page - WEEK_PAGER_CENTER).toLong())
                WeekStripRow(
                    weekStartSunday = weekSunday,
                    selectedDate = uiState.selectedDate,
                    today = uiState.today,
                    taskDotsByDate = uiState.taskDotsByDate,
                    onSelectDate = viewModel::selectDate
                )
            }

            // Rounded-top Timeline Surface Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                color = colors.surfaceCard,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (uiState.allDayTasks.isNotEmpty()) {
                        AllDayTasksStrip(
                            allDayTasks = uiState.allDayTasks,
                            onTaskClick = onTaskClick,
                            onToggleComplete = { details ->
                                viewModel.toggleTaskCompleted(
                                    taskId = details.task.id,
                                    currentlyCompleted = details.task.isCompleted
                                )
                            }
                        )
                        HorizontalDivider(
                            color = colors.divider.copy(alpha = 0.7f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }

                    if (uiState.items.isEmpty()) {
                        EmptyTimelineState(
                            isViewingToday = uiState.isViewingToday,
                            currentMinuteOfDay = uiState.currentMinuteOfDay,
                            onAddTask = { onAddTask(uiState.selectedDate, null, null) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(
                                top = 18.dp,
                                bottom = 104.dp,
                                start = 12.dp,
                                end = 16.dp
                            )
                        ) {
                        itemsIndexed(
                            items = displayRows,
                            key = { _, row -> row.stableKey }
                        ) { index, row ->
                            val isFirst = index == 0
                            val isLast = index == displayRows.lastIndex
                            val prevRow = if (index > 0) displayRows[index - 1] else null
                            val prevIsCurrentTime = prevRow is TimelineDisplayRow.CurrentTimeRow
                            val prevRowElapsed = if (prevRow != null) {
                                isRowElapsed(prevRow, uiState.isViewingToday, uiState.currentMinuteOfDay)
                            } else {
                                false
                            }
                            val currentRowElapsed = isRowElapsed(row, uiState.isViewingToday, uiState.currentMinuteOfDay)

                            when (row) {
                                is TimelineDisplayRow.TaskRow -> {
                                    TaskTimelineRow(
                                        item = row.item,
                                        showTopRail = !isFirst,
                                        showBottomRail = !isLast,
                                        topRailAccent = !prevIsCurrentTime &&
                                            (prevRowElapsed || row.item.isElapsed || row.item.isActiveNow),
                                        bottomRailAccent = row.item.isElapsed,
                                        onTaskClick = { onTaskClick(row.item.details) },
                                        onToggleComplete = {
                                            viewModel.toggleTaskCompleted(
                                                taskId = row.item.details.task.id,
                                                currentlyCompleted = row.item.details.task.isCompleted
                                            )
                                        }
                                    )
                                }

                                is TimelineDisplayRow.GapRow -> {
                                    FreeGapTimelineRow(
                                        item = row.item,
                                        showTopRail = !isFirst,
                                        showBottomRail = !isLast,
                                        topRailAccent = !prevIsCurrentTime && (prevRowElapsed || row.item.isElapsed),
                                        bottomRailAccent = !prevIsCurrentTime && currentRowElapsed,
                                        onAddInGap = {
                                            onAddTask(
                                                uiState.selectedDate,
                                                row.item.startMinute,
                                                row.item.durationMinutes
                                            )
                                        }
                                    )
                                }

                                is TimelineDisplayRow.CurrentTimeRow -> {
                                    CurrentTimeMarkerRow(
                                        minuteOfDay = row.minuteOfDay,
                                        showTopRail = !isFirst,
                                        showBottomRail = !isLast
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }

        // Floating Coral + FAB
        FloatingActionButton(
            onClick = { onAddTask(uiState.selectedDate, null, null) },
            containerColor = colors.accent,
            contentColor = colors.onAccent,
            shape = CircleShape,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 6.dp,
                pressedElevation = 10.dp
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .imePadding()
                .padding(end = 20.dp, bottom = 20.dp)
                .size(58.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Add task",
                modifier = Modifier.size(28.dp)
            )
        }
    }

    if (showMonthSheet) {
        MonthCalendarSheet(
            selectedDate = uiState.selectedDate,
            today = uiState.today,
            onDateSelected = viewModel::selectDate,
            onDismiss = { showMonthSheet = false }
        )
    }
}

@Composable
private fun WeekStripRow(
    weekStartSunday: LocalDate,
    selectedDate: LocalDate,
    today: LocalDate,
    taskDotsByDate: Map<LocalDate, List<String>>,
    onSelectDate: (LocalDate) -> Unit
) {
    val colors = HabitTheme.colors

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        for (offset in 0..6) {
            val dayDate = weekStartSunday.plusDays(offset.toLong())
            val isSelected = dayDate == selectedDate
            val isToday = dayDate == today
            val dots = taskDotsByDate[dayDate].orEmpty()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onSelectDate(dayDate) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = dayDate.format(DayOfWeekShortFormatter),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        isSelected -> colors.accent
                        isToday -> colors.accent.copy(alpha = 0.85f)
                        else -> colors.textSecondary
                    },
                    fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Medium
                )

                Spacer(modifier = Modifier.height(6.dp))

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .then(
                            when {
                                isSelected -> Modifier.background(colors.accent)
                                isToday -> Modifier.border(
                                    width = 1.5.dp,
                                    color = colors.accent,
                                    shape = CircleShape
                                )
                                else -> Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = dayDate.dayOfMonth.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        ),
                        color = when {
                            isSelected -> colors.onAccent
                            isToday -> colors.accent
                            else -> colors.textPrimary
                        }
                    )
                }

                Spacer(modifier = Modifier.height(5.dp))

                Row(
                    modifier = Modifier.height(7.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    dots.take(4).forEach { hex ->
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(parseHexColor(hex, colors.accent))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskTimelineRow(
    item: TimelineItem.TaskItem,
    showTopRail: Boolean,
    showBottomRail: Boolean,
    topRailAccent: Boolean,
    bottomRailAccent: Boolean,
    onTaskClick: () -> Unit,
    onToggleComplete: () -> Unit
) {
    val colors = HabitTheme.colors
    val task = item.details.task
    val taskColor = parseHexColor(task.colorHex, colors.accent)
    val isSolidBadge = item.isActiveNow || task.isSystemAnchor
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)
    val completedAlpha = if (task.isCompleted) 0.55f else 1f
    val totalSubtasks = item.details.subtasks.size
    val doneSubtasks = item.details.subtasks.count { it.isCompleted }

    val checkboxFill by animateColorAsState(
        targetValue = if (task.isCompleted) taskColor else Color.Transparent,
        animationSpec = tween(180),
        label = "checkbox_fill"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left column: timestamp
        Box(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = TimeFormatting.formatCompact24Hour(item.startMinute),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = if (item.isActiveNow) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (item.isActiveNow) colors.accent else colors.textSecondary,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        // Center column: vertical dashed rail + circular icon badge
        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            VerticalDashedRail(
                showTop = showTopRail,
                showBottom = showBottomRail,
                topColor = if (topRailAccent) colors.accent else mutedRailColor,
                bottomColor = if (bottomRailAccent) colors.accent else mutedRailColor
            )

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSolidBadge) {
                            taskColor.copy(alpha = if (task.isCompleted) 0.65f else 1f)
                        } else {
                            taskColor.copy(alpha = if (task.isCompleted) 0.12f else 0.18f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TaskIcons.resolve(task.iconKey),
                    contentDescription = null,
                    tint = if (isSolidBadge) contrastingForeground(taskColor) else taskColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Task content
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onTaskClick)
                .padding(vertical = 12.dp, horizontal = 6.dp)
                .alpha(completedAlpha)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val timeRangeText = "${TimeFormatting.formatCompact24Hour(item.startMinute)}–" +
                    "${TimeFormatting.formatCompact24Hour(item.endMinute)} · " +
                    TimeFormatting.formatGapDuration(task.durationMinutes)
                Text(
                    text = timeRangeText,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary
                )
                if (task.recurrenceRule != "ONCE") {
                    Icon(
                        imageVector = Icons.Rounded.Repeat,
                        contentDescription = "Recurring",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = task.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                ),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (totalSubtasks > 0 || task.notes.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (totalSubtasks > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckBox,
                                contentDescription = "Subtasks",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "$doneSubtasks/$totalSubtasks",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.textSecondary
                            )
                        }
                    }
                    if (task.notes.isNotBlank()) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Notes,
                            contentDescription = "Has notes",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Right-aligned completion checkbox ring
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleComplete),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(checkboxFill)
                    .border(
                        width = 2.dp,
                        color = taskColor,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (task.isCompleted) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Completed",
                        tint = contrastingForeground(taskColor),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FreeGapTimelineRow(
    item: TimelineItem.FreeGapItem,
    showTopRail: Boolean,
    showBottomRail: Boolean,
    topRailAccent: Boolean,
    bottomRailAccent: Boolean,
    onAddInGap: () -> Unit
) {
    val colors = HabitTheme.colors
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(modifier = Modifier.width(52.dp))

        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            VerticalDashedRail(
                showTop = showTopRail,
                showBottom = showBottomRail,
                topColor = if (topRailAccent) colors.accent else mutedRailColor,
                bottomColor = if (bottomRailAccent) colors.accent else mutedRailColor
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceCard)
                    .border(
                        width = 1.5.dp,
                        color = if (item.isElapsed) colors.accent else mutedRailColor,
                        shape = CircleShape
                    )
            )
        }

        if (item.showAddAction) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp, horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = colors.subtlePill,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onAddInGap)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Add Task",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                    }
                }
            }
        } else {
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary.copy(alpha = 0.85f),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp, horizontal = 6.dp)
            )
        }
    }
}

@Composable
private fun CurrentTimeMarkerRow(
    minuteOfDay: Int,
    showTopRail: Boolean,
    showBottomRail: Boolean
) {
    val colors = HabitTheme.colors
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = TimeFormatting.formatPadded24Hour(minuteOfDay),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.accent,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            VerticalDashedRail(
                showTop = showTopRail,
                showBottom = showBottomRail,
                topColor = colors.accent,
                bottomColor = mutedRailColor
            )
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(2.dp)
                .background(colors.accent.copy(alpha = 0.65f))
        )
    }
}

@Composable
private fun VerticalDashedRail(
    showTop: Boolean,
    showBottom: Boolean,
    topColor: Color,
    bottomColor: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val x = size.width / 2f
        val midY = size.height / 2f
        val strokeWidth = 2.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

        if (showTop) {
            drawLine(
                color = topColor,
                start = Offset(x, 0f),
                end = Offset(x, midY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
                pathEffect = dashEffect
            )
        }
        if (showBottom) {
            drawLine(
                color = bottomColor,
                start = Offset(x, midY),
                end = Offset(x, size.height),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
                pathEffect = dashEffect
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AllDayTasksStrip(
    allDayTasks: List<TaskWithDetails>,
    onTaskClick: (TaskWithDetails) -> Unit,
    onToggleComplete: (TaskWithDetails) -> Unit
) {
    val colors = HabitTheme.colors
    var expanded by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "All-Day",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary
                )
                Surface(
                    color = colors.subtlePill,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = allDayTasks.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse all-day tasks" else "Expand all-day tasks",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                allDayTasks.forEach { details ->
                    val task = details.task
                    val taskColor = parseHexColor(task.colorHex, colors.accent)
                    Surface(
                        color = taskColor.copy(alpha = if (task.isCompleted) 0.08f else 0.14f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onTaskClick(details) }
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(start = 6.dp, end = 8.dp, top = 5.dp, bottom = 5.dp)
                                .alpha(if (task.isCompleted) 0.6f else 1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(taskColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = TaskIcons.resolve(task.iconKey),
                                    contentDescription = null,
                                    tint = contrastingForeground(taskColor),
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = if (task.isCompleted) {
                                        TextDecoration.LineThrough
                                    } else {
                                        TextDecoration.None
                                    }
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (task.isCompleted) taskColor else Color.Transparent
                                    )
                                    .border(1.8.dp, taskColor, CircleShape)
                                    .clickable { onToggleComplete(details) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (task.isCompleted) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Completed",
                                        tint = contrastingForeground(taskColor),
                                        modifier = Modifier.size(12.dp)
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

@Composable
private fun EmptyTimelineState(
    isViewingToday: Boolean,
    currentMinuteOfDay: Int,
    onAddTask: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = HabitTheme.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (isViewingToday) {
            Surface(
                color = colors.accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    text = "Now ${TimeFormatting.formatPadded24Hour(currentMinuteOfDay)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.accent,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.EventAvailable,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(30.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "No scheduled tasks",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Tap the + button to plan your first block on this day.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = onAddTask,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent
            )
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = "Add Task")
        }
    }
}

private fun buildDisplayRows(
    items: List<TimelineItem>,
    isViewingToday: Boolean,
    currentMinuteOfDay: Int
): List<TimelineDisplayRow> {
    if (items.isEmpty()) return emptyList()
    if (!isViewingToday) {
        return items.map { item ->
            when (item) {
                is TimelineItem.TaskItem -> TimelineDisplayRow.TaskRow(item)
                is TimelineItem.FreeGapItem -> TimelineDisplayRow.GapRow(item)
            }
        }
    }

    val rows = mutableListOf<TimelineDisplayRow>()
    var markerInserted = false

    for (item in items) {
        if (!markerInserted && currentMinuteOfDay < item.startMinute) {
            rows.add(TimelineDisplayRow.CurrentTimeRow(currentMinuteOfDay))
            markerInserted = true
        }
        when (item) {
            is TimelineItem.TaskItem -> rows.add(TimelineDisplayRow.TaskRow(item))
            is TimelineItem.FreeGapItem -> {
                if (!markerInserted && currentMinuteOfDay in item.startMinute until item.endMinute) {
                    rows.add(TimelineDisplayRow.CurrentTimeRow(currentMinuteOfDay))
                    markerInserted = true
                }
                rows.add(TimelineDisplayRow.GapRow(item))
            }
        }
    }

    if (!markerInserted) {
        rows.add(TimelineDisplayRow.CurrentTimeRow(currentMinuteOfDay))
    }

    return rows
}

private fun isRowElapsed(
    row: TimelineDisplayRow,
    isViewingToday: Boolean,
    currentMinuteOfDay: Int
): Boolean {
    return when (row) {
        is TimelineDisplayRow.TaskRow -> row.item.isElapsed
        is TimelineDisplayRow.GapRow -> row.item.isElapsed
        is TimelineDisplayRow.CurrentTimeRow -> isViewingToday && row.minuteOfDay <= currentMinuteOfDay
    }
}

private fun weeksBetween(startSunday: LocalDate, targetSunday: LocalDate): Int =
    ChronoUnit.WEEKS.between(startSunday, targetSunday).toInt()
