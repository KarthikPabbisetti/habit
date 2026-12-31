package com.habit.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Returns the index in [minutes] matching [selectedMinute], falling back to the nearest value
 * rather than index `0` (`00:00`) when no exact match exists.
 */
fun findNearestMinuteIndex(minutes: List<Int>, selectedMinute: Int): Int {
    if (minutes.isEmpty()) return 0
    val exactIndex = minutes.indexOf(selectedMinute)
    if (exactIndex >= 0) return exactIndex
    return minutes.indices.minByOrNull { abs(minutes[it] - selectedMinute) } ?: 0
}

/**
 * Smooth snap-scrolling vertical wheel picker displaying [minutes] (values in `0..1439`).
 * The centered item rests inside a rounded selection pill colored with [pillColor].
 */
@Composable
fun TimeWheelPicker(
    minutes: List<Int>,
    selectedMinute: Int,
    onMinuteSelected: (Int) -> Unit,
    pillColor: Color,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 56.dp,
    visibleRowCount: Int = 5,
    labelFormatter: (Int) -> String = TimeFormatting::formatMinuteOfDay
) {
    require(minutes.isNotEmpty()) { "TimeWheelPicker requires at least one minute option." }
    require(visibleRowCount >= 3 && visibleRowCount % 2 == 1) {
        "visibleRowCount must be an odd integer >= 3."
    }

    val halfVisibleCount = visibleRowCount / 2
    val initialIndex = remember(minutes) {
        findNearestMinuteIndex(minutes, selectedMinute)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapFlingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val currentOnSelected by rememberUpdatedState(onMinuteSelected)
    val currentSelectedMinute by rememberUpdatedState(selectedMinute)
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    val centeredIndex by remember(minutes) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                findNearestMinuteIndex(minutes, currentSelectedMinute)
            } else {
                val viewportCenter =
                    (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index?.coerceIn(0, minutes.lastIndex)
                    ?: findNearestMinuteIndex(minutes, currentSelectedMinute)
            }
        }
    }

    LaunchedEffect(selectedMinute, minutes) {
        val targetIndex = findNearestMinuteIndex(minutes, selectedMinute)
        if (targetIndex != centeredIndex && !listState.isScrollInProgress) {
            isProgrammaticScroll = true
            try {
                listState.scrollToItem(targetIndex)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    var hasEmittedInitial by remember { mutableStateOf(false) }
    LaunchedEffect(centeredIndex) {
        if (!hasEmittedInitial) {
            hasEmittedInitial = true
            return@LaunchedEffect
        }
        if (isProgrammaticScroll) {
            return@LaunchedEffect
        }
        val minute = minutes[centeredIndex]
        if (minute != currentSelectedMinute) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            currentOnSelected(minute)
        }
    }

    val colors = HabitTheme.colors
    val selectedTextColor = contrastingForeground(pillColor)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(itemHeight * visibleRowCount),
        contentAlignment = Alignment.Center
    ) {
        // Center selection pill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(itemHeight)
                .clip(RoundedCornerShape(18.dp))
                .background(pillColor)
        )

        LazyColumn(
            state = listState,
            flingBehavior = snapFlingBehavior,
            contentPadding = PaddingValues(vertical = itemHeight * halfVisibleCount),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(
                items = minutes,
                key = { index, minute -> "$index-$minute" }
            ) { index, minute ->
                val distance = abs(index - centeredIndex)
                val isSelected = distance == 0
                val scale = when (distance) {
                    0 -> 1f
                    1 -> 0.90f
                    else -> 0.80f
                }
                val alpha = when (distance) {
                    0 -> 1f
                    1 -> 0.65f
                    else -> 0.30f
                }
                val textColor = when {
                    isSelected -> selectedTextColor
                    distance == 1 -> colors.textPrimary
                    else -> colors.textSecondary
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            coroutineScope.launch {
                                listState.animateScrollToItem(index)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelFormatter(minute),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 22.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        ),
                        color = textColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                        }
                    )
                }
            }
        }
    }
}
