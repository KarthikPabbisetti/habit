package com.habit.app

import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.AlertTriggerCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AlertTriggerCalculatorTest {

    private val zone: ZoneOffset = ZoneOffset.UTC
    private val today: LocalDate = LocalDate.of(2026, 12, 19)
    private val tomorrow: LocalDate = today.plusDays(1)

    private fun epochMillis(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun calculatesExactStartEndAndBeforeStartTimestamps() {
        val startAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0)
        val endAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_AT_END, offsetMinutes = 0)
        val beforeAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_BEFORE_START, offsetMinutes = 15)

        val startMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600, // 10:00
            durationMinutes = 45,
            alert = startAlert,
            zoneId = zone
        )
        val endMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 45,
            alert = endAlert,
            zoneId = zone
        )
        val beforeMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 45,
            alert = beforeAlert,
            zoneId = zone
        )

        assertEquals(epochMillis(today, 10, 0), startMillis)
        assertEquals(epochMillis(today, 10, 45), endMillis)
        assertEquals(epochMillis(today, 9, 45), beforeMillis)
    }

    @Test
    fun planAlarmsSkipsPastCompletedInboxAndOutOfWindowTasks() {
        val nowMillis = epochMillis(today, 9, 50) // 09:50 UTC

        val activeTask = TaskWithDetails(
            task = TaskEntity(
                id = 10L,
                title = "Deep Work",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 600, // 10:00
                durationMinutes = 60,
                isCompleted = false,
                createdAtMillis = 1L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                // 09:45 -> strictly in the past relative to 09:50 (skipped)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_BEFORE_START, offsetMinutes = 15),
                // 10:00 -> upcoming (scheduled)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0),
                // 11:00 -> upcoming (scheduled)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_AT_END, offsetMinutes = 0, useAlarmSound = true)
            )
        )
        val completedTask = TaskWithDetails(
            task = TaskEntity(
                id = 11L,
                title = "Already Done",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 720,
                durationMinutes = 30,
                isCompleted = true,
                createdAtMillis = 2L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 11L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )
        val inboxTask = TaskWithDetails(
            task = TaskEntity(
                id = 12L,
                title = "Unscheduled",
                dateEpochDay = null,
                startMinuteOfDay = null,
                durationMinutes = 30,
                createdAtMillis = 3L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 12L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )
        val dayAfterTomorrowTask = TaskWithDetails(
            task = TaskEntity(
                id = 13L,
                title = "Later",
                dateEpochDay = today.plusDays(2).toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 30,
                createdAtMillis = 4L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 13L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )

        val planned = AlertTriggerCalculator.planAlarms(
            tasks = listOf(activeTask, completedTask, inboxTask, dayAfterTomorrowTask),
            preferences = UserPreferences(allDayAlertEnabled = false),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(2, planned.size)
        assertEquals("At start of task", planned[0].label)
        assertEquals(epochMillis(today, 10, 0), planned[0].triggerAtMillis)
        assertFalse(planned[0].useAlarmSound)

        assertEquals("At end of task", planned[1].label)
        assertEquals(epochMillis(today, 11, 0), planned[1].triggerAtMillis)
        assertTrue(planned[1].useAlarmSound)
    }

    @Test
    fun allDayAlertsPlanOnlyWhenEnabledAndOpenAllDayTasksExist() {
        val nowMillis = epochMillis(today, 8, 0) // 08:00 UTC

        val tasks = listOf(
            TaskWithDetails(
                task = TaskEntity(
                    id = 20L,
                    title = "Pay rent",
                    dateEpochDay = today.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 1L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            ),
            TaskWithDetails(
                task = TaskEntity(
                    id = 21L,
                    title = "Task A",
                    dateEpochDay = tomorrow.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 2L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            ),
            TaskWithDetails(
                task = TaskEntity(
                    id = 22L,
                    title = "Task B",
                    dateEpochDay = tomorrow.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 3L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            )
        )

        val enabled = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = UserPreferences(
                allDayAlertEnabled = true,
                allDayAlertMinuteOfDay = 540 // 09:00
            ),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )
        assertEquals(2, enabled.size)
        assertEquals("Pay rent", enabled[0].taskTitle)
        assertEquals(AlertTriggerCalculator.ALL_DAY_ALERT_LABEL, enabled[0].label)
        assertEquals(epochMillis(today, 9, 0), enabled[0].triggerAtMillis)
        assertTrue(enabled[0].isAllDaySummary)

        assertEquals("2 All-Day tasks", enabled[1].taskTitle)
        assertEquals(epochMillis(tomorrow, 9, 0), enabled[1].triggerAtMillis)
        assertNotEquals(enabled[0].requestCode, enabled[1].requestCode)
        assertNotEquals(AlertTriggerCalculator.TEST_NOTIFICATION_ID, enabled[0].requestCode)

        val disabled = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = UserPreferences(allDayAlertEnabled = false),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )
        assertTrue(disabled.isEmpty())
    }
}
