package com.habit.app

import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.DurationPresets
import com.habit.app.domain.TimeFormatting
import com.habit.app.domain.TimelineBuilder
import com.habit.app.ui.components.findNearestMinuteIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskEditorDomainTest {

    @Test
    fun durationPresetsParseAndSerializeCleanly() {
        assertEquals(listOf(1, 15, 30, 45, 60, 90), DurationPresets.parseCsv(""))
        assertEquals(listOf(1, 15, 30, 45, 60, 90), DurationPresets.parseCsv("abc, 0, -5"))
        assertEquals(
            listOf(10, 25, 60),
            DurationPresets.parseCsv("60, 10, 25, 10, -2, invalid")
        )
        assertEquals("10,25,60", DurationPresets.toCsv(listOf(60, 25, 10, 25, 0)))
    }

    @Test
    fun alertFormattingAndDefaultAlertsMatchPreferences() {
        assertEquals("At start of task", AlertFormatting.formatLabel(AlertFormatting.TRIGGER_AT_START, 0))
        assertEquals("At end of task", AlertFormatting.formatLabel(AlertFormatting.TRIGGER_AT_END, 0))
        assertEquals("15m before start", AlertFormatting.formatLabel(AlertFormatting.TRIGGER_BEFORE_START, 15))
        assertEquals("1h before start", AlertFormatting.formatLabel(AlertFormatting.TRIGGER_BEFORE_START, 60))

        val disabled = AlertFormatting.buildDefaultAlerts(
            UserPreferences(defaultAlertsEnabled = false, defaultAlertStart = true)
        )
        assertTrue(disabled.isEmpty())

        val configured = AlertFormatting.buildDefaultAlerts(
            UserPreferences(
                defaultAlertsEnabled = true,
                defaultAlertStart = true,
                defaultAlertEnd = true,
                defaultAlertBeforeMinutes = 15
            )
        )
        assertEquals(3, configured.size)
        assertEquals(
            listOf(
                AlertFormatting.TRIGGER_AT_START to 0,
                AlertFormatting.TRIGGER_BEFORE_START to 15,
                AlertFormatting.TRIGGER_AT_END to 0
            ),
            configured.map { it.triggerType to it.offsetMinutes }
        )
    }

    @Test
    fun findNextOpenSlotFindsFirstFittingGapOrFallsBackAfterLastTask() {
        val today = LocalDate.of(2026, 12, 19)
        fun scheduled(id: Long, start: Int, duration: Int) = TaskWithDetails(
            task = TaskEntity(
                id = id,
                title = "Task $id",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = start,
                durationMinutes = duration,
                createdAtMillis = id
            ),
            subtasks = emptyList(),
            alerts = emptyList()
        )

        // Empty day -> snapped current time when today, 09:00 on future day
        assertEquals(
            600,
            TimelineBuilder.findNextOpenSlot(today, emptyList(), currentMinuteOfDay = 595, desiredDurationMinutes = 30, today = today)
        )
        assertEquals(
            540,
            TimelineBuilder.findNextOpenSlot(today.plusDays(1), emptyList(), currentMinuteOfDay = 800, desiredDurationMinutes = 30, today = today)
        )

        // Busy 9:00-10:00, tiny 15m gap 10:00-10:15, busy 10:15-11:00, long 60m gap 11:00-12:00
        val dayTasks = listOf(
            scheduled(1L, 540, 60),
            scheduled(2L, 615, 45),
            scheduled(3L, 720, 30)
        )
        // 30m task skips the 15m gap and snaps to 11:00 (660)
        assertEquals(
            660,
            TimelineBuilder.findNextOpenSlot(today, dayTasks, currentMinuteOfDay = 550, desiredDurationMinutes = 30, today = today)
        )
        // 90m task doesn't fit in 60m gap, so falls back to end of last task 12:30 (750)
        assertEquals(
            750,
            TimelineBuilder.findNextOpenSlot(today, dayTasks, currentMinuteOfDay = 550, desiredDurationMinutes = 90, today = today)
        )
    }

    @Test
    fun quarterHourHelpersAndShortDateFormatCorrectly() {
        val slots = TimeFormatting.buildQuarterHourSlots()
        assertEquals(96, slots.size)
        assertEquals(0, slots.first())
        assertEquals(1425, slots.last())
        assertEquals(540, TimeFormatting.snapToNearest15Minutes(536))
        assertEquals(525, TimeFormatting.snapToNearest15Minutes(532))
        assertEquals("19/12/26", TimeFormatting.formatShortDate(LocalDate.of(2026, 12, 19)))
        assertEquals("8:00–8:45", TimeFormatting.formatTimeWindow(480, 45))
        assertEquals("30 min", TimeFormatting.formatVerboseDuration(30))
        assertEquals("1 h", TimeFormatting.formatVerboseDuration(60))
        assertEquals("1 h 30 min", TimeFormatting.formatVerboseDuration(90))
    }

    @Test
    fun timeWheelNearestIndexMatchesExactNonQuarterHourAndOutOfRangeWithoutResettingToZero() {
        val quarterHours = TimeFormatting.buildQuarterHourSlots()

        // Exact match: 09:00 (540) -> index 36
        assertEquals(36, findNearestMinuteIndex(quarterHours, 540))

        // Non-15m match: 07:35 (455) -> nearest is 07:30 (450, index 30), NEVER index 0 (00:00)
        assertEquals(30, findNearestMinuteIndex(quarterHours, 455))
        assertEquals(450, quarterHours[findNearestMinuteIndex(quarterHours, 455)])

        // Non-15m match: 10:10 (610) -> nearest is 10:15 (615, index 41)
        assertEquals(41, findNearestMinuteIndex(quarterHours, 610))
        assertEquals(615, quarterHours[findNearestMinuteIndex(quarterHours, 610)])

        // Out-of-range clamp: negative -> index 0; > 1425 -> last index (95 = 23:45)
        assertEquals(0, findNearestMinuteIndex(quarterHours, -25))
        assertEquals(quarterHours.lastIndex, findNearestMinuteIndex(quarterHours, 1500))

        // Including an exact 5-minute anchor preserves exact match in sorted wheel slots
        val withAnchor = TimeFormatting.buildSlotsIncluding(455, quarterHours)
        assertEquals(97, withAnchor.size)
        assertEquals(455, withAnchor[findNearestMinuteIndex(withAnchor, 455)])
        assertTrue(withAnchor.zipWithNext().all { (a, b) -> a < b })
    }
}
