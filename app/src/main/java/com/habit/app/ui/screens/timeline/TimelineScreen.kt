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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Update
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
import com.habit.app.domain.ExternalCalendarEvent
import com.habit.app.domain.OvernightBadge
import com.habit.app.domain.TimeFormatting
import com.habit.app.domain.TimelineItem
import com.habit.app.ui.components.MonthCalendarSheet
import com.habit.app.ui.components.ShiftRemainingSheet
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
        override val stableKey: String = "task_${item.details.task.id}_${item.overnightBadge.name}"
    }

    data class CalendarEventRow(val item: TimelineItem.CalendarEventItem) : TimelineDisplayRow {
        override val stableKey: String = "cal_${item.event.eventId}_${item.event.beginMillis}_${item.startMinute}"
    }

    data class OverlapClusterRow(
        val groupId: Int,
        val items: List<TimelineItem>,
        val startMinute: Int,
        val endMinute: Int,
        val isElapsed: Boolean,
        val isActiveNow: Boolean
    ) : TimelineDisplayRow {
        override val stableKey: String = "overlap_${groupId}_${startMinute}_${endMinute}"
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
    onCalendarEventClick: (ExternalCalendarEvent) -> Unit = {},
    defaultWindDownMinute: Int = 1320,
    defaultWakeUpMinute: Int = 480,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shiftSheetState by viewModel.shiftSheetState.collectAsStateWithLifecycle()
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
                } else if (uiState.canShiftRemainingTasks) {
                    Surface(
                        color = colors.subtlePill,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                viewModel.openShiftSheet(
                                    fallbackWindDownMinute = defaultWindDownMinute,
                                    wakeUpMinuteOfDay = defaultWakeUpMinute
                                )
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Update,
                                contentDescription = "Shift remaining tasks",
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Running late?",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textPrimary
                            )
                        }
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
                    if (uiState.allDayTasks.isNotEmpty() || uiState.allDayCalendarEvents.isNotEmpty()) {
                        AllDayTasksStrip(
                            allDayTasks = uiState.allDayTasks,
                            allDayCalendarEvents = uiState.allDayCalendarEvents,
                            onTaskClick = onTaskClick,
                            onCalendarEventClick = onCalendarEventClick,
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

                                is TimelineDisplayRow.CalendarEventRow -> {
                                    CalendarEventTimelineRow(
                                        item = row.item,
                                        showTopRail = !isFirst,
                                        showBottomRail = !isLast,
                                        topRailAccent = !prevIsCurrentTime &&
                                            (prevRowElapsed || row.item.isElapsed || row.item.isActiveNow),
                                        bottomRailAccent = row.item.isElapsed,
                                        onClick = { onCalendarEventClick(row.item.event) }
                                    )
                                }

                                is TimelineDisplayRow.OverlapClusterRow -> {
                                    OverlapClusterTimelineRow(
                                        cluster = row,
                                        showTopRail = !isFirst,
                                        showBottomRail = !isLast,
                                        topRailAccent = !prevIsCurrentTime &&
                                            (prevRowElapsed || row.isElapsed || row.isActiveNow),
                                        bottomRailAccent = row.isElapsed,
                                        onTaskClick = onTaskClick,
                                        onCalendarEventClick = onCalendarEventClick,
                                        onToggleComplete = { details ->
                                            viewModel.toggleTaskCompleted(
                                                taskId = details.task.id,
                                                currentlyCompleted = details.task.isCompleted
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

    val activeShiftSheet = shiftSheetState
    if (activeShiftSheet != null) {
        ShiftRemainingSheet(
            plan = activeShiftSheet.plan,
            selectedTaskIds = activeShiftSheet.selectedTaskIds,
            moveOverflowingToTomorrow = activeShiftSheet.moveOverflowingToTomorrow,
            onSelectOffset = viewModel::selectShiftOffset,
            onToggleTask = viewModel::toggleShiftTask,
            onToggleMoveOverflowingToTomorrow = viewModel::toggleMoveOverflowingToTomorrow,
            onConfirm = viewModel::confirmShift,
            onDismiss = viewModel::dismissShiftSheet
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
    val isElapsedUnfinished = item.isElapsed && !task.isCompleted
    val isSolidBadge = (item.isActiveNow || task.isSystemAnchor) && !isElapsedUnfinished
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)
    val contentAlpha = when {
        task.isCompleted -> 0.55f
        isElapsedUnfinished -> 0.88f
        else -> 1f
    }
    val elapsedAmber = if (colors.isDark) Color(0xFFF59E0B) else Color(0xFFB45309)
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
                color = when {
                    item.isActiveNow -> colors.accent
                    isElapsedUnfinished -> elapsedAmber
                    else -> colors.textSecondary
                },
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
                        when {
                            isSolidBadge -> taskColor.copy(alpha = if (task.isCompleted) 0.65f else 1f)
                            task.isCompleted -> taskColor.copy(alpha = 0.12f)
                            isElapsedUnfinished -> elapsedAmber.copy(alpha = 0.12f)
                            else -> taskColor.copy(alpha = 0.18f)
                        }
                    )
                    .then(
                        if (isElapsedUnfinished) {
                            Modifier.border(
                                width = 1.dp,
                                color = elapsedAmber.copy(alpha = 0.55f),
                                shape = CircleShape
                            )
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TaskIcons.resolve(task.iconKey),
                    contentDescription = null,
                    tint = when {
                        isSolidBadge -> contrastingForeground(taskColor)
                        isElapsedUnfinished -> elapsedAmber
                        else -> taskColor
                    },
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
                .alpha(contentAlpha)
        ) {
            TaskMetaLine(
                item = item,
                isElapsedUnfinished = isElapsedUnfinished,
                elapsedAmber = elapsedAmber
            )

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
                        color = if (isElapsedUnfinished) elapsedAmber else taskColor,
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
private fun TaskMetaLine(
    item: TimelineItem.TaskItem,
    isElapsedUnfinished: Boolean,
    elapsedAmber: Color
) {
    val colors = HabitTheme.colors
    val task = item.details.task
    val endLabel = formatProjectedEndMinute(item.endMinute)
    val timeRangeText = "${TimeFormatting.formatCompact24Hour(item.startMinute)}–$endLabel · " +
        TimeFormatting.formatGapDuration(task.durationMinutes)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = timeRangeText,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = colors.textSecondary
        )
        if (item.overnightBadge != OvernightBadge.NONE) {
            val badgeText = if (item.overnightBadge == OvernightBadge.CONTINUES_NEXT_DAY) "+1" else "-1"
            Surface(
                color = colors.accent.copy(alpha = 0.16f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.accent,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        if (isElapsedUnfinished) {
            Surface(
                color = elapsedAmber.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = "Past",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = elapsedAmber,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        if (task.recurrenceRule != "ONCE") {
            Icon(
                imageVector = Icons.Rounded.Repeat,
                contentDescription = "Recurring",
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun CalendarEventTimelineRow(
    item: TimelineItem.CalendarEventItem,
    showTopRail: Boolean,
    showBottomRail: Boolean,
    topRailAccent: Boolean,
    bottomRailAccent: Boolean,
    onClick: () -> Unit
) {
    val colors = HabitTheme.colors
    val event = item.event
    val eventColor = parseHexColor(event.colorHex, colors.accent)
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)
    val contentAlpha = if (item.isElapsed) 0.72f else 1f
    val timeRangeText = "${TimeFormatting.formatCompact24Hour(item.startMinute)}–${formatProjectedEndMinute(item.endMinute)} · " +
        TimeFormatting.formatGapDuration(item.endMinute - item.startMinute)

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
                color = if (item.isActiveNow) eventColor else colors.textSecondary,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        // Center column: vertical dashed rail + soft bordered calendar icon badge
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
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(eventColor.copy(alpha = if (item.isActiveNow) 0.20f else 0.10f))
                    .border(
                        width = 1.5.dp,
                        color = eventColor.copy(alpha = if (item.isActiveNow) 0.85f else 0.48f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Event,
                    contentDescription = "Calendar event",
                    tint = eventColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Soft bordered read-only event card (NO completion checkbox ring)
        Surface(
            color = eventColor.copy(alpha = if (colors.isDark) 0.08f else 0.05f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 5.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(
                    width = 1.dp,
                    color = eventColor.copy(alpha = if (item.isActiveNow) 0.55f else 0.30f),
                    shape = RoundedCornerShape(14.dp)
                )
                .clickable(onClick = onClick)
                .alpha(contentAlpha)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = timeRangeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary
                        )
                        Surface(
                            color = eventColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = event.calendarName,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = eventColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }

                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (event.location.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = event.location,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Read-only calendar event",
                    tint = colors.textSecondary.copy(alpha = 0.55f),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun OverlapClusterTimelineRow(
    cluster: TimelineDisplayRow.OverlapClusterRow,
    showTopRail: Boolean,
    showBottomRail: Boolean,
    topRailAccent: Boolean,
    bottomRailAccent: Boolean,
    onTaskClick: (TaskWithDetails) -> Unit,
    onCalendarEventClick: (ExternalCalendarEvent) -> Unit,
    onToggleComplete: (TaskWithDetails) -> Unit
) {
    val colors = HabitTheme.colors
    val mutedRailColor = colors.textSecondary.copy(alpha = 0.28f)
    val overlapTone = if (colors.isDark) Color(0xFFF59E0B) else Color(0xFFB45309)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.Top
    ) {
        // Left column: cluster start timestamp
        Box(
            modifier = Modifier
                .width(52.dp)
                .padding(top = 14.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = TimeFormatting.formatCompact24Hour(cluster.startMinute),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold
                ),
                color = overlapTone,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        // Center column: vertical dashed rail + overlap node
        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter
        ) {
            VerticalDashedRail(
                showTop = showTopRail,
                showBottom = showBottomRail,
                topColor = if (topRailAccent) colors.accent else mutedRailColor,
                bottomColor = if (bottomRailAccent) colors.accent else mutedRailColor
            )
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(overlapTone.copy(alpha = 0.16f))
                    .border(1.5.dp, overlapTone.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = "${cluster.items.size} overlapping tasks",
                    tint = overlapTone,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Grouped overlap container
        Surface(
            color = overlapTone.copy(alpha = if (colors.isDark) 0.10f else 0.06f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp)
                .border(
                    width = 1.dp,
                    color = overlapTone.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(16.dp)
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${TimeFormatting.formatCompact24Hour(cluster.startMinute)}–${formatProjectedEndMinute(cluster.endMinute)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = overlapTone
                    )
                    Surface(
                        color = overlapTone.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "${cluster.items.size} overlapping",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = overlapTone,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                cluster.items.forEachIndexed { idx, item ->
                    when (item) {
                        is TimelineItem.TaskItem -> {
                            val task = item.details.task
                            val taskColor = parseHexColor(task.colorHex, colors.accent)
                            val isElapsedUnfinished = item.isElapsed && !task.isCompleted
                            val checkboxFill by animateColorAsState(
                                targetValue = if (task.isCompleted) taskColor else Color.Transparent,
                                animationSpec = tween(180),
                                label = "cluster_checkbox_fill_${task.id}"
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceCard)
                                    .clickable { onTaskClick(item.details) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .alpha(
                                        when {
                                            task.isCompleted -> 0.55f
                                            isElapsedUnfinished -> 0.88f
                                            else -> 1f
                                        }
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isElapsedUnfinished) overlapTone.copy(alpha = 0.12f)
                                            else taskColor.copy(alpha = 0.18f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = TaskIcons.resolve(task.iconKey),
                                        contentDescription = null,
                                        tint = if (isElapsedUnfinished) overlapTone else taskColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    TaskMetaLine(
                                        item = item,
                                        isElapsedUnfinished = isElapsedUnfinished,
                                        elapsedAmber = overlapTone
                                    )
                                    Text(
                                        text = task.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { onToggleComplete(item.details) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(checkboxFill)
                                            .border(
                                                width = 2.dp,
                                                color = if (isElapsedUnfinished) overlapTone else taskColor,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (task.isCompleted) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Completed",
                                                tint = contrastingForeground(taskColor),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        is TimelineItem.CalendarEventItem -> {
                            val event = item.event
                            val eventColor = parseHexColor(event.colorHex, colors.accent)
                            val rangeText = "${TimeFormatting.formatCompact24Hour(item.startMinute)}–${formatProjectedEndMinute(item.endMinute)} · " +
                                TimeFormatting.formatGapDuration(item.endMinute - item.startMinute)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceCard)
                                    .border(
                                        width = 1.dp,
                                        color = eventColor.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onCalendarEventClick(event) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .alpha(if (item.isElapsed) 0.72f else 1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(eventColor.copy(alpha = 0.12f))
                                        .border(1.dp, eventColor.copy(alpha = 0.5f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Event,
                                        contentDescription = "Calendar event",
                                        tint = eventColor,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "$rangeText · ${event.calendarName}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = event.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Read-only calendar event",
                                    tint = colors.textSecondary.copy(alpha = 0.55f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        is TimelineItem.FreeGapItem -> Unit
                    }

                    if (idx < cluster.items.lastIndex) {
                        Spacer(modifier = Modifier.height(1.dp))
                    }
                }
            }
        }
    }
}

private fun formatProjectedEndMinute(endMinute: Int): String =
    if (endMinute >= TimeFormatting.MINUTES_PER_DAY) "24:00" else TimeFormatting.formatCompact24Hour(endMinute)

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
            .heightIn(min = 28.dp),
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
    allDayCalendarEvents: List<ExternalCalendarEvent>,
    onTaskClick: (TaskWithDetails) -> Unit,
    onCalendarEventClick: (ExternalCalendarEvent) -> Unit,
    onToggleComplete: (TaskWithDetails) -> Unit
) {
    val colors = HabitTheme.colors
    var expanded by remember { mutableStateOf(true) }
    val totalCount = allDayTasks.size + allDayCalendarEvents.size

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
                        text = totalCount.toString(),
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
                allDayCalendarEvents.forEach { event ->
                    val eventColor = parseHexColor(event.colorHex, colors.accent)
                    Surface(
                        color = colors.surfaceCard,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .border(
                                width = 1.dp,
                                color = eventColor.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(999.dp)
                            )
                            .clickable { onCalendarEventClick(event) }
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(eventColor.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Event,
                                    contentDescription = "Calendar event",
                                    tint = eventColor,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = event.title,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Read-only",
                                tint = colors.textSecondary.copy(alpha = 0.6f),
                                modifier = Modifier.size(12.dp)
                            )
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

    val groupedRows = mutableListOf<TimelineDisplayRow>()
    var index = 0
    while (index < items.size) {
        val current = items[index]
        val currentGroupId = when (current) {
            is TimelineItem.TaskItem -> current.overlapGroupId
            is TimelineItem.CalendarEventItem -> current.overlapGroupId
            is TimelineItem.FreeGapItem -> null
        }
        if (currentGroupId != null) {
            val clusterItems = mutableListOf<TimelineItem>()
            while (index < items.size) {
                val candidate = items[index]
                val candidateGroupId = when (candidate) {
                    is TimelineItem.TaskItem -> candidate.overlapGroupId
                    is TimelineItem.CalendarEventItem -> candidate.overlapGroupId
                    is TimelineItem.FreeGapItem -> null
                }
                if (candidateGroupId == currentGroupId) {
                    clusterItems.add(candidate)
                    index++
                } else {
                    break
                }
            }
            val startMin = clusterItems.minOf { it.startMinute }
            val endMin = clusterItems.maxOf { it.endMinute }
            val allElapsed = clusterItems.all {
                when (it) {
                    is TimelineItem.TaskItem -> it.isElapsed
                    is TimelineItem.CalendarEventItem -> it.isElapsed
                    is TimelineItem.FreeGapItem -> it.isElapsed
                }
            }
            val anyActive = clusterItems.any {
                when (it) {
                    is TimelineItem.TaskItem -> it.isActiveNow
                    is TimelineItem.CalendarEventItem -> it.isActiveNow
                    is TimelineItem.FreeGapItem -> false
                }
            }
            groupedRows.add(
                TimelineDisplayRow.OverlapClusterRow(
                    groupId = currentGroupId,
                    items = clusterItems,
                    startMinute = startMin,
                    endMinute = endMin,
                    isElapsed = allElapsed,
                    isActiveNow = anyActive
                )
            )
        } else {
            groupedRows.add(
                when (current) {
                    is TimelineItem.TaskItem -> TimelineDisplayRow.TaskRow(current)
                    is TimelineItem.CalendarEventItem -> TimelineDisplayRow.CalendarEventRow(current)
                    is TimelineItem.FreeGapItem -> TimelineDisplayRow.GapRow(current)
                }
            )
            index++
        }
    }

    if (!isViewingToday) {
        return groupedRows
    }

    val rows = mutableListOf<TimelineDisplayRow>()
    var markerInserted = false

    for (row in groupedRows) {
        val rowStart = when (row) {
            is TimelineDisplayRow.TaskRow -> row.item.startMinute
            is TimelineDisplayRow.CalendarEventRow -> row.item.startMinute
            is TimelineDisplayRow.OverlapClusterRow -> row.startMinute
            is TimelineDisplayRow.GapRow -> row.item.startMinute
            is TimelineDisplayRow.CurrentTimeRow -> row.minuteOfDay
        }
        val rowEnd = when (row) {
            is TimelineDisplayRow.TaskRow -> row.item.endMinute
            is TimelineDisplayRow.CalendarEventRow -> row.item.endMinute
            is TimelineDisplayRow.OverlapClusterRow -> row.endMinute
            is TimelineDisplayRow.GapRow -> row.item.endMinute
            is TimelineDisplayRow.CurrentTimeRow -> row.minuteOfDay
        }

        if (!markerInserted && currentMinuteOfDay < rowStart) {
            rows.add(TimelineDisplayRow.CurrentTimeRow(currentMinuteOfDay))
            markerInserted = true
        }
        if (row is TimelineDisplayRow.GapRow && !markerInserted && currentMinuteOfDay in rowStart until rowEnd) {
            rows.add(TimelineDisplayRow.CurrentTimeRow(currentMinuteOfDay))
            markerInserted = true
        }
        rows.add(row)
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
        is TimelineDisplayRow.CalendarEventRow -> row.item.isElapsed
        is TimelineDisplayRow.OverlapClusterRow -> row.isElapsed
        is TimelineDisplayRow.GapRow -> row.item.isElapsed
        is TimelineDisplayRow.CurrentTimeRow -> isViewingToday && row.minuteOfDay <= currentMinuteOfDay
    }
}

private fun weeksBetween(startSunday: LocalDate, targetSunday: LocalDate): Int =
    ChronoUnit.WEEKS.between(startSunday, targetSunday).toInt()
